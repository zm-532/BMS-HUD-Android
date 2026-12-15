package com.bmshud.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Gcj02CoordinateConverterTest {
    @Test
    fun `mainland WGS84 coordinate is converted to GCJ02`() {
        val converted = Gcj02CoordinateConverter.fromWgs84(
            latitude = 39.908823,
            longitude = 116.397470,
        )

        assertEquals(39.9102264981, converted.latitude, 0.000001)
        assertEquals(116.4037135824, converted.longitude, 0.000001)
    }

    @Test
    fun `synthetic track coordinate is corrected by about five hundred meters`() {
        val latitude = 34.0
        val longitude = 117.0
        val converted = Gcj02CoordinateConverter.fromWgs84(latitude, longitude)

        assertTrue(converted.latitude < latitude)
        assertTrue(abs(converted.longitude - longitude) in 0.005..0.006)
    }

    @Test
    fun `coordinate outside China remains unchanged`() {
        val converted = Gcj02CoordinateConverter.fromWgs84(
            latitude = 51.5074,
            longitude = -0.1278,
        )

        assertEquals(51.5074, converted.latitude, 0.0)
        assertEquals(-0.1278, converted.longitude, 0.0)
    }
}
