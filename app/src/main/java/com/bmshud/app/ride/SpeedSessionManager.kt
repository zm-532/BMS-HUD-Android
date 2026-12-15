package com.bmshud.app.ride

import com.bmshud.app.location.SpeedCalculator
import com.bmshud.app.model.SpeedRecord
import com.bmshud.app.model.SpeedSnapshot
import java.util.UUID
import kotlin.math.max

class SpeedSessionManager {
    private var snapshot = SpeedSnapshot()
    private var lastUpdatedAt = 0L
    private var rawCurrentSpeedKmh = 0.0
    private var rawMaxSpeedKmh = 0.0
    private var correctionPercent = 0.0

    fun current(): SpeedSnapshot = snapshot.copy()

    /** 仅刷新定位元数据，不推进计时、速度、里程或能耗。 */
    fun updateLocationMetadata(accuracyM: Double?, altitudeM: Double?): SpeedSnapshot {
        snapshot = snapshot.copy(
            accuracyM = accuracyM ?: snapshot.accuracyM,
            altitudeM = altitudeM ?: snapshot.altitudeM,
        )
        return current()
    }

    /** 高频 GPS 速度回调只刷新当前值与极速，不重复累计时间和里程。 */
    fun updateCurrentSpeed(
        rawSpeedKmh: Double,
        correctionPercent: Double,
        accuracyM: Double? = null,
        altitudeM: Double? = null,
    ): SpeedSnapshot {
        this.correctionPercent = SpeedCalculator.normalizeCorrection(correctionPercent)
        rawCurrentSpeedKmh = rawSpeedKmh.coerceAtLeast(0.0)
        if (snapshot.running) rawMaxSpeedKmh = max(rawMaxSpeedKmh, rawCurrentSpeedKmh)
        snapshot = snapshot.copy(
            currentSpeedKmh = corrected(rawCurrentSpeedKmh),
            maxSpeedKmh = if (snapshot.running) corrected(rawMaxSpeedKmh) else snapshot.maxSpeedKmh,
            accuracyM = accuracyM ?: snapshot.accuracyM,
            altitudeM = altitudeM ?: snapshot.altitudeM,
        )
        return current()
    }

    fun update(
        timestamp: Long,
        rawSpeedKmh: Double,
        correctionPercent: Double,
        distanceMeters: Double?,
        powerW: Double,
        accuracyM: Double?,
        altitudeM: Double?,
    ): SpeedSnapshot {
        this.correctionPercent = SpeedCalculator.normalizeCorrection(correctionPercent)
        rawCurrentSpeedKmh = rawSpeedKmh.coerceAtLeast(0.0)
        val now = timestamp.coerceAtLeast(lastUpdatedAt)
        if (!snapshot.running) {
            snapshot = snapshot.copy(
                currentSpeedKmh = corrected(rawCurrentSpeedKmh),
                accuracyM = accuracyM,
                altitudeM = altitudeM,
            )
            lastUpdatedAt = now
            return current()
        }
        val deltaMs = (now - lastUpdatedAt).coerceAtLeast(0)
        val deltaHours = deltaMs / 3_600_000.0
        val incrementKm = distanceMeters?.takeIf { it.isFinite() && it >= 0 }?.div(1000)
            ?: (rawCurrentSpeedKmh * deltaHours)
        val distance = snapshot.distanceKm + incrementKm
        val start = snapshot.startTime ?: now
        val elapsed = (now - start).coerceAtLeast(0)
        val hours = elapsed / 3_600_000.0
        rawMaxSpeedKmh = max(rawMaxSpeedKmh, rawCurrentSpeedKmh)
        snapshot = snapshot.copy(
            elapsedMs = elapsed,
            currentSpeedKmh = corrected(rawCurrentSpeedKmh),
            maxSpeedKmh = corrected(rawMaxSpeedKmh),
            averageSpeedKmh = corrected(if (hours > 0) distance / hours else 0.0),
            distanceKm = distance,
            energyWh = snapshot.energyWh + powerW.coerceAtLeast(0.0) * deltaHours,
            accuracyM = accuracyM,
            altitudeM = altitudeM,
        )
        lastUpdatedAt = now
        return current()
    }

    fun start(timestamp: Long = System.currentTimeMillis()) {
        val accuracy = snapshot.accuracyM
        val altitude = snapshot.altitudeM
        rawMaxSpeedKmh = rawCurrentSpeedKmh
        snapshot = SpeedSnapshot(
            running = true,
            startTime = timestamp,
            currentSpeedKmh = corrected(rawCurrentSpeedKmh),
            maxSpeedKmh = corrected(rawMaxSpeedKmh),
            accuracyM = accuracy,
            altitudeM = altitude,
        )
        lastUpdatedAt = timestamp
    }

    fun stop(name: String, timestamp: Long = System.currentTimeMillis()): SpeedRecord? {
        val current = snapshot
        val start = current.startTime
        val finalElapsed = if (start != null) (timestamp - start).coerceAtLeast(current.elapsedMs) else current.elapsedMs
        val finalHours = finalElapsed / 3_600_000.0
        val finalAverage = corrected(if (finalHours > 0) current.distanceKm / finalHours else 0.0)
        val record = if (start != null && finalElapsed > 0) {
            SpeedRecord(
                id = UUID.randomUUID().toString(),
                name = name.ifBlank { "车辆" },
                startTime = start,
                endTime = timestamp.coerceAtLeast(start),
                elapsedMs = finalElapsed,
                maxSpeedKmh = current.maxSpeedKmh,
                averageSpeedKmh = finalAverage,
                distanceKm = current.distanceKm,
                energyWh = current.energyWh,
                accuracyM = current.accuracyM,
                altitudeM = current.altitudeM,
            )
        } else null
        snapshot = current.copy(running = false, startTime = null, elapsedMs = finalElapsed, averageSpeedKmh = finalAverage)
        lastUpdatedAt = timestamp
        return record
    }

    fun reset() {
        snapshot = SpeedSnapshot(
            currentSpeedKmh = corrected(rawCurrentSpeedKmh),
            accuracyM = snapshot.accuracyM,
            altitudeM = snapshot.altitudeM,
        )
        rawMaxSpeedKmh = 0.0
        lastUpdatedAt = 0
    }

    fun applyCorrection(correctionPercent: Double): SpeedSnapshot {
        this.correctionPercent = SpeedCalculator.normalizeCorrection(correctionPercent)
        val hours = snapshot.elapsedMs / 3_600_000.0
        snapshot = snapshot.copy(
            currentSpeedKmh = corrected(rawCurrentSpeedKmh),
            maxSpeedKmh = corrected(rawMaxSpeedKmh),
            averageSpeedKmh = corrected(if (hours > 0) snapshot.distanceKm / hours else 0.0),
        )
        return current()
    }

    private fun corrected(rawSpeedKmh: Double): Double =
        SpeedCalculator.correctSpeed(rawSpeedKmh, correctionPercent)
}
