package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

internal class HuajiyuanProtocol(deviceName: String = "") {
    enum class Variant { UNKNOWN, LJA, LJB, LK8625 }

    private var variant = variantFromName(deviceName)
    private var pending = byteArrayOf()
    private val baolian = BaolianProtocol()
    private var ljaSeriesCount = 0
    private var ljbSeriesCount = 0
    private var lkSoc: Double? = null
    private var lkCapacity: Double? = null

    fun reset() {
        pending = byteArrayOf()
        baolian.reset()
        ljaSeriesCount = 0
        ljbSeriesCount = 0
        lkSoc = null
        lkCapacity = null
    }

    fun configureGatt(serviceUuid: String, notifyUuids: List<String>, writeUuid: String) {
        val service = normalizeUuid(serviceUuid)
        val notify = notifyUuids.map(::normalizeUuid)
        val write = normalizeUuid(writeUuid)
        variant = when {
            service == LONG_SERVICE -> Variant.LK8625
            notify.any { isSig(it, "ff03") } -> Variant.LJA
            notify.any { isSig(it, "ff01") } && isSig(write, "ff02") -> Variant.LJB
            else -> variant
        }
    }

    fun bootstrapCommand(): ByteArray? = if (variant == Variant.LJA) ByteArray(17) { 0xff.toByte() } else null

    fun commands(): List<ByteArray> = when (variant) {
        Variant.LJA -> listOf(ljaRead(0x0400, 25), ljaRead(0x2800, 32), ljaRead(0x2820, 11))
        Variant.LJB -> listOf(1, 2, 3).map(::ljbRead)
        Variant.LK8625 -> listOf(0x1e, 0x09, 0x1f, 0x20).map(BaolianProtocol::readCommand)
        Variant.UNKNOWN -> emptyList()
    }

    fun push(chunk: ByteArray): List<ProtocolFrameResult> {
        if (variant == Variant.LK8625 || BaolianProtocol.hasSupportedHeader(chunk)) {
            variant = Variant.LK8625
            return baolian.push(chunk).map { result ->
                val parsed = result.parsed?.let { ParsedProtocolFrame(it.metrics, "解析到华集源 LK8625 BMS 数据") }
                ProtocolFrameResult(result.bytes, parsed)
            }
        }
        pending += chunk
        return when (variant) {
            Variant.LJB -> pushLjb()
            Variant.LJA -> pushLja()
            Variant.UNKNOWN -> if (pending.firstOrNull()?.u8() == 0x7b) { variant = Variant.LJB; pushLjb() } else { variant = Variant.LJA; pushLja() }
            Variant.LK8625 -> emptyList()
        }
    }

    private fun pushLja(): List<ProtocolFrameResult> {
        val results = mutableListOf<ProtocolFrameResult>()
        while (pending.size >= 8) {
            val start = pending.indices.firstOrNull { pending.u8(it) in listOf(0x7d, 0x7e) } ?: -1
            if (start < 0) { pending = byteArrayOf(); break }
            if (start > 0) pending = pending.copyOfRange(start, pending.size)
            if (pending.size < 4) break
            val length = pending.readU16BE(1) + 4
            if (length !in 8..512) { pending = pending.drop(1).toByteArray(); continue }
            if (pending.size < length) break
            val frame = pending.copyOfRange(0, length)
            if (isValidLja(frame)) {
                results += ProtocolFrameResult(frame, parseLja(frame))
                pending = pending.copyOfRange(length, pending.size)
            } else pending = pending.drop(1).toByteArray()
        }
        return results
    }

    private fun pushLjb(): List<ProtocolFrameResult> {
        val results = mutableListOf<ProtocolFrameResult>()
        while (pending.size >= 4) {
            val start = pending.indexOf(0x7b.toByte())
            if (start < 0) { pending = byteArrayOf(); break }
            if (start > 0) pending = pending.copyOfRange(start, pending.size)
            val length = pending.u8(2) + 4
            if (length !in 4..512) { pending = pending.drop(1).toByteArray(); continue }
            if (pending.size < length) break
            val frame = pending.copyOfRange(0, length)
            if (frame.last().u8() == 0x7d) {
                results += ProtocolFrameResult(frame, parseLjb(frame))
                pending = pending.copyOfRange(length, pending.size)
            } else pending = pending.drop(1).toByteArray()
        }
        return results
    }

    private fun parseLja(frame: ByteArray): ParsedProtocolFrame? {
        if (!isValidLja(frame) || frame.u8(4) != 0x03) return null
        val data = frame.copyOfRange(5, frame.size - 3)
        if (data.isEmpty() || data.u8(0) != data.size - 1) return null
        val payload = data.copyOfRange(1, data.size)
        val metrics = when (payload.size) {
            50 -> parseLjaRealtime(payload)
            64 -> parseCells(payload, ljaSeriesCount).also { if (ljaSeriesCount == 0) ljaSeriesCount = it.seriesCount ?: 0 }
            22 -> parseLjaTemperatures(payload)
            else -> null
        } ?: return null
        return ParsedProtocolFrame(metrics, "解析到华集源 LJA BMS 数据")
    }

    private fun parseLjaRealtime(data: ByteArray): BmsMetrics {
        val series = data.readU16BE(0).takeIf { it in 1..64 }
        if (series != null) ljaSeriesCount = series
        val voltage = data.readU16BE(6) / 100.0
        val current = data.readI16BE(8) / 100.0
        val mos = data.readI16BE(12) / 10.0
        val highTemperature = data.readI16BE(14) / 10.0
        val lowTemperature = data.readI16BE(16) / 10.0
        val temperatures = listOf(highTemperature, lowTemperature).filter(::plausibleTemperature)
        return BmsMetrics(
            voltageV = voltage.takeIf(::plausibleVoltage),
            currentA = current.takeIf(::plausibleCurrent),
            temperatureC = temperatures.firstOrNull(),
            mosTemperatureC = mos.takeIf(::plausibleTemperature),
            sensorTemperaturesC = temperatures,
            highCellV = (data.readU16BE(18) / 1000.0).takeIf(::plausibleCell),
            lowCellV = (data.readU16BE(20) / 1000.0).takeIf(::plausibleCell),
            soc = (data.readU16BE(22) / 10.0).takeIf(::plausiblePercent),
            soh = (data.readU16BE(24) / 10.0).takeIf(::plausiblePercent),
            cycleCount = data.readU32BE(26).toInt().takeIf { it in 0..10_000_000 },
            remainingAh = (data.readU32BE(30) / 100.0).takeIf { plausibleCapacity(it, true) },
            capacityAh = (data.readU32BE(34) / 100.0).takeIf { plausibleCapacity(it, false) },
            seriesCount = series,
        )
    }

    private fun parseLjaTemperatures(data: ByteArray): BmsMetrics {
        val temperatures = buildList {
            var offset = 0
            while (offset + 1 < data.size && size < 16) {
                (data.readI16BE(offset) / 10.0 - 273.15).takeIf(::plausibleTemperature)?.let(::add)
                offset += 2
            }
        }
        return BmsMetrics(temperatureC = temperatures.firstOrNull(), sensorTemperaturesC = temperatures)
    }

    private fun parseLjb(frame: ByteArray): ParsedProtocolFrame? {
        if (frame.size < 4 || frame.u8(0) != 0x7b || frame.last().u8() != 0x7d || frame.size != frame.u8(2) + 4) return null
        val data = frame.copyOfRange(3, frame.size - 1)
        val metrics = when (frame.u8(1)) {
            1 -> parseLjbRealtime(data)
            2 -> parseCells(data, ljbSeriesCount).also { if (ljbSeriesCount == 0) ljbSeriesCount = it.seriesCount ?: 0 }
            3 -> parseLjbTemperatures(data)
            else -> null
        } ?: return null
        return ParsedProtocolFrame(metrics, "解析到华集源 LJB BMS 数据")
    }

    private fun parseLjbRealtime(data: ByteArray): BmsMetrics? {
        if (data.size < 32) return null
        val series = data.readU16BE(0).takeIf { it in 1..64 }
        if (series != null) ljbSeriesCount = series
        val remaining = data.readU16BE(12) / 100.0
        val capacity = data.readU16BE(14) / 100.0
        val status = data.readU16BE(24)
        val protection = data.readU16BE(26)
        val temperatures = listOf(data.readI16BE(4) / 10.0, data.readI16BE(6) / 10.0).filter(::plausibleTemperature)
        return BmsMetrics(
            voltageV = (data.readU16BE(2) / 100.0).takeIf(::plausibleVoltage),
            currentA = (data.readI16BE(10) / 100.0).takeIf(::plausibleCurrent),
            remainingAh = remaining.takeIf { plausibleCapacity(it, true) },
            capacityAh = capacity.takeIf { plausibleCapacity(it, false) },
            soc = if (capacity > 0 && remaining in 0.0..capacity) remaining / capacity * 100 else null,
            temperatureC = (data.readI16BE(6) / 10.0).takeIf(::plausibleTemperature),
            mosTemperatureC = (data.readI16BE(8) / 10.0).takeIf(::plausibleTemperature),
            sensorTemperaturesC = temperatures,
            cycleCount = data.readU16BE(20).takeIf { it <= 100_000 },
            soh = data.readU16BE(30).toDouble().takeIf(::plausiblePercent),
            chargeMosState = status and 0x04 != 0,
            dischargeMosState = status and 0x08 != 0,
            alarms = if (protection == 0) emptyList() else listOf("保护状态 0x%04X".format(protection)),
            seriesCount = series,
        )
    }

    private fun parseLjbTemperatures(data: ByteArray): BmsMetrics {
        val temperatures = buildList {
            var offset = 0
            while (offset + 1 < data.size && size < 16) {
                (data.readU16BE(offset) / 10.0 - 273.1).takeIf(::plausibleTemperature)?.let(::add)
                offset += 2
            }
        }
        return BmsMetrics(temperatureC = temperatures.firstOrNull(), sensorTemperaturesC = temperatures)
    }

    private fun parseCells(data: ByteArray, knownCount: Int): BmsMetrics {
        val count = min(if (knownCount > 0) knownCount else data.size / 2, 64)
        val cells = buildList {
            repeat(count) { index ->
                (data.readU16BE(index * 2) / 1000.0).takeIf(::plausibleCell)?.let(::add)
            }
        }
        return BmsMetrics(cells = cells, seriesCount = (knownCount.takeIf { it > 0 } ?: cells.size).takeIf { it > 0 })
    }

    companion object {
        private const val LONG_SERVICE = "00010203-0405-0607-0809-0a0b0c0dffe0"

        fun variantFromName(name: String): Variant = name.trim().uppercase().let {
            when {
                it.startsWith("LK8625") -> Variant.LK8625
                it.startsWith("LJA") -> Variant.LJA
                it.startsWith("LJB") -> Variant.LJB
                else -> Variant.UNKNOWN
            }
        }

        fun ljaRead(register: Int, count: Int): ByteArray {
            val body = byteArrayOf(0x01, 0x03, (register ushr 8).toByte(), register.toByte(), (count ushr 8).toByte(), count.toByte())
            val crc = crc16Modbus(body)
            val length = 8
            return byteArrayOf(0x7d, (length ushr 8).toByte(), length.toByte()) + body +
                byteArrayOf(crc.toByte(), (crc ushr 8).toByte(), 0x0d)
        }

        fun ljbRead(command: Int) = byteArrayOf(0x7b, command.toByte(), 0x00, 0x7d)

        fun isValidLja(frame: ByteArray): Boolean = frame.size >= 8 && frame.u8(0) in listOf(0x7d, 0x7e) &&
            frame.last().u8() == 0x0d && frame.readU16BE(1) + 4 == frame.size &&
            crc16Modbus(frame.copyOfRange(3, frame.size - 3)) == frame.readU16LE(frame.size - 3)

        private fun normalizeUuid(value: String) = value.trim().lowercase()
        private fun isSig(value: String, short: String) = value == short || value == "0000$short-0000-1000-8000-00805f9b34fb"
        private fun plausibleVoltage(value: Double) = value in 5.0..300.0
        private fun plausibleCurrent(value: Double) = value.isFinite() && abs(value) <= 3000
        private fun plausibleCell(value: Double) = value in 0.5..6.0
        private fun plausibleTemperature(value: Double) = value in -80.0..200.0
        private fun plausiblePercent(value: Double) = value in 0.0..100.0
        private fun plausibleCapacity(value: Double, allowZero: Boolean) = value in (if (allowZero) 0.0 else 0.01)..5000.0
    }
}
