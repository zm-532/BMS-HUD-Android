package com.bmshud.app.ride

import com.bmshud.app.model.RideRecord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideManagerTest {
    @Test
    fun `ride starts from sustained fused evidence and ends immediately offline`() {
        var saved: RideRecord? = null
        val manager = RideManager(onRideEnd = { _, record -> saved = record })
        val start = 1_700_000_000_000L
        repeat(12) { index ->
            manager.update(
                RideUpdateInput(
                    timestamp = start + index * 1000L,
                    speedKmh = 20.0,
                    gpsSpeedKmh = 20.0,
                    gpsDistance30sMeters = 40.0,
                    accelerationStdDev = 0.04,
                    voltageV = 52.0,
                    currentA = 10.0,
                    gpsAvailable = true,
                    accelerationAvailable = true,
                    bmsMetricsAvailable = true,
                    online = true,
                    startRecognitionEnabled = true,
                ),
            )
        }
        assertTrue(manager.current().isRiding)
        val ended = manager.update(
            RideUpdateInput(timestamp = start + 13_000L, offlineAt = start + 13_000L, online = false),
        )
        assertFalse(ended.isRiding)
        assertNotNull(saved)
        assertTrue(saved!!.distanceKm > 0)
        assertTrue(saved!!.consumedWh > 0)
        assertTrue(saved!!.telemetry.size > 5)
        assertEquals(start, saved!!.telemetry.first().timestamp)
        assertEquals(start + 13_000L, saved!!.telemetry.last().timestamp)
        assertEquals(20.0, saved!!.telemetry.first().speedKmh, 0.001)
        assertEquals(52.0, saved!!.telemetry.first().voltageV, 0.001)
        assertEquals(10.0, saved!!.telemetry.first().currentA, 0.001)
    }
}
