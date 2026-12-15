package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile

internal class DataiControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.DATAI
    override val pollIntervalMs = 200L
    private val pending = ArrayList<Byte>()
    private var pendingCommand: ByteArray? = null

    override fun reset() { pending.clear(); pendingCommand = null }
    override fun nextCommand(): ByteArray = pendingCommand.also { pendingCommand = null }
        ?: withChecksum(byteArrayOf(5, 1, 1, 0, 0, 0))

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val output = mutableListOf<ControllerFrameResult>()
        while (pending.size >= 2) {
            val start = (0 until pending.lastIndex).firstOrNull {
                pending[it].toInt() and 0xff == 1 && pending[it + 1].toInt() and 0xff == 5
            }
            if (start == null) { pending.clear(); break }
            repeat(start) { pending.removeAt(0) }
            if (pending.size < 6) break
            val length = (pending[5].toInt() and 0xff) + 7
            if (length !in 7..207) { pending.removeAt(0); continue }
            if (pending.size < length) break
            val frame = ByteArray(length) { pending[it] }
            if (valid(frame)) {
                output += ControllerFrameResult(frame, parse(frame))
                repeat(length) { pending.removeAt(0) }
            } else pending.removeAt(0)
        }
        return output
    }

    private fun valid(frame: ByteArray): Boolean = frame.size >= 7 && frame[0].toInt() and 0xff == 1 &&
        frame[1].toInt() and 0xff == 5 && frame.size == (frame[5].toInt() and 0xff) + 7 &&
        frame.dropLast(1).sumOf { it.toInt() and 0xff }.and(0xff) == frame.last().toInt() and 0xff

    private fun parse(frame: ByteArray): ControllerMetrics? {
        if (frame[2].toInt() and 0xff == 3 && frame[5].toInt() and 0xff >= 4) {
            val error = frame.u32leDatai(6)
            if (error == 0x45000100L || error == 0x45000200L) pendingCommand = unlock(frame[3].toInt() and 0xff)
            return null
        }
        if (frame[2].toInt() and 0xff != 2 || frame[3].toInt() != 0 || frame[4].toInt() != 0 ||
            frame[5].toInt() and 0xff < 28
        ) return null
        val p = frame.copyOfRange(6, frame.lastIndex)
        val fault1 = p.u32leDatai(12); val fault2 = p.u32leDatai(16)
        val state1 = p.u32leDatai(20); val state2 = p.u32leDatai(24)
        fun bit(value: Long, index: Int) = value and (1L shl index) != 0L
        val voltage = p.u16le(2) / 10.0; val current = p.i16le(4) / 10.0
        val rpm = (state2 and 0xffff).toDouble(); val reversing = bit(state1, 4)
        val faults = buildList {
            if (bit(fault1, 0)) add("硬件过流故障"); if (bit(fault1, 1)) add("软件过流故障")
            if (bit(fault1, 20)) add("电机过热故障"); if (bit(fault1, 21)) add("控制器过热故障")
            if (bit(fault1, 24)) add("过压故障"); if (bit(fault1, 25)) add("低压故障")
            if (bit(fault1, 28)) add("过载故障"); if (bit(fault1, 29)) add("驱动故障")
            if (bit(fault2, 20)) add("欠压故障"); if (bit(fault2, 21)) add("电机堵转")
        }.joinToString("、")
        val gear = when {
            reversing -> "R"; bit(state1, 14) -> "A"
            else -> ((state1 ushr 10) and 15).toInt().takeIf { it in 1..4 }?.toString() ?: "P"
        }
        return ControllerMetrics(
            controllerSpeedKmh = p.i16le(0).toDouble(), busVoltageV = voltage, busCurrentA = current,
            powerW = voltage * current, phaseCurrentSingleA = p.i16le(6) / 10.0,
            motorTemperatureC = p.i16le(8) / 10.0, mosTemperatureC = p.i16le(10) / 10.0,
            motorRpm = rpm, throttlePercent = (state2 ushr 16).toDouble().coerceIn(0.0, 100.0),
            gearText = gear, directionText = if (reversing) "倒车" else if (rpm == 0.0) "停止" else "前进",
            runtimeStateText = when { bit(state1,31)->"充电"; bit(state1,15)||bit(state1,17)||bit(state1,18)->"驻车"; bit(state1,2)->"制动"; bit(state1,16)->"就绪"; else->"待机" },
            motorEnabled = bit(state1,16), braking = bit(state1,2), tcsEnabled = bit(state1,0),
            parked = bit(state1,15)||bit(state1,17)||bit(state1,18), seatOccupied = bit(state1,19),
            sideStandActive = bit(state1,20), hdcEnabled = bit(state1,21), theftProtectionEnabled = bit(state1,9),
            powerRecoveryActive = bit(state1,6), cruiseEnabled = bit(state1,7), charging = bit(state1,31),
            rawFaultCode = if (fault1 == 0L && fault2 == 0L) "" else "F1 0x${fault1.toString(16).uppercase().padStart(8,'0')} / F2 0x${fault2.toString(16).uppercase().padStart(8,'0')}",
            faultText = faults, lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun unlock(category: Int): ByteArray = withChecksum(byteArrayOf(
        5, 1, (if (category in listOf(1, 2, 4)) 8 else 6).toByte(), category.toByte(), 0, 4,
        0xaa.toByte(), 0x55, 0xaa.toByte(), 0x50,
    ))
    private fun withChecksum(body: ByteArray) = body + byteArrayOf(body.sumOf { it.toInt() and 0xff }.and(0xff).toByte())
}

private fun ByteArray.u32leDatai(offset: Int): Long =
    (u16le(offset).toLong() or (u16le(offset + 2).toLong() shl 16)) and 0xffffffffL
