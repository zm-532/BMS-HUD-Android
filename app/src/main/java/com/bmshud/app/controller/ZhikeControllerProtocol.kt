package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs

internal class ZhikeControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.ZHIKE
    override val pollIntervalMs = 500L
    override fun initialCommands() = listOf(hexBytes("0102"))
    override fun nextCommand() = hexBytes("AA13FF01AA130001")
    private val pending = ArrayList<Byte>()

    override fun reset() = pending.clear()

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val output = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val start = pending.indexOfFirst { it.toInt() and 0xff == 0xaa }
            if (start < 0) { pending.clear(); break }
            repeat(start) { pending.removeAt(0) }
            if (pending.size < 2) break
            if (pending[1].toInt() and 0xff != 0x13) { pending.removeAt(0); continue }
            if (pending.size >= 4 && pending[2].toInt() and 0xff == 0 && pending[3].toInt() and 0xff == 1) {
                repeat(4) { pending.removeAt(0) }; continue
            }
            if (pending.size < FRAME_LENGTH) break
            val frame = ByteArray(FRAME_LENGTH) { pending[it] }
            if (valid(frame)) { output += ControllerFrameResult(frame, parse(frame)); repeat(FRAME_LENGTH) { pending.removeAt(0) } }
            else pending.removeAt(0)
        }
        return output
    }

    private fun valid(frame: ByteArray): Boolean {
        if (frame.size != FRAME_LENGTH || frame[0].toInt() and 0xff != 0xaa || frame[1].toInt() and 0xff != 0x13) return false
        var sum = 0
        for (offset in 3 until frame.size - 1 step 2) sum = (sum + frame.u16le(offset)) and 0xffff
        return sum == 0xffff
    }

    private fun parse(frame: ByteArray): ControllerMetrics {
        fun word(index: Int) = frame.u16le(3 + index * 2)
        fun signed(index: Int) = frame.i16le(3 + index * 2)
        val hardware = word(29)
        val versionWord = word(30)
        val firmware = versionWord and 0xff
        val rpmScale = if (firmware >= 27) 1.0 else 5.46
        val voltageScale = if (firmware >= 27) 10.0 else if ((hardware % 1000) / 100 == 6) 218.453 else 273.0666667
        val rpm = abs(signed(6) / rpmScale)
        val systemMode = word(20)
        val userCommand = word(21)
        val fault = word(22)
        val newStatus = firmware in 26..99
        val reversing = if (newStatus) userCommand and (1 shl 2) != 0 else userCommand ushr 8 == 2
        val braking = userCommand and (1 shl 3) != 0
        val learning = systemMode and 0xff == 6
        val faultText = FAULTS.filterIndexed { bit, _ -> fault and (1 shl bit) != 0 }.joinToString("、")
        val gear = if (newStatus) mapOf(0 to "L", 1 to "M", 2 to "H", 3 to "S", 15 to "A")[systemMode ushr 8 and 0x0f].orEmpty()
        else if (userCommand ushr 8 == 1) mapOf(1 to "H", 2 to "L")[userCommand ushr 4 and 3] ?: "M" else ""
        val runtime = when {
            faultText.isNotBlank() -> "故障"
            learning -> "自学习"
            userCommand and 1 != 0 -> "防盗锁定"
            braking -> "制动"
            newStatus && userCommand and (1 shl 7) != 0 -> "驻车"
            reversing -> "倒车"
            rpm > 0 -> "运行"
            else -> "待机"
        }
        val voltage = word(8) / voltageScale
        val current = signed(9).toDouble()
        return ControllerMetrics(
            busVoltageV = voltage, busCurrentA = current, powerW = voltage * current, motorRpm = rpm,
            throttleVoltageV = word(2) / 2450.0, controllerTemperatureC = signed(18) / 100.0,
            motorTemperatureC = signed(12) / 100.0, gearText = gear,
            directionText = if (reversing) "倒车" else if (rpm > 0) "前进" else "停止", runtimeStateText = runtime,
            braking = braking, tcsEnabled = if (newStatus) userCommand and (1 shl 10) != 0 else null,
            selfLearning = learning, theftProtectionEnabled = userCommand and 1 != 0,
            parked = if (newStatus) userCommand and (1 shl 7) != 0 else null,
            pGearProtectionActive = if (newStatus) userCommand and (1 shl 5) != 0 else null,
            sideStandActive = if (newStatus) userCommand and (1 shl 4) != 0 else null,
            cruiseEnabled = if (newStatus) userCommand and (1 shl 6) != 0 else null,
            powerRecoveryActive = if (newStatus) userCommand and (1 shl 8) != 0 else null,
            rawFaultCode = if (fault == 0) "" else "0x${fault.toString(16).uppercase().padStart(4, '0')}",
            faultText = faultText, lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    companion object {
        private const val FRAME_LENGTH = 67
        private val FAULTS = listOf("过流保护", "母线过压", "母线欠压", "过温", "电机过温", "12V欠压", "12V过压", "传感器故障1", "传感器故障2", "霍尔故障", "电流过大", "堵转保护", "5V欠压", "5V过压", "保留故障", "转把故障")
    }
}
