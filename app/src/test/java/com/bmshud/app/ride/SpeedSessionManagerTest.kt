package com.bmshud.app.ride

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedSessionManagerTest {
    @Test
    fun `correction changes speed metrics without changing gps distance`() {
        val manager = SpeedSessionManager()
        val start = 1_700_000_000_000L
        manager.updateCurrentSpeed(rawSpeedKmh = 50.0, correctionPercent = 10.0)
        manager.start(start)

        val snapshot = manager.update(
            timestamp = start + 3_600_000L,
            rawSpeedKmh = 50.0,
            correctionPercent = 10.0,
            distanceMeters = 50_000.0,
            powerW = 0.0,
            accuracyM = 3.0,
            altitudeM = 20.0,
        )

        assertEquals(50.0, snapshot.distanceKm, 0.001)
        assertEquals(55.0, snapshot.currentSpeedKmh, 0.001)
        assertEquals(55.0, snapshot.maxSpeedKmh, 0.001)
        assertEquals(55.0, snapshot.averageSpeedKmh, 0.001)

        val recalculated = manager.applyCorrection(0.0)
        assertEquals(50.0, recalculated.currentSpeedKmh, 0.001)
        assertEquals(50.0, recalculated.maxSpeedKmh, 0.001)
        assertEquals(50.0, recalculated.averageSpeedKmh, 0.001)
    }
}
