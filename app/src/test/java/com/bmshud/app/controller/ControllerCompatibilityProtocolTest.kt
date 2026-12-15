package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.merge
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerCompatibilityProtocolTest {
    @Test
    fun landeUsesGeekOfficialReadOnlyMonitorFrame() {
        val protocol = LandeControllerProtocol()
        val expected = hex("C9 14 02 53 48 4F 57 00 00 00 00 00 AA 00 00 00 00 00 00 00 00 00 76 0D")

        assertEquals(280L, protocol.pollIntervalMs)
        assertTrue(protocol.initialCommands().isEmpty())
        assertArrayEquals(expected, protocol.nextCommand())
        assertArrayEquals(expected, protocol.nextCommand())
        assertEquals(0xaa, expected[12].u8())
        assertEquals(0x00, expected[13].u8())
        assertEquals(0x00, expected[14].u8())
        assertEquals(0x00, expected[15].u8())
    }

    @Test
    fun supportsBluestoneCompactFramesAndTimeoutFallback() {
        val protocol = LanshiControllerProtocol()
        assertArrayEquals(hex("55 70 06 00 00 00 08 42 00 00 00 00 00 00 00 15"), protocol.initialCommands().single())
        repeat(7) { assertArrayEquals(hex("55 70 06 00 00 00 08 40 01 00 00 00 00 00 00 14"), protocol.nextCommand()) }
        assertArrayEquals(hex("55 70 06 00 00 00 08 15 19 00 00 00 00 00 00 01"), protocol.nextCommand())

        val frame = ByteArray(56)
        frame[0] = 0x55; frame[1] = 0xe0.toByte(); frame[2] = 0x02
        putFloat(frame, 11, 2345f); putFloat(frame, 15, 71.5f); putFloat(frame, 19, -12.25f)
        putFloat(frame, 23, 88.5f); putFloat(frame, 31, 46.5f); putFloat(frame, 39, 2.8f)
        frame[55] = frame.take(55).sumOf { it.u8() }.and(0xff).toByte()

        assertTrue(protocol.pushNotification(frame.copyOfRange(0, 29)).isEmpty())
        val metrics = protocol.pushNotification(frame.copyOfRange(29, frame.size)).single().metrics!!
        assertEquals(71.5, metrics.busVoltageV!!, 0.001)
        assertEquals(-12.25, metrics.busCurrentA!!, 0.001)
        assertEquals(88.5, metrics.phaseCurrentSingleA!!, 0.001)
        assertEquals(2345.0, metrics.motorRpm!!, 0.001)
    }

    @Test
    fun usesLingboCalibrationDivisors() {
        val protocol = LingboControllerProtocol()
        val calibration = ByteArray(11)
        calibration.putU16(0, 512); calibration.putU16(2, 100); calibration.putU16(4, 25); calibration.putU16(6, 50)
        calibration[8] = 2; calibration.putU16(9, 300)
        protocol.pushNotification(lingboFrame(0x60, calibration))

        val payload = ByteArray(36)
        payload.putU16(0, 1200); payload.putU32(2, 25_600); payload.putU16(6, 3_600)
        payload.putU16(8, encodeLingboSigned(-250)); payload.putU16(10, 45); payload.putU16(12, 40)
        val metrics = protocol.pushNotification(lingboFrame(0x62, payload)).single().metrics!!

        assertEquals(72.0, metrics.busVoltageV!!, 0.001)
        assertEquals(-10.0, metrics.busCurrentA!!, 0.001)
        assertEquals(80.0, metrics.phaseCurrentSingleA!!, 0.001)
    }

    @Test
    fun lingboBasicRealtimeDoesNotReadAbsentExtendedFields() {
        for (size in listOf(18, 19, 20, 21, 22, 23)) {
            val protocol = LingboControllerProtocol()
            val payload = ByteArray(size)
            payload.putU16(0, 1200)
            payload.putU16(6, 7200)
            payload.putU16(8, encodeLingboSigned(-500))
            payload.putU16(10, 45)
            payload.putU16(12, 40)
            val frame = lingboFrame(0x62, payload)

            assertTrue(protocol.pushNotification(frame.copyOfRange(0, 9)).isEmpty())
            val metrics = protocol.pushNotification(frame.copyOfRange(9, frame.size)).single().metrics!!
            assertEquals(72.0, metrics.busVoltageV!!, 0.001)
            assertEquals(-10.0, metrics.busCurrentA!!, 0.001)
            assertEquals(1200.0, metrics.motorRpm!!, 0.001)
            assertEquals("运行", metrics.runtimeStateText)
            assertNull(metrics.braking)
            assertNull(metrics.cruiseEnabled)
            assertNull(metrics.throttleVoltageV)
            assertEquals("", metrics.gearText)
        }
    }

    @Test
    fun lingboExtendedStatusAndFollowingFramesStayAligned() {
        val protocol = LingboControllerProtocol()
        val payload = ByteArray(24)
        payload.putU16(6, 7200)
        payload.putU16(18, 250)
        payload.putU16(20, 1 shl 5)
        payload[23] = 3
        val extended = lingboFrame(0x62, payload)
        val basic = lingboFrame(0x62, payload.copyOf(18))
        val frames = protocol.pushNotification(extended + basic)

        assertEquals(2, frames.size)
        val metrics = frames.first().metrics!!
        assertEquals("SPORT", metrics.gearText)
        assertEquals("倒车", metrics.directionText)
        assertEquals("倒车", metrics.runtimeStateText)
        assertEquals(false, metrics.braking)
        assertEquals(2.5, metrics.throttleVoltageV!!, 0.001)
        assertNull(frames.last().metrics!!.throttleVoltageV)
        assertEquals(350L, protocol.pollIntervalMs)
        assertArrayEquals(hex("AA 55 06 10 B0 B1 B2 B3 DB"), protocol.initialCommands().first())
        assertArrayEquals(hex("AA 55 02 20 21"), protocol.initialCommands().last())
        assertArrayEquals(hex("AA 55 02 22 23"), protocol.nextCommand())
    }

    @Test
    fun probesYuanquVariantsAndLocksAfterValidData() {
        val legacy = YuanquControllerProtocol()
        assertArrayEquals(hex("AA 46 A0 A0 06 88 A0 D7"), legacy.initialCommands().single())
        assertArrayEquals(hex("AA 17 E8 F1 13 51 FE 01"), legacy.nextCommand())
        legacy.pushNotification(yuanquLegacyFrame())
        assertArrayEquals(hex("AA 13 EC 07 5F 5F 6E 91"), legacy.nextCommand())

        val modern = YuanquControllerProtocol()
        modern.pushNotification(hex("AA B1 D5 02 00 00 8C 00 00 00 00 00 00 08 4D E0"))
        assertNull(modern.nextCommand())
    }

    @Test
    fun invalidCurrentGateClearsDisplayValuesWithoutLosingDecodedDiagnostics() {
        val payload = ByteArray(44)
        payload[0] = 1; payload[1] = 1
        payload.putU16(8, 720); payload.putU16(10, 15_125); payload.putU16(12, 20_000)
        payload.putU16(14, 30_800); payload.putU16(16, 30_050)

        val protocol = AusiControllerProtocol()
        val result = wrapVit(payload).mapNotNull { frame -> protocol.pushNotification(frame).lastOrNull()?.metrics }.last()
        assertEquals(false, result.currentDataValid)
        assertNull(result.busCurrentA)
        assertNull(result.phaseCurrentSingleA)
        assertEquals(12.5, result.decodedBusCurrentA!!, 0.001)
        assertEquals(80.0, result.decodedPhaseCurrentA!!, 0.001)

        val previous = ControllerMetrics(busCurrentA = 20.0, phaseCurrentSingleA = 50.0, powerW = 1_400.0)
        val merged = previous.merge(result)
        assertNull(merged.busCurrentA)
        assertNull(merged.phaseCurrentSingleA)
        assertNull(merged.powerW)
    }

    @Test
    fun geruiteHandlesPasswordHandshakeAndRealtimeFrame() {
        val protocol = GeruiteControllerProtocol("123456")
        assertArrayEquals(hex("95"), protocol.initialCommands().single())
        assertTrue(protocol.pushNotification(hex("F5 04 80")).single().metrics == null)
        assertArrayEquals(hex("95 06 01 02 03 04 05 06 94"), protocol.nextCommand())
        assertTrue(protocol.pushNotification(hex("F5 04 88")).single().metrics == null)
        assertArrayEquals(hex("96"), protocol.nextCommand())
        repeat(8) { assertNull(protocol.nextCommand()) }

        val frame = hex(
            "EC 9F 19 4B 1C 42 FF 85 17 70 01 5E 06 09 1E 50 21 32 11 11 22 33 44 55 66",
        )
        assertTrue(protocol.pushNotification(frame.copyOfRange(0, 11)).isEmpty())
        val metrics = protocol.pushNotification(frame.copyOfRange(11, frame.size)).single().metrics!!
        assertEquals(72.34, metrics.busVoltageV!!, 0.001)
        assertEquals(-12.3, metrics.busCurrentA!!, 0.001)
        assertEquals(200.0, metrics.motorRpm!!, 0.001)
        assertEquals(350.0, metrics.phaseCurrentSingleA!!, 0.001)
        assertEquals(35.0, metrics.controllerTemperatureC!!, 0.001)
        assertEquals(40.0, metrics.motorTemperatureC!!, 0.001)
        assertEquals("P 档", metrics.gearText)
        assertEquals("欠压、霍尔故障", metrics.faultText)
        assertEquals("0x09", metrics.rawFaultCode)
    }

    @Test
    fun jinghuiValidatesCrcParsesMetricsAndRecoversStream() {
        val protocol = JinghuiControllerProtocol()
        assertArrayEquals(hex("04 03 A1 00 00 07 27 A1"), protocol.nextCommand())
        val body = hex("04 03 0E 80 1F FB 2E 02 D3 FF 85 01 C8 00 41 00 48")
        val frame = appendModbusCrc(body)

        val noiseAndFrames = hex("55 AA") + frame + frame
        assertTrue(protocol.pushNotification(noiseAndFrames.copyOfRange(0, 13)).isEmpty())
        val results = protocol.pushNotification(noiseAndFrames.copyOfRange(13, noiseAndFrames.size))
        assertEquals(2, results.size)
        val metrics = results.first().metrics!!
        assertEquals(72.3, metrics.busVoltageV!!, 0.001)
        assertEquals(-12.3, metrics.busCurrentA!!, 0.001)
        assertEquals(-1234.0, metrics.motorRpm!!, 0.001)
        assertEquals(45.6, metrics.phaseCurrentSingleA!!, 0.001)
        assertEquals(65.0, metrics.mosTemperatureC!!, 0.001)
        assertEquals(72.0, metrics.motorTemperatureC!!, 0.001)
        assertEquals("堵转", metrics.runtimeStateText)
        assertTrue(metrics.faultText.contains("霍尔故障"))
        assertTrue(metrics.faultText.contains("欠压"))
    }

    private fun lingboFrame(command: Int, payload: ByteArray): ByteArray {
        val frame = ByteArray(payload.size + 5)
        frame[0] = 0xaa.toByte(); frame[1] = 0x55; frame[2] = (payload.size + 2).toByte(); frame[3] = command.toByte()
        payload.copyInto(frame, 4)
        frame[frame.lastIndex] = frame.dropLast(1).sumOf { it.u8() }.and(0xff).toByte()
        return frame
    }

    private fun yuanquLegacyFrame(): ByteArray {
        val frame = ByteArray(16)
        frame[0] = 0xaa.toByte(); frame[1] = 1; frame.putU16BE(2, 720); frame.putU16BE(4, 50)
        val checksum = frame.take(14).sumOf { it.u8() }.and(0xffff)
        frame[14] = (checksum ushr 8).toByte(); frame[15] = checksum.toByte()
        return frame
    }

    private fun wrapVit(payload: ByteArray): List<ByteArray> = payload.asList().chunked(18).mapIndexed { index, part ->
        val frame = ByteArray(part.size + 6)
        frame[0] = 0xaa.toByte(); frame[1] = (part.size + 4).toByte(); frame[2] = index.toByte()
        frame[3] = if ((index + 1) * 18 < payload.size) 0x33 else 0x31
        part.forEachIndexed { offset, value -> frame[4 + offset] = value }
        val crc = crc16(frame, 1, frame.size - 2)
        frame[frame.lastIndex - 1] = crc.toByte(); frame[frame.lastIndex] = (crc ushr 8).toByte()
        frame
    }

    private fun crc16(bytes: ByteArray, start: Int, end: Int): Int {
        var crc = 0xffff
        for (index in start until end) {
            crc = crc xor bytes[index].u8()
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1 }
        }
        return crc and 0xffff
    }

    private fun appendModbusCrc(body: ByteArray): ByteArray {
        val crc = crc16(body, 0, body.size)
        return body + byteArrayOf(crc.toByte(), (crc ushr 8).toByte())
    }

    private fun putFloat(bytes: ByteArray, offset: Int, value: Float) =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value)

    private fun ByteArray.putU16(offset: Int, value: Int) {
        this[offset] = value.toByte(); this[offset + 1] = (value ushr 8).toByte()
    }

    private fun ByteArray.putU16BE(offset: Int, value: Int) {
        this[offset] = (value ushr 8).toByte(); this[offset + 1] = value.toByte()
    }

    private fun ByteArray.putU32(offset: Int, value: Long) {
        repeat(4) { index -> this[offset + index] = (value ushr (index * 8)).toByte() }
    }

    private fun encodeLingboSigned(value: Int): Int = if (value < 0) 0x8000 or ((value + 0x4000) and 0x3fff) else value

    private fun hex(value: String): ByteArray {
        val compact = value.replace(" ", "")
        return ByteArray(compact.length / 2) { index -> compact.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }

    private fun Byte.u8() = toInt() and 0xff
}
