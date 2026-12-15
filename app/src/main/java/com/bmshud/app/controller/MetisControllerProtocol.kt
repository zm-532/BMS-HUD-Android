package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile

internal class MetisControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.METIS
    override val pollIntervalMs = 1_000L
    private val pending = ArrayList<Byte>()

    override fun reset() = pending.clear()

    override fun nextCommand(): ByteArray = buildFrame(0x01, 0x00, REALTIME_IDS.map(Int::toByte).toByteArray())

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val results = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val start = (0 until pending.lastIndex).firstOrNull {
                pending[it].toInt() and 0xff == 0x3f && pending[it + 1].toInt() and 0xff == 0x3f
            }
            if (start == null) {
                val keepHeader = pending.last().toInt() and 0xff == 0x3f
                pending.clear()
                if (keepHeader) pending += 0x3f
                break
            }
            if (start > 0) repeat(start) { pending.removeAt(0) }
            if (pending.size < 6) break
            val payloadLength = ((pending[4].toInt() and 0xff) shl 8) or (pending[5].toInt() and 0xff)
            val frameLength = payloadLength + 10
            if (frameLength !in 10..512) {
                pending.removeAt(0)
                continue
            }
            if (pending.size < frameLength) break
            val frame = ByteArray(frameLength) { pending[it] }
            val parsed = parse(frame)
            if (parsed != null) {
                results += ControllerFrameResult(frame, parsed)
                repeat(frameLength) { pending.removeAt(0) }
            } else {
                pending.removeAt(0)
            }
        }
        return results
    }

    private fun parse(bytes: ByteArray): ControllerMetrics? {
        if (bytes.size < 10 || bytes[0].toInt() and 0xff != 0x3f || bytes[1].toInt() and 0xff != 0x3f ||
            bytes[bytes.lastIndex - 1].toInt() and 0xff != 0x3e || bytes.last().toInt() and 0xff != 0x3e
        ) return null
        val payloadLength = bytes.u16be(4)
        if (bytes.size != payloadLength + 10 || bytes[2].toInt() and 0xff != 0x81 || bytes[3].toInt() and 0xff != 0x00) return null
        val crcOffset = 6 + payloadLength
        if (crc16CcittFalse(bytes, 0, crcOffset) != bytes.u16be(crcOffset)) return null
        val values = linkedMapOf<Int, Long>()
        var offset = 6
        while (offset < crcOffset) {
            if (offset + 2 > crcOffset) return null
            val id = bytes[offset].toInt() and 0xff
            val length = bytes[offset + 1].toInt() and 0xff
            val end = offset + 2 + length
            if (end > crcOffset) return null
            var numeric = 0L
            for (index in offset + 2 until end) numeric = numeric * 256 + (bytes[index].toInt() and 0xff)
            values[id] = numeric
            offset = end
        }
        if (values.keys.none { it in REALTIME_IDS }) return null
        fun raw(id: Int): Long? = values[id]
        val voltage = raw(0x81)?.times(0.5)
        val current = raw(0x7e)?.div(16.0)
        val status = raw(0xaf)?.toInt()
        val faults = listOf(0x73, 0x6f, 0x70, 0x71, 0x72).mapNotNull { id ->
            raw(id)?.takeIf { it != 0L }?.let { "$id:${it.toString(16).uppercase()}" }
        }
        return ControllerMetrics(
            busVoltageV = voltage,
            busCurrentA = current,
            powerW = if (voltage != null && current != null) voltage * current else null,
            motorRpm = raw(0x7d)?.toDouble(),
            phaseCurrentSingleA = raw(0x80)?.div(16.0),
            controllerTemperatureC = raw(0x7c)?.minus(50)?.toDouble(),
            motorTemperatureC = raw(0x7a)?.minus(50)?.toDouble(),
            throttleVoltageV = raw(0x79)?.times(0.02),
            gearText = raw(0x7f)?.let { GEAR_LABELS[it.toInt()] ?: it.toString() }.orEmpty(),
            braking = status?.let { it and (1 shl 3) != 0 },
            tcsEnabled = status?.let { it and (1 shl 13) != 0 },
            rawFaultCode = faults.joinToString(" "),
            faultText = if (faults.isEmpty()) "" else "控制器故障",
            lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun buildFrame(code: Int, module: Int, payload: ByteArray): ByteArray {
        val frame = ByteArray(payload.size + 10)
        frame[0] = 0x3f
        frame[1] = 0x3f
        frame[2] = code.toByte()
        frame[3] = module.toByte()
        frame[4] = (payload.size ushr 8).toByte()
        frame[5] = payload.size.toByte()
        payload.copyInto(frame, 6)
        val crc = crc16CcittFalse(frame, 0, 6 + payload.size)
        frame[6 + payload.size] = (crc ushr 8).toByte()
        frame[7 + payload.size] = crc.toByte()
        frame[8 + payload.size] = 0x3e
        frame[9 + payload.size] = 0x3e
        return frame
    }

    companion object {
        private val REALTIME_IDS = listOf(0x73, 0x7d, 0x7f, 0x81, 0x7e, 0x79, 0x80, 0x7c, 0x7a, 0x6f, 0x70, 0x71, 0x72, 0x3d, 0xaf)
        private val GEAR_LABELS = mapOf(0 to "P", 10 to "R", 9 to "A", 8 to "C", 7 to "H", 6 to "F")
    }
}
