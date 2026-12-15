package com.bmshud.app.location

import kotlin.math.round

/** 统一处理速度显示修正，原始 GPS 数据不在这里改写。 */
object SpeedCalculator {
    const val MIN_CORRECTION_PERCENT = -30.0
    const val MAX_CORRECTION_PERCENT = 30.0
    const val CORRECTION_STEP_PERCENT = 0.5

    fun correctSpeed(rawSpeedKmh: Double, correctionPercent: Double): Double {
        if (!rawSpeedKmh.isFinite()) return 0.0
        val correction = clampCorrection(correctionPercent)
        return (rawSpeedKmh.coerceAtLeast(0.0) * (1.0 + correction / 100.0)).coerceAtLeast(0.0)
    }

    fun calculateCorrection(instrumentSpeedKmh: Double, gpsSpeedKmh: Double): Double? {
        if (!instrumentSpeedKmh.isFinite() || instrumentSpeedKmh < 0.0 ||
            !gpsSpeedKmh.isFinite() || gpsSpeedKmh <= 0.0
        ) return null
        return normalizeCorrection((instrumentSpeedKmh / gpsSpeedKmh - 1.0) * 100.0)
    }

    /** 设置页按 0.5% 调整，并将外部或旧版本写入值限制在安全范围内。 */
    fun normalizeCorrection(value: Double): Double {
        val clamped = clampCorrection(value)
        return round(clamped / CORRECTION_STEP_PERCENT) * CORRECTION_STEP_PERCENT
    }

    fun clampCorrection(value: Double): Double = when {
        !value.isFinite() -> 0.0
        else -> value.coerceIn(MIN_CORRECTION_PERCENT, MAX_CORRECTION_PERCENT)
    }
}
