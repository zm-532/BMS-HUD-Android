package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.model.BmsProfile
import com.bmshud.app.model.merge
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolEngineTest {
    @Test
    fun `ANT backup channels only poll V2 and default keeps legacy probing`() {
        val query = byteArrayOf(0x7e, 0xa1.toByte(), 0x01, 0x00, 0x00, 0xbe.toByte(), 0x18, 0x55, 0xaa.toByte(), 0x55)
        val default = ProtocolEngine(BmsProfile.ANT)
        assertEquals(2, default.pollCommands().size)
        assertArrayEquals(query, default.pollCommands().first())
        assertArrayEquals(byteArrayOf(0xdb.toByte(), 0xdb.toByte(), 0, 0, 0, 0), default.pollCommands().last())

        val backup = ProtocolEngine(BmsProfile.ANT, antV2Only = true)
        assertArrayEquals(query, backup.pollCommands().single())
        backup.reset()
        assertArrayEquals(query, backup.pollCommands().single())
        assertEquals(2, default.pollCommands().size)
        assertTrue(ProtocolEngine(BmsProfile.JBD, antV2Only = true).pollCommands().isNotEmpty())
    }

    @Test
    fun `JBD discharge current is normalized to positive`() {
        val frame = buildJbdBasicFrame(rawCurrent = -1000)
        val engine = ProtocolEngine(BmsProfile.JBD)
        val parsed = engine.pushNotification(frame.copyOfRange(0, 9)) +
            engine.pushNotification(frame.copyOfRange(9, frame.size))
        val metrics = parsed.single().metrics
        assertEquals(52.0, metrics.voltageV!!, 0.001)
        assertEquals(10.0, metrics.currentA!!, 0.001)
        assertEquals(520.0, BmsMetrics().merge(metrics).powerW!!, 0.001)
    }

    @Test
    fun `JBD charge current is normalized to negative`() {
        val result = ProtocolEngine(BmsProfile.JBD).pushNotification(buildJbdBasicFrame(rawCurrent = 1000)).single()
        assertEquals(-10.0, result.metrics.currentA!!, 0.001)
    }

    @Test
    fun `JK fixed status frame survives split notifications`() {
        val frame = ByteArray(300)
        frame[0] = 0x55
        frame[1] = 0xaa.toByte()
        frame[2] = 0xeb.toByte()
        frame[3] = 0x90.toByte()
        frame[4] = 0x02
        repeat(24) { writeU16LE(frame, 6 + it * 2, 3300) }
        writeU32LE(frame, 6 + 144, 79_200)
        writeI32LE(frame, 6 + 152, -10_000)
        frame[6 + 167] = 80.toByte()
        writeU32LE(frame, 6 + 168, 84_000)
        writeU32LE(frame, 6 + 172, 105_000)
        val engine = ProtocolEngine(BmsProfile.JK)
        val frames = engine.pushNotification(frame.copyOfRange(0, 117)) +
            engine.pushNotification(frame.copyOfRange(117, frame.size))
        val metrics = frames.single().metrics
        assertEquals(79.2, metrics.voltageV!!, 0.001)
        assertEquals(10.0, metrics.currentA!!, 0.001)
        assertEquals(24, metrics.cells.size)
    }

    @Test
    fun `all protocol poll commands are available`() {
        BmsProfile.entries.forEach { profile ->
            val commands = ProtocolEngine(profile).pollCommands()
            if (profile == BmsProfile.HUAJIYUAN) {
                assertTrue("华集源需先按设备名或 GATT 通道识别 LJA/LJB/LK8625", commands.isEmpty())
                return@forEach
            }
            assertTrue("${profile.displayName} 缺少读取命令", commands.isNotEmpty())
            assertNotNull(commands.first())
        }
        assertTrue(ProtocolEngine(BmsProfile.HUAJIYUAN, "LJA-TEST").pollCommands().isNotEmpty())
    }

    @Test
    fun `Lanbao cell packs are discovered polled and merged`() {
        val engine = ProtocolEngine(BmsProfile.LANBAO)
        engine.reset()

        val staticData = ByteArray(134)
        staticData[47] = 20
        assertEquals(20, engine.pushNotification(buildLanbaoFrame(2, data = staticData)).single().metrics.seriesCount)

        val realtime = ByteArray(98)
        writeU16BE(realtime, 0, 7_949)
        writeU16BE(realtime, 43, 0x000c)
        engine.pushNotification(buildLanbaoFrame(1, data = realtime))

        var commands = engine.pollCommands()
        assertEquals(3, commands.size)
        assertEquals(listOf(3, 0, 1), commands[1].slice(13..15).map(Byte::u8))
        assertEquals(listOf(4, 0, 1), commands[2].slice(13..15).map(Byte::u8))

        engine.pushNotification(buildLanbaoFrame(3, data = byteArrayOf(10)))
        engine.pushNotification(buildLanbaoFrame(4, data = byteArrayOf(10)))
        commands = engine.pollCommands()
        assertEquals(listOf(3, 1, 20), commands[1].slice(13..15).map(Byte::u8))
        assertEquals(listOf(4, 1, 20), commands[2].slice(13..15).map(Byte::u8))

        val firstPack = ByteArray(20).also { data ->
            repeat(10) { writeU16BE(data, it * 2, 3_970 + it) }
        }
        val secondPack = ByteArray(20).also { data ->
            repeat(10) { writeU16BE(data, it * 2, 3_980 + it) }
        }
        assertEquals(10, engine.pushNotification(buildLanbaoFrame(3, 1, firstPack)).single().metrics.cells.size)
        val cells = engine.pushNotification(buildLanbaoFrame(4, 1, secondPack)).single().metrics.cells
        assertEquals(20, cells.size)
        assertEquals(3.970, cells.first(), 0.001)
        assertEquals(3.989, cells.last(), 0.001)
    }

    @Test
    fun `Lanbao error response is assembled and reports match code failure`() {
        val engine = ProtocolEngine(BmsProfile.LANBAO)
        engine.reset()

        val batch = engine.pushNotificationDetailed(buildLanbaoErrorFrame(0x12))

        assertEquals(1, batch.frames.size)
        assertNotNull(batch.frames.single().parsed)
        assertTrue(batch.parsedFrames.single().message.contains("匹配码错误"))
    }

    @Test
    fun `Lanbao commands encode numeric match code bytes`() {
        val custom = ProtocolEngine(BmsProfile.LANBAO, lanbaoMatchCode = "123456").lanbaoStaticCommand()
        assertEquals(listOf(1, 2, 3, 4, 5, 6), custom.slice(7..12).map(Byte::u8))

        val fallback = ProtocolEngine(BmsProfile.LANBAO, lanbaoMatchCode = "").lanbaoStaticCommand()
        assertEquals(List(6) { 6 }, fallback.slice(7..12).map(Byte::u8))
    }

    private fun buildJbdBasicFrame(rawCurrent: Int): ByteArray {
        val data = ByteArray(23)
        writeU16BE(data, 0, 5200)
        writeU16BE(data, 2, rawCurrent and 0xffff)
        writeU16BE(data, 4, 10_500)
        writeU16BE(data, 6, 10_500)
        data[19] = 100.toByte()
        data[20] = 0x02
        data[22] = 0
        val body = byteArrayOf(0xdd.toByte(), 0x03, 0x00, data.size.toByte()) + data
        var sum = 0
        for (index in 2 until body.size) sum = (sum + body[index].u8()) and 0xffff
        val checksum = (0x10000 - sum) and 0xffff
        return body + byteArrayOf((checksum ushr 8).toByte(), checksum.toByte(), 0x77)
    }

    private fun buildLanbaoFrame(number: Int, address: Int = 0, data: ByteArray): ByteArray {
        val payload = ByteArray(6) { 6 } + byteArrayOf(number.toByte(), address.toByte(), data.size.toByte()) + data
        val frame = byteArrayOf(
            0xfa.toByte(), 0x50, 0x28, 0xa0.toByte(), 0x15,
            (payload.size ushr 8).toByte(), payload.size.toByte(),
        ) + payload
        val crc = crc16Lanbao(frame)
        return frame + byteArrayOf((crc ushr 8).toByte(), crc.toByte(), 0xe5.toByte())
    }

    private fun buildLanbaoErrorFrame(errorCode: Int): ByteArray {
        val payload = ByteArray(6) { 6 } + byteArrayOf(errorCode.toByte())
        val frame = byteArrayOf(
            0xfa.toByte(), 0x50, 0xa0.toByte(), 0x28, 0x15,
            0x00, payload.size.toByte(),
        ) + payload
        val crc = crc16Lanbao(frame)
        return frame + byteArrayOf((crc ushr 8).toByte(), crc.toByte(), 0xe5.toByte())
    }

    private fun crc16Lanbao(bytes: ByteArray): Int {
        var crc = 0xffff
        bytes.forEach { byte ->
            crc = crc xor byte.u8()
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xc328 else crc ushr 1 }
        }
        return crc and 0xffff
    }

    private fun writeU16BE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 8).toByte()
        target[offset + 1] = value.toByte()
    }

    private fun writeU16LE(target: ByteArray, offset: Int, value: Int) {
        target[offset] = value.toByte()
        target[offset + 1] = (value ushr 8).toByte()
    }

    private fun writeU32LE(target: ByteArray, offset: Int, value: Long) {
        repeat(4) { target[offset + it] = (value ushr (it * 8)).toByte() }
    }

    private fun writeI32LE(target: ByteArray, offset: Int, value: Int) =
        writeU32LE(target, offset, value.toLong() and 0xffff_ffffL)
}
