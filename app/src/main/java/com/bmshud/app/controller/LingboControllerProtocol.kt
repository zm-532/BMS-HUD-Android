package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs
import kotlin.math.sqrt

internal class LingboControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.LINGBO
    override val pollIntervalMs = 350L
    override fun initialCommands() = listOf(hexBytes("AA550610B0B1B2B3DB"), hexBytes("AA55022021"))
    override fun nextCommand() = hexBytes("AA55022223")
    private val pending = ArrayList<Byte>()
    private var calibration: Calibration? = null

    override fun reset() { pending.clear(); calibration = null }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val output = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val start = (0 until pending.lastIndex).firstOrNull { pending[it].u8() == 0xaa && pending[it + 1].u8() == 0x55 }
            if (start == null) { val keep = pending.last().u8() == 0xaa; pending.clear(); if (keep) pending += 0xaa.toByte(); break }
            repeat(start) { pending.removeAt(0) }
            if (pending.size < 3) break
            val length = pending[2].u8() + 3
            if (length !in 5..128) { pending.removeAt(0); continue }
            if (pending.size < length) break
            val frame = ByteArray(length) { pending[it] }
            if (valid(frame)) { output += ControllerFrameResult(frame, parse(frame)); repeat(length) { pending.removeAt(0) } }
            else pending.removeAt(0)
        }
        return output
    }

    private fun valid(frame: ByteArray): Boolean = frame.size >= 5 && frame[0].u8() == 0xaa && frame[1].u8() == 0x55 &&
        frame.size == frame[2].u8() + 3 && frame.dropLast(1).sumOf { it.u8() }.and(0xff) == frame.last().u8()

    private fun parse(frame: ByteArray): ControllerMetrics? {
        val payload = frame.copyOfRange(4, frame.lastIndex)
        when (frame[3].u8()) {
            0x60 -> {
                if (payload.size >= 11) {
                    calibration = Calibration(
                        phaseCurrentBase = payload.u16le(0),
                        phaseVoltageBase = payload.u16le(2),
                        busCurrentConvert = payload.u16le(4),
                        busVoltageConvert = payload.u16le(6),
                        motorControlMode = payload[8].u8(),
                        motorTorqueMax = payload.u16le(9),
                    )
                }
                return null
            }
            0x62 -> if (payload.size < 18) return null
            else -> return null
        }
        fun signed(raw: Int) = if (raw and 0x8000 != 0) (raw and 0x3fff) - 0x4000 else raw
        val signedSpeed = signed(payload.u16le(0))
        val rpm = abs(signedSpeed.toDouble())
        val phaseSquared = payload.u32le(2)
        val fault = payload.u32le(14)
        val hasExtendedStatus = payload.size >= 24
        val flags = if (hasExtendedStatus) payload.u16le(20) else null
        val weakening = if (payload.size >= 36) signed(payload.u16le(30)) / 10.0 else null
        val braking = flags?.let { it and (1 shl 2) != 0 }
        val reversing = flags?.let { it and (1 shl 5) != 0 } ?: (signedSpeed < 0)
        val faultText = decodeFaults(fault)
        val voltageDivisor = calibration?.busVoltageConvert?.takeIf { it > 0 } ?: 100
        val currentDivisor = calibration?.busCurrentConvert?.takeIf { it > 0 } ?: 50
        val voltage = payload.u16le(6) / voltageDivisor.toDouble()
        val current = signed(payload.u16le(8)) / currentDivisor.toDouble()
        return ControllerMetrics(
            busVoltageV = voltage, busCurrentA = current, powerW = voltage * current, motorRpm = rpm,
            phaseCurrentSingleA = calibration?.phaseCurrentBase?.takeIf { it > 0 }
                ?.let { sqrt(phaseSquared.toDouble()) * it / 1024.0 },
            mosTemperatureC = payload.u16le(10).toDouble(), motorTemperatureC = payload.u16le(12).toDouble(),
            throttleVoltageV = if (hasExtendedStatus) payload.u16le(18) / 100.0 else null,
            gearText = payload.getOrNull(23)?.u8()?.and(0x0f)?.let { mapOf(1 to "ECO", 2 to "NORMAL", 3 to "SPORT")[it] ?: it.toString() }.orEmpty(),
            directionText = if (reversing) "倒车" else if (rpm > 0) "前进" else "停止",
            runtimeStateText = if (faultText.isNotBlank()) "故障" else if (braking == true) "制动" else if (reversing) "倒车" else if (rpm > 0) "运行" else "待机",
            braking = braking, cruiseEnabled = flags?.let { it and (1 shl 1) != 0 },
            sideStandActive = flags?.let { it and ((1 shl 10) or (1 shl 12)) != 0 },
            charging = flags?.let { it and (1 shl 11) != 0 }, powerRecoveryActive = flags?.let { it and 1 != 0 },
            weakeningCurrentA = weakening, fieldWeakening = weakening?.let { abs(it) > 0.05 },
            rawFaultCode = if (fault == 0L) "" else "0x${fault.toString(16).uppercase().padStart(8, '0')}",
            faultText = faultText, lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun decodeFaults(code: Long): String = FAULTS.filter { (bits, _) -> bits.any { code and (1L shl it) != 0L } }
        .joinToString("、") { it.second }

    companion object {
        private val FAULTS = listOf(
            listOf(0,1,2) to "电流采样电路故障", listOf(3) to "EEPROM 中 GUI 参数故障", listOf(4) to "MOSFET 故障",
            listOf(5) to "电机缺相", listOf(6) to "FOC 运行软件故障", listOf(7) to "FOC 引导软件故障",
            listOf(8) to "EEPROM 故障", listOf(9) to "控制器过流", listOf(10) to "HALL 故障", listOf(11) to "GMR 故障",
            listOf(12) to "电机启动失败", listOf(13) to "电机堵转", listOf(14) to "油门故障", listOf(15) to "电机过温保护",
            listOf(16) to "控制器过温保护", listOf(17) to "控制器过压", listOf(18,23,24) to "控制器欠压",
            listOf(19) to "控制器 +15V 故障", listOf(20) to "刹车故障", listOf(21) to "电机失速", listOf(22) to "电机过载",
            listOf(25) to "电机自学习故障", listOf(26) to "电机编码器故障",
        )
    }

    private data class Calibration(
        val phaseCurrentBase: Int,
        val phaseVoltageBase: Int,
        val busCurrentConvert: Int,
        val busVoltageConvert: Int,
        val motorControlMode: Int,
        val motorTorqueMax: Int,
    )
}

private fun Byte.u8() = toInt() and 0xff
private fun ByteArray.u32le(offset: Int): Long = (u16le(offset).toLong() or (u16le(offset + 2).toLong() shl 16)) and 0xffffffffL
