package com.bmshud.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class RideTelemetryScreenTest {
    @Test
    fun telemetryValueUsesAndroidCompatiblePrecisionFormat() {
        assertEquals("42", telemetryValue(42.4, digits = 0))
        assertEquals("42.4", telemetryValue(42.36, digits = 1))
        assertEquals("+3.25", telemetryValue(3.25, digits = 2, signed = true))
        assertEquals("-3.25", telemetryValue(-3.25, digits = 2, signed = true))
    }

    @Test
    fun telemetryValueClampsPrecisionAndRejectsNonFiniteValues() {
        assertEquals("1", telemetryValue(1.4, digits = -1))
        assertEquals("1.234568", telemetryValue(1.2345678, digits = 42))
        assertEquals("--", telemetryValue(Double.NaN, digits = 1))
    }
}
