package com.bmshud.app.controller

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XiaohaoControllerProtocolTest {
    @Test
    fun followsOfficialAndroidInitializationChain() {
        val protocol = XiaohaoControllerProtocol("123456")

        assertArrayEquals(
            hex("68 02 10 20 00 74 5C"),
            protocol.initialCommands().single(),
        )

        val handshakeResults = protocol.pushNotification(hex("68 10 02 A0 02 9E 86 4E 18"))
        assertEquals(1, handshakeResults.size)
        assertOfficialVerifyRequest(protocol.nextCommand()!!, 0x38, "123456")

        protocol.pushNotification(response(0xA1, byteArrayOf(0x01), 0x38))
        assertArrayEquals(
            hex("68 02 10 28 00 B4 5B"),
            protocol.nextCommand(),
        )

        protocol.pushNotification(response(0xA8, ByteArray(128), 0x66))
        assertArrayEquals(
            hex("68 02 10 25 00 24 5F"),
            protocol.nextCommand(),
        )

        protocol.pushNotification(response(0xA5, byteArrayOf(0x00), 0x66))
        assertArrayEquals(
            buildRequest(0x27),
            protocol.nextCommand(),
        )
    }

    @Test
    fun parsesFragmentedOfficialMonitorFrame() {
        val protocol = XiaohaoControllerProtocol()
        val payload = byteArrayOf(
            0x02, 0xD4.toByte(), // 72.4 V
            0xFF.toByte(), 0x85.toByte(), // -12.3 A
            0x0D, 0x80.toByte(), // 3456 RPM
            70, 65, // 45 C controller, 40 C motor
            0x08, 0x02, // TCS, gear 2
            0x00, 0x00,
        )
        val frame = response(0xA7, payload, 0x66)

        assertTrue(protocol.pushNotification(frame.copyOfRange(0, 5)).isEmpty())
        val results = protocol.pushNotification(frame.copyOfRange(5, frame.size))
        val metrics = results.single().metrics!!

        assertEquals(72.4, metrics.busVoltageV!!, 0.001)
        assertEquals(-12.3, metrics.busCurrentA!!, 0.001)
        assertEquals(3456.0, metrics.motorRpm!!, 0.001)
        assertEquals(45.0, metrics.controllerTemperatureC!!, 0.001)
        assertEquals(40.0, metrics.motorTemperatureC!!, 0.001)
        assertEquals("2 档", metrics.gearText)
        assertTrue(metrics.tcsEnabled == true)
    }

    @Test
    fun adoptsDynamicSessionKeyReturnedByHandshake() {
        val protocol = XiaohaoControllerProtocol()
        protocol.pushNotification(response(0xA0, byteArrayOf(0x1A), 0x66))

        assertOfficialVerifyRequest(protocol.nextCommand()!!, 0x1A)

        protocol.pushNotification(response(0xA1, byteArrayOf(0x00), 0x1A))
        assertArrayEquals(buildRequest(0x28), protocol.nextCommand())
    }

    @Test
    fun acceptsCapturedTwoByteHandshakeChallenges() {
        listOf(
            "68 10 02 A0 02 9E 86 4E 18" to 0x38,
            "68 10 02 A0 02 15 86 7E 76" to 0xAF,
            "68 10 02 A0 02 07 86 1E 72" to 0xA1,
            "68 10 02 A0 02 85 86 BE 03" to 0x1F,
        ).forEach { (capturedFrame, challenge) ->
            val protocol = XiaohaoControllerProtocol("654321")

            assertEquals(1, protocol.pushNotification(hex(capturedFrame)).size)
            assertOfficialVerifyRequest(protocol.nextCommand()!!, challenge, "654321")
        }
    }

    @Test
    fun usesOfficialDefaultPasswordWhenNoPasswordWasConfigured() {
        val protocol = XiaohaoControllerProtocol()

        assertEquals(1, protocol.pushNotification(hex("68 10 02 A0 02 C6 86 8E 23")).size)
        assertOfficialVerifyRequest(protocol.nextCommand()!!, 0x60, "000000")
        assertEquals("小号控制器正在使用默认密码验证", protocol.consumeNotice())
    }

    @Test
    fun appliesPasswordEnteredAfterHandshakeWithoutReconnect() {
        val protocol = XiaohaoControllerProtocol("123")

        protocol.pushNotification(hex("68 10 02 A0 02 C6 86 8E 23"))
        assertEquals(null, protocol.nextCommand())
        protocol.consumeNotice()

        protocol.updatePassword("123")
        assertEquals(null, protocol.nextCommand())
        protocol.updatePassword("123456")

        assertOfficialVerifyRequest(protocol.nextCommand()!!, 0x60, "123456")
        assertEquals("小号控制器连接密码已更新，正在验证", protocol.consumeNotice())
    }

    @Test
    fun reportsCapturedPasswordRejection() {
        val protocol = XiaohaoControllerProtocol("123456")
        protocol.pushNotification(hex("68 10 02 A0 02 C6 86 8E 23"))
        protocol.nextCommand()
        protocol.consumeNotice()

        assertEquals(1, protocol.pushNotification(hex("68 10 02 A1 01 41 B2 58")).size)
        assertEquals("小号控制器密码验证失败，请检查6位连接密码", protocol.consumeNotice())
        assertEquals(null, protocol.nextCommand())
    }

    @Test
    fun doesNotPollMonitorBeforeHandshakeCompletes() {
        val protocol = XiaohaoControllerProtocol()
        repeat(4) { assertEquals(null, protocol.nextCommand()) }
        assertArrayEquals(buildRequest(0x20), protocol.nextCommand())
    }

    private fun response(command: Int, payload: ByteArray, key: Int): ByteArray {
        val header = byteArrayOf(0x68, 0x10, 0x02, command.toByte(), payload.size.toByte())
        val crc = crc16(header + payload)
        val wirePayload = ByteArray(payload.size) {
            ((payload[it].toInt() and 0xFF) + key).and(0xFF).toByte()
        }
        return header + wirePayload + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
    }

    private fun buildRequest(command: Int): ByteArray {
        val header = byteArrayOf(0x68, 0x02, 0x10, command.toByte(), 0x00)
        val crc = crc16(header)
        return header + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
    }

    private fun assertOfficialVerifyRequest(
        frame: ByteArray,
        challenge: Int,
        password: String = "",
    ) {
        val payloadLength = 4 + password.length
        assertEquals(payloadLength + 7, frame.size)
        assertArrayEquals(
            byteArrayOf(0x68, 0x02, 0x10, 0x21, payloadLength.toByte()),
            frame.copyOfRange(0, 5),
        )

        val plain = ByteArray(payloadLength) {
            ((frame[5 + it].toInt() and 0xFF) - challenge).and(0xFF).toByte()
        }
        assertEquals(0x02, ((plain[0].toInt() and 0xFF) + (plain[1].toInt() and 0xFF)).and(0xFF))
        assertEquals(
            challenge xor 0x02,
            ((plain[2].toInt() and 0xFF) + (plain[3].toInt() and 0xFF)).and(0xFF),
        )
        assertArrayEquals(password.encodeToByteArray(), plain.copyOfRange(4, plain.size))

        val expectedCrc = crc16(frame.copyOfRange(0, 5) + plain)
        val actualCrc = ((frame[frame.lastIndex - 1].toInt() and 0xFF) shl 8) or
            (frame.last().toInt() and 0xFF)
        assertEquals(expectedCrc, actualCrc)
    }

    private fun crc16(bytes: ByteArray): Int {
        var crc = 0xFFFF
        bytes.forEach { byte ->
            crc = crc xor (byte.toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
            }
        }
        return crc and 0xFFFF
    }

    private fun hex(value: String): ByteArray = value.split(' ')
        .filter(String::isNotBlank)
        .map { it.toInt(16).toByte() }
        .toByteArray()
}
