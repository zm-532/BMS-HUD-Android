package com.bmshud.app.location

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsSpeedFilterTest {
    @Test
    fun `single reported speed spike does not enter output`() {
        val filter = GpsSpeedFilter()
        val baseTime = 1_700_000_000_000L
        var latitude = 30.0
        repeat(5) { index ->
            val result = filter.update(
                GpsFix(latitude, 114.0, baseTime + index * 1000L, 5.0, 10.0, 40.0),
            )
            assertNotNull(result.speedMps)
            latitude += 0.00009
        }
        val spike = filter.update(
            GpsFix(latitude, 114.0, baseTime + 5_000L, 5.0, 46.0, 40.0),
        )
        assertTrue(spike.speedMps == null || spike.speedMps < 20.0)
    }

    @Test
    fun `native doppler speed sample does not enter coordinate pipeline`() {
        val filter = GpsSpeedFilter()
        val result = filter.update(
            GpsFix(
                latitude = 30.0,
                longitude = 114.0,
                timestamp = 1_700_000_000_000L,
                accuracyM = 3.0,
                reportedSpeedMps = 12.0,
                altitudeM = 40.0,
                speedAccuracyMps = 0.5,
                provider = "gps",
                coordinateUsable = false,
            ),
        )

        assertNotNull(result.speedMps)
        assertFalse(result.coordinateAccepted)
    }
}
