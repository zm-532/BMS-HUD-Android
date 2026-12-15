package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile

internal class JinghuiControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.JINGHUI
    override val pollIntervalMs = 500L
    private val pending = ArrayList<Byte>()

    override fun reset() = pending.clear()

    override fun nextCommand(): ByteArray = appendCrc(byteArrayOf(0x04, 0x03, 0xa1.toByte(), 0x00, 0x00, 0x07))

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val output = mutableListOf<ControllerFrameResult>()
        while (pending.size >= 5) {
            val length = frameLength(0)
            if (length == null) break
            if (length !in 5..260) {
                pending.removeAt(0)
                continue
            }
            if (pending.size < length) {
                val later = (1 until pending.size - 4).firstOrNull { offset ->
                    val candidateLength = frameLength(offset) ?: return@firstOrNull false
                    candidateLength in 5..260 && pending.size - offset >= candidateLength &&
                        valid(ByteArray(candidateLength) { pending[offset + it] })
                }
                if (later != null) {
                    repeat(later) { pending.removeAt(0) }
                    continue
                }
                break
            }
            val frame = ByteArray(length) { pending[it] }
            if (valid(frame)) {
                output += ControllerFrameResult(frame, parse(frame))
                repeat(length) { pending.removeAt(0) }
            } else {
                pending.removeAt(0)
            }
        }
        return output
    }

    private fun parse(frame: ByteArray): ControllerMetrics? {
        if (frame.size != 19 || frame[0].u8() != 0x04 || frame[1].u8() != 0x03 || frame[2].u8() != 14) return null
        val status = frame.u16be(3)
        val rpm = frame.i16be(5).toDouble()
        val voltage = frame.u16be(7) / 10.0
        val current = frame.i16be(9) / 10.0
        val braking = status and 0x0002 != 0
        val cruise = status and 0x0010 != 0
        val theft = status and 0x0004 != 0
        val stalled = status and 0x0008 != 0
        val faults = FAULTS.mapNotNull { (bit, label) -> label.takeIf { status and (1 shl bit) != 0 } }
        return ControllerMetrics(
            busVoltageV = voltage,
            busCurrentA = current,
            powerW = voltage * current,
            motorRpm = rpm,
            phaseCurrentSingleA = frame.i16be(11) / 10.0,
            mosTemperatureC = frame.i16be(13).toDouble(),
            motorTemperatureC = frame.i16be(15).toDouble(),
            directionText = if (rpm < 0) "倒车" else if (rpm > 0) "前进" else "停止",
            runtimeStateText = when {
                stalled -> "堵转"
                braking -> "制动"
                theft -> "防盗"
                rpm == 0.0 -> "待机"
                else -> "运行"
            },
            motorEnabled = rpm != 0.0,
            braking = braking,
            cruiseEnabled = cruise,
            theftProtectionEnabled = theft,
            rawFaultCode = if (faults.isEmpty()) "" else "0x${status.toString(16).uppercase().padStart(4, '0')}",
            faultText = faults.joinToString("、"),
            lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun frameLength(offset: Int): Int? {
        if (pending.size - offset < 2) return null
        if (pending[offset].u8() != 0x04) return -1
        val function = pending[offset + 1].u8()
        if (function and 0x80 != 0) return 5
        if (function != 0x03) return -1
        if (pending.size - offset < 3) return null
        return pending[offset + 2].u8() + 5
    }

    private fun valid(frame: ByteArray): Boolean = frame.size >= 5 && crc16(frame) == 0

    private fun appendCrc(body: ByteArray): ByteArray {
        val crc = crc16(body)
        return body + byteArrayOf(crc.toByte(), (crc ushr 8).toByte())
    }

    private fun crc16(bytes: ByteArray): Int {
        var crc = 0xffff
        bytes.forEach { byte ->
            crc = crc xor byte.u8()
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1 }
        }
        return crc and 0xffff
    }

    private fun Byte.u8(): Int = toInt() and 0xff

    companion object {
        private val FAULTS = listOf(
            15 to "霍尔故障",
            14 to "转把故障",
            13 to "刹车故障",
            12 to "过压故障",
            11 to "MOSFET 故障",
            10 to "过流故障",
            9 to "控制器故障",
            8 to "过温故障",
            7 to "缺相故障",
            3 to "堵转",
            0 to "欠压",
        )
    }
}
