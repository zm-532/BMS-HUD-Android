package com.bmshud.app.ride

import com.bmshud.app.model.TrackPoint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class RideTrackRecorder {
    private val preRide = mutableListOf<TrackPoint>()
    private val active = mutableListOf<TrackPoint>()
    private var riding = false

    fun record(point: TrackPoint): Boolean {
        if (!isValid(point)) return false
        if (shouldAppend(preRide, point)) preRide += point
        preRide.removeAll { it.timestamp < point.timestamp - PRE_RIDE_BUFFER_MS }
        if (!riding || !shouldAppend(active, point)) return false
        active += point
        if (active.size > MAX_ACTIVE_POINTS) {
            val compacted = compact(active, (MAX_ACTIVE_POINTS * 0.7).toInt())
            active.clear()
            active += compacted
        }
        return true
    }

    fun start(startTime: Long) {
        riding = true
        active.clear()
        active += preRide.filter { it.timestamp >= startTime }
    }

    fun finish(endTime: Long): List<TrackPoint> {
        riding = false
        val result = compact(active.filter { it.timestamp <= endTime }, MAX_STORED_POINTS)
        active.clear()
        preRide.clear()
        return result
    }

    fun preview(): List<TrackPoint> = active.toList()

    fun reset() {
        riding = false
        preRide.clear()
        active.clear()
    }

    private fun shouldAppend(points: List<TrackPoint>, point: TrackPoint): Boolean {
        val previous = points.lastOrNull() ?: return true
        val elapsed = point.timestamp - previous.timestamp
        if (elapsed < MIN_POINT_INTERVAL_MS) return false
        val distance = distanceMeters(previous, point)
        val accuracyFloor = max(previous.accuracyM ?: 0.0, point.accuracyM ?: 0.0) * 0.4
        val minimum = max(MIN_POINT_DISTANCE_M, min(12.0, accuracyFloor))
        val maximum = max(30.0, elapsed / 1000.0 * 70)
        return distance in minimum..maximum
    }

    private fun compact(points: List<TrackPoint>, maxPoints: Int): List<TrackPoint> {
        if (points.size <= maxPoints) return points.toList()
        var tolerance = 3.0
        var compacted = simplify(points, tolerance)
        while (compacted.size > maxPoints && tolerance < 96) {
            tolerance *= 2
            compacted = simplify(points, tolerance)
        }
        if (compacted.size <= maxPoints) return compacted
        val step = (compacted.size - 1).toDouble() / (maxPoints - 1)
        return buildList {
            add(compacted.first())
            for (index in 1 until maxPoints - 1) add(compacted[(index * step).toInt()])
            add(compacted.last())
        }
    }

    private fun simplify(points: List<TrackPoint>, tolerance: Double): List<TrackPoint> {
        if (points.size <= 2) return points.toList()
        val keep = sortedSetOf(0, points.lastIndex)
        val segments = ArrayDeque<Pair<Int, Int>>().apply { addLast(0 to points.lastIndex) }
        while (segments.isNotEmpty()) {
            val (start, end) = segments.removeLast()
            var furthest = -1
            var distance = 0.0
            for (index in start + 1 until end) {
                val candidate = pointSegmentDistance(points[index], points[start], points[end])
                if (candidate > distance) {
                    distance = candidate
                    furthest = index
                }
            }
            if (furthest > start && furthest < end && distance > tolerance) {
                keep += furthest
                segments.addLast(start to furthest)
                segments.addLast(furthest to end)
            }
        }
        return keep.map(points::get)
    }

    private fun pointSegmentDistance(point: TrackPoint, start: TrackPoint, end: TrackPoint): Double {
        val referenceLat = (start.latitude + end.latitude + point.latitude) / 3
        val metersPerLat = 111_320.0
        val metersPerLng = max(1.0, cos(Math.toRadians(referenceLat)) * 111_320)
        val startX = start.longitude * metersPerLng
        val startY = start.latitude * metersPerLat
        val endX = end.longitude * metersPerLng
        val endY = end.latitude * metersPerLat
        val pointX = point.longitude * metersPerLng
        val pointY = point.latitude * metersPerLat
        val segmentX = endX - startX
        val segmentY = endY - startY
        val lengthSquared = segmentX * segmentX + segmentY * segmentY
        if (lengthSquared <= 0) return sqrt((pointX - startX) * (pointX - startX) + (pointY - startY) * (pointY - startY))
        val ratio = (((pointX - startX) * segmentX + (pointY - startY) * segmentY) / lengthSquared).coerceIn(0.0, 1.0)
        val deltaX = pointX - (startX + ratio * segmentX)
        val deltaY = pointY - (startY + ratio * segmentY)
        return sqrt(deltaX * deltaX + deltaY * deltaY)
    }

    private fun distanceMeters(from: TrackPoint, to: TrackPoint): Double {
        val radius = 6_371_000.0
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val deltaLat = Math.toRadians(to.latitude - from.latitude)
        val deltaLng = Math.toRadians(to.longitude - from.longitude)
        val a = sin(deltaLat / 2) * sin(deltaLat / 2) + cos(lat1) * cos(lat2) * sin(deltaLng / 2) * sin(deltaLng / 2)
        return radius * 2 * atan2(sqrt(a), sqrt(max(0.0, 1 - a)))
    }

    private fun isValid(point: TrackPoint): Boolean = point.latitude in -90.0..90.0 &&
        point.longitude in -180.0..180.0 && !(point.latitude == 0.0 && point.longitude == 0.0) &&
        (point.accuracyM == null || point.accuracyM in 0.0..50.0)

    companion object {
        private const val PRE_RIDE_BUFFER_MS = 30_000L
        private const val MIN_POINT_INTERVAL_MS = 1_200L
        private const val MIN_POINT_DISTANCE_M = 4.0
        private const val MAX_ACTIVE_POINTS = 5_000
        private const val MAX_STORED_POINTS = 360
    }
}

