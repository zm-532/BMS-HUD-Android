package com.bmshud.app.ride

import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.RideSnapshot
import com.bmshud.app.model.RideTelemetryPoint
import com.bmshud.app.model.TrackPoint
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

data class RideUpdateInput(
    val timestamp: Long = System.currentTimeMillis(),
    val offlineAt: Long? = null,
    val speedKmh: Double? = null,
    val gpsSpeedKmh: Double? = null,
    val gpsDistance30sMeters: Double? = null,
    val accelerationStdDev: Double? = null,
    val voltageV: Double? = null,
    val currentA: Double? = null,
    val gpsAvailable: Boolean? = null,
    val accelerationAvailable: Boolean? = null,
    val bmsMetricsAvailable: Boolean? = null,
    val online: Boolean? = null,
    val startRecognitionEnabled: Boolean? = null,
)

/**
 * 与小程序一致的非对称骑行状态机。类本身不创建定时器，所有积分只使用时间戳差值。
 */
class RideManager(
    private val onRideStart: (RideSnapshot) -> Unit = {},
    private val buildTrack: (RideSnapshot) -> List<TrackPoint> = { emptyList() },
    private val onRideEnd: (RideSnapshot, RideRecord) -> Unit = { _, _ -> },
    private val startHoldMs: Long = DEFAULT_START_HOLD_MS,
    private val stopHoldMs: Long = DEFAULT_STOP_HOLD_MS,
    private val sampleIntervalMs: Long = DEFAULT_SAMPLE_INTERVAL_MS,
) {
    private var snapshot = RideSnapshot()
    private var latest = LatestInput()
    private var lastTimestamp = 0L
    private var lastDecisionAt: Long? = null
    private var lastSampleAt: Long? = null
    private var startCandidateAt: Long? = null
    private var stopCandidateAt: Long? = null
    private var lastActiveAt: Long? = null
    private var powerSampleSum = 0.0
    private var powerSampleCount = 0L
    private val startEvidenceSamples = mutableListOf<Sample>()
    private val checkpoints = mutableListOf<Checkpoint>()
    private var lastActiveCheckpoint: Checkpoint? = null
    private val telemetrySamples = mutableListOf<RideTelemetryPoint>()
    private val startRequiredSamples = max(2, floor(startHoldMs / sampleIntervalMs * START_REQUIRED_RATIO).toInt())
    private val startMinimumSpanMs = min(START_MIN_SPAN_MS, startHoldMs)
    private val checkpointRetentionMs = stopHoldMs + STATISTICS_CHECKPOINT_MARGIN_MS

    fun current(): RideSnapshot = snapshot.copy()

    fun update(input: RideUpdateInput): RideSnapshot {
        val timestamp = resolveTimestamp(input.timestamp)
        mergeLatest(input)
        if (!latest.online) {
            val offlineAt = (input.offlineAt ?: timestamp).coerceAtMost(timestamp)
            startEvidenceSamples.clear()
            startCandidateAt = null
            lastDecisionAt = null
            if (snapshot.isRiding) {
                val endAt = if (stopCandidateAt != null && lastActiveAt != null) min(offlineAt, lastActiveAt!!) else offlineAt
                finishRide(endAt, timestamp)
            }
            stopCandidateAt = null
            latest = latest.copy(voltageV = 0.0, currentA = 0.0, bmsMetricsAvailable = false)
            return current()
        }

        val evaluate = shouldEvaluate(timestamp)
        if (!snapshot.isRiding) {
            if (!latest.startRecognitionEnabled) {
                startEvidenceSamples.clear()
                startCandidateAt = null
                return current()
            }
            if (evaluate) detectStart(timestamp, captureSample(timestamp))
            return current()
        }

        val sample = captureSample(timestamp)
        updateStatistics(timestamp, force = false, sample)
        if (evaluate) detectStop(timestamp, sample)
        return current()
    }

    private fun resolveTimestamp(value: Long): Long {
        val current = value.takeIf { it > 0 } ?: System.currentTimeMillis()
        return max(lastTimestamp, current).also { lastTimestamp = it }
    }

    private fun mergeLatest(input: RideUpdateInput) {
        latest = latest.copy(
            speedKmh = input.speedKmh?.coerceAtLeast(0.0) ?: latest.speedKmh,
            gpsSpeedKmh = input.gpsSpeedKmh?.coerceAtLeast(0.0) ?: latest.gpsSpeedKmh,
            gpsDistance30sMeters = input.gpsDistance30sMeters?.coerceAtLeast(0.0) ?: latest.gpsDistance30sMeters,
            accelerationStdDev = input.accelerationStdDev?.coerceAtLeast(0.0) ?: latest.accelerationStdDev,
            voltageV = input.voltageV?.coerceAtLeast(0.0) ?: latest.voltageV,
            currentA = input.currentA ?: latest.currentA,
            gpsAvailable = input.gpsAvailable ?: (latest.gpsAvailable || input.gpsSpeedKmh != null || input.gpsDistance30sMeters != null),
            accelerationAvailable = input.accelerationAvailable ?: (latest.accelerationAvailable || input.accelerationStdDev != null),
            bmsMetricsAvailable = input.bmsMetricsAvailable ?: (latest.bmsMetricsAvailable || input.voltageV != null || input.currentA != null),
            online = input.online ?: latest.online,
            startRecognitionEnabled = input.startRecognitionEnabled ?: latest.startRecognitionEnabled,
        )
        if (!latest.gpsAvailable) latest = latest.copy(speedKmh = 0.0, gpsSpeedKmh = 0.0, gpsDistance30sMeters = 0.0)
        if (!latest.accelerationAvailable) latest = latest.copy(accelerationStdDev = 0.0)
        if (!latest.bmsMetricsAvailable) latest = latest.copy(voltageV = 0.0, currentA = 0.0)
    }

    private fun shouldEvaluate(timestamp: Long): Boolean {
        val previous = lastDecisionAt
        if (previous != null && timestamp - previous < sampleIntervalMs) return false
        lastDecisionAt = timestamp
        return true
    }

    private fun captureSample(timestamp: Long) = Sample(
        timestamp = timestamp,
        speedKmh = latest.speedKmh,
        gpsSpeedKmh = latest.gpsSpeedKmh,
        gpsDistance30sMeters = latest.gpsDistance30sMeters,
        accelerationStdDev = latest.accelerationStdDev,
        voltageV = latest.voltageV,
        currentA = latest.currentA,
        gpsAvailable = latest.gpsAvailable,
        accelerationAvailable = latest.accelerationAvailable,
        bmsMetricsAvailable = latest.bmsMetricsAvailable,
    )

    private fun hasStartEvidence(sample: Sample): Boolean {
        val gpsMoving = sample.gpsAvailable && sample.gpsSpeedKmh > START_GPS_SPEED_THRESHOLD_KMH
        val gpsDistanceMoved = sample.gpsAvailable && sample.gpsDistance30sMeters > START_GPS_DISTANCE_THRESHOLD_METERS
        val phoneMoving = sample.accelerationAvailable && sample.accelerationStdDev > START_ACCELERATION_STD_DEV_THRESHOLD
        val powered = sample.bmsMetricsAvailable && power(sample) > START_POWER_THRESHOLD_W
        return (gpsMoving && (powered || phoneMoving)) ||
            (gpsDistanceMoved && (gpsMoving || powered || phoneMoving)) ||
            (powered && phoneMoving)
    }

    private fun detectStart(timestamp: Long, sample: Sample) {
        val evidenceSample = sample.copy(startEvidence = hasStartEvidence(sample))
        startEvidenceSamples += evidenceSample
        startEvidenceSamples.removeAll { it.timestamp < timestamp - startHoldMs }
        val active = startEvidenceSamples.filter(Sample::startEvidence)
        startCandidateAt = active.firstOrNull()?.timestamp
        if (!evidenceSample.startEvidence || active.size < startRequiredSamples) return
        if (active.last().timestamp - active.first().timestamp < startMinimumSpanMs) return
        startRide(active.first().timestamp, timestamp)
    }

    private fun startRide(startTimestamp: Long, confirmationTimestamp: Long) {
        val replay = startEvidenceSamples.filter { it.timestamp in startTimestamp..confirmationTimestamp }
        val first = replay.firstOrNull() ?: captureSample(startTimestamp)
        val firstPower = power(first)
        snapshot = RideSnapshot(
            isRiding = true,
            rideStartTime = startTimestamp,
            maxSpeedKmh = first.speedKmh.coerceAtLeast(0.0),
            maxPowerW = firstPower.coerceAtLeast(0.0),
            averagePowerW = firstPower,
            lastUpdatedAt = startTimestamp,
        )
        powerSampleSum = firstPower
        powerSampleCount = 1
        lastSampleAt = startTimestamp
        lastActiveAt = startTimestamp.takeIf { isMovementActive(first) }
        checkpoints.clear()
        lastActiveCheckpoint = null
        telemetrySamples.clear()
        appendTelemetry(first)
        recordCheckpoint(startTimestamp)
        replay.drop(1).forEach { updateStatistics(it.timestamp, force = true, it) }
        startEvidenceSamples.clear()
        startCandidateAt = null
        stopCandidateAt = null
        onRideStart(current())
    }

    private fun updateStatistics(timestamp: Long, force: Boolean, sample: Sample): Boolean {
        val start = snapshot.rideStartTime ?: return false
        val previous = lastSampleAt
        if (previous == null) {
            lastSampleAt = timestamp
            return false
        }
        val deltaMs = timestamp - previous
        if (deltaMs <= 0 || (!force && deltaMs < sampleIntervalMs)) return false
        val speed = sample.speedKmh.coerceAtLeast(0.0)
        val deltaHours = deltaMs / 3_600_000.0
        val power = power(sample)
        val elapsedSamples = floor(deltaMs.toDouble() / sampleIntervalMs).toLong()
        var next = snapshot.copy(
            distanceKm = snapshot.distanceKm + speed * deltaHours,
            maxSpeedKmh = max(snapshot.maxSpeedKmh, speed),
            maxPowerW = max(snapshot.maxPowerW, power),
        )
        if (elapsedSamples > 0) {
            powerSampleSum += power * elapsedSamples
            powerSampleCount += elapsedSamples
            next = next.copy(averagePowerW = powerSampleSum / powerSampleCount)
        }
        if (power > 0) next = next.copy(consumedWh = next.consumedWh + power * deltaHours)
        val duration = max(0, timestamp - start)
        val hours = duration / 3_600_000.0
        snapshot = next.copy(
            ridingDurationMs = duration,
            averageSpeedKmh = if (hours > 0) next.distanceKm / hours else 0.0,
            lastUpdatedAt = timestamp,
        )
        lastSampleAt = timestamp
        if (isMovementActive(sample)) lastActiveAt = timestamp
        appendTelemetry(sample)
        recordCheckpoint(timestamp)
        return true
    }

    private fun hasStopEvidence(sample: Sample): Boolean {
        val gpsStationary = sample.gpsAvailable && sample.gpsSpeedKmh < STOP_GPS_SPEED_THRESHOLD_KMH &&
            sample.gpsDistance30sMeters < STOP_GPS_DISTANCE_THRESHOLD_METERS
        val bmsStationary = sample.bmsMetricsAvailable &&
            (abs(power(sample)) < STOP_POWER_THRESHOLD_W || abs(sample.currentA) < STOP_CURRENT_THRESHOLD_A)
        val phoneStationary = sample.accelerationAvailable && sample.accelerationStdDev < STOP_ACCELERATION_STD_DEV_THRESHOLD
        return (gpsStationary && (bmsStationary || phoneStationary)) ||
            (!sample.gpsAvailable && bmsStationary && phoneStationary)
    }

    private fun isMovementActive(sample: Sample): Boolean {
        val gpsMoving = sample.gpsAvailable && sample.gpsSpeedKmh >= STOP_GPS_SPEED_THRESHOLD_KMH
        val power = power(sample)
        val powered = sample.bmsMetricsAvailable && power >= STOP_POWER_THRESHOLD_W
        val supportedPhoneMovement = sample.accelerationAvailable &&
            sample.accelerationStdDev > START_ACCELERATION_STD_DEV_THRESHOLD &&
            ((sample.gpsAvailable && sample.gpsSpeedKmh >= 0.5) || (sample.bmsMetricsAvailable && power >= 20))
        return gpsMoving || powered || supportedPhoneMovement
    }

    private fun detectStop(timestamp: Long, sample: Sample) {
        if (!hasStopEvidence(sample)) {
            stopCandidateAt = null
            return
        }
        if (stopCandidateAt == null) {
            stopCandidateAt = timestamp
            if (stopHoldMs == 0L) finishRide(lastActiveAt ?: timestamp, timestamp)
            return
        }
        if (timestamp - stopCandidateAt!! >= stopHoldMs) finishRide(lastActiveAt ?: stopCandidateAt!!, timestamp)
    }

    private fun recordCheckpoint(timestamp: Long) {
        val checkpoint = Checkpoint(timestamp, snapshot.copy(), powerSampleSum, powerSampleCount, lastSampleAt, lastActiveAt)
        checkpoints += checkpoint
        if (lastActiveAt == timestamp) lastActiveCheckpoint = checkpoint
        checkpoints.removeAll { it.timestamp < timestamp - checkpointRetentionMs }
    }

    private fun restoreAt(timestamp: Long): Boolean {
        val checkpoint = checkpoints.lastOrNull { it.timestamp <= timestamp }
            ?: lastActiveCheckpoint?.takeIf { it.timestamp <= timestamp }
            ?: return false
        snapshot = checkpoint.snapshot.copy()
        powerSampleSum = checkpoint.powerSampleSum
        powerSampleCount = checkpoint.powerSampleCount
        lastSampleAt = checkpoint.lastSampleAt
        lastActiveAt = checkpoint.lastActiveAt
        return true
    }

    private fun finishRide(endTimestamp: Long, confirmationTimestamp: Long) {
        val start = snapshot.rideStartTime ?: return
        if (!snapshot.isRiding) return
        val confirmedAt = max(start, confirmationTimestamp)
        val requestedEnd = max(start, min(confirmedAt, endTimestamp))
        if (lastSampleAt != null && requestedEnd < lastSampleAt!!) restoreAt(requestedEnd)
        else updateStatistics(requestedEnd, true, captureSample(requestedEnd))
        val duration = max(0, requestedEnd - start)
        val hours = duration / 3_600_000.0
        snapshot = snapshot.copy(
            isRiding = false,
            rideEndTime = requestedEnd,
            ridingDurationMs = duration,
            averageSpeedKmh = if (hours > 0) snapshot.distanceKm / hours else 0.0,
            lastUpdatedAt = requestedEnd,
        )
        val finalSnapshot = current()
        // 结束识别可能等待三分钟，曲线只保留回溯后的真实骑行区间。
        val finalTelemetry = compactTelemetry(
            telemetrySamples.filter { it.timestamp in start..requestedEnd },
            MAX_STORED_TELEMETRY_POINTS,
        )
        val record = RideRecord(
            startTime = start,
            endTime = requestedEnd,
            ridingDurationMs = duration,
            distanceKm = roundTo(snapshot.distanceKm, 4),
            maxSpeedKmh = roundTo(snapshot.maxSpeedKmh, 2),
            averageSpeedKmh = roundTo(snapshot.averageSpeedKmh, 2),
            maxPowerW = roundTo(snapshot.maxPowerW, 2),
            averagePowerW = roundTo(snapshot.averagePowerW, 2),
            consumedWh = roundTo(snapshot.consumedWh, 3),
            track = buildTrack(finalSnapshot),
            telemetry = finalTelemetry,
        )
        onRideEnd(finalSnapshot, record)
        startEvidenceSamples.clear()
        startCandidateAt = null
        stopCandidateAt = null
        lastActiveAt = null
        lastSampleAt = null
        powerSampleSum = 0.0
        powerSampleCount = 0
        checkpoints.clear()
        lastActiveCheckpoint = null
        telemetrySamples.clear()
    }

    /** 三项数据在同一个统计 Tick 中落入同一条记录，天然共享时间线。 */
    private fun appendTelemetry(sample: Sample) {
        if (!sample.bmsMetricsAvailable || !sample.speedKmh.isFinite() ||
            !sample.voltageV.isFinite() || !sample.currentA.isFinite()
        ) return
        val point = RideTelemetryPoint(
            timestamp = sample.timestamp,
            speedKmh = roundTo(sample.speedKmh.coerceAtLeast(0.0), 2),
            voltageV = roundTo(sample.voltageV.coerceAtLeast(0.0), 3),
            currentA = roundTo(sample.currentA, 3),
        )
        when {
            telemetrySamples.lastOrNull()?.timestamp == point.timestamp -> {
                telemetrySamples[telemetrySamples.lastIndex] = point
            }
            (telemetrySamples.lastOrNull()?.timestamp ?: Long.MIN_VALUE) < point.timestamp -> {
                telemetrySamples += point
            }
        }
    }

    /** 均匀压缩超长骑行，保留首尾采样并控制历史文件与绘图开销。 */
    private fun compactTelemetry(
        points: List<RideTelemetryPoint>,
        maximum: Int,
    ): List<RideTelemetryPoint> {
        if (points.size <= maximum || maximum <= 1) return points
        val lastIndex = points.lastIndex
        val step = lastIndex.toDouble() / (maximum - 1)
        return List(maximum) { index ->
            points[min(lastIndex, round(index * step).toInt())]
        }
    }

    private fun power(sample: Sample): Double = sample.voltageV * sample.currentA
    private fun roundTo(value: Double, digits: Int): Double {
        val factor = 10.0.pow(digits)
        return round(value * factor) / factor
    }

    private data class LatestInput(
        val speedKmh: Double = 0.0,
        val gpsSpeedKmh: Double = 0.0,
        val gpsDistance30sMeters: Double = 0.0,
        val accelerationStdDev: Double = 0.0,
        val voltageV: Double = 0.0,
        val currentA: Double = 0.0,
        val gpsAvailable: Boolean = false,
        val accelerationAvailable: Boolean = false,
        val bmsMetricsAvailable: Boolean = false,
        val online: Boolean = false,
        val startRecognitionEnabled: Boolean = false,
    )

    private data class Sample(
        val timestamp: Long,
        val speedKmh: Double,
        val gpsSpeedKmh: Double,
        val gpsDistance30sMeters: Double,
        val accelerationStdDev: Double,
        val voltageV: Double,
        val currentA: Double,
        val gpsAvailable: Boolean,
        val accelerationAvailable: Boolean,
        val bmsMetricsAvailable: Boolean,
        val startEvidence: Boolean = false,
    )

    private data class Checkpoint(
        val timestamp: Long,
        val snapshot: RideSnapshot,
        val powerSampleSum: Double,
        val powerSampleCount: Long,
        val lastSampleAt: Long?,
        val lastActiveAt: Long?,
    )

    companion object {
        private const val DEFAULT_START_HOLD_MS = 8_000L
        private const val DEFAULT_STOP_HOLD_MS = 180_000L
        private const val DEFAULT_SAMPLE_INTERVAL_MS = 1_000L
        private const val START_REQUIRED_RATIO = 0.7
        private const val START_MIN_SPAN_MS = 5_000L
        private const val START_GPS_SPEED_THRESHOLD_KMH = 5.0
        private const val START_GPS_DISTANCE_THRESHOLD_METERS = 30.0
        private const val START_ACCELERATION_STD_DEV_THRESHOLD = 0.025
        private const val START_POWER_THRESHOLD_W = 100.0
        private const val STOP_GPS_SPEED_THRESHOLD_KMH = 1.5
        private const val STOP_GPS_DISTANCE_THRESHOLD_METERS = 15.0
        private const val STOP_ACCELERATION_STD_DEV_THRESHOLD = 0.015
        private const val STOP_POWER_THRESHOLD_W = 50.0
        private const val STOP_CURRENT_THRESHOLD_A = 1.0
        private const val STATISTICS_CHECKPOINT_MARGIN_MS = 60_000L
        private const val MAX_STORED_TELEMETRY_POINTS = 12_000
    }
}
