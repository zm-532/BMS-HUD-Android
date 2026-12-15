package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs

internal class AusiControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.AUSI
    override val pollIntervalMs = 1_000L
    private val pending = ArrayList<Byte>()
    private val message = ArrayList<Byte>()
    private var expectedSequence = 0
    private var heartbeatSequence = 0

    override fun reset() { pending.clear(); message.clear(); expectedSequence = 0; heartbeatSequence = 0 }
    override fun initialCommands() = buildOuterFrames(byteArrayOf(0x01, 0x1f, 0x01, 0x41, 0x55, 0x02, 0x00, 0x07))
    override fun nextCommand(): ByteArray {
        val current = heartbeatSequence and 0xff
        val previous = if (current == 0) 0 else current - 1
        heartbeatSequence = (heartbeatSequence + 1) and 0xff
        return buildOuterFrames(byteArrayOf(0x01, 0x01, current.toByte(), previous.toByte(), 0, 0, 0, 0)).first()
    }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val output = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val start = pending.indexOfFirst { it.toInt() and 0xff == 0xaa }
            if (start < 0) { pending.clear(); break }
            repeat(start) { pending.removeAt(0) }
            if (pending.size < 2) break
            val length = (pending[1].toInt() and 0xff) + 2
            if (length !in 6..24) { pending.removeAt(0); continue }
            if (pending.size < length) break
            val frame = ByteArray(length) { pending[it] }
            if (valid(frame)) { output += ControllerFrameResult(frame, consume(frame)); repeat(length) { pending.removeAt(0) } }
            else pending.removeAt(0)
        }
        return output
    }

    private fun valid(frame: ByteArray): Boolean {
        if (frame.size !in 6..24 || frame[0].toInt() and 0xff != 0xaa || frame.size != (frame[1].toInt() and 0xff) + 2) return false
        val crc = crc16(frame, 1, frame.size - 2)
        return frame[frame.lastIndex - 1].toInt() and 0xff == crc and 0xff && frame.last().toInt() and 0xff == crc ushr 8
    }

    private fun consume(frame: ByteArray): ControllerMetrics? {
        val sequence = frame[2].toInt() and 0xff
        if (sequence == 0) { message.clear(); message.addAll(frame.copyOfRange(4, frame.size - 2).toList()); expectedSequence = 1 }
        else if (sequence == expectedSequence) { message.addAll(frame.copyOfRange(4, frame.size - 2).toList()); expectedSequence = (expectedSequence + 1) and 0xff }
        else return null
        if (frame[3].toInt() and 0x02 != 0) return null
        val bytes = message.toByteArray()
        message.clear(); expectedSequence = 0
        if (bytes.size < 44 || bytes[1].toInt() and 0xff != 1) return null
        val fault = bytes.u32leAusi(4)
        val runState = bytes.u32leAusi(24)
        val chipIo = bytes.u32leAusi(28)
        val signedRpm = bytes.u16le(12) - 20000
        val currentValid = chipIo ushr 22 and 1L != 0L
        val decodedCurrent = bytes.u16le(10) * 0.1 - 1500
        val decodedPhase = bytes.u16le(14) * 0.1 - 3000
        val decodedWeakening = bytes.u16le(16) * 0.1 - 3000
        val current = decodedCurrent.takeIf { currentValid }
        val phase = decodedPhase.takeIf { currentValid }
        val weakening = decodedWeakening.takeIf { currentValid }
        val faultText = FAULTS.filterIndexed { bit, _ -> fault ushr bit and 1L != 0L }.joinToString("、")
        val low = runState.toInt() and 0xffff
        val high = (runState ushr 16).toInt()
        val gearCode = low and 0x0f
        val braking = low and (1 shl 7) != 0
        val reversing = gearCode == 6 || signedRpm < 0
        val selfLearning = gearCode == 10 || low ushr 12 and 0x0f > 0
        val runtime = when {
            faultText.isNotBlank() -> "故障"
            low and (1 shl 4) != 0 -> "关机"
            selfLearning -> "自学习"
            braking -> "制动"
            SPECIAL_STATES.containsKey(gearCode) -> SPECIAL_STATES.getValue(gearCode)
            signedRpm != 0 -> "运行"
            else -> "待机"
        }
        val voltage = bytes.u16le(8) * 0.1
        return ControllerMetrics(
            busVoltageV = voltage, busCurrentA = current, powerW = current?.let { voltage * it }, motorRpm = abs(signedRpm.toDouble()),
            phaseCurrentSingleA = phase, weakeningCurrentA = weakening, fieldWeakening = weakening?.let { abs(it) > 0.05 },
            currentDataValid = currentValid, decodedBusCurrentA = decodedCurrent, decodedPhaseCurrentA = decodedPhase,
            decodedWeakeningCurrentA = decodedWeakening,
            mosTemperatureC = bytes.u16le(18) * 0.1 - 60, motorTemperatureC = bytes.u16le(20) * 0.1 - 60,
            throttleVoltageV = bytes.u16le(22) * 0.01, controllerSupplyVoltageV = bytes.i16le(36) * 0.01,
            gearText = GEAR_TEXT.getOrNull(gearCode) ?: gearCode.toString(), directionText = if (reversing) "倒车" else if (signedRpm != 0) "前进" else "停止",
            runtimeStateText = runtime, braking = braking, tcsEnabled = high and (1 shl 3) != 0, selfLearning = selfLearning,
            motorEnabled = low and (1 shl 4) == 0, sideStandActive = high and (1 shl 1) != 0,
            charging = high and (1 shl 2) != 0, cruiseEnabled = high and (1 shl 10) != 0,
            powerRecoveryActive = high and 1 != 0,
            rawFaultCode = if (fault == 0L) "" else "0x${fault.toString(16).uppercase().padStart(8, '0')}",
            faultText = faultText, lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun buildOuterFrames(payload: ByteArray): List<ByteArray> = payload.asList().chunked(18).mapIndexed { index, part ->
        val frame = ByteArray(part.size + 6)
        frame[0] = 0xaa.toByte(); frame[1] = (part.size + 4).toByte(); frame[2] = index.toByte()
        frame[3] = if ((index + 1) * 18 < payload.size) 0x33 else 0x31
        part.forEachIndexed { offset, byte -> frame[4 + offset] = byte }
        val crc = crc16(frame, 1, frame.size - 2)
        frame[frame.lastIndex - 1] = crc.toByte(); frame[frame.lastIndex] = (crc ushr 8).toByte(); frame
    }

    private fun crc16(bytes: ByteArray, start: Int, end: Int): Int {
        var crc = 0xffff
        for (index in start until end) { crc = crc xor (bytes[index].toInt() and 0xff); repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1 } }
        return crc and 0xffff
    }

    companion object {
        private val GEAR_TEXT = listOf("P", "N", "1", "2", "3", "S", "R")
        private val SPECIAL_STATES = mapOf(7 to "应急模式", 8 to "坡道驻车", 9 to "防盗", 10 to "自学习", 11 to "校准", 12 to "诊断", 15 to "档位错误")
        private val FAULTS = listOf("软件故障", "FOC 超时", "故障#2", "过压保护", "欠压保护", "母线电流传感器故障", "母线过流保护", "V相电流传感器故障", "W相电流传感器故障", "相线断路故障", "相线短路故障", "相线过流故障", "刹车故障", "MOS温度传感器故障", "MOS过温保护", "电机霍尔故障", "电机过温停机", "电机温度过温保护", "油门故障", "堵转保护", "控制器5V电源异常", "控制器15V电源异常", "控制器MOS异常", "学习故障", "角度故障", "风扇故障", "故障#26", "故障#27", "故障#28", "故障#29", "故障#30", "故障#31")
    }
}

private fun ByteArray.u32leAusi(offset: Int): Long = (u16le(offset).toLong() or (u16le(offset + 2).toLong() shl 16)) and 0xffffffffL
