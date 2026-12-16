package com.bmshud.app.runtime

import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.model.BleDiagnosticsState
import com.bmshud.app.model.ConnectionStatus
import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerBleDiagnosticsState
import com.bmshud.app.model.GpsState
import com.bmshud.app.model.LastBatteryCapacity
import com.bmshud.app.model.RangeEstimateState
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.RideSnapshot
import com.bmshud.app.model.RuntimeLog
import com.bmshud.app.model.ScannedDevice
import com.bmshud.app.model.SpeedRecord
import com.bmshud.app.model.SpeedSnapshot
import com.bmshud.app.model.TrackPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

class BmsRuntime(initialSettings: AppSettings, lastBatteryCapacity: LastBatteryCapacity? = null) {
    private val logIds = AtomicLong(0)
    private val mutableState = MutableStateFlow(AppRuntimeState(settings = initialSettings, lastBatteryCapacity = lastBatteryCapacity))
    val state: StateFlow<AppRuntimeState> = mutableState.asStateFlow()

    fun loadHistory(rides: List<RideRecord>, speeds: List<SpeedRecord>) = mutableState.update {
        it.copy(rideHistory = rides, speedHistory = speeds,
            activeTrack = if (it.ride.isRiding) it.activeTrack else rides.firstOrNull { ride -> ride.track.size >= 2 }?.track.orEmpty())
    }

    fun setServiceRunning(running: Boolean) = mutableState.update { it.copy(serviceRunning = running) }
    fun setConnection(value: ConnectionStatus) = mutableState.update { it.copy(connection = value) }
    fun setDevices(value: List<ScannedDevice>) = mutableState.update { it.copy(devices = value) }
    fun setMetrics(value: BmsMetrics) = mutableState.update { it.copy(metrics = value) }
    fun setControllerConnection(value: ConnectionStatus) = mutableState.update { it.copy(controllerConnection = value) }
    fun setControllerDevices(value: List<ScannedDevice>) = mutableState.update { it.copy(controllerDevices = value) }
    fun setControllerMetrics(value: ControllerMetrics) = mutableState.update { it.copy(controllerMetrics = value) }
    fun setControllerDiagnostics(value: ControllerBleDiagnosticsState) =
        mutableState.update { it.copy(controllerDiagnostics = value) }
    fun setGps(value: GpsState) = mutableState.update { it.copy(gps = value) }
    fun setRide(value: RideSnapshot) = mutableState.update { it.copy(ride = value) }
    fun setSpeedTest(value: SpeedSnapshot) = mutableState.update { it.copy(speedTest = value) }
    fun setRangeEstimate(value: RangeEstimateState) = mutableState.update { it.copy(rangeEstimate = value) }
    fun setTrack(value: List<TrackPoint>) = mutableState.update { it.copy(activeTrack = value) }
    fun setRideHistory(value: List<RideRecord>) = mutableState.update { it.copy(rideHistory = value) }
    fun setSpeedHistory(value: List<SpeedRecord>) = mutableState.update { it.copy(speedHistory = value) }
    fun setSettings(value: AppSettings, capacity: LastBatteryCapacity?) = mutableState.update {
        it.copy(settings = value, lastBatteryCapacity = capacity)
    }
    fun setLastBatteryCapacity(value: LastBatteryCapacity) = mutableState.update { it.copy(lastBatteryCapacity = value) }
    fun setDiagnostics(value: BleDiagnosticsState) = mutableState.update { it.copy(diagnostics = value) }

    fun addLog(message: String, timestamp: Long = System.currentTimeMillis()) {
        val entry = RuntimeLog(logIds.incrementAndGet(), timestamp, message)
        mutableState.update { current ->
            current.copy(logs = (listOf(entry) + current.logs).take(MAX_LOGS))
        }
    }

    fun clearLogs() = mutableState.update { it.copy(logs = emptyList()) }

    companion object {
        private const val MAX_LOGS = 300
    }
}
