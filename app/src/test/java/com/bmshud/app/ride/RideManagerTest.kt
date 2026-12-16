package com.bmshud.app.ride

import com.bmshud.app.model.RideRecord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideManagerTest {
    @Test
    fun `ride survives battery outage and explicit stop only settles once`() {
        var saved: RideRecord? = null
        var saves = 0
        val manager = RideManager(onRideEnd = { _, record -> saved = record; saves++ })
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
        val before = manager.current()
        for (i in 12..620) {
            manager.update(RideUpdateInput(timestamp = start + i * 1000L, speedKmh = 20.0, controllerMoving = true,
                online = true, gpsAvailable = false, bmsMetricsAvailable = false))
        }
        assertTrue(manager.current().isRiding)
        assertTrue(manager.current().distanceKm > 3.0)
        manager.update(RideUpdateInput(timestamp = start + 621_000L, speedKmh = 20.0, controllerMoving = true,
            voltageV = 52.0, currentA = 10.0, bmsMetricsAvailable = true))
        assertEquals(before.consumedWh, manager.current().consumedWh, 0.0001)
        val ended = manager.finish()
        manager.finish()
        assertEquals(1, saves)
        assertTrue(ended.energyIncomplete)
        assertFalse(ended.isRiding)
        assertNotNull(saved)
        assertTrue(saved!!.distanceKm > 0)
        assertTrue(saved!!.consumedWh > 0)
        assertTrue(saved!!.telemetry.size > 5)
        assertEquals(start, saved!!.telemetry.first().timestamp)
        assertEquals(start + 621_000L, saved!!.telemetry.last().timestamp)
        assertEquals(20.0, saved!!.telemetry.first().speedKmh, 0.001)
        assertEquals(52.0, saved!!.telemetry.first().voltageV, 0.001)
        assertEquals(10.0, saved!!.telemetry.first().currentA, 0.001)
    }

    @Test
    fun controllerOnlyRideEndsAtLastMovementAfterThreeMinutes() {
        val start = 100_000L
        val manager = RideManager()
        for (second in 0..12) {
            manager.update(RideUpdateInput(timestamp = start + second * 1000, speedKmh = 18.0,
                online = true, controllerMoving = true, gpsAvailable = false, startRecognitionEnabled = true))
        }
        assertTrue(manager.current().isRiding)
        for (second in 13..193) {
            manager.update(RideUpdateInput(timestamp = start + second * 1000, online = false, gpsAvailable = false,
                bmsMetricsAvailable = false))
        }
        assertFalse(manager.current().isRiding)
        assertEquals(12_000L, manager.current().ridingDurationMs)
        assertEquals(0.06, manager.current().distanceKm, 0.00001)
    }

    @Test
    fun parkingUsesContinuousIdleTimeAndIgnoresWalking() {
        val detector = ParkingDetector()
        assertFalse(RideManager.vehicleMoving(false, 5.0, 42.0, 4.0))
        assertFalse(detector.shouldSleep(0, false, false))
        assertFalse(detector.shouldSleep(599_999, false, false))
        assertFalse(detector.shouldSleep(600_000, true, true))
        assertFalse(detector.shouldSleep(620_000, false, true))
        assertFalse(detector.shouldSleep(1_219_999, false, false))
        assertTrue(detector.shouldSleep(1_220_000, false, false))
        detector.wake()
        assertFalse(detector.shouldSleep(28_800_000, false, false))
    }

    @Test fun batteryAtRestAndWalkingCannotKeepSessionAlive() {
        val manager = RideManager()
        val parking = ParkingDetector()
        for (second in 0..600) {
            val walking = second < 180
            val speed = if (walking) 5.5 else 0.0
            val distance = if (walking) 45.0 else 0.0
            val ride = manager.update(RideUpdateInput(timestamp = 1_000L + second * 1000, online = true,
                startRecognitionEnabled = true, speedKmh = speed, gpsSpeedKmh = speed, gpsDistance30sMeters = distance,
                accelerationStdDev = if (walking) 0.2 else 0.01, voltageV = 72.0, currentA = 0.1))
            assertFalse(ride.isRiding)
            assertEquals(second == 600, parking.shouldSleep(second * 1000L,
                RideManager.vehicleMoving(false, speed, distance, 7.2), ride.isRiding))
        }
    }

    @Test fun gpsKeepsRideWhenBothLinksDropAndClockGapIsNotIntegrated() {
        val manager = RideManager()
        for (second in 0..630) {
            val riding = manager.update(RideUpdateInput(timestamp = 50_000L + second * 1000, speedKmh = 18.0,
                gpsSpeedKmh = 18.0, gpsDistance30sMeters = 145.0, gpsAvailable = true, online = second < 10,
                startRecognitionEnabled = second < 10, bmsMetricsAvailable = second < 10, voltageV = 50.0, currentA = 10.0))
            if (second > 10) assertTrue(riding.isRiding)
        }
        val before = manager.current()
        val after = manager.update(RideUpdateInput(timestamp = 1_000_000, speedKmh = 30.0, voltageV = 50.0,
            currentA = 20.0, bmsMetricsAvailable = true, online = true))
        assertTrue(after.isRiding)
        assertEquals(before.distanceKm, after.distanceKm, 0.00001)
        assertEquals(before.consumedWh, after.consumedWh, 0.00001)
    }
}
