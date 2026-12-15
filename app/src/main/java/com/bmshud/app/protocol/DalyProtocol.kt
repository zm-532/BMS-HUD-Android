package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.min

internal enum class DalyVariant { UNKNOWN, D2, P81, A5 }

internal class DalyProtocol {
    var variant: DalyVariant = DalyVariant.UNKNOWN
        private set
    private var a5CellCount = 0
    private var a5TemperatureCount = 0
    private val a5Cells = mutableListOf<Double?>()
    private val a5Temperatures = mutableListOf<Double?>()

    fun reset() {
        variant = DalyVariant.UNKNOWN
        a5CellCount = 0
        a5TemperatureCount = 0
        a5Cells.clear()
        a5Temperatures.clear()
    }

    fun commands(): List<ByteArray> {
        val d2 = listOf(buildDalyReadCommand(0xd2, 0x0000, 0x003e))
        val p81Reads = listOf(
            buildDalyReadCommand(0x81, 0x0000, 0x0040),
            buildDalyReadCommand(0x81, 0x0041, 0x003e),
            buildDalyReadCommand(0x81, 0x0100, 0x0051),
        )
        val p81 = listOf(buildDalyWriteSingleCommand(0x81, 0x0174, 0x00a2)) + p81Reads
        val a5 = listOf(0x90, 0x93, 0x94, 0x95, 0x96).map(::buildDalyA5Command)
        return when (variant) {
            DalyVariant.D2 -> d2
            DalyVariant.P81 -> p81
            DalyVariant.A5 -> a5
            DalyVariant.UNKNOWN -> p81 + d2 + a5
        }
    }

    fun parse(bytes: ByteArray): ParsedProtocolFrame? {
        if (!isFrame(bytes) || !hasValidChecksum(bytes)) return null
        parseControl(bytes)?.let {
            return ParsedProtocolFrame(
                message = "达锂 BMS 初始化通道已响应",
                controlFrame = it,
            )
        }
        val metrics = when {
            bytes.u8(0) == 0xa5 -> parseA5(bytes)?.also { variant = DalyVariant.A5 }
            bytes.u8(1) != 0x03 -> null
            bytes.u8(0) == 0xd2 -> parseD2(bytes)?.also { variant = DalyVariant.D2 }
            bytes.u8(0) in listOf(0x51, 0x81) && bytes.u8(2) == 0x80 ->
                parseP81Cells(bytes)?.also { variant = DalyVariant.P81 }
            bytes.u8(0) in listOf(0x51, 0x81) && bytes.u8(2) == 0x7c ->
                parseP81Status(bytes)?.also { variant = DalyVariant.P81 }
            bytes.u8(0) in listOf(0x51, 0x81) && bytes.u8(2) == 0xa2 ->
                parseP81Capacity(bytes)?.also { variant = DalyVariant.P81 }
            else -> null
        } ?: return null
        return ParsedProtocolFrame(metrics, "解析到 DALY 达锂 BMS 数据")
    }

    private fun parseControl(bytes: ByteArray): ProtocolControlFrame.Daly? {
        if (bytes.u8(0) == 0xa5 || bytes.u8(1) !in listOf(0x06, 0x10)) return null
        return ProtocolControlFrame.Daly(
            slaveAddress = bytes.u8(0),
            functionCode = bytes.u8(1),
            address = bytes.readU16BE(2),
            valueOrCount = bytes.readU16BE(4),
        )
    }

    private fun parseA5(bytes: ByteArray): BmsMetrics? {
        if (bytes.u8(3) != 0x08) return null
        return when (bytes.u8(2)) {
            0x90 -> {
                val voltage = bytes.readU16BE(4) * 0.1
                val current = (bytes.readU16BE(8) - 30_000) * 0.1
                val soc = bytes.readU16BE(10) * 0.1
                if (!isPlausiblePackVoltage(voltage) || !isPlausibleSoc(soc)) null
                else BmsMetrics(voltageV = voltage, currentA = current, soc = soc)
            }
            0x93 -> BmsMetrics(
                chargeMosState = bytes.u8(5) != 0,
                dischargeMosState = bytes.u8(6) != 0,
                remainingAh = bytes.readU32BE(8) * 0.001,
            )
            0x94 -> {
                a5CellCount = min(bytes.u8(4), MAX_CELL_COUNT)
                a5TemperatureCount = min(bytes.u8(5), 8)
                a5Cells.clear()
                a5Temperatures.clear()
                BmsMetrics()
            }
            0x95 -> {
                val frameNumber = bytes.u8(4).coerceAtLeast(1)
                repeat(3) { index ->
                    val cellIndex = (frameNumber - 1) * 3 + index
                    if (a5CellCount > 0 && cellIndex >= a5CellCount) return@repeat
                    val value = bytes.readU16BE(5 + index * 2) * 0.001
                    if (isPlausibleCellVoltage(value)) a5Cells.setAt(cellIndex, value)
                }
                BmsMetrics(cells = a5Cells.filterNotNull())
            }
            0x96 -> {
                val frameNumber = bytes.u8(4).coerceAtLeast(1)
                repeat(7) { index ->
                    val temperatureIndex = (frameNumber - 1) * 7 + index
                    if (a5TemperatureCount > 0 && temperatureIndex >= a5TemperatureCount) return@repeat
                    val raw = bytes.u8(5 + index)
                    if (raw == 0) return@repeat
                    val value = (raw - 40).toDouble()
                    if (value in -60.0..150.0) a5Temperatures.setAt(temperatureIndex, value)
                }
                val values = a5Temperatures.filterNotNull()
                BmsMetrics(
                    temperatureC = values.firstOrNull(),
                    balanceTemperatureC = values.getOrNull(1),
                    sensorTemperaturesC = values,
                )
            }
            else -> null
        }
    }

    private fun parseD2(bytes: ByteArray): BmsMetrics? {
        val dataLength = bytes.u8(2)
        if (dataLength !in listOf(0x7c, 0xa0)) return null
        val cellCount = min(bytes.readU16BE(101), MAX_CELL_COUNT)
        if (cellCount <= 0) return null
        val cells = buildList {
            repeat(cellCount) { index ->
                val value = bytes.readU16BE(3 + index * 2) * 0.001
                if (isPlausibleCellVoltage(value)) add(value)
            }
        }
        val temperatureCount = min(bytes.readU16BE(103), 8)
        val temperatures = buildList {
            repeat(temperatureCount) { index ->
                val value = (bytes.readU16BE(67 + index * 2) - 40).toDouble()
                if (value in -60.0..150.0) add(value)
            }
        }
        val voltage = bytes.readU16BE(83) * 0.1
        val current = (bytes.readU16BE(85) - 30_000) * 0.1
        val soc = bytes.readU16BE(87) * 0.1
        if (!isPlausiblePackVoltage(voltage) || !isPlausibleSoc(soc)) return null
        return BmsMetrics(
            voltageV = voltage,
            currentA = current,
            soc = soc,
            remainingAh = bytes.readU16BE(99) * 0.1,
            temperatureC = temperatures.firstOrNull(),
            balanceTemperatureC = temperatures.getOrNull(1),
            sensorTemperaturesC = temperatures,
            cells = cells,
            balanceState = bytes.readU16BE(107) != 0,
            chargeMosState = bytes.readU16BE(109) != 0,
            dischargeMosState = bytes.readU16BE(111) != 0,
            mosTemperatureC = if (dataLength == 0xa0) (bytes.readU16BE(135) - 40).toDouble() else null,
        )
    }

    private fun parseP81Cells(bytes: ByteArray): BmsMetrics? {
        val cellCount = min(readP81Register(bytes, 0x3c), MAIN_CELL_SLOTS)
        if (cellCount <= 0) return null
        val cells = buildList {
            repeat(cellCount) { index ->
                val value = readP81Register(bytes, index) * 0.001
                if (isPlausibleCellVoltage(value)) add(value)
            }
        }
        val temperatureCount = min(readP81Register(bytes, 0x3d), 8)
        val temperatures = buildList {
            repeat(temperatureCount) { index ->
                val raw = readP81Register(bytes, 0x30 + index)
                if (raw == 0 || raw == 255) return@repeat
                val value = (raw - 40).toDouble()
                if (value in -60.0..150.0) add(value)
            }
        }
        val voltage = readP81Register(bytes, 0x38) * 0.1
        val current = (readP81Register(bytes, 0x39) - 30_000) * 0.1
        val soc = readP81Register(bytes, 0x3a) * 0.1
        if (!isPlausiblePackVoltage(voltage) || !isPlausibleSoc(soc)) return null
        return BmsMetrics(
            voltageV = voltage,
            currentA = current,
            soc = soc,
            temperatureC = temperatures.firstOrNull(),
            balanceTemperatureC = temperatures.getOrNull(1),
            sensorTemperaturesC = temperatures,
            cells = cells,
        )
    }

    private fun parseP81Status(bytes: ByteArray): BmsMetrics {
        val mosRaw = readP81StatusRegister(bytes, 0x5a)
        val highRaw = readP81StatusRegister(bytes, 0x43)
        return BmsMetrics(
            remainingAh = readP81StatusRegister(bytes, 0x4b) * 0.1,
            balanceState = readP81StatusRegister(bytes, 0x4d) != 0,
            chargeMosState = readP81StatusRegister(bytes, 0x52) != 0,
            dischargeMosState = readP81StatusRegister(bytes, 0x53) != 0,
            mosTemperatureC = (mosRaw - 40).toDouble().takeIf {
                mosRaw !in listOf(0, 255) && isPlausibleTemperature(it)
            },
            temperatureC = (highRaw - 40).toDouble().takeIf {
                highRaw !in listOf(0, 255) && isPlausibleTemperature(it)
            },
        )
    }

    private fun parseP81Capacity(bytes: ByteArray): BmsMetrics? {
        val rated = bytes.readU32BE(3 + 0x09 * 2) * 0.001
        val actual = bytes.readU32BE(3 + 0x0b * 2) * 0.001
        val capacity = if (rated in 0.0..100_000.0 && rated > 0) rated else actual
        return capacity.takeIf { it > 0 && it <= 100_000 }?.let { BmsMetrics(capacityAh = it) }
    }

    private fun readP81Register(bytes: ByteArray, register: Int): Int = bytes.readU16BE(3 + register * 2)
    private fun readP81StatusRegister(bytes: ByteArray, register: Int): Int =
        bytes.readU16BE(3 + (register - 0x41) * 2)

    private fun <T> MutableList<T?>.setAt(index: Int, value: T) {
        while (size <= index) add(null)
        this[index] = value
    }

    companion object {
        const val FRAME_MAX_LENGTH = 180
        private const val MAX_CELL_COUNT = 64
        private const val MAIN_CELL_SLOTS = 48

        fun isFrame(bytes: ByteArray): Boolean {
            if (bytes.size < 5 || bytes.u8(0) !in listOf(0xd2, 0x51, 0x81, 0xa5)) return false
            if (bytes.u8(0) == 0xa5) return bytes.size >= 13
            if (bytes.u8(1) !in listOf(0x03, 0x06, 0x10)) return false
            return bytes.size >= expectedLength(bytes)
        }

        fun expectedLength(bytes: ByteArray): Int {
            if (bytes.isEmpty()) return 0
            if (bytes.u8(0) == 0xa5) return 13
            if (bytes.size < 3) return 0
            return when (bytes.u8(1)) {
                0x03 -> bytes.u8(2) + 5
                0x06, 0x10 -> 8
                else -> 0
            }
        }

        fun hasValidChecksum(bytes: ByteArray): Boolean {
            val expected = expectedLength(bytes)
            if (expected == 0 || bytes.size != expected) return false
            if (bytes.u8(0) == 0xa5) return checksum8(bytes, expected - 1) == bytes.u8(expected - 1)
            val computed = crc16Modbus(bytes, expected - 2)
            val remote = (bytes.u8(expected - 2) shl 8) or bytes.u8(expected - 1)
            return computed == remote
        }
    }
}

