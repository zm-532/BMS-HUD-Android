package com.bmshud.app.protocol

import com.bmshud.app.model.BmsProfile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtendedBmsProtocolTest {
    @Test
    fun baolianParsesAggregateFrameAcrossNotifications() {
        val data = mutableListOf(1, 2, 3)
        fun ascii(value: String) { data += value.length; data += value.encodeToByteArray().map { it.u8() } }
        fun u16(value: Int) { data += value and 0xff; data += value ushr 8 and 0xff }
        ascii("P"); ascii("BMS"); ascii("SN")
        u16(12); u16(5000); u16(6000); u16(0)
        data += 1; u16(20); u16(3300); u16(3200); data += listOf(0, 0, 0, 0)
        data += 2; u16(250); u16(260)
        data += 3; u16(3600); u16(3610); u16(3590)
        u16(7234); u16(1234); u16(825); u16(990)
        u16(3610); data += 2; u16(3590); data += 1; u16(20); u16(250); data += 1; u16(240); data += 0
        repeat(12) { data += 0 }
        val body = byteArrayOf(0x3a, 0x7e, 0x01, 0x00, 0x50, data.size.toByte()) + data.map(Int::toByte)
        val frame = body + body.sumOf { it.u8() }.and(0xff).toByte()

        val engine = ProtocolEngine(BmsProfile.BAOLIAN)
        assertTrue(engine.pushNotification(frame.copyOfRange(0, 5)).isEmpty())
        val metrics = engine.pushNotification(frame.copyOfRange(5, frame.size)).single().metrics
        assertEquals(72.34, metrics.voltageV!!, 0.001)
        assertEquals(12.34, metrics.currentA!!, 0.001)
        assertEquals(82.5, metrics.soc!!, 0.001)
        assertEquals(60.0, metrics.capacityAh!!, 0.001)
        assertEquals(49.5, metrics.remainingAh!!, 0.001)
        assertEquals(listOf(3.6, 3.61, 3.59), metrics.cells)
        assertEquals(listOf(0x50, 0x1e, 0x1f, 0x20), engine.pollCommands().map { it[4].u8() })

        val responseFrame = frame.copyOf()
        responseFrame[0] = 0x3b
        responseFrame[responseFrame.lastIndex] = checksum8(responseFrame, responseFrame.lastIndex).toByte()
        val responseMetrics = ProtocolEngine(BmsProfile.BAOLIAN)
            .pushNotification(responseFrame).single().metrics
        assertEquals(72.34, responseMetrics.voltageV!!, 0.001)
        assertTrue(BaolianProtocol.hasSupportedHeader(responseFrame))
    }

    @Test
    fun huajiyuanLjaAuthenticatesPollsAndParsesRealtime() {
        val protocol = HuajiyuanProtocol("LJA-TEST")
        assertArrayEquals(ByteArray(17) { 0xff.toByte() }, protocol.bootstrapCommand())
        assertArrayEquals(hex("7D 00 08 01 03 04 00 00 19 85 30 0D"), protocol.commands().first())
        val payload = ByteArray(50)
        payload.putU16BE(0, 16); payload.putU16BE(4, 2); payload.putU16BE(6, 5120)
        payload.putU16BE(8, 0xfb2e); payload.putU16BE(10, 250); payload.putU16BE(12, 350)
        payload.putU16BE(14, 360); payload.putU16BE(16, 240); payload.putU16BE(18, 4123)
        payload.putU16BE(20, 4010); payload.putU16BE(22, 825); payload.putU16BE(24, 980)
        payload.putU32BE(26, 123); payload.putU32BE(30, 5000); payload.putU32BE(34, 6000)
        val body = byteArrayOf(0x01, 0x03, payload.size.toByte()) + payload
        val crc = crc16(body)
        val frame = byteArrayOf(0x7d, 0x00, (body.size + 2).toByte()) + body +
            byteArrayOf(crc.toByte(), (crc ushr 8).toByte(), 0x0d)

        assertTrue(protocol.push(frame.copyOfRange(0, 9)).isEmpty())
        val metrics = protocol.push(frame.copyOfRange(9, frame.size)).single().parsed!!.metrics
        assertEquals(16, metrics.seriesCount)
        assertEquals(51.2, metrics.voltageV!!, 0.001)
        assertEquals(-12.34, metrics.currentA!!, 0.001)
        assertEquals(82.5, metrics.soc!!, 0.001)
        assertEquals(35.0, metrics.mosTemperatureC!!, 0.001)
    }

    @Test
    fun tiannengProbesAddressThenLocksRealtimeAndCapacityPolling() {
        val protocol = TiannengProtocol()
        assertEquals(listOf(1, 0xfe), protocol.commands().map { it[0].u8() })
        val realtime = ByteArray(96)
        realtime.putU16BE(0, 0x000c); realtime.putU16BE(2, 0xfb2e)
        realtime.putU16BE(4, 82); realtime.putU16BE(6, 98); realtime.putU16BE(14, 5120)
        realtime.putU16BE(16, 16); realtime.putU16BE(18, 3)
        repeat(16) { realtime.putU16BE(20 + it * 2, 3200 + it) }
        realtime.putU16BE(60, 2981); realtime.putU16BE(62, 2991); realtime.putU16BE(64, 3001)
        val frame = tiannengResponse(1, 0x0095, 0x0030, realtime)
        assertTrue(protocol.push(frame.copyOfRange(0, 19)).isEmpty())
        val metrics = protocol.push(frame.copyOfRange(19, frame.size)).single().parsed!!.metrics
        assertEquals(51.2, metrics.voltageV!!, 0.001)
        assertEquals(12.34, metrics.currentA!!, 0.001)
        assertEquals(82.0, metrics.soc!!, 0.001)
        assertEquals(16, metrics.cells.size)
        val commands = protocol.commands()
        assertEquals(listOf(1, 1), commands.map { it[0].u8() })
        assertEquals(listOf(0x0095, 0x0039), commands.map { (it[2].u8() shl 8) or it[3].u8() })
        assertNotNull(protocol.parse(tiannengResponse(1, 0x0039, 0x0004, byteArrayOf(0x13, 0x88.toByte(), 0x17, 0x70, 0x16, 0xa8.toByte(), 0x00, 0x7b))))
    }

    private fun tiannengResponse(address: Int, register: Int, count: Int, data: ByteArray): ByteArray {
        val body = byteArrayOf(address.toByte(), 0x03, (register ushr 8).toByte(), register.toByte(), (count ushr 8).toByte(), count.toByte(), 0, 0, 0, 0, data.size.toByte()) + data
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

    private fun ByteArray.putU16BE(offset: Int, value: Int) {
        this[offset] = (value ushr 8).toByte(); this[offset + 1] = value.toByte()
    }

    private fun ByteArray.putU32BE(offset: Int, value: Long) {
        repeat(4) { index -> this[offset + index] = (value ushr ((3 - index) * 8)).toByte() }
    }

    private fun hex(value: String): ByteArray {
        val compact = value.replace(" ", "")
        return ByteArray(compact.length / 2) { compact.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun Byte.u8() = toInt() and 0xff
}
