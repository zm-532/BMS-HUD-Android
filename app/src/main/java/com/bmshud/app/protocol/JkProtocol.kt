package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.abs
import kotlin.math.pow

internal class JkProtocol {
    fun commands(): List<ByteArray> = listOf(buildJkCommand(0x96), buildJkCommand(0x97))

    fun parse(bytes: ByteArray): ParsedProtocolFrame? {
        if (!isStatusFrame(bytes)) return null
        return when (bytes.u8(4)) {
            0x01 -> parseSettings(bytes)?.let {
                ParsedProtocolFrame(it, "解析到极空 BMS 设置数据")
            }
            0x02 -> parseStatus(bytes)?.let {
                ParsedProtocolFrame(it, "解析到极空 BMS 数据")
            }
            0x03, 0x05, 0x06 -> ParsedProtocolFrame()
            else -> null
        }
    }

    private fun parseSettings(bytes: ByteArray): BmsMetrics? {
        val nominalCapacity = bytes.readU32LE(PAYLOAD_OFFSET + 124) * 0.001
        if (!nominalCapacity.isFinite() || nominalCapacity <= 0 || nominalCapacity >= 2000) return null
        return BmsMetrics(nominalCapacityAh = nominalCapacity)
    }

    private fun parseStatus(bytes: ByteArray): BmsMetrics? = parseJk02(bytes) ?: parseLegacyFloat(bytes)

    private fun parseJk02(bytes: ByteArray): BmsMetrics? {
        val cellMask = bytes.readU32LE(PAYLOAD_OFFSET + 64)
        val hasMask = cellMask != 0L
        var invalidCells = 0
        val cells = buildList {
            repeat(CELL_SLOT_COUNT) { index ->
                val enabled = !hasMask || ((cellMask ushr index) and 1L) == 1L
                if (!enabled) return@repeat
                val value = bytes.readU16LE(PAYLOAD_OFFSET + index * 2) * 0.001
                if (value == 0.0) return@repeat
                if (isPlausibleCellVoltage(value)) add(value) else invalidCells += 1
            }
        }
        if (cells.size < 4 || invalidCells > 2) return null

        val voltage = bytes.readU32LE(PAYLOAD_OFFSET + 144) * 0.001
        val rawCurrent = bytes.readI32LE(PAYLOAD_OFFSET + 152) * 0.001
        val temperatures = listOfNotNull(
            readTemperature(bytes, PAYLOAD_OFFSET + 156),
            readTemperature(bytes, PAYLOAD_OFFSET + 158),
            readTemperature(bytes, PAYLOAD_OFFSET + 248),
            readTemperature(bytes, PAYLOAD_OFFSET + 250),
            readTemperature(bytes, PAYLOAD_OFFSET + 252),
        )
        val mosTemperature = readTemperature(bytes, PAYLOAD_OFFSET + 138)
        val soc = bytes.u8(PAYLOAD_OFFSET + 167).toDouble()
        if (!isPlausiblePackVoltage(voltage) || !isPlausibleSoc(soc) ||
            !rawCurrent.isFinite() || abs(rawCurrent) >= 5000
        ) return null

        return BmsMetrics(
            voltageV = voltage,
            // 极空原始方向与应用统一方向相反，转换后放电为正、充电为负。
            currentA = -rawCurrent,
            soc = soc,
            remainingAh = bytes.readU32LE(PAYLOAD_OFFSET + 168) * 0.001,
            capacityAh = bytes.readU32LE(PAYLOAD_OFFSET + 172) * 0.001,
            temperatureC = temperatures.firstOrNull() ?: mosTemperature,
            balanceTemperatureC = temperatures.getOrNull(1),
            cells = cells,
            sensorTemperaturesC = temperatures,
            mosTemperatureC = mosTemperature,
            soh = bytes.u8(PAYLOAD_OFFSET + 184).toDouble(),
            chargeMosState = bytes.u8(PAYLOAD_OFFSET + 192) != 0,
            dischargeMosState = bytes.u8(PAYLOAD_OFFSET + 193) != 0,
            balanceState = bytes.u8(PAYLOAD_OFFSET + 166) != 0,
            runtimeSeconds = bytes.readU32LE(PAYLOAD_OFFSET + 188),
        )
    }

    private fun parseLegacyFloat(bytes: ByteArray): BmsMetrics? {
        val firstCell = bytes.readFloatLE(6)
        if (!isPlausibleCellVoltage(firstCell)) return null
        val cells = buildList {
            repeat(24) { index ->
                val value = bytes.readFloatLE(6 + index * 4)
                if (isPlausibleCellVoltage(value)) add(value)
            }
        }
        if (cells.size < 4) return null
        return BmsMetrics(
            voltageV = cells.sum(),
            cells = cells,
            balanceState = bytes.u8(220) != 0,
            runtimeSeconds = bytes.readU32LE(286),
        )
    }

    private fun readTemperature(bytes: ByteArray, offset: Int): Double? =
        (bytes.readI16LE(offset) * 0.1).takeIf { it in -60.0..150.0 }

    companion object {
        const val RESPONSE_SIZE = 300
        const val FRAME_MAX_LENGTH = 400
        private const val PAYLOAD_OFFSET = 6
        private const val CELL_SLOT_COUNT = 32
        val HEADER = byteArrayOf(0x55, 0xaa.toByte(), 0xeb.toByte(), 0x90.toByte())

        fun isFrameStart(bytes: ByteArray): Boolean = bytes.size >= 4 &&
            bytes.copyOfRange(0, 4).contentEquals(HEADER)

        fun isStatusFrame(bytes: ByteArray): Boolean = bytes.size >= RESPONSE_SIZE && isFrameStart(bytes)

        fun isKnownCommand(command: Int): Boolean = command in listOf(0x01, 0x02, 0x03, 0x05, 0x06)
    }
}
