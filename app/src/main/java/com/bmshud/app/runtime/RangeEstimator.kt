package com.bmshud.app.runtime

import com.bmshud.app.location.GpsSpeedFilter
import com.bmshud.app.model.RangeEstimateState
import kotlin.math.max

data class RangeEstimatorInput(
    val timestamp: Long,
    val distanceMeters: Double?,
    val speedKmh: Double,
    val accuracyM: Double?,
    val voltageV: Double?,
    val currentA: Double?,
    val remainingAh: Double?,
    val capacityAh: Double?,
    val nominalCapacityAh: Double?,
    val soc: Double?,
    val gpsAvailable: Boolean,
    val bmsAvailable: Boolean,
    val online: Boolean,
)

/**
 * 根据近期有效 GPS 里程和 BMS 放电量估算综合续航。
 *
 * 该模块只维护看板运行时结果，不修改骑行统计、测速记录或历史备份格式。
 */
class RangeEstimator {
    private data class Sample(
        val timestamp: Long,
        val durationMs: Long,
        val distanceMeters: Double,
        val energyWh: Double,
        val voltageV: Double,
    )

    private data class Totals(
        val durationMs: Long,
        val distanceMeters: Double,
        val energyWh: Double,
        val averageVoltageV: Double,
    ) {
        val qualifies: Boolean
            get() = durationMs >= MINIMUM_DURATION_MS &&
                distanceMeters >= MINIMUM_DISTANCE_METERS &&
                energyWh >= MINIMUM_ENERGY_WH
    }

    private val samples = mutableListOf<Sample>()
    private var lastTickAt: Long? = null
    private var lastPublishedAt = 0L
    private var invalidDataSince: Long? = null
    private var state = RangeEstimateState()

    fun current(): RangeEstimateState = state

    fun reset(): RangeEstimateState {
        samples.clear()
        lastTickAt = null
        lastPublishedAt = 0L
        invalidDataSince = null
        state = RangeEstimateState()
        return state
    }

    fun update(input: RangeEstimatorInput): RangeEstimateState {
        if (!input.online) return reset()
        if (input.timestamp <= 0) return state

        val previousTick = lastTickAt
        if (previousTick == null) {
            lastTickAt = input.timestamp
            return state
        }
        if (input.timestamp <= previousTick) return state
        lastTickAt = input.timestamp

        val elapsedMs = input.timestamp - previousTick
        if (!input.gpsAvailable || !input.bmsAvailable) {
            if (invalidDataSince == null) invalidDataSince = input.timestamp
            if (input.timestamp - (invalidDataSince ?: input.timestamp) >= INVALID_DATA_FALLBACK_MS) {
                samples.clear()
                state = RangeEstimateState()
            }
            return state
        }
        invalidDataSince = null

        // 后台挂起或系统长时间未调度时不补算未知区间，避免里程和能耗时间错位。
        if (elapsedMs > MAXIMUM_INTEGRATION_GAP_MS) return state

        val accuracyValid = input.accuracyM?.let {
            it.isFinite() && it <= GpsSpeedFilter.MAX_ACCEPTED_ACCURACY_M
        } ?: true
        val speedValid = input.speedKmh.isFinite() && input.speedKmh >= MINIMUM_MOVING_SPEED_KMH
        val voltage = input.voltageV
        val current = input.currentA
        if (!accuracyValid || !speedValid || voltage == null || current == null ||
            !voltage.isFinite() || !current.isFinite() || voltage <= 0
        ) {
            // 停车、低速或瞬时数据异常时冻结上次结果，避免静态附件耗电拉低续航。
            return state
        }

        val distance = input.distanceMeters?.takeIf { it.isFinite() && it >= 0 } ?: 0.0
        val dischargePowerW = max(0.0, voltage * current)
        val energyWh = dischargePowerW * elapsedMs / 3_600_000.0
        samples += Sample(input.timestamp, elapsedMs, distance, energyWh, voltage)
        samples.removeAll { input.timestamp - it.timestamp > MAXIMUM_WINDOW_MS }

        if (lastPublishedAt != 0L && input.timestamp - lastPublishedAt < PUBLISH_INTERVAL_MS) return state
        val totals = preferredTotals(input.timestamp) ?: return state
        if (!totals.qualifies || totals.distanceMeters <= 0) return state

        val consumptionWhPerKm = totals.energyWh / (totals.distanceMeters / 1_000.0)
        if (!consumptionWhPerKm.isFinite() ||
            consumptionWhPerKm !in MINIMUM_CONSUMPTION_WH_PER_KM..MAXIMUM_CONSUMPTION_WH_PER_KM
        ) return state
        val remainingEnergyWh = remainingEnergyWh(input, totals.averageVoltageV) ?: return state
        val rawRangeKm = remainingEnergyWh / consumptionWhPerKm
        if (!rawRangeKm.isFinite() || rawRangeKm !in 0.0..MAXIMUM_RANGE_KM) return state

        state = RangeEstimateState(
            dynamicRangeKm = smooth(rawRangeKm, state.dynamicRangeKm),
            consumptionWhPerKm = consumptionWhPerKm,
            sampleDurationMs = totals.durationMs,
            sampleDistanceKm = totals.distanceMeters / 1_000.0,
            updatedAt = input.timestamp,
        )
        lastPublishedAt = input.timestamp
        return state
    }

    /** 优先使用最近 5 分钟，低速样本不足时扩展到最多 10 分钟。 */
    private fun preferredTotals(timestamp: Long): Totals? {
        val preferred = totals(samples.filter { timestamp - it.timestamp <= PREFERRED_WINDOW_MS })
        if (preferred?.qualifies == true) return preferred
        return totals(samples)
    }

    private fun totals(values: List<Sample>): Totals? {
        if (values.isEmpty()) return null
        val durationMs = values.sumOf(Sample::durationMs)
        val distanceMeters = values.sumOf(Sample::distanceMeters)
        val energyWh = values.sumOf(Sample::energyWh)
        val voltageWeight = values.sumOf { it.voltageV * it.durationMs }
        return Totals(
            durationMs = durationMs,
            distanceMeters = distanceMeters,
            energyWh = energyWh,
            averageVoltageV = if (durationMs > 0) voltageWeight / durationMs else 0.0,
        )
    }

    private fun remainingEnergyWh(input: RangeEstimatorInput, averageVoltageV: Double): Double? {
        val voltage = averageVoltageV.takeIf { it.isFinite() && it > 0 }
            ?: input.voltageV?.takeIf { it.isFinite() && it > 0 }
            ?: return null
        val capacity = validCapacity(input.nominalCapacityAh) ?: validCapacity(input.capacityAh)
        val reportedRemaining = input.remainingAh?.takeIf { value ->
            value.isFinite() && value >= 0 && (capacity == null || value <= capacity * 1.2)
        }
        val socRemaining = capacity?.let { validCapacity ->
            input.soc?.takeIf(Double::isFinite)?.coerceIn(0.0, 100.0)?.let { soc ->
                validCapacity * soc / 100.0
            }
        }
        val remainingAh = reportedRemaining ?: socRemaining ?: return null
        return remainingAh * voltage
    }

    private fun smooth(value: Double, previous: Double?): Double {
        if (previous == null || !previous.isFinite()) return value
        val averaged = previous + (value - previous) * SMOOTHING_FACTOR
        val maximumStep = max(MINIMUM_RANGE_STEP_KM, previous * MAXIMUM_STEP_RATIO)
        return previous + (averaged - previous).coerceIn(-maximumStep, maximumStep)
    }

    private fun validCapacity(value: Double?): Double? =
        value?.takeIf { it.isFinite() && it > 0 && it <= 100_000.0 }

    companion object {
        private const val PREFERRED_WINDOW_MS = 5 * 60 * 1_000L
        private const val MAXIMUM_WINDOW_MS = 10 * 60 * 1_000L
        private const val MINIMUM_DURATION_MS = 2 * 60 * 1_000L
        private const val MAXIMUM_INTEGRATION_GAP_MS = 5_000L
        private const val INVALID_DATA_FALLBACK_MS = 30_000L
        private const val PUBLISH_INTERVAL_MS = 10_000L
        private const val MINIMUM_DISTANCE_METERS = 1_000.0
        private const val MINIMUM_ENERGY_WH = 10.0
        private const val MINIMUM_MOVING_SPEED_KMH = 3.0
        private const val MINIMUM_CONSUMPTION_WH_PER_KM = 1.0
        private const val MAXIMUM_CONSUMPTION_WH_PER_KM = 2_000.0
        private const val MAXIMUM_RANGE_KM = 10_000.0
        private const val SMOOTHING_FACTOR = 0.2
        private const val MAXIMUM_STEP_RATIO = 0.03
        private const val MINIMUM_RANGE_STEP_KM = 0.5
    }
}
