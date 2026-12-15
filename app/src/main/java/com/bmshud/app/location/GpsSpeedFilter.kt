package com.bmshud.app.location

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class GpsFix(
    val latitude: Double,
    val longitude: Double,
    val timestamp: Long,
    val accuracyM: Double?,
    val reportedSpeedMps: Double?,
    val altitudeM: Double?,
    val elapsedRealtimeMs: Long? = null,
    val speedAccuracyMps: Double? = null,
    val provider: String = "",
    /** false 表示该样本只提供多普勒速度，不能参与坐标距离计算。 */
    val coordinateUsable: Boolean = true,
)

data class FilteredGpsFix(
    val speedMps: Double? = null,
    val distanceMeters: Double? = null,
    val accuracyM: Double? = null,
    val coordinateAccepted: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeM: Double? = null,
    val timestamp: Long = 0,
    val reason: String = "",
)

/** 将 GNSS 多普勒速度与坐标位移速度融合，并隔离未确认的跳点。 */
class GpsSpeedFilter {
    private var lastFix: GpsFix? = null
    private var lastOutputSpeedMps: Double? = null
    private var lastOutputAt = 0L
    private val recentSpeeds = ArrayDeque<SpeedSample>()
    private var pendingSpike: PendingSpike? = null
    private var lastCandidateSpeedMps: Double? = null
    private var lastCandidateDeltaMps: Double? = null
    private var lastCandidateAt = 0L

    fun reset() {
        lastFix = null
        lastOutputSpeedMps = null
        lastOutputAt = 0
        recentSpeeds.clear()
        pendingSpike = null
        lastCandidateSpeedMps = null
        lastCandidateDeltaMps = null
        lastCandidateAt = 0L
    }

    fun update(input: GpsFix): FilteredGpsFix {
        val wallTimestamp = input.timestamp.takeIf { it > 0 } ?: System.currentTimeMillis()
        val sampleTime = input.elapsedRealtimeMs?.takeIf { it > 0 } ?: wallTimestamp
        val coordinateValid = input.coordinateUsable &&
            input.latitude in -90.0..90.0 && input.longitude in -180.0..180.0 &&
            !(input.latitude == 0.0 && input.longitude == 0.0)
        val accuracy = input.accuracyM
        val speedAccuracy = input.speedAccuracyMps?.takeIf { it.isFinite() && it >= 0 }
            ?: when (input.provider) {
                "network" -> NETWORK_SPEED_UNCERTAINTY_MPS
                "tencent" -> TENCENT_SPEED_UNCERTAINTY_MPS
                else -> null
            }?.takeIf { input.reportedSpeedMps != null }
        var reportedSpeed = input.reportedSpeedMps?.takeIf { it.isFinite() && it in 0.0..MAX_SPEED_MPS }
        if (accuracy != null && (!accuracy.isFinite() || accuracy !in 0.0..MAX_ACCEPTED_ACCURACY_M)) {
            pendingSpike = null
            return result(input, wallTimestamp, accuracy = accuracy, reason = "accuracy")
        }
        if (reportedSpeed != null && reportedSpeed < 0) reportedSpeed = null
        if (speedAccuracy != null && speedAccuracy > MAX_USABLE_SPEED_ACCURACY_MPS) reportedSpeed = null
        val point = input.copy(timestamp = wallTimestamp, elapsedRealtimeMs = sampleTime).takeIf { coordinateValid }
        val distanceState = resolveDistanceState(point, reportedSpeed, sampleTime)
        val selection = selectCandidate(reportedSpeed, distanceState.speedMps, accuracy, speedAccuracy, sampleTime)
        val candidate = selection.speedMps
        if (candidate == null || !candidate.isFinite()) {
            pendingSpike = null
            commitCoordinate(point, distanceState, allowed = true, forceRebase = false)
            return result(
                input,
                wallTimestamp,
                accuracy,
                coordinateAccepted = distanceState.coordinateAccepted,
                reason = selection.reason.ifEmpty { distanceState.reason.ifEmpty { "no-speed" } },
            )
        }
        val confirmation = confirmCandidate(selection, speedAccuracy, sampleTime)
        if (!confirmation.accepted || confirmation.speedMps == null) {
            return result(input, wallTimestamp, accuracy, reason = confirmation.reason)
        }
        val output = smoothSpeed(confirmation.speedMps, selection, speedAccuracy, sampleTime)
        recordAcceptedSpeed(confirmation.speedMps, sampleTime)
        lastOutputSpeedMps = output
        lastOutputAt = sampleTime
        pendingSpike = null

        val trustDistance = distanceState.coordinateAccepted && distanceState.distanceMeters != null &&
            !selection.rejectCoordinate && (accuracy == null || accuracy <= MAX_FUSION_ACCURACY_M)
        val coordinateDistanceRejected = !distanceState.coordinateAccepted && distanceState.reason == "distance-jump"
        val forceRebase = point != null && selection.source == Source.REPORTED &&
            (selection.rejectCoordinate || coordinateDistanceRejected) && selection.reason != "stationary-over-drift" &&
            (accuracy == null || accuracy <= MAX_DISTANCE_ACCURACY_M)
        commitCoordinate(point, distanceState, !selection.rejectCoordinate, forceRebase)
        return result(
            input,
            wallTimestamp,
            accuracy,
            speedMps = output,
            distanceMeters = if (trustDistance) distanceState.distanceMeters else null,
            coordinateAccepted = distanceState.coordinateAccepted && !selection.rejectCoordinate,
            reason = if (selection.sourcesAgree) "fused" else selection.source.name.lowercase(),
        )
    }

    private fun resolveDistanceState(point: GpsFix?, reportedSpeed: Double?, now: Long): DistanceState {
        val previous = lastFix
        if (point == null) return DistanceState(reason = "coordinate")
        if (previous == null) return DistanceState(coordinateAccepted = true, shouldRebase = true, reason = "first-fix")
        val elapsed = (now - sampleTime(previous)) / 1000.0
        if (!elapsed.isFinite() || elapsed <= 0) return DistanceState(reason = "time")
        if (elapsed > FIX_REBASE_INTERVAL_SECONDS) {
            return DistanceState(coordinateAccepted = true, shouldRebase = true, reason = "rebase")
        }
        if (elapsed < MIN_DISTANCE_INTERVAL_SECONDS) {
            return DistanceState(coordinateAccepted = true, reason = "short-interval")
        }
        if (elapsed > MAX_DISTANCE_INTERVAL_SECONDS) {
            return DistanceState(coordinateAccepted = true, shouldRebase = true, reason = "long-interval")
        }
        val distance = distanceMeters(previous, point)
        val worstAccuracy = max(previous.accuracyM ?: 0.0, point.accuracyM ?: 0.0)
        val referenceSpeed = max(lastOutputSpeedMps ?: 0.0, reportedSpeed ?: 0.0)
        val dynamicMaximum = min(MAX_SPEED_MPS, max(18.0, referenceSpeed + elapsed * 8 + 6))
        val allowance = min(18.0, worstAccuracy * 0.30)
        val maximumDistance = max(25.0, dynamicMaximum * elapsed + allowance)
        val accepted = (point.accuracyM == null || point.accuracyM <= MAX_DISTANCE_ACCURACY_M) &&
            distance <= maximumDistance
        return DistanceState(
            distanceMeters = distance.takeIf { accepted },
            speedMps = (distance / elapsed).takeIf { accepted },
            coordinateAccepted = accepted,
            shouldRebase = accepted,
            reason = if (accepted) "distance" else "distance-jump",
        )
    }

    private fun selectCandidate(
        reported: Double?,
        distance: Double?,
        accuracy: Double?,
        speedAccuracy: Double?,
        now: Long,
    ): Selection {
        val distanceUsable = distance != null && distance.isFinite() &&
            (accuracy == null || accuracy <= MAX_FUSION_ACCURACY_M)
        val reportedUsable = reported != null && reported.isFinite() &&
            (speedAccuracy == null || speedAccuracy <= MAX_USABLE_SPEED_ACCURACY_MPS)
        val reportedReliable = reportedUsable &&
            (speedAccuracy == null || speedAccuracy <= RELIABLE_SPEED_ACCURACY_MPS)
        val previous = lastOutputSpeedMps ?: recentMedian(now)
        if (!reportedUsable && !distanceUsable) return Selection(reason = "no-speed")
        if (reportedUsable && distanceUsable) {
            val difference = abs(reported!! - distance!!)
            val tolerance = max(2.5, min(8.0, max(reported, distance) * 0.30))
            if (difference <= tolerance) {
                val distanceWeight = when {
                    accuracy == null -> 0.04
                    accuracy <= 8 -> 0.08
                    accuracy <= 15 -> 0.06
                    else -> 0.04
                }
                return Selection(
                    speedMps = reported * (1 - distanceWeight) + distance * distanceWeight,
                    sourcesAgree = true,
                    source = Source.FUSED,
                )
            }
            val wasMoving = previous != null && previous > 3
            if (reported <= 1.0 && distance >= 3.0 && !wasMoving) {
                return Selection(reported, source = Source.REPORTED, rejectCoordinate = true, reason = "stationary-over-drift")
            }
            if (reported <= 1.0 && distance >= 3.0 && wasMoving) {
                return Selection(distance, source = Source.DISTANCE, reason = "reported-dropout")
            }
            if (previous != null) {
                val outputElapsed = if (lastOutputAt > 0) ((now - lastOutputAt) / 1000.0).coerceIn(0.2, 5.0) else 1.0
                val distanceElapsed = lastFix?.let { ((now - it.timestamp) / 1000.0).coerceIn(0.2, 5.0) } ?: outputElapsed
                val reportedAllowance = 4 + outputElapsed * 14
                val distanceAllowance = 2 + distanceElapsed * 2
                val reportedDelta = abs(reported - previous)
                val distanceDelta = abs(distance - previous)
                val distanceIsJump = distance - previous > distanceAllowance
                if (distanceIsJump && reported - previous <= reportedAllowance) {
                    return Selection(reported, source = Source.REPORTED, rejectCoordinate = true, reason = "distance-jump")
                }
                if (reportedReliable && reportedDelta <= reportedAllowance) {
                    return Selection(
                        reported,
                        source = Source.REPORTED,
                        rejectCoordinate = distanceIsJump,
                        reason = "reported-reliable",
                    )
                }
                if (reported - previous <= reportedAllowance && reported >= previous) {
                    return Selection(reported, source = Source.REPORTED, rejectCoordinate = distanceIsJump, reason = "reported-responsive")
                }
                return if (distanceDelta + 0.8 < reportedDelta) {
                    Selection(distance, source = Source.DISTANCE, reason = "source-disagreement")
                } else {
                    Selection(reported, source = Source.REPORTED, rejectCoordinate = distanceIsJump, reason = "source-disagreement")
                }
            }
            return if (distance <= reported) Selection(distance, source = Source.DISTANCE)
            else Selection(reported, source = Source.REPORTED, rejectCoordinate = true)
        }
        return if (reportedUsable) Selection(reported, source = Source.REPORTED)
        else Selection(distance, source = Source.DISTANCE)
    }

    private fun confirmCandidate(selection: Selection, speedAccuracy: Double?, now: Long): Confirmation {
        val candidate = selection.speedMps ?: return Confirmation(false, reason = "no-speed")
        purgeRecent(now)
        val recentValues = recentSpeeds.map { it.speedMps }
        val recentMedian = recentValues.medianOrNull()
        val recentSpread = if (recentValues.isEmpty()) 0.0 else recentValues.max() - recentValues.min()
        val latest = recentValues.lastOrNull() ?: lastOutputSpeedMps
        val elapsed = if (lastOutputAt > 0) ((now - lastOutputAt) / 1000.0).coerceIn(0.2, 5.0) else 1.0
        val speedDelta = latest?.let { candidate - it }
        val recentDelta = if (recentValues.size >= 2) recentValues.last() - recentValues[recentValues.lastIndex - 1] else null
        val candidateDelta = recentValues.lastOrNull()?.let { candidate - it }
        // 根据样本间隔和速度误差判断变化是否可信，不依赖某个固定车速阈值。
        val uncertainty = max(BASE_SPEED_UNCERTAINTY_MPS, speedAccuracy ?: BASE_SPEED_UNCERTAINTY_MPS)
        val riseLimit = when {
            selection.sourcesAgree -> MAX_ACCELERATION_FUSED_MPS2
            selection.source == Source.REPORTED && (speedAccuracy == null || speedAccuracy <= RELIABLE_SPEED_ACCURACY_MPS) ->
                MAX_ACCELERATION_RELIABLE_MPS2
            selection.source == Source.DISTANCE -> MAX_ACCELERATION_DISTANCE_MPS2
            else -> MAX_ACCELERATION_UNCERTAIN_MPS2
        }
        val fallLimit = when {
            selection.sourcesAgree -> MAX_DECELERATION_FUSED_MPS2
            selection.source == Source.REPORTED && (speedAccuracy == null || speedAccuracy <= RELIABLE_SPEED_ACCURACY_MPS) ->
                MAX_DECELERATION_RELIABLE_MPS2
            selection.source == Source.DISTANCE -> MAX_DECELERATION_DISTANCE_MPS2
            else -> MAX_DECELERATION_UNCERTAIN_MPS2
        }
        val effectiveRise = speedDelta?.let { (it - uncertainty * 2).coerceAtLeast(0.0) / elapsed } ?: 0.0
        val effectiveFall = speedDelta?.let { (-it - uncertainty * 2).coerceAtLeast(0.0) / elapsed } ?: 0.0
        val physicallyImplausible = effectiveRise > riseLimit || effectiveFall > fallLimit
        val followsTrend = recentDelta != null && candidateDelta != null && abs(recentDelta) >= 0.35 &&
            recentDelta * candidateDelta > 0
        val medianTolerance = max(3.0, max(uncertainty * 2.5, min(8.0, (recentMedian ?: 0.0) * 0.18)))
        val medianJump = recentMedian != null && recentValues.size >= 2 && recentSpread <= 4 && !followsTrend &&
            abs(candidate - recentMedian) > medianTolerance
        val unsupportedJump = speedDelta != null && !selection.sourcesAgree &&
            (selection.rejectCoordinate || selection.reason == "source-disagreement") &&
            abs(speedDelta) > max(3.5, uncertainty * 3)
        val confirmedStop = candidate <= 0.45 &&
            (selection.sourcesAgree || selection.source == Source.DISTANCE)
        val requiresConfirmation = !confirmedStop &&
            (physicallyImplausible || medianJump || unsupportedJump)
        if (!requiresConfirmation) {
            pendingSpike = null
            return Confirmation(true, candidate)
        }
        val pending = pendingSpike
        val tolerance = max(2.5, max(uncertainty * 2.5, candidate * 0.15))
        val matches = pending != null && now - pending.lastAt <= SPIKE_CONFIRM_WINDOW_MS &&
            abs(candidate - pending.speedMps) <= tolerance
        if (!matches) {
            pendingSpike = PendingSpike(candidate, 1, now, now)
            return Confirmation(false, reason = "speed-spike")
        }
        val count = pending!!.count + 1
        val confirmed = (pending.speedMps * pending.count + candidate) / count
        pendingSpike = PendingSpike(confirmed, count, pending.firstAt, now)
        val severeJump = effectiveRise > riseLimit * 1.8 || effectiveFall > fallLimit * 1.8
        val required = if (severeJump || unsupportedJump) 3 else 2
        return if (count >= required) Confirmation(true, confirmed, "speed-confirmed")
        else Confirmation(false, reason = "speed-confirming")
    }

    private fun smoothSpeed(
        candidate: Double,
        selection: Selection,
        speedAccuracy: Double?,
        now: Long,
    ): Double {
        val previousCandidate = lastCandidateSpeedMps
        val previousDelta = lastCandidateDeltaMps
        val candidateDelta = previousCandidate?.let { candidate - it }
        val candidateElapsed = if (lastCandidateAt > 0) ((now - lastCandidateAt) / 1000.0).coerceIn(0.2, 5.0) else 1.0
        val candidateAcceleration = candidateDelta?.div(candidateElapsed)
        lastCandidateSpeedMps = candidate
        lastCandidateDeltaMps = candidateDelta
        lastCandidateAt = now
        val previous = lastOutputSpeedMps ?: return if (candidate < 0.35) 0.0 else candidate
        if (candidate < 0.45) return 0.0
        val delta = candidate - previous
        val directionReversed = candidateDelta != null && previousDelta != null && candidateDelta * previousDelta < 0
        val sustainedTrend = candidateDelta != null && candidateAcceleration != null && previousDelta != null &&
            candidateDelta * previousDelta > 0 &&
            abs(candidateAcceleration) >= 0.35
        val reliableDoppler = selection.source in listOf(Source.REPORTED, Source.FUSED) &&
            (speedAccuracy == null || speedAccuracy <= RELIABLE_SPEED_ACCURACY_MPS)
        val weight = when {
            delta < 0 && candidate < 2 -> 0.96
            abs(delta) < 0.35 -> 0.55
            directionReversed && abs(candidateAcceleration ?: 0.0) < 2.5 -> 0.58
            sustainedTrend && reliableDoppler -> 0.96
            sustainedTrend -> 0.93
            selection.sourcesAgree -> 0.94
            abs(delta) >= 3 -> 0.90
            reliableDoppler -> 0.90
            else -> 0.82
        }
        val speed = previous + delta * weight
        return speed.coerceIn(0.0, MAX_SPEED_MPS).let { if (it < 0.35) 0.0 else it }
    }

    private fun recordAcceptedSpeed(speedMps: Double, now: Long) {
        purgeRecent(now)
        recentSpeeds.addLast(SpeedSample(now, speedMps))
        while (recentSpeeds.size > MAX_RECENT_SPEEDS) recentSpeeds.removeFirst()
    }

    private fun recentMedian(now: Long): Double? {
        purgeRecent(now)
        return recentSpeeds.map { it.speedMps }.medianOrNull()
    }

    private fun purgeRecent(now: Long) {
        while (recentSpeeds.firstOrNull()?.let { now - it.timestamp > RECENT_SPEED_WINDOW_MS } == true) {
            recentSpeeds.removeFirst()
        }
    }

    private fun commitCoordinate(point: GpsFix?, state: DistanceState, allowed: Boolean, forceRebase: Boolean) {
        if (point == null || (!allowed && !forceRebase)) return
        if (forceRebase || state.shouldRebase || lastFix == null) lastFix = point
    }

    private fun sampleTime(fix: GpsFix): Long = fix.elapsedRealtimeMs?.takeIf { it > 0 } ?: fix.timestamp

    private fun result(
        input: GpsFix,
        now: Long,
        accuracy: Double?,
        speedMps: Double? = null,
        distanceMeters: Double? = null,
        coordinateAccepted: Boolean = false,
        reason: String,
    ) = FilteredGpsFix(
        speedMps = speedMps,
        distanceMeters = distanceMeters,
        accuracyM = accuracy,
        coordinateAccepted = coordinateAccepted,
        latitude = input.latitude.takeIf { coordinateAccepted },
        longitude = input.longitude.takeIf { coordinateAccepted },
        altitudeM = input.altitudeM,
        timestamp = now,
        reason = reason,
    )

    private fun distanceMeters(from: GpsFix, to: GpsFix): Double {
        val radius = 6_371_000.0
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val deltaLat = Math.toRadians(to.latitude - from.latitude)
        val deltaLng = Math.toRadians(to.longitude - from.longitude)
        val a = sin(deltaLat / 2) * sin(deltaLat / 2) +
            cos(lat1) * cos(lat2) * sin(deltaLng / 2) * sin(deltaLng / 2)
        return radius * 2 * atan2(sqrt(a), sqrt(max(0.0, 1 - a)))
    }

    private fun List<Double>.medianOrNull(): Double? {
        if (isEmpty()) return null
        val sorted = sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[middle] else (sorted[middle - 1] + sorted[middle]) / 2
    }

    private data class SpeedSample(val timestamp: Long, val speedMps: Double)
    private data class PendingSpike(val speedMps: Double, val count: Int, val firstAt: Long, val lastAt: Long)
    private data class DistanceState(
        val distanceMeters: Double? = null,
        val speedMps: Double? = null,
        val coordinateAccepted: Boolean = false,
        val shouldRebase: Boolean = false,
        val reason: String = "",
    )
    private enum class Source { NONE, REPORTED, DISTANCE, FUSED }
    private data class Selection(
        val speedMps: Double? = null,
        val sourcesAgree: Boolean = false,
        val source: Source = Source.NONE,
        val rejectCoordinate: Boolean = false,
        val reason: String = "",
    )
    private data class Confirmation(val accepted: Boolean, val speedMps: Double? = null, val reason: String = "")

    companion object {
        const val MAX_ACCEPTED_ACCURACY_M = 80.0
        const val MAX_SPEED_MPS = 70.0
        private const val MAX_DISTANCE_ACCURACY_M = 50.0
        private const val MAX_FUSION_ACCURACY_M = 35.0
        private const val MAX_USABLE_SPEED_ACCURACY_MPS = 8.0
        private const val RELIABLE_SPEED_ACCURACY_MPS = 3.0
        private const val NETWORK_SPEED_UNCERTAINTY_MPS = 6.0
        private const val TENCENT_SPEED_UNCERTAINTY_MPS = 3.5
        private const val BASE_SPEED_UNCERTAINTY_MPS = 0.8
        private const val MAX_ACCELERATION_FUSED_MPS2 = 14.0
        private const val MAX_ACCELERATION_RELIABLE_MPS2 = 12.0
        private const val MAX_ACCELERATION_DISTANCE_MPS2 = 9.0
        private const val MAX_ACCELERATION_UNCERTAIN_MPS2 = 7.0
        private const val MAX_DECELERATION_FUSED_MPS2 = 18.0
        private const val MAX_DECELERATION_RELIABLE_MPS2 = 15.0
        private const val MAX_DECELERATION_DISTANCE_MPS2 = 12.0
        private const val MAX_DECELERATION_UNCERTAIN_MPS2 = 9.0
        private const val MIN_DISTANCE_INTERVAL_SECONDS = 0.65
        private const val MAX_DISTANCE_INTERVAL_SECONDS = 10.0
        private const val FIX_REBASE_INTERVAL_SECONDS = 12.0
        private const val RECENT_SPEED_WINDOW_MS = 6_000L
        private const val MAX_RECENT_SPEEDS = 5
        private const val SPIKE_CONFIRM_WINDOW_MS = 3_500L
    }
}
