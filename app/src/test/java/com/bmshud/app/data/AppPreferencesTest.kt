package com.bmshud.app.data

import com.bmshud.app.model.AntBleChannel
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.antChannelForDevice
import com.bmshud.app.model.withAntBleChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPreferencesTest {
    @Test
    fun `ANT channel selection defaults safely and stays with its device`() {
        assertEquals(AntBleChannel.DEFAULT, AntBleChannel.fromKey(""))
        assertEquals(AntBleChannel.DEFAULT, AntBleChannel.fromKey("unknown"))
        AntBleChannel.entries.forEach { assertEquals(it, AntBleChannel.fromKey(it.key)) }

        val firstSelection = AppSettings().withAntBleChannel(AntBleChannel.CHANNEL_A)
        assertEquals(AntBleChannel.CHANNEL_A, firstSelection.antChannelForDevice("AA:BB:CC:DD:EE:01"))

        val remembered = firstSelection.copy(lastDeviceAddress = "aa:bb:cc:dd:ee:01")
            .withAntBleChannel(AntBleChannel.CHANNEL_B)
        assertEquals(AntBleChannel.CHANNEL_B, remembered.antChannelForDevice("AA:BB:CC:DD:EE:01"))
        assertEquals(AntBleChannel.DEFAULT, remembered.antChannelForDevice("AA:BB:CC:DD:EE:02"))

        val otherDevice = remembered.copy(
            lastDeviceAddress = "AA:BB:CC:DD:EE:02",
            antBleChannel = AntBleChannel.DEFAULT,
        ).withAntBleChannel(AntBleChannel.CHANNEL_A)
        assertEquals(AntBleChannel.CHANNEL_B, otherDevice.antChannelForDevice("AA:BB:CC:DD:EE:01"))
        assertEquals(AntBleChannel.CHANNEL_A, otherDevice.antChannelForDevice("AA:BB:CC:DD:EE:02"))
        assertEquals(AntBleChannel.DEFAULT, otherDevice.antChannelForDevice("AA:BB:CC:DD:EE:03"))
    }

    @Test
    fun `legacy numeric settings accept both strings and numbers`() {
        assertEquals(8.5f, preferenceFloat("8.5", 0f), 0.001f)
        assertEquals(8.5f, preferenceFloat(8.5, 0f), 0.001f)
        assertEquals(12_500, preferenceInt("12500.0", 10_000))
        assertEquals(12_500, preferenceInt(12_500L, 10_000))
        assertEquals(1.25, preferenceDoubleOrNull("1.25")!!, 0.001)
    }

    @Test
    fun `invalid legacy settings fall back without throwing`() {
        assertEquals(0.9f, preferenceFloat("not-a-number", 0.9f), 0.001f)
        assertEquals(10_000, preferenceInt(true, 10_000))
        assertNull(preferenceDoubleOrNull(""))
        assertTrue(preferenceBoolean("1", false))
        assertFalse(preferenceBoolean("false", true))
        assertEquals("classic", preferenceString(null, "classic"))
    }

    @Test
    fun `dashboard gauge settings keep compatible defaults`() {
        assertEquals("power", normalizeGaugeMode(""))
        assertEquals("power", normalizeGaugeMode("unknown"))
        assertEquals("speed", normalizeGaugeMode("speed"))
        assertEquals(120, normalizeSpeedGaugeMaxKmh(0))
        assertEquals(120, normalizeSpeedGaugeMaxKmh(123))
        assertEquals(80, normalizeSpeedGaugeMaxKmh(80))
        assertEquals(200, normalizeSpeedGaugeMaxKmh(200))
    }
}
