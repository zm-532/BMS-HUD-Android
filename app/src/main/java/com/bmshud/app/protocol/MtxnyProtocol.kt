package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.abs
import kotlin.math.min

internal class MtxnyProtocol {
    fun commands(): List<ByteArray> = listOf("stateread".asciiBytes())

    fun parse(bytes: ByteArray): ParsedProtocolFrame? {
        val frame = resolveStatusFrame(bytes) ?: return null
        val tlvs = parseTlvs(bytes, frame.offset, bytes.size) ?: return null
        val metrics = if (frame.type == "D1") parseHardStatus(tlvs) else parseSoftStatus(tlvs)
        if (metrics == BmsMetrics()) return null
        return ParsedProtocolFrame(metrics, "解析到明唐 BMS ${frame.type} 状态数据")
    }

    private fun resolveStatusFrame(bytes: ByteArray): StatusFrame? {
        if (bytes.size !in 4..FRAME_MAX_LENGTH) return null
        if (bytes.u8(0) == 0xd1) return StatusFrame("D1", 1)
        if (bytes.u8(0) == 0xe1 && bytes.size >= 10 &&
            bytes.u8(1) == 0x11 && bytes.u8(2) == 0x00 && bytes.u8(3) == 0x02 &&
            bytes.readU16BE(4) + 1 == bytes.size
        ) return StatusFrame("E1", 6)
        return null
    }

    private fun parseTlvs(bytes: ByteArray, startOffset: Int, endOffset: Int): Map<Int, ByteArray>? {
        val result = linkedMapOf<Int, ByteArray>()
        var offset = startOffset
        while (offset < endOffset) {
            if (offset + 3 > endOffset) return null
            val tag = bytes.readU16BE(offset)
            val length = bytes.u8(offset + 2)
            offset += 3
            if (offset + length > endOffset) return null
            result[tag] = bytes.copyOfRange(offset, offset + length)
            offset += length
        }
        return result
    }

    private fun parseSoftStatus(tlvs: Map<Int, ByteArray>): BmsMetrics {
        val cellCount = readUnsigned(tlvs[0x0003])
        val cells = parseCells(tlvs[0x0004], cellCount)
        val cellSum = cells.sum()
        val voltage = scalePackVoltage(readSigned(tlvs[0x000a]), cellSum)
        val charge = scaleCurrentMagnitude(readSigned(tlvs[0x000d]), tlvs[0x000d], 0.001)
        val discharge = scaleCurrentMagnitude(readSigned(tlvs[0x000f]), tlvs[0x000f], 0.001)
        val current = combineCurrent(charge, discharge)
        val soc = readUnsigned(tlvs[0x0026])?.toDouble()
        val capacity = scaleCapacity(readUnsigned(tlvs[0x0024]), 0.001)
        val remaining = scaleCapacity(readUnsigned(tlvs[0x0025]), 0.001)
        val temperatures = listOf(0x001c, 0x001d, 0x001e, 0x001f)
            .mapNotNull { scaleTemperature(readSigned(tlvs[it])) }
            .filter { it in -80.0..200.0 }
        val mosTemperature = scaleTemperature(readSigned(tlvs[0x001b]))?.takeIf { it in -80.0..200.0 }
        val warning = readUnsigned(tlvs[0x00aa])
        return BmsMetrics(
            voltageV = voltage?.takeIf(::isPlausibleMtxnyPackVoltage),
            currentA = current?.takeIf { it.isFinite() && abs(it) <= 3000 },
            soc = soc?.takeIf(::isPlausibleSoc),
            capacityAh = capacity?.takeIf(::isPlausibleCapacity),
            remainingAh = remaining?.takeIf(::isPlausibleCapacity),
            cells = cells,
            temperatureC = temperatures.firstOrNull() ?: mosTemperature,
            sensorTemperaturesC = temperatures,
            mosTemperatureC = mosTemperature,
            balanceState = readUnsigned(tlvs[0x0018])?.let { it != 0L },
            alarms = warning?.takeIf { it != 0L }?.let {
                listOf("明唐告警 0x${it.toString(16).uppercase()}")
            }.orEmpty(),
        )
    }

    private fun parseHardStatus(tlvs: Map<Int, ByteArray>): BmsMetrics {
        val voltage = scaleNumber(readSignMagnitude(tlvs[0x0003]), 0.01)
        val charge = scaleCurrentMagnitude(readSigned(tlvs[0x0004]), tlvs[0x0004], 0.01)
        val discharge = scaleCurrentMagnitude(readSigned(tlvs[0x0005]), tlvs[0x0005], 0.01)
        val current = combineCurrent(charge, discharge)
        val temperature = scaleTemperature(readSignMagnitude(tlvs[0x000e]))?.takeIf { it in -80.0..200.0 }
        val mosTemperature = scaleTemperature(readSignMagnitude(tlvs[0x000f]))?.takeIf { it in -80.0..200.0 }
        val capacityData = tlvs[0x0010]
        val capacityScale = if ((capacityData?.size ?: 0) >= 4) 0.001 else 0.01
        val capacity = scaleCapacity(readUnsigned(capacityData), capacityScale)?.takeIf(::isPlausibleCapacity)
        val soc = readUnsigned(tlvs[0x0012])?.toDouble()?.takeIf(::isPlausibleSoc)
        return BmsMetrics(
            voltageV = voltage?.takeIf(::isPlausibleMtxnyPackVoltage),
            currentA = current?.takeIf { it.isFinite() && abs(it) <= 3000 },
            temperatureC = temperature,
            mosTemperatureC = mosTemperature,
            capacityAh = capacity,
            soc = soc,
            remainingAh = if (capacity != null && soc != null) capacity * soc / 100 else null,
            remainingFromSoc = capacity != null && soc != null,
        )
    }

    private fun parseCells(data: ByteArray?, reportedCount: Long?): List<Double> {
        if (data == null || data.size < 2) return emptyList()
        val available = data.size / 2
        val count = if (reportedCount != null && reportedCount > 0) {
            min(reportedCount.toInt(), min(MAX_CELL_COUNT, available))
        } else {
            min(MAX_CELL_COUNT, available)
        }
        return buildList {
            repeat(count) { index ->
                val raw = data.readU16BE(index * 2)
                val value = if (raw >= 1500) raw / 1000.0 else raw / 100.0
                if (isPlausibleCellVoltage(value)) add(value)
            }
        }
    }

    private fun readUnsigned(data: ByteArray?): Long? = when {
        data == null || data.isEmpty() -> null
        data.size == 1 -> data.u8(0).toLong()
        data.size == 2 -> data.readU16BE(0).toLong()
        data.size >= 4 -> data.readU32BE(0)
        else -> null
    }

    private fun readSigned(data: ByteArray?): Long? = when {
        data == null || data.isEmpty() -> null
        data.size == 1 -> data.u8(0).let { if (it and 0x80 != 0) it - 0x100L else it.toLong() }
        data.size == 2 -> data.readI16BE(0).toLong()
        data.size >= 4 -> data.readI32BE(0)
        else -> null
    }

    private fun readSignMagnitude(data: ByteArray?): Long? {
        if (data == null || data.isEmpty()) return null
        val bitCount = min(data.size, 4) * 8
        val unsigned = readUnsigned(data) ?: return null
        val signMask = if (bitCount == 32) 0x80000000L else 1L shl (bitCount - 1)
        val magnitudeMask = if (bitCount == 32) 0x7fffffffL else signMask - 1
        val magnitude = unsigned and magnitudeMask
        return if (unsigned >= signMask) -magnitude else magnitude
    }

    private fun scaleNumber(value: Long?, scale: Double): Double? = value?.times(scale)

    private fun scalePackVoltage(raw: Long?, cellSum: Double): Double? {
        if (raw == null) return null
        val candidates = listOf(raw * 0.01, raw * 0.1, raw * 0.001).filter(::isPlausibleMtxnyPackVoltage)
        if (candidates.isEmpty()) return null
        return if (cellSum >= 5) candidates.minByOrNull { abs(it - cellSum) } else candidates.first()
    }

    private fun scaleCurrent(raw: Long?, data: ByteArray?, fallbackScale: Double): Double? {
        if (raw == null) return null
        return raw * if ((data?.size ?: 0) >= 4) 0.001 else fallbackScale
    }

    private fun scaleCurrentMagnitude(raw: Long?, data: ByteArray?, fallbackScale: Double): Double? =
        scaleCurrent(raw, data, fallbackScale)?.let(::abs)

    private fun combineCurrent(charge: Double?, discharge: Double?): Double? {
        if (charge == null && discharge == null) return null
        // 应用统一以放电为正、充电为负。
        return (discharge ?: 0.0) - (charge ?: 0.0)
    }

    private fun scaleTemperature(raw: Long?): Double? {
        if (raw == null) return null
        return if (raw in -8000L..20000L) raw * 0.01 else raw.toDouble()
    }

    private fun scaleCapacity(raw: Long?, scale: Double): Double? = raw?.times(scale)
    private fun isPlausibleMtxnyPackVoltage(value: Double): Boolean = value.isFinite() && value in 5.0..1000.0
    private fun isPlausibleCapacity(value: Double): Boolean = value.isFinite() && value in 0.0..100_000.0

    private data class StatusFrame(val type: String, val offset: Int)

    companion object {
        const val FRAME_MAX_LENGTH = 8192
        const val MAX_CELL_COUNT = 64
        val END_MARKER = byteArrayOf(0x5b, 0x45, 0x4e, 0x44, 0x5d)
    }
}
