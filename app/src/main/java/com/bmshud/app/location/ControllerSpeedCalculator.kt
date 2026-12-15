package com.bmshud.app.location

import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs

data class ResolvedVehicleSpeed(
    val speedKmh: Double,
    val source: String,
)

object ControllerSpeedCalculator {
    private const val MAX_SPEED_KMH = 250.0

    fun calculateControllerSpeed(metrics: ControllerMetrics, settings: AppSettings): Double? {
        if (settings.controllerProfile == ControllerProfile.NONE) return null
        if (settings.controllerProfile.directSpeed) return validSpeed(metrics.controllerSpeedKmh)

        val motorRpm = metrics.motorRpm?.takeIf(Double::isFinite) ?: return null
        val circumferenceMm = settings.wheelCircumferenceMm.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it in 300.0..4000.0 } ?: return null
        val reductionRatio = settings.controllerReductionRatio.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it in 0.1..100.0 } ?: return null
        var mechanicalRpm = abs(motorRpm)
        if (settings.controllerRpmType == "electrical") {
            val polePairs = settings.controllerPolePairs.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it in 1.0..100.0 } ?: return null
            mechanicalRpm /= polePairs
        }
        val wheelRpm = mechanicalRpm / reductionRatio
        return validSpeed(wheelRpm * circumferenceMm * 60.0 / 1_000_000.0)
    }

    fun resolve(
        source: String,
        gpsSpeedKmh: Double?,
        controllerSpeedKmh: Double?,
    ): ResolvedVehicleSpeed? {
        val gps = validSpeed(gpsSpeedKmh)
        val controller = validSpeed(controllerSpeedKmh)
        return when (source) {
            "controller" -> controller?.let { ResolvedVehicleSpeed(it, "controller") }
            "auto" -> controller?.let { ResolvedVehicleSpeed(it, "controller") }
                ?: gps?.let { ResolvedVehicleSpeed(it, "gps") }
            else -> gps?.let { ResolvedVehicleSpeed(it, "gps") }
        }
    }

    private fun validSpeed(value: Double?): Double? = value
        ?.takeIf(Double::isFinite)
        ?.let(::abs)
        ?.coerceIn(0.0, MAX_SPEED_KMH)
}
