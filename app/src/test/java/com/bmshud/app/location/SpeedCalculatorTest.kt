package com.bmshud.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedCalculatorTest {
    @Test
    fun `correction changes display speed by configured percent`() {
        assertEquals(49.91, SpeedCalculator.correctSpeed(46.0, 8.5), 0.001)
        assertEquals(45.0, SpeedCalculator.correctSpeed(50.0, -10.0), 0.001)
    }

    @Test
    fun `automatic correction is clamped and rounded to half percent`() {
        assertEquals(8.5, SpeedCalculator.calculateCorrection(50.0, 46.0)!!, 0.001)
        assertEquals(30.0, SpeedCalculator.calculateCorrection(100.0, 10.0)!!, 0.001)
        assertNull(SpeedCalculator.calculateCorrection(50.0, 0.0))
    }
}
