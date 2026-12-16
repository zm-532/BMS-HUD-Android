package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

internal class BaolianProtocol {
    private var pending = byteArrayOf()

    fun reset() {
        pending = byteArrayOf()
    }

    fun commands(): List<ByteArray> = listOf(0x50, 0x1e, 0x1f, 0x20).map(::readCommand)

    fun push(chunk: ByteArray): List<ProtocolFrameResult> {
        pending += chunk
        val results = mutableListOf<ProtocolFrameResult>()
        while (pending.size >= 7) {
            val start = findHeader(pending)
            if (start < 0) {
                pending = pending.takeLast(2).toByteArray()
                break
            }
            if (start > 0) pending = pending.copyOfRange(start, pending.size)
            if (pending.size < 7) break
            val length = pending.u8(5) + 7
            if (length !in 7..262) {
                pending = pending.drop(1).toByteArray()
                continue
            }
            if (pending.size < length) break
            val frame = pending.copyOfRange(0, length)
            val parsed = parse(frame)
            if (isValid(frame)) {
                results += ProtocolFrameResult(frame, parsed)
                pending = pending.copyOfRange(length, pending.size)
            } else {
                pending = pending.drop(1).toByteArray()
            }
        }
        return results
    }

    fun parse(frame: ByteArray): ParsedProtocolFrame? {
        if (!isValid(frame)) return null
        val data = frame.copyOfRange(6, 6 + frame.u8(5))
        val metrics = when (frame.u8(4)) {
            0x50 -> parseAggregate(data)
            0x1e -> parseRealtime(data)
            0x1f -> parseTemperatures(data)
            0x20 -> parseCells(data)
            else -> null
        } ?: return null
        return ParsedProtocolFrame(metrics, "解析到保锂安 BMS 数据")
    }

    private fun parseRealtime(data: ByteArray): BmsMetrics? {
        if (data.size < 26) return null
        val voltage = data.readU16LE(0) / 100.0
        val current = data.readI16LE(2) / 100.0
        val soc = data.readU16LE(4) / 50.0
        val high = data.readU16LE(8) / 1000.0
        val low = data.readU16LE(12) / 1000.0
        val delta = data.readU16LE(16) / 1000.0
        val highTemperature = (data.readU16LE(18) - 2731) / 10.0
        val lowTemperature = (data.readU16LE(22) - 2731) / 10.0
        val temperatures = listOf(highTemperature, lowTemperature).filter(::plausibleTemperature)
        return BmsMetrics(
            voltageV = voltage.takeIf(::plausibleVoltage)?.rounded(2),
            currentA = current.takeIf(::plausibleCurrent)?.rounded(2),
            soc = soc.takeIf(::plausiblePercent)?.rounded(1),
            soh = data.readU16LE(6).toDouble().takeIf(::plausiblePercent),
            highCellV = high.takeIf(::plausibleCell)?.rounded(3),
            lowCellV = low.takeIf(::plausibleCell)?.rounded(3),
            deltaV = delta.takeIf { it in 0.0..5.0 }?.rounded(3),
            temperatureC = temperatures.firstOrNull()?.rounded(1),
            sensorTemperaturesC = temperatures.map { it.rounded(1) },
        )
    }

    private fun parseTemperatures(data: ByteArray): BmsMetrics? {
        if (data.size < 2) return null
        val count = min(data.readU16LE(0), 16)
        val values = buildList {
            repeat(count) { index ->
                val offset = 2 + index * 2
                if (offset + 1 < data.size) {
                    ((data.readU16LE(offset) - 2731) / 10.0)
                        .takeIf(::plausibleTemperature)?.let { add(it.rounded(1)) }
                }
            }
        }
        return BmsMetrics(temperatureC = values.firstOrNull(), sensorTemperaturesC = values)
    }

    private fun parseCells(data: ByteArray): BmsMetrics? {
        if (data.size < 2) return null
        val count = min(data.readU16LE(0), 64)
        val offset = 2 + ceil(count / 8.0).toInt()
        val cells = buildList {
            repeat(count) { index ->
                val cellOffset = offset + index * 2
                if (cellOffset + 1 < data.size) {
                    (data.readU16LE(cellOffset) / 1000.0)
                        .takeIf(::plausibleCell)?.let { add(it.rounded(3)) }
                }
            }
        }
        return BmsMetrics(cells = cells, seriesCount = count.takeIf { it > 0 })
    }

    private fun parseAggregate(data: ByteArray): BmsMetrics? {
        if (data.size < 3) return null
        var offset = 3
        repeat(3) {
            if (offset >= data.size) return null
            offset += 1 + data.u8(offset)
            if (offset > data.size) return null
        }
        if (offset + 8 > data.size) return null
        val cycles = data.readU16LE(offset); offset += 2
        val actualCapacity = data.readU16LE(offset) / 100.0; offset += 2
        val ratedCapacity = data.readU16LE(offset) / 100.0; offset += 4
        val capacity = ratedCapacity.takeIf(::plausibleCapacity)
            ?: actualCapacity.takeIf(::plausibleCapacity)
        if (offset + 11 > data.size) {
            return BmsMetrics(capacityAh = capacity?.rounded(2), cycleCount = cycles)
        }
        offset += 11
        if (offset >= data.size) return BmsMetrics(capacityAh = capacity?.rounded(2), cycleCount = cycles)
        val temperatureCount = min(data.u8(offset++), 16)
        val temperatures = buildList {
            repeat(temperatureCount) {
                if (offset + 1 < data.size) {
                    (data.readU16LE(offset) / 10.0).takeIf(::plausibleTemperature)?.let { add(it.rounded(1)) }
                    offset += 2
                }
            }
        }
        if (offset >= data.size) return BmsMetrics(capacityAh = capacity?.rounded(2), cycleCount = cycles)
        val cellCount = min(data.u8(offset++), 64)
        val cells = buildList {
            repeat(cellCount) {
                if (offset + 1 < data.size) {
                    (data.readU16LE(offset) / 1000.0).takeIf(::plausibleCell)?.let { add(it.rounded(3)) }
                    offset += 2
                }
            }
        }
        if (offset + 8 > data.size) {
            return BmsMetrics(capacityAh = capacity?.rounded(2), cycleCount = cycles, cells = cells,
                seriesCount = cellCount.takeIf { it > 0 }, temperatureC = temperatures.firstOrNull(), sensorTemperaturesC = temperatures)
        }
        val voltage = data.readU16LE(offset) / 100.0; offset += 2
        val current = data.readI16LE(offset) / 100.0; offset += 2
        val soc = data.readU16LE(offset) / 10.0
        return BmsMetrics(
            voltageV = voltage.takeIf(::plausibleVoltage)?.rounded(2),
            currentA = current.takeIf(::plausibleCurrent)?.rounded(2),
            soc = soc.takeIf(::plausiblePercent)?.rounded(1),
            remainingAh = if (capacity != null && plausiblePercent(soc)) (capacity * soc / 100).rounded(2) else null,
            remainingFromSoc = capacity != null && plausiblePercent(soc),
            capacityAh = capacity?.rounded(2),
            cells = cells,
            seriesCount = cellCount.takeIf { it > 0 },
            temperatureC = temperatures.firstOrNull(),
            sensorTemperaturesC = temperatures,
            cycleCount = cycles,
        )
    }

    companion object {
        private val HEADER = byteArrayOf(0x3a, 0x7e, 0x01)
        private val RESPONSE_HEADER = byteArrayOf(0x3b, 0x7e, 0x01)

        fun readCommand(command: Int): ByteArray {
            val frame = byteArrayOf(0x3a, 0x7e, 0x01, 0x01, command.toByte(), 0x00, 0x00)
            frame[6] = checksum8(frame, 6).toByte()
            return frame
        }

        fun isValid(frame: ByteArray): Boolean = frame.size >= 7 &&
            hasSupportedHeader(frame) &&
            frame.size == frame.u8(5) + 7 && checksum8(frame, frame.lastIndex) == frame.u8(frame.lastIndex)

        fun hasSupportedHeader(bytes: ByteArray, offset: Int = 0): Boolean {
            if (offset < 0 || offset + 2 >= bytes.size) return false
            val first = bytes.u8(offset)
            return (first == HEADER[0].u8() || first == RESPONSE_HEADER[0].u8()) &&
                bytes.u8(offset + 1) == HEADER[1].u8() && bytes.u8(offset + 2) == HEADER[2].u8()
        }

        private fun findHeader(bytes: ByteArray): Int {
            for (index in 0 until bytes.size - 2) {
                if (hasSupportedHeader(bytes, index)) return index
            }
            return -1
        }

        private fun plausibleVoltage(value: Double) = value in 5.0..300.0
        private fun plausibleCurrent(value: Double) = value.isFinite() && kotlin.math.abs(value) <= 3000
        private fun plausibleCell(value: Double) = value in 0.5..6.0
        private fun plausibleTemperature(value: Double) = value in -80.0..200.0
        private fun plausiblePercent(value: Double) = value in 0.0..100.0
        private fun plausibleCapacity(value: Double) = value in 0.01..5000.0
        private fun Double.rounded(digits: Int): Double { val factor = 10.0.pow(digits); return round(this * factor) / factor }
    }
}
