package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class AntVariant { UNKNOWN, QUERY, LEGACY }

internal class AntProtocol(private val v2Only: Boolean = false) {
    var variant: AntVariant = AntVariant.UNKNOWN
        private set

    fun reset() {
        variant = AntVariant.UNKNOWN
    }

    fun commands(): List<ByteArray> {
        val query = "7EA1010000BE1855AA55".hexToBytes()
        if (v2Only) return listOf(query)
        val legacy = "DBDB00000000".hexToBytes()
        return when (variant) {
            AntVariant.QUERY -> listOf(query)
            AntVariant.LEGACY -> listOf(legacy)
            AntVariant.UNKNOWN -> listOf(query, legacy)
        }
    }

    fun parse(bytes: ByteArray): BmsMetrics? = when {
        isLegacyStatusFrame(bytes) -> parseLegacy(bytes)
        isQueryStatusFrame(bytes) -> parseQuery(bytes)
        else -> null
    }

    private fun parseQuery(bytes: ByteArray): BmsMetrics? {
        if (bytes.size < 100 || !hasValidQueryChecksum(bytes)) return null
        return runCatching {
            val temperatureCount = bytes.u8(8)
            val cellCount = bytes.u8(9)
            var offset = 34
            if (cellCount == 0 || cellCount > MAX_CELL_COUNT || temperatureCount > 16 ||
                offset + cellCount * 2 > bytes.size - 4
            ) return null

            val rawCells = List(cellCount) {
                bytes.readU16LE(offset).also { offset += 2 }
            }
            val temperatures = buildList {
                repeat(temperatureCount) {
                    if (offset + 1 >= bytes.size) return@repeat
                    val value = bytes.readI16LE(offset).toDouble()
                    if (isPlausibleTemperature(value)) add(value)
                    offset += 2
                }
            }
            if (offset + 9 >= bytes.size - 4) return null

            val rawMosTemperature = bytes.readI16LE(offset).toDouble()
            val rawBalanceTemperature = bytes.readI16LE(offset + 2).toDouble()
            val mosTemperature = rawMosTemperature.takeIf(::isPlausibleTemperature)
            val balanceTemperature = rawBalanceTemperature.takeIf(::isPlausibleTemperature)
            offset += 4

            val rawVoltage = bytes.readU16LE(offset).also { offset += 2 }
            val rawCurrent = bytes.readI16LE(offset).also { offset += 2 }
            val soc = bytes.readU16LE(offset).toDouble().also { offset += 2 }

            var soh: Double? = null
            var chargeMos: Boolean? = null
            var dischargeMos: Boolean? = null
            var balanceState: Boolean? = null
            if (offset + 5 < bytes.size) {
                soh = bytes.readU16LE(offset).toDouble()
                dischargeMos = bytes.u8(offset + 2) != 0
                chargeMos = bytes.u8(offset + 3) != 0
                balanceState = bytes.readU16LE(offset + 4) != 0
                offset += 6
            }

            var capacityAh: Double? = null
            var remainingAh: Double? = null
            var totalCycleCapacityAh: Double? = null
            var reportedPowerW: Double? = null
            var runtimeSeconds: Long? = null
            if (offset + 19 < bytes.size) {
                capacityAh = bytes.readU32LE(offset) * 0.000001
                offset += 4
                remainingAh = bytes.readU32LE(offset) * 0.000001
                offset += 4
                totalCycleCapacityAh = bytes.readU32LE(offset) * 0.001
                offset += 4
                reportedPowerW = bytes.readI32LE(offset).toDouble()
                offset += 4
                runtimeSeconds = bytes.readU32LE(offset)
            }

            val electrical = resolveElectricalLayout(
                rawCells = rawCells,
                rawVoltage = rawVoltage,
                rawCurrent = rawCurrent,
                reportedPowerW = reportedPowerW,
                reportedCellCount = cellCount,
            ) ?: return null
            if (!isPlausibleSoc(soc)) return null

            val validCapacity = sanitizeCapacity(capacityAh)
            val validRemaining = sanitizeRemainingCapacity(remainingAh, validCapacity)
            variant = AntVariant.QUERY
            BmsMetrics(
                voltageV = electrical.voltageV,
                currentA = electrical.currentA,
                powerW = electrical.powerW,
                soc = soc,
                remainingAh = validRemaining,
                capacityAh = validCapacity,
                temperatureC = temperatures.firstOrNull() ?: mosTemperature,
                balanceTemperatureC = balanceTemperature,
                cells = electrical.cells,
                sensorTemperaturesC = temperatures,
                mosTemperatureC = mosTemperature,
                soh = soh,
                chargeMosState = chargeMos,
                dischargeMosState = dischargeMos,
                balanceState = balanceState,
                totalCycleCapacityAh = totalCycleCapacityAh,
                runtimeSeconds = runtimeSeconds,
            )
        }.getOrNull()
    }

    private fun resolveElectricalLayout(
        rawCells: List<Int>,
        rawVoltage: Int,
        rawCurrent: Int,
        reportedPowerW: Double?,
        reportedCellCount: Int,
    ): ElectricalLayout? {
        var best: ElectricalLayout? = null
        CELL_MASKS.forEachIndexed { maskIndex, mask ->
            val decoded = rawCells.map { (it and mask) * 0.001 }
            val cells = decoded.filter(::isPlausibleCellVoltage)
            val invalidCount = decoded.count { it != 0.0 && !isPlausibleCellVoltage(it) }
            val minimumCellCount = min(4, max(1, reportedCellCount))
            if (cells.size < minimumCellCount) return@forEachIndexed
            val cellSum = cells.sum()

            VOLTAGE_SCALES.forEachIndexed { scaleIndex, scale ->
                val voltage = rawVoltage * scale
                if (!isPlausiblePackVoltage(voltage)) return@forEachIndexed
                val voltageError = abs(voltage - cellSum) / max(cellSum, 1.0)
                if (voltageError > 0.4) return@forEachIndexed
                val score = cells.size * 20.0 - invalidCount * 12.0 - voltageError * 100 - maskIndex - scaleIndex
                if (best == null || score > best!!.score) {
                    best = ElectricalLayout(cells, voltage, null, null, score, maskIndex, scaleIndex)
                }
            }
        }
        val selected = best ?: return null
        val current = if (selected.maskIndex == 0 && selected.scaleIndex == 0) {
            resolveStandardCurrent(rawCurrent, selected.voltageV)
        } else {
            resolveCurrent(rawCurrent, selected.voltageV, reportedPowerW)
        }
        return selected.copy(currentA = current.first, powerW = current.second)
    }

    private fun resolveStandardCurrent(rawCurrent: Int, voltageV: Double): Pair<Double?, Double?> {
        val current = rawCurrent * 0.1
        if (!current.isFinite() || abs(current) > 5000) return null to null
        return current to (voltageV * current).roundToInt().toDouble()
    }

    private fun resolveCurrent(rawCurrent: Int, voltageV: Double, reportedPowerW: Double?): Pair<Double?, Double?> {
        val hasReportedPower = reportedPowerW != null && reportedPowerW.isFinite() &&
            abs(reportedPowerW) in 5.0..2_000_000.0
        var best: Triple<Double, Double, Double>? = null
        CURRENT_SCALES.forEachIndexed { scaleIndex, scale ->
            val current = rawCurrent * scale
            if (!current.isFinite() || abs(current) > 5000) return@forEachIndexed
            val power = voltageV * current
            val error = if (hasReportedPower) {
                abs(abs(power) - abs(reportedPowerW!!)) / max(abs(reportedPowerW), 50.0)
            } else {
                scaleIndex.toDouble()
            }
            val score = error + scaleIndex * 0.0001
            if (best == null || score < best!!.third) best = Triple(current, power.roundToInt().toDouble(), score)
        }
        return best?.let { it.first to it.second } ?: (null to null)
    }

    private fun parseLegacy(bytes: ByteArray): BmsMetrics? {
        if (!hasValidLegacyChecksum(bytes)) return null
        return runCatching {
            val reportedCellCount = bytes.u8(123)
            val cellLimit = if (reportedCellCount in 1..MAX_CELL_COUNT) {
                min(reportedCellCount, LEGACY_CELL_SLOTS)
            } else {
                LEGACY_CELL_SLOTS
            }
            val cells = buildList {
                repeat(cellLimit) { index ->
                    val value = bytes.readU16BE(6 + index * 2) * 0.001
                    if (isPlausibleCellVoltage(value)) add(value)
                }
            }
            if (reportedCellCount > 0 && cells.size < min(4, reportedCellCount)) return null
            if (reportedCellCount == 0 && cells.size < 4) return null

            val mosTemperature = bytes.readI16BE(91).toDouble().takeIf(::isPlausibleTemperature)
            val balanceTemperature = bytes.readI16BE(93).toDouble().takeIf(::isPlausibleTemperature)
            val temperatures = buildList {
                repeat(4) { index ->
                    val value = bytes.readI16BE(95 + index * 2).toDouble()
                    if (isPlausibleTemperature(value)) add(value)
                }
            }
            val voltage = bytes.readU16BE(4) * 0.1
            val current = decodeLegacySigned(bytes.readU32BE(70)) * 0.1
            val soc = bytes.u8(74).toDouble()
            val capacity = bytes.readU32BE(75) * 0.000001
            val remaining = bytes.readU32BE(79) * 0.000001
            val power = bytes.readI32BE(111).toDouble()
            val cellSum = cells.sum()
            val voltageError = abs(voltage - cellSum) / max(cellSum, 1.0)
            if (!isPlausiblePackVoltage(voltage) || !isPlausibleSoc(soc) || voltageError > 0.4 ||
                !current.isFinite() || abs(current) > 5000
            ) return null

            val validCapacity = sanitizeCapacity(capacity)
            val validRemaining = sanitizeRemainingCapacity(remaining, validCapacity)
            variant = AntVariant.LEGACY
            BmsMetrics(
                voltageV = voltage,
                currentA = current,
                powerW = power,
                soc = soc,
                remainingAh = validRemaining,
                capacityAh = validCapacity,
                temperatureC = temperatures.firstOrNull() ?: mosTemperature,
                balanceTemperatureC = balanceTemperature,
                cells = cells,
                sensorTemperaturesC = temperatures,
                mosTemperatureC = mosTemperature,
                chargeMosState = bytes.u8(103) != 0,
                dischargeMosState = bytes.u8(104) != 0,
                balanceState = bytes.u8(105) != 0,
                runtimeSeconds = bytes.readU32BE(87),
            )
        }.getOrNull()
    }

    private fun sanitizeCapacity(value: Double?): Double? =
        value?.takeIf { it.isFinite() && it > 0 && it <= 20_000 }

    private fun sanitizeRemainingCapacity(value: Double?, capacity: Double?): Double? {
        if (value == null || capacity == null || !value.isFinite() || value < 0 || capacity <= 0) return null
        return value.takeIf { it <= max(capacity * 1.25, capacity + 5) }
    }

    private fun decodeLegacySigned(raw: Long): Int = raw.toInt().toShort().toInt()

    companion object {
        const val LEGACY_FRAME_SIZE = 140
        const val QUERY_FRAME_MAX_LENGTH = 512
        private const val LEGACY_CELL_SLOTS = 32
        private const val MAX_CELL_COUNT = 64
        private val CELL_MASKS = listOf(0xffff, 0x1fff, 0x0fff)
        private val VOLTAGE_SCALES = listOf(0.01, 0.1, 1.0)
        private val CURRENT_SCALES = listOf(0.1, 0.01, 0.001)

        fun isQueryStatusFrame(bytes: ByteArray): Boolean = bytes.size >= 4 &&
            bytes.u8(0) == 0x7e && bytes.u8(1) in listOf(0xa1, 0xc1) && bytes.u8(2) == 0x11

        fun isLegacyStatusFrame(bytes: ByteArray): Boolean =
            bytes.size >= LEGACY_FRAME_SIZE && bytes.u8(0) == 0xaa && bytes.u8(1) == 0x55

        fun getQueryExpectedLength(bytes: ByteArray): Int {
            if (bytes.size < 6 || bytes.u8(0) != 0x7e || bytes.u8(1) !in listOf(0xa1, 0xc1)) return 0
            return bytes.u8(5) + 10
        }

        fun hasValidQueryChecksum(bytes: ByteArray): Boolean {
            val expected = getQueryExpectedLength(bytes)
            if (expected == 0 || expected > QUERY_FRAME_MAX_LENGTH || bytes.size != expected) return false
            if (bytes.u8(expected - 2) != 0xaa || bytes.u8(expected - 1) != 0x55) return false
            val computed = crc16Modbus(bytes.copyOfRange(1, bytes.size), expected - 5)
            val remote = bytes.u8(expected - 4) or (bytes.u8(expected - 3) shl 8)
            return computed == remote
        }

        fun hasValidLegacyChecksum(bytes: ByteArray): Boolean {
            if (!isLegacyStatusFrame(bytes) || bytes.size != LEGACY_FRAME_SIZE) return false
            var computed = 0
            for (index in 4 until LEGACY_FRAME_SIZE - 2) computed = (computed + bytes.u8(index)) and 0xffff
            return bytes.readU16BE(LEGACY_FRAME_SIZE - 2) == computed
        }
    }

    private data class ElectricalLayout(
        val cells: List<Double>,
        val voltageV: Double,
        val currentA: Double?,
        val powerW: Double?,
        val score: Double,
        val maskIndex: Int,
        val scaleIndex: Int,
    )
}
