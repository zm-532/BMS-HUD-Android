package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.min
import kotlin.math.truncate

internal enum class YybmsVariant { UNKNOWN, A, B }

internal class YybmsProtocol {
    var variant = YybmsVariant.UNKNOWN
        private set
    var slaveAddress = DEFAULT_SLAVE_ADDRESS
        private set
    private var slaveResolved = false
    private var aCellCount = 0
    private val aCells = mutableListOf<Double?>()
    private var bCellCount = 0
    private var bMosTemperatureCount = 0
    private var bBalanceTemperatureCount = 0
    private var bTemperatureLayoutKnown = false

    fun reset() {
        resetVariant()
        slaveAddress = DEFAULT_SLAVE_ADDRESS
        slaveResolved = false
    }

    fun commands(): List<ByteArray> {
        val slave = slaveAddress.takeIf(::isValidSlaveAddress) ?: DEFAULT_SLAVE_ADDRESS
        val slaveProbe = buildYybmsReadCommand(0, 0x0000, 1)
        val probe = buildYybmsReadCommand(slave, 0x003f, 4)
        return when (variant) {
            YybmsVariant.A -> listOf(
                probe,
                buildYybmsReadCommand(slave, 0x0001, 47),
                buildYybmsReadCommand(slave, 0x0030, 42),
                buildYybmsReadCommand(slave, 0x005a, 22),
            )
            YybmsVariant.B -> listOf(
                probe,
                buildYybmsReadCommand(slave, 0x0001, 79),
                buildYybmsReadCommand(slave, 0x0050, 80),
            )
            YybmsVariant.UNKNOWN -> if (slaveResolved) listOf(probe) else listOf(slaveProbe, probe)
        }
    }

    fun parse(bytes: ByteArray): ParsedProtocolFrame? {
        if (!isReadFrame(bytes)) return null
        val payloadLength = bytes.u8(2)
        val payload = bytes.copyOfRange(3, 3 + payloadLength)
        if (payloadLength == 2) {
            val address = detectSlaveAddress(bytes) ?: return null
            rememberSlaveAddress(address, true)
            return ParsedProtocolFrame(message = "发现彦阳 BMS 地址 $address")
        }
        rememberSlaveAddress(bytes.u8(0), false)
        if (payloadLength == 8) {
            setVariant(if (payload.readU32LE(0) == 0x4d444253L) YybmsVariant.B else YybmsVariant.A)
            return ParsedProtocolFrame(message = if (variant == YybmsVariant.B) {
                "彦阳 BMS B 协议已识别"
            } else {
                "彦阳 BMS A 协议已识别"
            })
        }

        val metrics = when {
            variant == YybmsVariant.A && payloadLength == 94 -> parseA1(payload)
            variant == YybmsVariant.A && payloadLength == 84 -> parseA2(payload)
            variant == YybmsVariant.A && payloadLength == 44 -> parseA3(payload)
            variant == YybmsVariant.B && payloadLength == 158 -> parseB1(payload)
            variant == YybmsVariant.B && payloadLength == 160 -> parseB2(payload)
            else -> null
        } ?: return null
        return ParsedProtocolFrame(
            metrics = metrics,
            message = if (variant == YybmsVariant.A) "解析到彦阳 BMS A 协议数据" else "解析到彦阳 BMS 数据",
        )
    }

    private fun parseB1(payload: ByteArray): BmsMetrics? {
        val voltage = payload.readU32LE(150) / 1000.0
        val current = payload.readI16LE(154) / 100.0
        if (!isPlausiblePackVoltage(voltage) || !current.isFinite() || kotlin.math.abs(current) > 2000) return null
        bCellCount = payload.u8(148).coerceIn(0, min(25, MAX_CELL_COUNT))
        bMosTemperatureCount = payload.u8(104).coerceIn(0, 1)
        bBalanceTemperatureCount = payload.u8(105).coerceIn(0, 1)
        bTemperatureLayoutKnown = true
        return BmsMetrics(
            voltageV = voltage,
            currentA = current,
            runtimeSeconds = payload.readU32LE(140),
        )
    }

    private fun parseB2(payload: ByteArray): BmsMetrics {
        val count = if (bCellCount > 0) bCellCount else 25
        val cells = buildList {
            repeat(count) { index ->
                val value = payload.readU16LE(2 + index * 2) * 0.001
                if (isPlausibleCellVoltage(value)) add(value)
            }
        }
        val temperatures = buildList {
            for (offset in 66..67) readTemperature(payload.u8(offset))?.let(::add)
            for (offset in 68..73) {
                if (payload.u8(offset) == 0) continue
                readTemperature(payload.u8(offset))?.let(::add)
            }
        }
        val mosTemperature = if (!bTemperatureLayoutKnown || bMosTemperatureCount == 1) {
            readTemperature(payload.u8(64))
        } else null
        val balanceTemperature = if (!bTemperatureLayoutKnown || bBalanceTemperatureCount == 1) {
            readTemperature(payload.u8(65))
        } else null
        val rated = payload.readU16LE(76) / 10.0
        val actual = payload.readU16LE(78) / 10.0
        val soc = readBSoc(payload.u8(80))
        val capacity = resolveCapacity(rated, actual)
        val alarmMask = payload.readU32LE(152)
        val switchState = payload.readU32LE(144)
        return BmsMetrics(
            powerW = payload.readI16LE(0).toDouble(),
            soc = soc.takeIf(::isPlausibleSoc),
            capacityAh = capacity,
            remainingAh = capacity?.takeIf { isPlausibleSoc(soc) }?.times(soc / 100),
            remainingFromSoc = capacity != null && isPlausibleSoc(soc),
            cells = cells,
            temperatureC = temperatures.firstOrNull(),
            sensorTemperaturesC = temperatures,
            mosTemperatureC = mosTemperature,
            balanceTemperatureC = balanceTemperature,
            balanceState = payload.readU32LE(118) != 0L,
            dischargeMosState = switchState and 0x01L != 0L,
            chargeMosState = switchState and 0x02L != 0L,
            alarms = if (alarmMask != 0L) buildAlarmLabels(alarmMask) else emptyList(),
        )
    }

    private fun parseA1(payload: ByteArray): BmsMetrics {
        val cellCount = min(payload.u8(12), min(25, MAX_CELL_COUNT))
        val temperatureCount = min(payload.u8(13), 4)
        aCellCount = cellCount
        aCells.clear()
        repeat(min(cellCount, 18)) { index ->
            val value = payload.readU16BE(44 + index * 2) * 0.001
            if (isPlausibleCellVoltage(value)) aCells.setAt(index, value)
        }
        val voltage = payload.readU32WordSwapBE(22) * 0.001
        val current = payload.readI16BE(26) * 0.01
        val soc = payload.readU16BE(38) * 0.4
        val actual = payload.readU16BE(40) * 0.1
        val rated = payload.readU16BE(42) * 0.1
        val capacity = resolveCapacity(rated, actual)
        val offsets = listOf(81, 80, 83, 82).take(temperatureCount)
        val temperatures = offsets.mapNotNull { readTemperature(payload.u8(it)) }
        return BmsMetrics(
            voltageV = voltage.takeIf(::isPlausiblePackVoltage),
            currentA = current.takeIf { it.isFinite() && kotlin.math.abs(it) <= 2000 },
            soc = soc.takeIf(::isPlausibleSoc),
            capacityAh = capacity,
            remainingAh = capacity?.takeIf { isPlausibleSoc(soc) }?.times(soc / 100),
            remainingFromSoc = capacity != null && isPlausibleSoc(soc),
            cells = aCells.filterNotNull(),
            temperatureC = temperatures.firstOrNull(),
            sensorTemperaturesC = temperatures,
            runtimeSeconds = payload.readU32WordSwapBE(18),
        )
    }

    private fun parseA2(payload: ByteArray): BmsMetrics {
        if (aCellCount >= 19) {
            for (index in 18 until min(aCellCount, 25)) {
                val value = payload.readU16BE(40 + (index - 18) * 2) * 0.001
                if (isPlausibleCellVoltage(value)) aCells.setAt(index, value)
            }
        }
        val alarmMask = payload.readU16BE(36)
        val switchState = payload.u8(38)
        val power = payload.readI16BE(72).toDouble()
        val soc = payload.u8(80).toDouble()
        return BmsMetrics(
            cells = aCells.filterNotNull(),
            alarms = if (alarmMask != 0) buildAlarmLabels(alarmMask.toLong()) else emptyList(),
            powerW = power,
            soc = soc.takeIf(::isPlausibleSoc),
            chargeMosState = switchState and 0x10 != 0,
            dischargeMosState = switchState and 0x01 != 0,
        )
    }

    private fun parseA3(payload: ByteArray): BmsMetrics = BmsMetrics(
        balanceState = payload.readU32WordSwapBE(40) != 0L,
    )

    private fun readBSoc(raw: Int): Double {
        val signed = if (raw and 0x80 != 0) raw - 0x100 else raw
        return truncate(signed * 2.5) * 0.4
    }

    private fun resolveCapacity(rated: Double, actual: Double): Double? = when {
        rated > 0 && rated < 5000 -> rated
        actual > 0 && actual < 5000 -> actual
        else -> null
    }

    private fun readTemperature(raw: Int): Double? {
        if (raw == 0 || raw == 166) return null
        return (raw - 40).toDouble().takeIf { it in -60.0..150.0 }
    }

    private fun buildAlarmLabels(mask: Long): List<String> = buildList {
        repeat(32) { bit -> if ((mask ushr bit) and 1L == 1L) add("彦阳告警 bit$bit") }
    }

    private fun rememberSlaveAddress(value: Int, resetVariantWhenChanged: Boolean) {
        if (!isValidSlaveAddress(value)) return
        val changed = value != slaveAddress
        slaveAddress = value
        slaveResolved = true
        if (changed && resetVariantWhenChanged) resetVariant()
    }

    private fun setVariant(value: YybmsVariant) {
        if (variant == value) return
        resetVariant()
        variant = value
    }

    private fun resetVariant() {
        aCellCount = 0
        aCells.clear()
        variant = YybmsVariant.UNKNOWN
        bCellCount = 0
        bMosTemperatureCount = 0
        bBalanceTemperatureCount = 0
        bTemperatureLayoutKnown = false
    }

    private fun <T> MutableList<T?>.setAt(index: Int, value: T) {
        while (size <= index) add(null)
        this[index] = value
    }

    companion object {
        const val FRAME_MAX_LENGTH = 260
        private const val DEFAULT_SLAVE_ADDRESS = 1
        private const val MAX_CELL_COUNT = 64

        fun isValidSlaveAddress(value: Int): Boolean = value in 1..247

        fun detectSlaveAddress(bytes: ByteArray): Int? {
            if (bytes.size != 7 || bytes.u8(2) != 2) return null
            if (bytes.u8(3) == 0 && bytes.u8(0) == bytes.u8(4) && isValidSlaveAddress(bytes.u8(4))) {
                return bytes.u8(4)
            }
            return bytes.u8(3).takeIf { bytes.u8(0) == it && isValidSlaveAddress(it) }
        }

        fun isReadFrame(bytes: ByteArray): Boolean {
            if (bytes.size < 5 || bytes.u8(1) != 0x03) return false
            val expected = bytes.u8(2) + 5
            if (bytes.size != expected || expected > FRAME_MAX_LENGTH) return false
            val computed = crc16Modbus(bytes, expected - 2)
            val remote = bytes.u8(expected - 2) or (bytes.u8(expected - 1) shl 8)
            return computed == remote
        }
    }
}

