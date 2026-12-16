package com.bmshud.app.model

enum class ConnectionPhase {
    IDLE,
    SCANNING,
    CONNECTING,
    DISCOVERING,
    SUBSCRIBING,
    WAITING_DATA,
    CONNECTED,
    RECONNECTING,
    WAITING_DEVICE,
    PAUSED,
    SLEEPING,
    BLOCKED,
    ERROR,
}

data class ConnectionStatus(
    val phase: ConnectionPhase = ConnectionPhase.IDLE,
    val deviceAddress: String = "",
    val deviceName: String = "",
    val message: String = "未连接",
    val connected: Boolean = false,
    val lastDataAt: Long = 0,
    val reconnectAttempt: Int = 0,
) {
    val stale: Boolean get() = lastDataAt > 0 && (phase != ConnectionPhase.CONNECTED || System.currentTimeMillis() - lastDataAt > 5_000L)
}

data class ScannedDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val advertisement: ByteArray = byteArrayOf(),
) {
    override fun equals(other: Any?): Boolean = other is ScannedDevice &&
        address == other.address && name == other.name && rssi == other.rssi &&
        advertisement.contentEquals(other.advertisement)

    override fun hashCode(): Int = 31 * (31 * address.hashCode() + name.hashCode()) + rssi
}

data class RuntimeLog(
    val id: Long,
    val timestamp: Long,
    val message: String,
)

/** 协议诊断中的连接阶段记录，仅保存脱敏后的状态和提示。 */
data class DiagnosticStageEvent(
    val timestamp: Long,
    val phase: ConnectionPhase,
    val message: String = "",
)

/** 最近通知或完整帧的脱敏摘要。 */
data class DiagnosticPacketSample(
    val timestamp: Long,
    val length: Int,
    val preview: String,
    val accepted: Boolean? = null,
)

/**
 * 原生 BLE 协议诊断快照。
 *
 * 只记录计数、时间和脱敏帧头，不参与连接、解析或重连决策。
 */
data class BleDiagnosticsState(
    val profile: BmsProfile = BmsProfile.ANT,
    val startedAt: Long = 0,
    val rxNotifications: Long = 0,
    val rxBytes: Long = 0,
    val partialNotifications: Long = 0,
    val assembledFrames: Long = 0,
    val controlFrames: Long = 0,
    val parsedFrames: Long = 0,
    val rejectedFrames: Long = 0,
    val writeCount: Long = 0,
    val writeErrors: Long = 0,
    val recoveryCount: Long = 0,
    val lastNotifyAt: Long = 0,
    val lastFrameAt: Long = 0,
    val lastParsedAt: Long = 0,
    val lastRejectedAt: Long = 0,
    val lastError: String = "",
    val lastWriteFailure: String = "",
    val lastWriteFailureAt: Long = 0,
    val lastGattStatus: Int? = null,
    val lastGattNewState: Int? = null,
    val lastGattEventAt: Long = 0,
    val reconnectProbeSeen: Boolean? = null,
    val reconnectProbeRssi: Int? = null,
    val reconnectProbeErrorCode: Int? = null,
    val reconnectProbeAt: Long = 0,
    val serviceUuid: String = "",
    val notifyServiceUuid: String = "",
    val antChannel: AntBleChannel? = null,
    val notifyUuid: String = "",
    val writeUuid: String = "",
    val writeType: String = "",
    val stageHistory: List<DiagnosticStageEvent> = emptyList(),
    val notificationSamples: List<DiagnosticPacketSample> = emptyList(),
    val frameSamples: List<DiagnosticPacketSample> = emptyList(),
)

data class ControllerBleDiagnosticsState(
    val profile: ControllerProfile = ControllerProfile.NONE,
    val startedAt: Long = 0,
    val rxNotifications: Long = 0,
    val rxBytes: Long = 0,
    val assembledFrames: Long = 0,
    val parsedFrames: Long = 0,
    val rejectedFrames: Long = 0,
    val writeCount: Long = 0,
    val writeErrors: Long = 0,
    val lastNotifyAt: Long = 0,
    val lastFrameAt: Long = 0,
    val lastParsedAt: Long = 0,
    val lastError: String = "",
    val serviceUuid: String = "",
    val notifyUuid: String = "",
    val writeUuid: String = "",
    val writeType: String = "",
    val stageHistory: List<DiagnosticStageEvent> = emptyList(),
    val notificationSamples: List<DiagnosticPacketSample> = emptyList(),
    val frameSamples: List<DiagnosticPacketSample> = emptyList(),
)

data class GpsState(
    val available: Boolean = false,
    /** 未经过用户修正的 GPS 速度，仅供过滤、里程和骑行判定使用。 */
    val rawSpeedKmh: Double = 0.0,
    /** 经过速度修正后的界面显示速度。 */
    val speedKmh: Double = 0.0,
    val accuracyM: Double? = null,
    val altitudeM: Double? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val distance30sMeters: Double = 0.0,
    val lastUpdatedAt: Long = 0,
)

data class AppSettings(
    val profile: BmsProfile = BmsProfile.ANT,
    val antBleChannel: AntBleChannel = AntBleChannel.DEFAULT,
    val antBleChannelsByDevice: Map<String, AntBleChannel> = emptyMap(),
    val bleNamePrefix: String = "",
    val lanbaoMatchCode: String = "",
    val controllerProfile: ControllerProfile = ControllerProfile.NONE,
    val controllerBleNamePrefix: String = "",
    val yanxinControllerPassword: String = "",
    val xiaohaoControllerPassword: String = "",
    val geruiteControllerPassword: String = "",
    val theme: String = "classic",
    val deltaUnit: String = "mv",
    /** 与小程序一致：开启后仅在应用窗口内覆盖系统亮度。 */
    val autoBrightnessEnabled: Boolean = false,
    /** 高亮档位限定为小程序提供的 80%、90%、100%。 */
    val brightnessLevel: Float = 0.9f,
    /** 控制看板 SOC 条中的月薪喵动图是否渲染。 */
    val petVisible: Boolean = true,
    /** 应用私有目录中的壁纸 Uri；旧版本的系统文档 Uri 会在启动时迁移。 */
    val wallpaperUri: String = "",
    val rangeCoefficientKmPerAh: Double? = null,
    val speedCorrectionPercent: Double = 0.0,
    val powerGaugeMaxW: Int = 10_000,
    /** 看板半圆仪表：power 保持旧版功率环，speed 显示速度刻度环。 */
    val gaugeMode: String = "power",
    val speedGaugeMaxKmh: Int = 120,
    /** 开启后仅在 RideManager 判定为骑行中时保持前台页面常亮。 */
    val keepScreenOn: Boolean = true,
    val vehicleName: String = "车辆名称",
    val lastDeviceAddress: String = "",
    val lastDeviceName: String = "",
    /** 应用启动时尝试恢复上次成功选择的 BMS 连接。 */
    val resumeConnection: Boolean = false,
    val controllerLastDeviceAddress: String = "",
    val controllerLastDeviceName: String = "",
    val resumeControllerConnection: Boolean = false,
    val dashboardMetricKeys: List<String> = DEFAULT_DASHBOARD_METRIC_KEYS,
    val speedSource: String = "gps",
    val tirePreset: String = "custom",
    val wheelCircumferenceMm: String = "",
    val controllerReductionRatio: String = "1",
    val controllerRpmType: String = "mechanical",
    val controllerPolePairs: String = "",
)

/** 看板动态续航的运行时结果；不持久化，也不进入历史备份格式。 */
data class RangeEstimateState(
    val dynamicRangeKm: Double? = null,
    val consumptionWhPerKm: Double? = null,
    val sampleDurationMs: Long = 0,
    val sampleDistanceKm: Double = 0.0,
    val updatedAt: Long = 0,
)

data class LastBatteryCapacity(val ah: Double, val receivedAt: Long, val estimated: Boolean)

data class AppRuntimeState(
    val lastBatteryCapacity: LastBatteryCapacity? = null,
    val connection: ConnectionStatus = ConnectionStatus(),
    val devices: List<ScannedDevice> = emptyList(),
    val metrics: BmsMetrics = BmsMetrics(),
    val controllerConnection: ConnectionStatus = ConnectionStatus(),
    val controllerDevices: List<ScannedDevice> = emptyList(),
    val controllerMetrics: ControllerMetrics = ControllerMetrics(),
    val gps: GpsState = GpsState(),
    val ride: RideSnapshot = RideSnapshot(),
    val speedTest: SpeedSnapshot = SpeedSnapshot(),
    val activeTrack: List<TrackPoint> = emptyList(),
    val rideHistory: List<RideRecord> = emptyList(),
    val speedHistory: List<SpeedRecord> = emptyList(),
    val rangeEstimate: RangeEstimateState = RangeEstimateState(),
    val logs: List<RuntimeLog> = emptyList(),
    val diagnostics: BleDiagnosticsState = BleDiagnosticsState(),
    val controllerDiagnostics: ControllerBleDiagnosticsState = ControllerBleDiagnosticsState(),
    val settings: AppSettings = AppSettings(),
    val serviceRunning: Boolean = false,
)

val DEFAULT_DASHBOARD_METRIC_KEYS = listOf(
    "batteryVoltage",
    "batteryCurrent",
    "batteryPower",
    "cellDelta",
    "batteryTemperature",
    "balanceTemperature",
    "highCell",
    "lowCell",
    "averageCell",
)
