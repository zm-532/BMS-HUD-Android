package com.bmshud.app.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeEstimatorTest {
    @Test
    fun `builds dynamic range from recent distance and discharge energy`() {
        val estimator = RangeEstimator()
        val start = 1_700_100_000_000L

        estimator.update(input(timestamp = start))
        for (second in 1..300) {
            estimator.update(
                input(
                    timestamp = start + second * 1_000L,
                    distanceMeters = 10.0,
                    speedKmh = 36.0,
                    voltageV = 60.0,
                    currentA = 50.0,
                    remainingAh = 50.0,
                    capacityAh = 100.0,
                    soc = 50.0,
                ),
            )
        }

        val result = estimator.current()
        assertEquals(83.333_333, requireValue(result.consumptionWhPerKm), 0.001)
        assertEquals(36.0, requireValue(result.dynamicRangeKm), 0.01)
        assertTrue(result.sampleDistanceKm >= 1.0)
        assertTrue(result.sampleDurationMs >= 120_000L)
    }

    @Test
    fun `insufficient distance keeps coefficient fallback active`() {
        val estimator = RangeEstimator()
        val start = 1_700_200_000_000L

        estimator.update(input(timestamp = start))
        for (second in 1..180) {
            estimator.update(input(timestamp = start + second * 1_000L, distanceMeters = 3.0, speedKmh = 12.0))
        }

        assertNull(estimator.current().dynamicRangeKm)
    }

    @Test
    fun `stationary period keeps last dynamic range`() {
        val estimator = RangeEstimator()
        val start = 1_700_300_000_000L
        estimator.update(input(timestamp = start))

        for (second in 1..180) {
            estimator.update(input(timestamp = start + second * 1_000L, distanceMeters = 10.0, speedKmh = 36.0))
        }
        val beforeStop = requireValue(estimator.current().dynamicRangeKm)

        for (second in 181..360) {
            estimator.update(input(timestamp = start + second * 1_000L, distanceMeters = null, speedKmh = 0.0))
        }

        assertEquals(beforeStop, requireValue(estimator.current().dynamicRangeKm), 0.000_001)
    }

    @Test
    fun `invalid sensors clear dynamic range after thirty seconds`() {
        val estimator = RangeEstimator()
        val start = 1_700_400_000_000L
        estimator.update(input(timestamp = start))

        for (second in 1..180) {
            estimator.update(input(timestamp = start + second * 1_000L, distanceMeters = 10.0, speedKmh = 36.0))
        }
        requireValue(estimator.current().dynamicRangeKm)

        val invalidStart = start + 181_000L
        estimator.update(input(timestamp = invalidStart, gpsAvailable = false))
        estimator.update(input(timestamp = invalidStart + 30_000L, gpsAvailable = false))
        assertNull(estimator.current().dynamicRangeKm)
    }

    @Test
    fun `charging current does not create consumption estimate`() {
        val estimator = RangeEstimator()
        val start = 1_700_500_000_000L
        estimator.update(input(timestamp = start, currentA = -20.0))

        for (second in 1..300) {
            estimator.update(
                input(
                    timestamp = start + second * 1_000L,
                    distanceMeters = 10.0,
                    speedKmh = 36.0,
                    currentA = -20.0,
                ),
            )
        }

        assertNull(estimator.current().dynamicRangeKm)
        assertNull(estimator.current().consumptionWhPerKm)
    }

    private fun input(
        timestamp: Long,
        distanceMeters: Double? = null,
        speedKmh: Double = 36.0,
        voltageV: Double = 60.0,
        currentA: Double = 50.0,
        remainingAh: Double? = 50.0,
        capacityAh: Double? = 100.0,
        soc: Double? = 50.0,
        gpsAvailable: Boolean = true,
        bmsAvailable: Boolean = true,
        online: Boolean = true,
    ) = RangeEstimatorInput(
        timestamp = timestamp,
        distanceMeters = distanceMeters,
        speedKmh = speedKmh,
        accuracyM = 3.0,
        voltageV = voltageV,
        currentA = currentA,
        remainingAh = remainingAh,
        capacityAh = capacityAh,
        nominalCapacityAh = null,
        soc = soc,
        gpsAvailable = gpsAvailable,
        bmsAvailable = bmsAvailable,
        online = online,
    )

    private fun requireValue(value: Double?): Double = value ?: throw AssertionError("expected value")
}
