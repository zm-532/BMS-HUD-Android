package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

internal class YuanquControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.YUANQU
    override val startDelayMs = 500L
    override val pollIntervalMs = 800L
    private val pending = ArrayList<Byte>()
    private var state = State()
    private var probeIndex = 0

    override fun reset() {
        pending.clear()
        state = State()
        probeIndex = 0
    }

    override fun initialCommands(): List<ByteArray> = listOf(STREAM_START.copyOf())

    override fun nextCommand(): ByteArray? = when (state.variant) {
        Variant.NEW -> null
        Variant.LEGACY -> KEEPALIVE.copyOf()
        Variant.UNKNOWN -> PROBES[probeIndex++ % PROBES.size].copyOf()
    }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val results = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val header = pending.indexOfFirst { (it.toInt() and 0xff) == 0xaa }
            if (header < 0) {
                pending.clear()
                break
            }
            if (header > 0) repeat(header) { pending.removeAt(0) }
            if (pending.size < FRAME_LENGTH) break
            val frame = ByteArray(FRAME_LENGTH) { pending[it] }
            if (isValidNew(frame) || isValidLegacy(frame)) {
                results += ControllerFrameResult(frame, parse(frame))
                repeat(FRAME_LENGTH) { pending.removeAt(0) }
            } else {
                pending.removeAt(0)
            }
        }
        return results
    }

    private fun parse(bytes: ByteArray): ControllerMetrics {
        val variant = if (isValidNew(bytes)) Variant.NEW else Variant.LEGACY
        if (state.variant != Variant.UNKNOWN && state.variant != variant) state = State()
        state.variant = variant
        if (variant == Variant.NEW) parseNew(bytes) else parseLegacy(bytes)
        updateDriveState()
        return buildMetrics()
    }

    private fun parseNew(bytes: ByteArray) {
        val index = bytes[1].toInt() and 0x7f
        val address = FLASH_READ_ADDRESSES.getOrNull(index) ?: return
        when (address) {
            130 -> state.throttleVoltage = bytes.u16le(2) / 100.0
            214 -> {
                state.status1 = bytes.u16le(4)
                state.status2 = bytes.u16le(6)
                state.status3 = bytes.u16le(8)
                state.selfLearning = state.status1 and 0x0020 != 0
                state.fieldWeakening = state.status2 and 0x0008 != 0
                state.motorEnabled = state.status1 and 0x2000 != 0
                state.mosTemperature = bytes.i16le(12).toDouble()
            }
            226 -> {
                parseGear(bytes[2].toInt() and 0xff, legacy = false)
                state.alarmLow = bytes[4].toInt() and 0xff
                state.alarmHigh = bytes[5].toInt() and 0x7f
                state.braking = bytes[5].toInt() and 0x80 != 0
                state.rpm = bytes.i16le(8).toDouble()
            }
            232 -> {
                state.voltage = bytes.i16le(2) / 10.0
                state.current = bytes.i16le(6) / 4.0
            }
            238 -> {
                state.phaseA = 1.953125 * sqrt(bytes.u24be(6).toDouble())
                state.phaseC = 1.953125 * sqrt(bytes.u24be(9).toDouble())
            }
            244 -> state.motorTemperature = bytes.i16le(2).toDouble()
            250 -> state.brakeWord = bytes.u16le(6)
        }
    }

    private fun parseLegacy(bytes: ByteArray) {
        when (bytes[1].toInt() and 0xff) {
            0x00 -> {
                parseGear(bytes[4].toInt() and 0xff, legacy = true)
                state.alarmLow = bytes[8].toInt() and 0xff
                state.alarmHigh = bytes[9].toInt() and 0x7f
                state.braking = bytes[9].toInt() and 0x80 != 0
                state.rpm = null
            }
            0x01 -> {
                state.voltage = bytes.i16be(2) / 10.0
                state.current = bytes.i16be(4) / 4.0
                state.fieldWeakening = bytes[7].toInt() and 0x01 != 0
            }
            0x02 -> {
                state.phaseA = 1.953125 * sqrt(bytes.u24be(2).toDouble())
                state.phaseC = 1.953125 * sqrt(bytes.u24be(9).toDouble())
            }
            0x04 -> state.mosTemperature = (bytes[4].toInt() and 0xff).toDouble()
            0x0d -> {
                val rawTemperature = bytes[2].toInt() and 0xff
                state.motorTemperature = (if (rawTemperature > 200) rawTemperature - 256 else rawTemperature).toDouble()
                state.throttleVoltage = 3.3 * bytes.u16be(4) * 1.5 / 4096.0
            }
            0x0f -> {
                state.brakeWord = bytes.u16be(4)
                state.status1 = bytes.u16be(6)
                state.status2 = bytes.u16be(8)
                state.status3 = bytes.u16be(10)
                state.selfLearning = state.status1 and 0x0020 != 0
                state.motorEnabled = state.status1 and 0x2000 != 0
            }
        }
    }

    private fun parseGear(value: Int, legacy: Boolean) {
        val nibble = value and 0x0f
        state.gearBase = nibble and 0x03
        state.gearControl = if (legacy) ((nibble ushr 2) xor 0x02) and 0x03 else (nibble ushr 2) and 0x03
        state.directionBit4 = value ushr 4 and 1
        state.directionBit5 = value ushr 5 and 1
    }

    private fun updateDriveState() {
        val base = state.gearBase
        state.gearText = when {
            state.brakeWord and 0x0800 != 0 -> "H"
            state.brakeWord and 0x0002 != 0 -> "XH"
            state.status2 and 0x0200 != 0 -> "A"
            base == 1 -> if (state.status3 and 0x0004 != 0) "BST" else when (state.gearControl) { 0 -> "1"; 1 -> "2"; else -> "3" }
            base == 2 -> "R"
            base == 0 -> "P"
            base != null -> "?"
            else -> ""
        }
        val direction = if (state.directionBit5 == 0 || base == null) 0 else if (state.directionBit4 == 0) {
            if (base < 2 || base == 3) 1 else -1
        } else {
            if (base >= 2 || base == 3) 1 else -1
        }
        state.directionText = when { direction > 0 -> "前进"; direction < 0 -> "倒车"; else -> "停止" }
    }

    private fun buildMetrics(): ControllerMetrics {
        val a = state.phaseA?.let(::abs)
        val c = state.phaseC?.let(::abs)
        val peak = when { a != null && c != null -> max(a, c); a != null -> a; else -> c }
        val rms = when { a != null && c != null -> sqrt((a * a + c * c) / 2); a != null -> a; else -> c }
        val faults = mutableListOf<String>()
        val primary = state.alarmLow
        val secondary = state.alarmHigh
        if (primary and 0x01 != 0) faults += "电机霍尔故障"
        if (primary and 0x02 != 0) faults += "油门踏板故障"
        if (primary and 0x04 != 0) faults += "电流保护重启"
        if (primary and 0x08 != 0) faults += "相电流突变"
        if (primary and 0x10 != 0) faults += if (state.status2 and 0x8000 != 0) "过压故障" else "欠压故障"
        if (primary and 0x20 != 0) faults += "防盗/报警"
        if (primary and 0x40 != 0) faults += "电机过温"
        if (primary and 0x80 != 0) faults += "控制器过温"
        if (secondary and 0x01 != 0) faults += "相电流溢出"
        if (secondary and 0x02 != 0) faults += "相线零点故障"
        if (secondary and 0x04 != 0) faults += if (state.status1 and 0x0800 != 0) "缺相故障" else "相线短路"
        if (secondary and 0x08 != 0) faults += "线电流零点故障"
        if (secondary and 0x10 != 0) faults += "MOSFET 上桥故障"
        if (secondary and 0x20 != 0) faults += "MOSFET 下桥故障"
        if (secondary and 0x40 != 0) faults += "MOS 电流保护"
        if (state.brakeWord and 0x8000 != 0) faults += "刹车故障"
        val alarmCode = (secondary and 0x7f shl 8) or primary
        return ControllerMetrics(
            busVoltageV = state.voltage,
            busCurrentA = state.current,
            powerW = state.voltage?.let { voltage -> state.current?.let { voltage * it } },
            motorRpm = state.rpm,
            phaseCurrentA = state.phaseA,
            phaseCurrentC = state.phaseC,
            phaseCurrentPeakA = peak,
            phaseCurrentRmsA = rms,
            mosTemperatureC = state.mosTemperature,
            motorTemperatureC = state.motorTemperature,
            throttleVoltageV = state.throttleVoltage,
            gearText = state.gearText,
            directionText = state.directionText,
            selfLearning = state.selfLearning,
            fieldWeakening = state.fieldWeakening,
            motorEnabled = state.motorEnabled,
            braking = state.braking,
            runtimeStateText = if (state.status3 == 0) "" else "状态 0x${state.status3.toString(16).uppercase().padStart(4, '0')}",
            rawFaultCode = if (alarmCode == 0) "" else "0x${alarmCode.toString(16).uppercase().padStart(4, '0')}",
            faultText = faults.joinToString("、"),
            lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun isValidNew(bytes: ByteArray): Boolean {
        if (bytes.size != FRAME_LENGTH || bytes[0].toInt() and 0xff != 0xaa || bytes[1].toInt() and 0xc0 != 0x80) return false
        val crc = crc16(bytes, 14)
        return bytes[14].toInt() and 0xff == crc and 0xff && bytes[15].toInt() and 0xff == crc ushr 8 and 0xff
    }

    private fun isValidLegacy(bytes: ByteArray): Boolean {
        if (bytes.size != FRAME_LENGTH || bytes[0].toInt() and 0xff != 0xaa || bytes[1].toInt() and 0xc0 == 0x80) return false
        var sum = 0
        for (index in 0 until 14) sum = (sum + (bytes[index].toInt() and 0xff)) and 0xffff
        return bytes[14].toInt() and 0xff == sum ushr 8 and 0xff && bytes[15].toInt() and 0xff == sum and 0xff
    }

    private fun crc16(bytes: ByteArray, end: Int): Int {
        var crc = 0x7f3c
        for (index in 0 until end) {
            crc = crc xor (bytes[index].toInt() and 0xff)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1 }
        }
        return crc and 0xffff
    }

    private fun ByteArray.u24be(offset: Int): Int =
        ((this[offset].toInt() and 0xff) shl 16) or ((this[offset + 1].toInt() and 0xff) shl 8) or (this[offset + 2].toInt() and 0xff)

    private enum class Variant { UNKNOWN, NEW, LEGACY }
    private data class State(
        var variant: Variant = Variant.UNKNOWN,
        var voltage: Double? = null,
        var current: Double? = null,
        var phaseA: Double? = null,
        var phaseC: Double? = null,
        var rpm: Double? = null,
        var motorTemperature: Double? = null,
        var mosTemperature: Double? = null,
        var throttleVoltage: Double? = null,
        var gearBase: Int? = null,
        var gearControl: Int? = null,
        var directionBit4: Int = 0,
        var directionBit5: Int = 0,
        var gearText: String = "",
        var directionText: String = "",
        var selfLearning: Boolean? = null,
        var fieldWeakening: Boolean? = null,
        var motorEnabled: Boolean? = null,
        var braking: Boolean? = null,
        var status1: Int = 0,
        var status2: Int = 0,
        var status3: Int = 0,
        var brakeWord: Int = 0,
        var alarmLow: Int = 0,
        var alarmHigh: Int = 0,
    )

    companion object {
        private const val FRAME_LENGTH = 16
        private val STREAM_START = hexBytes("AA46A0A00688A0D7")
        private val COMPATIBILITY_ONE = hexBytes("AA17E8F11351FE01")
        private val KEEPALIVE = hexBytes("AA13EC075F5F6E91")
        private val COMPATIBILITY_THREE = hexBytes("AA13EC07096F28D7")
        private val PROBES = listOf(COMPATIBILITY_ONE, KEEPALIVE, COMPATIBILITY_THREE, STREAM_START)
        private val FLASH_READ_ADDRESSES = listOf(
            226, 232, 238, 0, 6, 12, 18, 226, 232, 238, 24, 30, 36, 42,
            226, 232, 238, 48, 93, 99, 105, 226, 232, 238, 124, 130, 136,
            142, 226, 232, 238, 148, 154, 160, 166, 226, 232, 238, 172, 178,
            184, 190, 226, 232, 238, 196, 202, 208, 226, 232, 238, 214, 220,
            244, 250,
        )
    }
}
