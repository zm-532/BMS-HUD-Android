package com.bmshud.app.location

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal data class MapCoordinate(
    val latitude: Double,
    val longitude: Double,
)

/** 将 Android 原生定位使用的 WGS-84 坐标统一为腾讯地图使用的 GCJ-02 坐标。 */
internal object Gcj02CoordinateConverter {
    fun fromWgs84(latitude: Double, longitude: Double): MapCoordinate {
        if (!latitude.isFinite() || !longitude.isFinite() || isOutsideChina(latitude, longitude)) {
            return MapCoordinate(latitude, longitude)
        }

        var latitudeOffset = transformLatitude(longitude - 105.0, latitude - 35.0)
        var longitudeOffset = transformLongitude(longitude - 105.0, latitude - 35.0)
        val latitudeRadians = latitude / 180.0 * PI
        var magic = sin(latitudeRadians)
        magic = 1 - ECCENTRICITY * magic * magic
        val squareRootMagic = sqrt(magic)
        latitudeOffset = latitudeOffset * 180.0 /
            ((EARTH_AXIS * (1 - ECCENTRICITY)) / (magic * squareRootMagic) * PI)
        longitudeOffset = longitudeOffset * 180.0 /
            (EARTH_AXIS / squareRootMagic * cos(latitudeRadians) * PI)

        return MapCoordinate(
            latitude = latitude + latitudeOffset,
            longitude = longitude + longitudeOffset,
        )
    }

    private fun isOutsideChina(latitude: Double, longitude: Double): Boolean =
        longitude !in MIN_CHINA_LONGITUDE..MAX_CHINA_LONGITUDE ||
            latitude !in MIN_CHINA_LATITUDE..MAX_CHINA_LATITUDE

    private fun transformLatitude(x: Double, y: Double): Double {
        var result = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y +
            0.1 * x * y + 0.2 * sqrt(kotlin.math.abs(x))
        result += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        result += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        result += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return result
    }

    private fun transformLongitude(x: Double, y: Double): Double {
        var result = 300.0 + x + 2.0 * y + 0.1 * x * x +
            0.1 * x * y + 0.1 * sqrt(kotlin.math.abs(x))
        result += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        result += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        result += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return result
    }

    private const val EARTH_AXIS = 6_378_245.0
    private const val ECCENTRICITY = 0.006693421622965943
    private const val MIN_CHINA_LONGITUDE = 72.004
    private const val MAX_CHINA_LONGITUDE = 137.8347
    private const val MIN_CHINA_LATITUDE = 0.8293
    private const val MAX_CHINA_LATITUDE = 55.8271
}
