package com.bmshud.app.model

data class RideSnapshot(
    val isRiding: Boolean = false,
    val rideStartTime: Long? = null,
    val rideEndTime: Long? = null,
    val ridingDurationMs: Long = 0,
    val distanceKm: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val averageSpeedKmh: Double = 0.0,
    val maxPowerW: Double = 0.0,
    val averagePowerW: Double = 0.0,
    val energy: RideEnergy? = null,
    val capacity: RideCapacity? = null,
    val lastUpdatedAt: Long = 0,
    val energyIncomplete: Boolean = false,
) {
    val consumedWh get() = energy?.dischargedWh ?: 0.0
}

data class TrackPoint(
    val latitude: Double,
    val longitude: Double,
    val timestamp: Long,
    val speedKmh: Double,
    val accuracyM: Double? = null,
)

/**
 * 一次骑行中的同步遥测采样。速度、电压和电流共享同一时间戳，
 * 历史图表不需要再对三个独立数据源做猜测式对齐。
 */
data class RideTelemetryPoint(
    val timestamp: Long,
    val speedKmh: Double,
    val voltageV: Double,
    val currentA: Double,
)

data class RideRecord(
    val startTime: Long,
    val endTime: Long,
    val ridingDurationMs: Long,
    val distanceKm: Double,
    val maxSpeedKmh: Double,
    val averageSpeedKmh: Double,
    val maxPowerW: Double,
    val averagePowerW: Double,
    val consumedWh: Double,
    val track: List<TrackPoint> = emptyList(),
    val telemetry: List<RideTelemetryPoint> = emptyList(),
    val energyIncomplete: Boolean = false,
    val energy: RideEnergy? = null,
    val capacity: RideCapacity? = null,
)

data class SpeedRecord(
    val id: String,
    val name: String,
    val startTime: Long,
    val endTime: Long,
    val elapsedMs: Long,
    val maxSpeedKmh: Double,
    val averageSpeedKmh: Double,
    val distanceKm: Double,
    val energyWh: Double,
    val accuracyM: Double?,
    val altitudeM: Double?,
)

data class SpeedSnapshot(
    val running: Boolean = false,
    val startTime: Long? = null,
    val elapsedMs: Long = 0,
    val currentSpeedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val averageSpeedKmh: Double = 0.0,
    val distanceKm: Double = 0.0,
    val energyWh: Double = 0.0,
    val accuracyM: Double? = null,
    val altitudeM: Double? = null,
)
