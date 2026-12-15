package com.bmshud.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothGattCharacteristic
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.bmshud.app.BmsHudApplication
import com.bmshud.app.MainActivity
import com.bmshud.app.R
import com.bmshud.app.ble.BleClient
import com.bmshud.app.ble.GattChannel
import com.bmshud.app.controller.ControllerProtocol
import com.bmshud.app.controller.ControllerProtocolFactory
import com.bmshud.app.location.AccelerometerMonitor
import com.bmshud.app.location.ControllerSpeedCalculator
import com.bmshud.app.location.FilteredGpsFix
import com.bmshud.app.location.GpsFix
import com.bmshud.app.location.GpsSpeedFilter
import com.bmshud.app.location.LocationController
import com.bmshud.app.location.SpeedCalculator
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.AntBleChannel
import com.bmshud.app.model.antChannelForDevice
import com.bmshud.app.model.BleDiagnosticsState
import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.model.BmsProfile
import com.bmshud.app.model.ConnectionPhase
import com.bmshud.app.model.ConnectionStatus
import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerBleDiagnosticsState
import com.bmshud.app.model.ControllerProfile
import com.bmshud.app.model.DiagnosticPacketSample
import com.bmshud.app.model.DiagnosticStageEvent
import com.bmshud.app.model.GpsState
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.RideSnapshot
import com.bmshud.app.model.ScannedDevice
import com.bmshud.app.model.TrackPoint
import com.bmshud.app.model.merge
import com.bmshud.app.protocol.JbdModuleInfo
import com.bmshud.app.protocol.JbdProtocol
import com.bmshud.app.protocol.FengruiProtocol
import com.bmshud.app.protocol.ParsedProtocolFrame
import com.bmshud.app.protocol.ProtocolControlFrame
import com.bmshud.app.protocol.ProtocolEngine
import com.bmshud.app.protocol.ProtocolNotificationBatch
import com.bmshud.app.protocol.buildDalyInitializationCommands
import com.bmshud.app.protocol.pollIntervalMs
import com.bmshud.app.ride.RideManager
import com.bmshud.app.ride.RideTrackRecorder
import com.bmshud.app.ride.RideUpdateInput
import com.bmshud.app.ride.SpeedSessionManager
import com.bmshud.app.runtime.RangeEstimator
import com.bmshud.app.runtime.RangeEstimatorInput
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class BmsForegroundService : Service(), BleClient.Listener {
    private lateinit var applicationState: BmsHudApplication
    private val serviceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "bms-hud-service")
    }
    private lateinit var serviceDispatcher: CoroutineDispatcher
    private lateinit var scope: CoroutineScope
    private lateinit var bleClient: BleClient
    private lateinit var controllerBleClient: BleClient
    private lateinit var locationController: LocationController
    private lateinit var accelerometer: AccelerometerMonitor
    private lateinit var rideManager: RideManager
    private val gpsFilter = GpsSpeedFilter()
    private val nativeGpsSpeedFilter = GpsSpeedFilter()
    private val trackRecorder = RideTrackRecorder()
    private val speedManager = SpeedSessionManager()
    private val rangeEstimator = RangeEstimator()
    private val devices = linkedMapOf<String, ScannedDevice>()
    private val controllerDevices = linkedMapOf<String, ScannedDevice>()
    private val distanceSamples = ArrayDeque<DistanceSample>()
    private var pendingRangeDistanceMeters = 0.0
    private var hasPendingRangeDistance = false

    private var protocolEngine = ProtocolEngine(BmsProfile.ANT)
    private var controllerProtocol: ControllerProtocol? = null
    private var activeYanxinPassword = ""
    private var activeXiaohaoPassword = ""
    private var activeGeruitePassword = ""
    private var activeLanbaoMatchCode = "666666"
    private var activeAntBleChannel = AntBleChannel.DEFAULT
    private var pendingAntBleChannel: AntBleChannel? = null
    @Volatile private var batteryEventGeneration = 0L
    @Volatile private var batteryChannelSwitching = false
    private var protocolJob: Job? = null
    private var controllerProtocolJob: Job? = null
    private var tickJob: Job? = null
    private var scanTimeoutJob: Job? = null
    private var controllerScanTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private var controllerReconnectJob: Job? = null
    private var controllerReconnectScanning = false
    private var restoreJob: Job? = null
    private var controllerRestoreJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var controllerConnectTimeoutJob: Job? = null
    private var devicePublishJob: Job? = null
    private var diagnosticsPublishJob: Job? = null
    private var controllerDiagnosticsPublishJob: Job? = null
    private var activeDeviceAddress = ""
    private var activeDeviceName = ""
    private var activeControllerAddress = ""
    private var activeControllerName = ""
    private var activeAdvertisement = byteArrayOf()
    private var userRequestedDisconnect = false
    private var controllerUserRequestedDisconnect = false
    private var channelReadyAt = 0L
    private var lastNotificationAt = 0L
    private var lastTelemetryAt = 0L
    private var lastLanbaoResponseAt = 0L
    private var lastJbdControl: ProtocolControlFrame.JbdModule? = null
    private var currentMetrics = BmsMetrics()
    private var currentControllerMetrics = ControllerMetrics()
    private var controllerChannelReadyAt = 0L
    private var lastControllerNotificationAt = 0L
    private var lastControllerTelemetryAt = 0L
    private var currentGps = GpsState()
    private var reconnectAttempt = 0
    private var controllerReconnectAttempt = 0
    private var lastProtocolMessage = ""
    private var lastConnectionPublishAt = 0L
    private var lastDevicePublishAt = 0L
    private var lastNotificationContent = ""
    private var diagnostics = BleDiagnosticsState()
    private var controllerDiagnostics = ControllerBleDiagnosticsState()
    private var lastDiagnosticsPublishAt = 0L
    private var lastControllerDiagnosticsPublishAt = 0L
    private var lastGpsStartFailureLogAt = 0L
    private var lastGpsEnsureAt = 0L
    private var lastNativeGpsSpeedAt = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    private val controllerBleListener = object : BleClient.Listener {
        override fun onDeviceFound(device: ScannedDevice) {
            scope.launch {
                val previous = controllerDevices[device.address]
                if (previous == null || previous.name != device.name || previous.rssi != device.rssi) {
                    controllerDevices[device.address] = device
                    applicationState.runtime.setControllerDevices(
                        controllerDevices.values.sortedByDescending(ScannedDevice::rssi),
                    )
                }
                if (controllerReconnectScanning && isControllerReconnectTarget(device)) {
                    controllerReconnectScanning = false
                    controllerReconnectJob?.cancel()
                    controllerBleClient.stopScan()
                    val addressChanged = !device.address.equals(activeControllerAddress, ignoreCase = true)
                    activeControllerAddress = device.address
                    activeControllerName = device.name.ifBlank { activeControllerName }
                    saveControllerConnectionPreference(resume = true)
                    applicationState.runtime.addLog(
                        if (addressChanged) {
                            "控制器重新出现，蓝牙地址已更新，正在重连"
                        } else {
                            "控制器重新出现，正在重连（RSSI ${device.rssi} dBm）"
                        },
                    )
                    controllerReconnectJob = scope.launch {
                        delay(CONTROLLER_RECONNECT_SETTLE_MS)
                        controllerReconnectJob = null
                        connectCurrentController(isReconnect = true)
                    }
                }
            }
        }

        override fun onConnectionState(message: String, connected: Boolean) {
            scope.launch {
                val phase = if (connected) ConnectionPhase.DISCOVERING else ConnectionPhase.CONNECTING
                setControllerConnection(phase, message, connected)
            }
        }

        override fun onChannelReady(channel: GattChannel) {
            scope.launch { handleControllerChannelReady(channel) }
        }

        override fun onNotification(value: ByteArray) {
            scope.launch { handleControllerNotification(value) }
        }

        override fun onWrite(success: Boolean, value: ByteArray, message: String) {
            scope.launch {
                recordControllerDiagnosticWrite(success, message)
                if (!success) {
                    applicationState.runtime.addLog("控制器写入失败：${message.ifBlank { "未知错误" }}")
                }
            }
        }

        override fun onGattState(status: Int, newState: Int) = Unit

        override fun onDisconnected(status: Int) {
            scope.launch { handleControllerDisconnected(status) }
        }

        override fun onError(message: String) {
            scope.launch {
                recordControllerDiagnosticError(message)
                applicationState.runtime.addLog("控制器：$message")
                val phase = applicationState.runtime.state.value.controllerConnection.phase
                if (activeControllerAddress.isNotBlank() && !controllerUserRequestedDisconnect &&
                    phase != ConnectionPhase.SCANNING
                ) {
                    requestControllerReconnect(message, closeCurrent = true)
                } else {
                    setControllerError(message)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        applicationState = application as BmsHudApplication
        serviceDispatcher = serviceExecutor.asCoroutineDispatcher()
        val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
            reportUnexpectedTaskError(throwable)
        }
        scope = CoroutineScope(SupervisorJob() + serviceDispatcher + exceptionHandler)
        createNotificationChannel()
        startForegroundSafely(buildNotification("后台采集已启动"))
        acquireWakeLock()

        bleClient = BleClient(this, this)
        controllerBleClient = BleClient(this, controllerBleListener)
        locationController = LocationController(
            context = this,
            onLocation = { fix -> scope.launch { handleLocation(fix) } },
            onGpsSpeed = { fix -> scope.launch { handleNativeGpsSpeed(fix) } },
            onProviderState = { available ->
                scope.launch {
                    currentGps = currentGps.copy(available = available)
                    applicationState.runtime.setGps(currentGps)
                }
            },
        )
        accelerometer = AccelerometerMonitor(this)
        rideManager = RideManager(
            onRideStart = { snapshot ->
                trackRecorder.start(snapshot.rideStartTime ?: System.currentTimeMillis())
                applicationState.runtime.addLog("已自动开始本次骑行")
            },
            buildTrack = { snapshot -> trackRecorder.finish(snapshot.rideEndTime ?: snapshot.lastUpdatedAt) },
            onRideEnd = { snapshot, record -> saveRideRecord(record, snapshot.rideEndTime ?: System.currentTimeMillis()) },
        )
        applicationState.runtime.setServiceRunning(true)
        diagnostics = BleDiagnosticsState(
            profile = applicationState.runtime.state.value.settings.profile,
            startedAt = System.currentTimeMillis(),
        )
        applicationState.runtime.setDiagnostics(diagnostics)
        startSensors()
        startTickLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_RESTORE
        val address = intent?.getStringExtra(EXTRA_ADDRESS).orEmpty()
        val name = intent?.getStringExtra(EXTRA_NAME).orEmpty()
        val index = intent?.getIntExtra(EXTRA_INDEX, -1) ?: -1
        scope.launch {
            when (action) {
                ACTION_START, ACTION_RESTORE -> {
                    ensureLocationStarted()
                    restoreConnectionIfNeeded()
                    restoreControllerConnectionIfNeeded()
                }
                ACTION_START_SCAN -> beginScan()
                ACTION_STOP_SCAN -> stopScan()
                ACTION_CONNECT -> connect(address, name)
                ACTION_DISCONNECT -> disconnectByUser()
                ACTION_START_CONTROLLER_SCAN -> beginControllerScan()
                ACTION_STOP_CONTROLLER_SCAN -> stopControllerScan()
                ACTION_CONNECT_CONTROLLER -> connectController(address, name)
                ACTION_DISCONNECT_CONTROLLER -> disconnectControllerByUser()
                ACTION_STOP_SERVICE -> stopRuntime()
                ACTION_SETTINGS_CHANGED -> applySettingsChange()
                ACTION_TOGGLE_SPEED -> toggleSpeed(name)
                ACTION_RESET_SPEED -> resetSpeed()
                ACTION_DELETE_RIDE -> deleteRide(index)
                ACTION_CLEAR_RIDES -> clearRides()
                ACTION_CLEAR_SPEEDS -> clearSpeeds()
                ACTION_CLEAR_LOGS -> applicationState.runtime.clearLogs()
                ACTION_CLEAR_DIAGNOSTICS -> clearDiagnostics()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val now = System.currentTimeMillis()
        rideManager.update(RideUpdateInput(timestamp = now, offlineAt = now, online = false))
        resetRangeEstimate()
        protocolJob?.cancel()
        controllerProtocolJob?.cancel()
        tickJob?.cancel()
        scanTimeoutJob?.cancel()
        controllerScanTimeoutJob?.cancel()
        reconnectJob?.cancel()
        controllerReconnectJob?.cancel()
        restoreJob?.cancel()
        controllerRestoreJob?.cancel()
        connectTimeoutJob?.cancel()
        controllerConnectTimeoutJob?.cancel()
        devicePublishJob?.cancel()
        diagnosticsPublishJob?.cancel()
        controllerDiagnosticsPublishJob?.cancel()
        locationController.stop()
        accelerometer.stop()
        bleClient.close()
        controllerBleClient.close()
        releaseWakeLock()
        applicationState.runtime.setServiceRunning(false)
        scope.cancel()
        serviceExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 前台服务继续运行；界面任务被划走不影响 BLE、GPS 与统计。
        super.onTaskRemoved(rootIntent)
    }

    private fun beginScan() {
        userRequestedDisconnect = false
        devices.clear()
        lastDevicePublishAt = 0
        devicePublishJob?.cancel()
        applicationState.runtime.setDevices(emptyList())
        setConnection(ConnectionPhase.SCANNING, "正在搜索附近 BMS", connected = false)
        bleClient.startScan(applicationState.runtime.state.value.settings.bleNamePrefix)
        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(SCAN_TIMEOUT_MS)
            bleClient.stopScan()
            val state = applicationState.runtime.state.value.connection
            if (state.phase == ConnectionPhase.SCANNING) {
                setConnection(ConnectionPhase.IDLE, if (devices.isEmpty()) "未发现蓝牙设备" else "请选择设备", false)
            }
        }
    }

    private fun stopScan() {
        scanTimeoutJob?.cancel()
        bleClient.stopScan()
        if (applicationState.runtime.state.value.connection.phase == ConnectionPhase.SCANNING) {
            setConnection(ConnectionPhase.IDLE, "已停止搜索", false)
        }
    }

    private fun connect(address: String, name: String) {
        if (address.isBlank()) {
            setError("设备地址无效")
            return
        }
        stopScan()
        userRequestedDisconnect = false
        restoreJob?.cancel()
        restoreJob = null
        reconnectJob?.cancel()
        val settings = applicationState.runtime.state.value.settings
        if (settings.profile == BmsProfile.ANT) {
            val next = settings.copy(antBleChannel = settings.antChannelForDevice(address))
            applicationState.preferences.save(next)
            applicationState.runtime.setSettings(next)
        }
        activeDeviceAddress = address
        activeDeviceName = name.ifBlank { devices[address]?.name ?: "BMS" }
        activeAdvertisement = devices[address]?.advertisement ?: byteArrayOf()
        reconnectAttempt = 0
        resetDiagnostics(applicationState.runtime.state.value.settings.profile)
        saveConnectionPreference(resume = true)
        connectCurrentDevice(isReconnect = false)
    }

    private fun connectCurrentDevice(isReconnect: Boolean) {
        if (activeDeviceAddress.isBlank()) return
        batteryEventGeneration += 1
        batteryChannelSwitching = false
        pendingAntBleChannel = null
        if (!bleClient.hasPermissions()) {
            userRequestedDisconnect = true
            saveConnectionPreference(resume = false)
            setError("蓝牙权限已关闭，请打开应用后重新授权")
            return
        }
        if (!bleClient.isBluetoothEnabled()) {
            setError("系统蓝牙未开启")
            return
        }
        val settings = applicationState.runtime.state.value.settings
        activeAntBleChannel = settings.antChannelForDevice(activeDeviceAddress)
        activeLanbaoMatchCode = effectiveLanbaoMatchCode(settings.lanbaoMatchCode)
        protocolJob?.cancel()
        protocolEngine = ProtocolEngine(
            settings.profile, activeDeviceName, activeLanbaoMatchCode,
            antV2Only = settings.profile == BmsProfile.ANT && activeAntBleChannel != AntBleChannel.DEFAULT,
        )
        currentMetrics = BmsMetrics()
        applicationState.runtime.setMetrics(currentMetrics.copy(speedKmh = currentGps.speedKmh))
        channelReadyAt = 0
        lastNotificationAt = 0
        lastTelemetryAt = 0
        lastLanbaoResponseAt = 0
        lastJbdControl = null
        lastProtocolMessage = ""
        val phase = if (isReconnect) ConnectionPhase.RECONNECTING else ConnectionPhase.CONNECTING
        setConnection(phase, if (isReconnect) "正在重新连接" else "正在连接", false, lastDataAt = 0)
        bleClient.connect(activeDeviceAddress, settings.profile, activeAntBleChannel)
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (channelReadyAt == 0L && !userRequestedDisconnect) requestReconnect("连接 BMS 超时", closeCurrent = true)
        }
    }

    private fun disconnectByUser() {
        batteryEventGeneration += 1
        batteryChannelSwitching = false
        pendingAntBleChannel = null
        userRequestedDisconnect = true
        restoreJob?.cancel()
        restoreJob = null
        reconnectJob?.cancel()
        connectTimeoutJob?.cancel()
        protocolJob?.cancel()
        saveConnectionPreference(resume = false)
        resetRangeEstimate()
        bleClient.disconnect()
        val now = System.currentTimeMillis()
        applicationState.runtime.setRide(
            correctedRideSnapshot(rideManager.update(RideUpdateInput(timestamp = now, offlineAt = now, online = false))),
        )
        setConnection(ConnectionPhase.IDLE, "已断开", false)
        updateNotification("BMS 已断开，GPS 仍在运行")
    }

    private fun restoreConnectionIfNeeded() {
        val settings = applicationState.runtime.state.value.settings
        if (!settings.resumeConnection || settings.lastDeviceAddress.isBlank() || bleClient.isConnected ||
            reconnectJob?.isActive == true || restoreJob?.isActive == true
        ) return
        if (!bleClient.hasPermissions()) {
            setConnection(ConnectionPhase.IDLE, "请打开应用并允许蓝牙权限", false)
            return
        }
        if (!bleClient.isBluetoothEnabled()) {
            setConnection(ConnectionPhase.IDLE, "系统蓝牙未开启", false)
            return
        }
        activeDeviceAddress = settings.lastDeviceAddress
        activeDeviceName = settings.lastDeviceName.ifBlank { "BMS" }
        userRequestedDisconnect = false
        restoreJob = scope.launch {
            delay(RESTORE_DELAY_MS)
            restoreJob = null
            connectCurrentDevice(isReconnect = true)
        }
    }

    private fun beginControllerScan() {
        val settings = applicationState.runtime.state.value.settings
        if (settings.controllerProfile == ControllerProfile.NONE) {
            setControllerError("请先选择控制器协议")
            return
        }
        controllerReconnectJob?.cancel()
        controllerReconnectJob = null
        controllerReconnectScanning = false
        controllerUserRequestedDisconnect = false
        controllerDevices.clear()
        applicationState.runtime.setControllerDevices(emptyList())
        setControllerConnection(ConnectionPhase.SCANNING, "正在搜索附近控制器", connected = false)
        val prefix = settings.controllerBleNamePrefix.ifBlank { settings.controllerProfile.defaultNamePrefix }
        controllerBleClient.startScan(prefix)
        controllerScanTimeoutJob?.cancel()
        controllerScanTimeoutJob = scope.launch {
            delay(SCAN_TIMEOUT_MS)
            controllerBleClient.stopScan()
            if (applicationState.runtime.state.value.controllerConnection.phase == ConnectionPhase.SCANNING) {
                setControllerConnection(
                    ConnectionPhase.IDLE,
                    if (controllerDevices.isEmpty()) "未发现控制器" else "请选择控制器",
                    false,
                )
            }
        }
    }

    private fun stopControllerScan() {
        controllerScanTimeoutJob?.cancel()
        controllerBleClient.stopScan()
        if (applicationState.runtime.state.value.controllerConnection.phase == ConnectionPhase.SCANNING) {
            setControllerConnection(ConnectionPhase.IDLE, "已停止搜索", false)
        }
    }

    private fun connectController(address: String, name: String) {
        val profile = applicationState.runtime.state.value.settings.controllerProfile
        if (profile == ControllerProfile.NONE) {
            setControllerError("请先选择控制器协议")
            return
        }
        if (address.isBlank()) {
            setControllerError("控制器地址无效")
            return
        }
        stopControllerScan()
        controllerUserRequestedDisconnect = false
        controllerRestoreJob?.cancel()
        controllerRestoreJob = null
        controllerReconnectJob?.cancel()
        controllerReconnectJob = null
        controllerReconnectScanning = false
        activeControllerAddress = address
        activeControllerName = name.ifBlank { controllerDevices[address]?.name ?: "控制器" }
        controllerReconnectAttempt = 0
        saveControllerConnectionPreference(resume = true)
        connectCurrentController(isReconnect = false)
    }

    private fun connectCurrentController(isReconnect: Boolean) {
        if (activeControllerAddress.isBlank()) return
        val settings = applicationState.runtime.state.value.settings
        val profile = settings.controllerProfile
        val protocol = ControllerProtocolFactory.create(
            profile = profile,
            yanxinPassword = settings.yanxinControllerPassword,
            xiaohaoPassword = settings.xiaohaoControllerPassword,
            geruitePassword = settings.geruiteControllerPassword,
        )
        if (profile == ControllerProfile.NONE || protocol == null) {
            controllerUserRequestedDisconnect = true
            saveControllerConnectionPreference(resume = false)
            setControllerError(if (profile == ControllerProfile.NONE) "请先选择控制器协议" else "当前控制器协议尚未接入")
            return
        }
        if (!controllerBleClient.hasPermissions()) {
            controllerUserRequestedDisconnect = true
            saveControllerConnectionPreference(resume = false)
            setControllerError("蓝牙权限已关闭，请打开应用后重新授权")
            return
        }
        if (!controllerBleClient.isBluetoothEnabled()) {
            setControllerError("系统蓝牙未开启")
            return
        }
        controllerProtocol = protocol
        activeYanxinPassword = if (profile == ControllerProfile.YANXIN) settings.yanxinControllerPassword else ""
        activeXiaohaoPassword = if (profile == ControllerProfile.XIAOHAO) settings.xiaohaoControllerPassword else ""
        activeGeruitePassword = if (profile == ControllerProfile.GERUITE) settings.geruiteControllerPassword else ""
        resetControllerDiagnostics(profile)
        currentControllerMetrics = ControllerMetrics()
        applicationState.runtime.setControllerMetrics(currentControllerMetrics)
        controllerChannelReadyAt = 0
        lastControllerNotificationAt = 0
        lastControllerTelemetryAt = 0
        val phase = if (isReconnect) ConnectionPhase.RECONNECTING else ConnectionPhase.CONNECTING
        setControllerConnection(phase, if (isReconnect) "正在重新连接" else "正在连接", false, lastDataAt = 0)
        controllerBleClient.connect(activeControllerAddress, profile)
        controllerConnectTimeoutJob?.cancel()
        controllerConnectTimeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (controllerChannelReadyAt == 0L && !controllerUserRequestedDisconnect) {
                requestControllerReconnect("连接控制器超时", closeCurrent = true)
            }
        }
    }

    private fun disconnectControllerByUser() {
        controllerUserRequestedDisconnect = true
        controllerRestoreJob?.cancel()
        controllerRestoreJob = null
        controllerReconnectJob?.cancel()
        controllerReconnectJob = null
        controllerReconnectScanning = false
        controllerConnectTimeoutJob?.cancel()
        controllerProtocolJob?.cancel()
        lastControllerTelemetryAt = 0
        saveControllerConnectionPreference(resume = false)
        controllerBleClient.disconnect()
        setControllerConnection(ConnectionPhase.IDLE, "已断开", false)
        publishSelectedSpeed(System.currentTimeMillis())
        updateCombinedNotification()
    }

    private fun restoreControllerConnectionIfNeeded() {
        val settings = applicationState.runtime.state.value.settings
        if (settings.controllerProfile == ControllerProfile.NONE || !settings.resumeControllerConnection ||
            settings.controllerLastDeviceAddress.isBlank() || controllerBleClient.isConnected ||
            controllerReconnectJob?.isActive == true || controllerRestoreJob?.isActive == true
        ) return
        if (!controllerBleClient.hasPermissions()) {
            setControllerConnection(ConnectionPhase.IDLE, "请打开应用并允许蓝牙权限", false)
            return
        }
        if (!controllerBleClient.isBluetoothEnabled()) {
            setControllerConnection(ConnectionPhase.IDLE, "系统蓝牙未开启", false)
            return
        }
        activeControllerAddress = settings.controllerLastDeviceAddress
        activeControllerName = settings.controllerLastDeviceName.ifBlank { "控制器" }
        controllerUserRequestedDisconnect = false
        controllerRestoreJob = scope.launch {
            delay(RESTORE_DELAY_MS + 350L)
            controllerRestoreJob = null
            connectCurrentController(isReconnect = true)
        }
    }

    private fun applySettingsChange() {
        val settings = applicationState.runtime.state.value.settings
        publishSelectedSpeed(System.currentTimeMillis())
        applicationState.runtime.setSpeedTest(speedManager.applyCorrection(settings.speedCorrectionPercent))
        applicationState.runtime.setRide(correctedRideSnapshot(rideManager.current()))
        val profileChanged = protocolEngine.profile != settings.profile
        val antChannelChanged = settings.profile == BmsProfile.ANT &&
            (pendingAntBleChannel ?: activeAntBleChannel) != settings.antChannelForDevice(activeDeviceAddress)
        if (antChannelChanged && activeDeviceAddress.isNotBlank() && !userRequestedDisconnect) {
            restartForAntChannelChange()
        } else if (profileChanged && activeDeviceAddress.isNotBlank() && !userRequestedDisconnect) {
            resetDiagnostics(settings.profile)
            applicationState.runtime.addLog("协议已切换为 ${settings.profile.displayName}")
            requestReconnect("正在应用新协议", closeCurrent = true, resetAttempts = true)
        }
        val lanbaoInputReady = settings.lanbaoMatchCode.isBlank() || settings.lanbaoMatchCode.length == 6
        val nextLanbaoMatchCode = effectiveLanbaoMatchCode(settings.lanbaoMatchCode)
        val lanbaoMatchCodeChanged = !profileChanged && protocolEngine.profile == BmsProfile.LANBAO &&
            settings.profile == BmsProfile.LANBAO && lanbaoInputReady && activeLanbaoMatchCode != nextLanbaoMatchCode
        if (lanbaoMatchCodeChanged && activeDeviceAddress.isNotBlank() && !userRequestedDisconnect) {
            activeLanbaoMatchCode = nextLanbaoMatchCode
            applicationState.runtime.addLog("蓝宝匹配码已更新，正在重新连接")
            requestReconnect("正在应用新的蓝宝匹配码", closeCurrent = true, resetAttempts = true)
        }
        val activeControllerProfile = controllerProtocol?.profile ?: ControllerProfile.NONE
        val yanxinPasswordChanged = activeControllerProfile == ControllerProfile.YANXIN &&
            settings.controllerProfile == ControllerProfile.YANXIN &&
            activeYanxinPassword != settings.yanxinControllerPassword
        val xiaohaoPasswordChanged = activeControllerProfile == ControllerProfile.XIAOHAO &&
            settings.controllerProfile == ControllerProfile.XIAOHAO &&
            activeXiaohaoPassword != settings.xiaohaoControllerPassword
        val geruitePasswordChanged = activeControllerProfile == ControllerProfile.GERUITE &&
            settings.controllerProfile == ControllerProfile.GERUITE &&
            activeGeruitePassword != settings.geruiteControllerPassword
        if (xiaohaoPasswordChanged) {
            controllerProtocol?.updatePassword(settings.xiaohaoControllerPassword)
            activeXiaohaoPassword = settings.xiaohaoControllerPassword
            applicationState.runtime.addLog(
                if (settings.xiaohaoControllerPassword.length == 6) {
                    "小号控制器密码已更新，正在应用"
                } else {
                    "小号控制器密码尚未填写完整"
                },
            )
        }
        if (geruitePasswordChanged) {
            controllerProtocol?.updatePassword(settings.geruiteControllerPassword)
            activeGeruitePassword = settings.geruiteControllerPassword
            applicationState.runtime.addLog(
                if (settings.geruiteControllerPassword.length == 6) {
                    "格锐特调密码已更新，正在应用"
                } else {
                    "格锐特调密码尚未填写完整"
                },
            )
        }
        if ((activeControllerProfile != settings.controllerProfile || yanxinPasswordChanged) && activeControllerAddress.isNotBlank() &&
            !controllerUserRequestedDisconnect
        ) {
            if (settings.controllerProfile == ControllerProfile.NONE) {
                disconnectControllerByUser()
            } else if (yanxinPasswordChanged) {
                applicationState.runtime.addLog("雁鑫控制器密码已更新")
                requestControllerReconnect("正在应用雁鑫控制器密码", closeCurrent = true, resetAttempts = true)
            } else {
                applicationState.runtime.addLog("控制器协议已切换为 ${settings.controllerProfile.displayName}")
                requestControllerReconnect("正在应用新控制器协议", closeCurrent = true, resetAttempts = true)
            }
        }
    }

    private fun toggleSpeed(name: String) {
        if (!speedManager.current().running) {
            speedManager.start()
            applicationState.runtime.addLog("GPS 测速已开始")
        } else {
            speedManager.stop(name)?.let { record ->
                runCatching {
                    val history = listOf(record) + applicationState.historyStore.loadSpeeds()
                    applicationState.historyStore.saveSpeeds(history)
                    applicationState.runtime.setSpeedHistory(applicationState.historyStore.loadSpeeds())
                }.onFailure { applicationState.runtime.addLog("保存测速记录失败：${it.message ?: "未知错误"}") }
            }
            applicationState.runtime.addLog("GPS 测速已停止")
        }
        applicationState.runtime.setSpeedTest(speedManager.current())
    }

    private fun restartForAntChannelChange() {
        batteryChannelSwitching = true
        batteryEventGeneration += 1
        val generation = batteryEventGeneration
        restoreJob?.cancel()
        restoreJob = null
        reconnectJob?.cancel()
        protocolJob?.cancel()
        connectTimeoutJob?.cancel()
        channelReadyAt = 0L
        lastNotificationAt = 0L
        lastTelemetryAt = 0L
        protocolEngine.reset()
        currentMetrics = BmsMetrics()
        applicationState.runtime.setMetrics(currentMetrics.copy(speedKmh = currentGps.speedKmh))
        resetRangeEstimate()
        reconnectAttempt = 0
        val target = applicationState.runtime.state.value.settings.antChannelForDevice(activeDeviceAddress)
        pendingAntBleChannel = target
        resetDiagnostics(BmsProfile.ANT)
        setConnection(ConnectionPhase.RECONNECTING, "正在切换蚂蚁${target.displayName}", false, lastDataAt = 0)
        applicationState.runtime.addLog("蚂蚁通讯通道切换至${target.displayName}，清理旧连接后重新订阅")
        reconnectJob = scope.launch {
            val closed = CompletableDeferred<Unit>()
            bleClient.closeForReconnect { closed.complete(Unit) }
            closed.await()
            delay(600L)
            if (generation != batteryEventGeneration || userRequestedDisconnect) return@launch
            reconnectJob = null
            connectCurrentDevice(isReconnect = true)
        }
    }

    private fun resetSpeed() {
        speedManager.reset()
        applicationState.runtime.setSpeedTest(speedManager.current())
        applicationState.runtime.addLog("GPS 测速已重置")
    }

    private fun deleteRide(index: Int) {
        runCatching {
            if (applicationState.historyStore.deleteRide(index)) {
                applicationState.runtime.setRideHistory(applicationState.historyStore.loadRides())
            }
        }.onFailure { applicationState.runtime.addLog("删除骑行记录失败：${it.message ?: "未知错误"}") }
    }

    private fun clearRides() {
        runCatching {
            applicationState.historyStore.saveRides(emptyList())
            applicationState.runtime.setRideHistory(emptyList())
        }.onFailure { applicationState.runtime.addLog("清空骑行记录失败：${it.message ?: "未知错误"}") }
    }

    private fun clearSpeeds() {
        runCatching {
            applicationState.historyStore.saveSpeeds(emptyList())
            applicationState.runtime.setSpeedHistory(emptyList())
        }.onFailure { applicationState.runtime.addLog("清空测速记录失败：${it.message ?: "未知错误"}") }
    }

    private fun stopRuntime() {
        userRequestedDisconnect = true
        controllerUserRequestedDisconnect = true
        restoreJob?.cancel()
        restoreJob = null
        controllerRestoreJob?.cancel()
        controllerRestoreJob = null
        saveConnectionPreference(resume = false)
        saveControllerConnectionPreference(resume = false)
        resetRangeEstimate()
        bleClient.disconnect()
        controllerBleClient.disconnect()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startSensors() {
        ensureLocationStarted()
        if (!accelerometer.start()) applicationState.runtime.addLog("当前设备没有可用的加速度传感器")
    }

    private fun ensureLocationStarted() {
        if (locationController.start()) return
        val now = System.currentTimeMillis()
        if (now - lastGpsStartFailureLogAt >= GPS_START_FAILURE_LOG_INTERVAL_MS) {
            lastGpsStartFailureLogAt = now
            applicationState.runtime.addLog("GPS 未启动，请检查定位权限和系统定位开关")
        }
    }

    private fun startTickLoop() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                tick(System.currentTimeMillis())
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    private fun tick(now: Long) {
        // 厂商定位服务偶尔会注册成功但不再回调，周期检查会由 LocationController 节流重注册。
        if (now - lastGpsEnsureAt >= GPS_ENSURE_INTERVAL_MS) {
            lastGpsEnsureAt = now
            ensureLocationStarted()
        }
        val connection = applicationState.runtime.state.value.connection
        val channelConnected = bleClient.isConnected && channelReadyAt > 0
        val telemetryFresh = lastTelemetryAt > 0 && now - lastTelemetryAt <= BMS_OFFLINE_TIMEOUT_MS
        val lanbaoResponseFresh = protocolEngine.profile == BmsProfile.LANBAO && lastLanbaoResponseAt > 0 &&
            now - lastLanbaoResponseAt <= BMS_OFFLINE_TIMEOUT_MS
        if (channelConnected && channelReadyAt > 0 && now - channelReadyAt > BMS_OFFLINE_TIMEOUT_MS && !telemetryFresh &&
            !lanbaoResponseFresh && reconnectJob?.isActive != true
        ) {
            requestReconnect("连续 30 秒没有收到 BMS 数据", closeCurrent = true)
        }
        val controllerChannelConnected = controllerBleClient.isConnected && controllerChannelReadyAt > 0
        val controllerTelemetryFresh = lastControllerTelemetryAt > 0 &&
            now - lastControllerTelemetryAt <= CONTROLLER_OFFLINE_TIMEOUT_MS
        if (controllerChannelConnected && now - controllerChannelReadyAt > CONTROLLER_OFFLINE_TIMEOUT_MS &&
            !controllerTelemetryFresh && controllerReconnectJob?.isActive != true
        ) {
            requestControllerReconnect("连续 30 秒没有收到控制器数据", closeCurrent = true)
        }
        if (connection.phase in listOf(ConnectionPhase.CONNECTING, ConnectionPhase.DISCOVERING) &&
            channelReadyAt == 0L
        ) {
            // 连接阶段由单独超时任务处理，这里不重复触发。
        }

        val gpsFresh = currentGps.lastUpdatedAt > 0 && now - currentGps.lastUpdatedAt <= GPS_FRESH_MS
        if (!gpsFresh && currentGps.rawSpeedKmh != 0.0) {
            currentGps = currentGps.copy(rawSpeedKmh = 0.0, available = false)
        }
        val selectedRawSpeedKmh = resolvedVehicleSpeed(now)?.speedKmh ?: 0.0
        publishSelectedSpeed(now, selectedRawSpeedKmh)
        val metricsFresh = telemetryFresh && currentMetrics.voltageV != null && currentMetrics.currentA != null
        val online = channelConnected && telemetryFresh
        val rangeDistance = pendingRangeDistanceMeters.takeIf { hasPendingRangeDistance }
        pendingRangeDistanceMeters = 0.0
        hasPendingRangeDistance = false
        applicationState.runtime.setRangeEstimate(
            rangeEstimator.update(
                RangeEstimatorInput(
                    timestamp = now,
                    distanceMeters = rangeDistance,
                    speedKmh = if (gpsFresh) currentGps.rawSpeedKmh else 0.0,
                    accuracyM = currentGps.accuracyM,
                    voltageV = currentMetrics.voltageV.takeIf { metricsFresh },
                    currentA = currentMetrics.currentA.takeIf { metricsFresh },
                    remainingAh = currentMetrics.remainingAh.takeIf { metricsFresh },
                    capacityAh = currentMetrics.capacityAh.takeIf { metricsFresh },
                    nominalCapacityAh = currentMetrics.nominalCapacityAh.takeIf { metricsFresh },
                    soc = currentMetrics.soc.takeIf { metricsFresh },
                    gpsAvailable = gpsFresh,
                    bmsAvailable = metricsFresh,
                    online = online,
                ),
            ),
        )
        val acceleration = accelerometer.standardDeviation(now)
        val ride = rideManager.update(
            RideUpdateInput(
                timestamp = now,
                offlineAt = lastTelemetryAt.takeIf { it > 0 },
                speedKmh = selectedRawSpeedKmh,
                gpsSpeedKmh = if (gpsFresh) currentGps.rawSpeedKmh else 0.0,
                gpsDistance30sMeters = currentGps.distance30sMeters,
                accelerationStdDev = acceleration,
                voltageV = if (metricsFresh) currentMetrics.voltageV else 0.0,
                currentA = if (metricsFresh) currentMetrics.currentA else 0.0,
                gpsAvailable = gpsFresh,
                accelerationAvailable = acceleration != null,
                bmsMetricsAvailable = metricsFresh,
                online = online,
                startRecognitionEnabled = online,
            ),
        )
        applicationState.runtime.setRide(correctedRideSnapshot(ride))
        if (ride.isRiding) applicationState.runtime.setTrack(trackRecorder.preview())
    }

    private fun resolvedVehicleSpeed(now: Long) = applicationState.runtime.state.value.settings.let { settings ->
        val gpsSpeed = currentGps.rawSpeedKmh.takeIf {
            currentGps.lastUpdatedAt > 0 && now - currentGps.lastUpdatedAt <= GPS_FRESH_MS
        }
        val controllerSpeed = ControllerSpeedCalculator.calculateControllerSpeed(currentControllerMetrics, settings)
            ?.takeIf {
                lastControllerTelemetryAt > 0 && now - lastControllerTelemetryAt <= CONTROLLER_OFFLINE_TIMEOUT_MS
            }
        ControllerSpeedCalculator.resolve(settings.speedSource, gpsSpeed, controllerSpeed)
    }

    private fun publishSelectedSpeed(
        now: Long,
        rawSpeedKmh: Double = resolvedVehicleSpeed(now)?.speedKmh ?: 0.0,
    ) {
        val settings = applicationState.runtime.state.value.settings
        val displaySpeedKmh = SpeedCalculator.correctSpeed(rawSpeedKmh, settings.speedCorrectionPercent)
        currentGps = currentGps.copy(speedKmh = displaySpeedKmh)
        applicationState.runtime.setGps(currentGps)
        applicationState.runtime.setMetrics(currentMetrics.copy(speedKmh = displaySpeedKmh))
        applicationState.runtime.setSpeedTest(
            speedManager.updateCurrentSpeed(
                rawSpeedKmh = rawSpeedKmh,
                correctionPercent = settings.speedCorrectionPercent,
                accuracyM = currentGps.accuracyM,
                altitudeM = currentGps.altitudeM,
            ),
        )
    }

    private fun handleNativeGpsSpeed(fix: GpsFix) {
        val filtered = nativeGpsSpeedFilter.update(fix)
        val rawSpeedKmh = filtered.speedMps?.times(3.6) ?: return
        lastNativeGpsSpeedAt = filtered.timestamp
        val settings = applicationState.runtime.state.value.settings
        val displaySpeedKmh = SpeedCalculator.correctSpeed(rawSpeedKmh, settings.speedCorrectionPercent)
        val accuracy = filtered.accuracyM ?: currentGps.accuracyM
        val altitude = filtered.altitudeM ?: currentGps.altitudeM
        currentGps = currentGps.copy(
            available = true,
            rawSpeedKmh = rawSpeedKmh,
            speedKmh = displaySpeedKmh,
            accuracyM = accuracy,
            altitudeM = altitude,
            lastUpdatedAt = filtered.timestamp,
        )
        val selectedRawSpeedKmh = resolvedVehicleSpeed(filtered.timestamp)?.speedKmh ?: 0.0
        publishSelectedSpeed(filtered.timestamp, selectedRawSpeedKmh)
    }

    private fun handleLocation(fix: GpsFix) {
        val filtered = gpsFilter.update(fix)
        val previous = currentGps
        // 地图当前位置只要求坐标和精度有效；轨迹记录仍使用下方 filtered.coordinateAccepted 严格门控。
        val rawCoordinateValid = fix.latitude in -90.0..90.0 && fix.longitude in -180.0..180.0 &&
            !(fix.latitude == 0.0 && fix.longitude == 0.0) &&
            (fix.accuracyM == null || fix.accuracyM <= MAX_DISPLAY_COORDINATE_ACCURACY_M)
        val displayLatitude = filtered.latitude ?: fix.latitude.takeIf { rawCoordinateValid } ?: previous.latitude
        val displayLongitude = filtered.longitude ?: fix.longitude.takeIf { rawCoordinateValid } ?: previous.longitude
        filtered.distanceMeters?.takeIf { it.isFinite() && it >= 0 }?.let { distance ->
            distanceSamples.addLast(DistanceSample(filtered.timestamp, distance))
            pendingRangeDistanceMeters += distance
            hasPendingRangeDistance = true
        }
        while (distanceSamples.firstOrNull()?.let { filtered.timestamp - it.timestamp > GPS_DISTANCE_WINDOW_MS } == true) {
            distanceSamples.removeFirst()
        }
        val nativeSpeedFresh = lastNativeGpsSpeedAt > 0 &&
            System.currentTimeMillis() - lastNativeGpsSpeedAt <= NATIVE_GPS_SPEED_FRESH_MS
        val fallbackRawSpeedKmh = filtered.speedMps?.times(3.6)
        val fallbackSpeedAccepted = !nativeSpeedFresh && fallbackRawSpeedKmh != null
        val rawSpeedKmh = if (fallbackSpeedAccepted) fallbackRawSpeedKmh else previous.rawSpeedKmh
        val settings = applicationState.runtime.state.value.settings
        val provisionalDisplaySpeedKmh = SpeedCalculator.correctSpeed(rawSpeedKmh, settings.speedCorrectionPercent)
        val accuracy = filtered.accuracyM ?: previous.accuracyM
        val altitude = filtered.altitudeM ?: previous.altitudeM
        currentGps = previous.copy(
            available = previous.available || rawCoordinateValid || filtered.coordinateAccepted || fallbackSpeedAccepted,
            rawSpeedKmh = rawSpeedKmh,
            speedKmh = provisionalDisplaySpeedKmh,
            accuracyM = accuracy,
            altitudeM = altitude,
            latitude = displayLatitude,
            longitude = displayLongitude,
            distance30sMeters = distanceSamples.sumOf(DistanceSample::distanceMeters),
            lastUpdatedAt = if (fallbackSpeedAccepted) filtered.timestamp else previous.lastUpdatedAt,
        )
        val selectedRawSpeedKmh = resolvedVehicleSpeed(filtered.timestamp)?.speedKmh ?: 0.0
        val displaySpeedKmh = SpeedCalculator.correctSpeed(selectedRawSpeedKmh, settings.speedCorrectionPercent)
        currentGps = currentGps.copy(speedKmh = displaySpeedKmh)
        applicationState.runtime.setGps(currentGps)
        applicationState.runtime.setMetrics(currentMetrics.copy(speedKmh = displaySpeedKmh))
        val power = currentMetrics.powerW ?: currentMetrics.voltageV?.let { voltage ->
            currentMetrics.currentA?.let { current -> voltage * current }
        } ?: 0.0
        val speedSnapshot = if (filtered.distanceMeters != null || fallbackSpeedAccepted) {
            speedManager.update(
                timestamp = filtered.timestamp,
                rawSpeedKmh = selectedRawSpeedKmh,
                correctionPercent = settings.speedCorrectionPercent,
                distanceMeters = filtered.distanceMeters,
                powerW = power,
                accuracyM = accuracy,
                altitudeM = altitude,
            )
        } else {
            speedManager.updateLocationMetadata(accuracy, altitude)
        }
        applicationState.runtime.setSpeedTest(speedSnapshot)
        recordTrackPoint(filtered, displaySpeedKmh)
    }

    private fun recordTrackPoint(filtered: FilteredGpsFix, speedKmh: Double) {
        if (!filtered.coordinateAccepted) return
        val latitude = filtered.latitude ?: return
        val longitude = filtered.longitude ?: return
        val added = trackRecorder.record(
            TrackPoint(
                latitude = latitude,
                longitude = longitude,
                timestamp = filtered.timestamp,
                speedKmh = speedKmh,
                accuracyM = filtered.accuracyM,
            ),
        )
        if (added) applicationState.runtime.setTrack(trackRecorder.preview())
    }

    private fun saveRideRecord(record: RideRecord, endTime: Long) {
        val correction = applicationState.runtime.state.value.settings.speedCorrectionPercent
        val displayRecord = record.copy(
            maxSpeedKmh = SpeedCalculator.correctSpeed(record.maxSpeedKmh, correction),
            averageSpeedKmh = SpeedCalculator.correctSpeed(record.averageSpeedKmh, correction),
            telemetry = record.telemetry.map { point ->
                point.copy(speedKmh = SpeedCalculator.correctSpeed(point.speedKmh, correction))
            },
        )
        runCatching {
            applicationState.historyStore.prependRide(displayRecord)
            applicationState.runtime.setRideHistory(applicationState.historyStore.loadRides())
            applicationState.runtime.setTrack(displayRecord.track)
            applicationState.runtime.addLog("本次骑行已结束并保存", endTime)
        }.onFailure { applicationState.runtime.addLog("保存骑行记录失败：${it.message ?: "未知错误"}", endTime) }
    }

    private fun startProtocolLoop() {
        protocolJob?.cancel()
        protocolJob = scope.launch {
            when (protocolEngine.profile) {
                BmsProfile.JK -> runJkLoop()
                BmsProfile.JBD -> runJbdLoop()
                BmsProfile.DALY -> runDalyLoop()
                BmsProfile.LANBAO -> runLanbaoLoop()
                else -> runRegularLoop()
            }
        }
    }

    private fun startControllerProtocolLoop() {
        controllerProtocolJob?.cancel()
        val protocol = controllerProtocol ?: return
        controllerProtocolJob = scope.launch {
            delay(protocol.startDelayMs)
            protocol.initialCommands().forEach { command ->
                if (!controllerBleClient.isConnected || controllerUserRequestedDisconnect) return@launch
                controllerBleClient.write(command)
                delay(protocol.initialCommandGapMs)
            }
            while (isActive && controllerBleClient.isConnected && !controllerUserRequestedDisconnect) {
                val command = protocol.nextCommand()
                if (command != null) controllerBleClient.write(command)
                delay(protocol.pollIntervalMs.coerceAtLeast(100L))
            }
        }
    }

    private suspend fun runRegularLoop() {
        if (protocolEngine.profile == BmsProfile.FENGRUI) {
            FengruiProtocol.streamCommands().forEach { command ->
                if (!bleClient.isConnected) return
                write(command)
                delay(300)
            }
        }
        var commandIndex = 0
        while (scope.isActive && bleClient.isConnected && !userRequestedDisconnect) {
            val commands = protocolEngine.pollCommands()
            if (commands.isNotEmpty()) {
                write(commands[commandIndex % commands.size])
                commandIndex += 1
            }
            delay(pollIntervalMs(protocolEngine.profile))
        }
    }

    private suspend fun runLanbaoLoop() {
        suspend fun sendAndAwait(command: ByteArray) {
            val previousResponseAt = lastLanbaoResponseAt
            write(command)
            val deadline = System.currentTimeMillis() + LANBAO_RESPONSE_TIMEOUT_MS
            while (scope.isActive && bleClient.isConnected && !userRequestedDisconnect &&
                lastLanbaoResponseAt <= previousResponseAt && System.currentTimeMillis() < deadline
            ) {
                delay(40)
            }
            delay(LANBAO_REQUEST_GAP_MS)
        }

        var lastStaticAttemptAt = System.currentTimeMillis()
        sendAndAwait(protocolEngine.lanbaoStaticCommand())
        var lastCellPollAt = 0L
        var cellCommandIndex = 0

        while (scope.isActive && bleClient.isConnected && !userRequestedDisconnect) {
            val cycleStartedAt = System.currentTimeMillis()
            if (!protocolEngine.hasLanbaoStaticData() && cycleStartedAt - lastStaticAttemptAt >= LANBAO_STATIC_RETRY_MS) {
                lastStaticAttemptAt = cycleStartedAt
                sendAndAwait(protocolEngine.lanbaoStaticCommand())
            }

            sendAndAwait(protocolEngine.lanbaoRealtimeCommand())

            val now = System.currentTimeMillis()
            val cellCommands = protocolEngine.lanbaoCellCommands()
            if (cellCommands.isNotEmpty() && now - lastCellPollAt >= LANBAO_CELL_POLL_MS) {
                sendAndAwait(cellCommands[cellCommandIndex % cellCommands.size])
                cellCommandIndex += 1
                lastCellPollAt = System.currentTimeMillis()
            }

            val elapsed = System.currentTimeMillis() - cycleStartedAt
            delay((LANBAO_REALTIME_POLL_MS - elapsed).coerceAtLeast(LANBAO_REQUEST_GAP_MS))
        }
    }

    private suspend fun runDalyLoop() {
        buildDalyInitializationCommands().forEach { command ->
            if (!bleClient.isConnected) return
            write(command)
            delay(400)
        }
        runRegularLoop()
    }

    private suspend fun runJkLoop() {
        val commands = protocolEngine.pollCommands()
        val status = commands.firstOrNull() ?: return
        val info = commands.getOrNull(1) ?: status
        for (attempt in 1..3) {
            if (!bleClient.isConnected || lastTelemetryAt >= channelReadyAt) break
            applicationState.runtime.addLog("极空初始化第 $attempt 次")
            write(info)
            delay(260)
            write(status)
            delay(900)
        }
        while (scope.isActive && bleClient.isConnected && !userRequestedDisconnect) {
            val now = System.currentTimeMillis()
            if (lastTelemetryAt == 0L || now - lastTelemetryAt >= BMS_OFFLINE_TIMEOUT_MS) write(status)
            delay(5_000)
        }
    }

    private suspend fun runJbdLoop() {
        delay(500)
        val advertisementInfo = JbdProtocol.extractAdvertisementInfo(activeDeviceAddress, activeAdvertisement)
        for (attempt in 1..2) {
            if (!bleClient.isConnected || lastTelemetryAt >= channelReadyAt) break
            val attemptStartedAt = System.currentTimeMillis()
            lastJbdControl = null
            applicationState.runtime.addLog("嘉佰达初始化第 $attempt 次")
            write(JbdProtocol.buildModuleInfoCommand())
            delay(700)
            val responseInfo = lastJbdControl?.moduleInfo
            val moduleInfo = if (responseInfo != null) responseInfo.copy(
                macAddress = advertisementInfo.macAddress,
                advertisementHex = advertisementInfo.advertisementHex,
                isNewAppKey = true,
            ) else advertisementInfo
            authenticateJbd(moduleInfo)
            protocolEngine.pollCommands().forEach { command ->
                write(command)
                delay(180)
            }
            delay(700)
            if (lastTelemetryAt >= attemptStartedAt) break
            if (lastNotificationAt < attemptStartedAt && attempt == 1 && bleClient.switchWriteType()) {
                applicationState.runtime.addLog("嘉佰达初始化无通知，切换 BLE 写入方式重试")
            } else {
                break
            }
        }
        runRegularLoop()
    }

    private suspend fun authenticateJbd(info: JbdModuleInfo) {
        val keys = listOf("000000", "765890")
        if (info.isNewAppKey == true) {
            if (info.appKeyStatus == null || info.appKeyStatus in listOf(1, 3)) tryJbdNewKeys(info, keys)
            return
        }
        if (info.isNewAppKey == false && info.macAddress.uppercase().startsWith("A5:C2")) return
        JbdProtocol.buildLegacyAppKeyCommand(keys.first())?.let(::write)
        delay(700)
        if (info.isNewAppKey == null && info.macAddress.isNotBlank()) tryJbdNewKeys(info, keys)
    }

    private suspend fun tryJbdNewKeys(info: JbdModuleInfo, keys: List<String>) {
        if (info.macAddress.isBlank()) {
            applicationState.runtime.addLog("嘉佰达模块需要 AppKey，但未取得设备 MAC")
            return
        }
        for ((index, key) in keys.withIndex()) {
            val random = ((System.currentTimeMillis() / 10 + index * 17) % 99).toInt().coerceAtLeast(1)
            lastJbdControl = null
            JbdProtocol.buildNewAppKeyCommand(info.macAddress, key, random)?.let(::write)
            delay(700)
            if (lastJbdControl?.command == 0x21 && lastJbdControl?.response == 0) {
                applicationState.runtime.addLog("嘉佰达 AppKey 验证通过")
                return
            }
        }
    }

    private fun write(value: ByteArray) = bleClient.write(value)

    private fun resetDiagnostics(profile: BmsProfile) {
        diagnosticsPublishJob?.cancel()
        diagnosticsPublishJob = null
        diagnostics = BleDiagnosticsState(profile = profile, startedAt = System.currentTimeMillis())
        publishDiagnostics(force = true)
    }

    /** 清空计数时保留当前 GATT 通道，方便用户继续判断已连接设备。 */
    private fun clearDiagnostics() {
        val current = diagnostics
        val connection = applicationState.runtime.state.value.connection
        diagnostics = BleDiagnosticsState(
            profile = current.profile,
            startedAt = System.currentTimeMillis(),
            serviceUuid = current.serviceUuid,
            notifyUuid = current.notifyUuid,
            writeUuid = current.writeUuid,
            writeType = current.writeType,
            stageHistory = listOf(
                DiagnosticStageEvent(System.currentTimeMillis(), connection.phase, connection.message),
            ),
        )
        applicationState.runtime.clearLogs()
        publishDiagnostics(force = true)
        val controllerCurrent = controllerDiagnostics
        val controllerConnection = applicationState.runtime.state.value.controllerConnection
        controllerDiagnostics = ControllerBleDiagnosticsState(
            profile = controllerCurrent.profile,
            startedAt = System.currentTimeMillis(),
            serviceUuid = controllerCurrent.serviceUuid,
            notifyUuid = controllerCurrent.notifyUuid,
            writeUuid = controllerCurrent.writeUuid,
            writeType = controllerCurrent.writeType,
            stageHistory = listOf(
                DiagnosticStageEvent(System.currentTimeMillis(), controllerConnection.phase, controllerConnection.message),
            ),
        )
        publishControllerDiagnostics(force = true)
    }

    private fun recordDiagnosticStage(phase: ConnectionPhase, message: String) {
        val latest = diagnostics.stageHistory.firstOrNull()
        if (latest?.phase == phase && latest.message == message) return
        updateDiagnostics {
            it.copy(
                stageHistory = (
                    listOf(DiagnosticStageEvent(System.currentTimeMillis(), phase, message)) + it.stageHistory
                    ).take(MAX_DIAGNOSTIC_STAGE_EVENTS),
            )
        }
    }

    private fun recordDiagnosticChannel(channel: GattChannel) = updateDiagnostics(force = true) {
        it.copy(
            serviceUuid = channel.writeService.uuid.toString(),
            notifyServiceUuid = channel.notifyService.uuid.toString(),
            antChannel = if (protocolEngine.profile == BmsProfile.ANT) activeAntBleChannel else null,
            notifyUuid = channel.notifyCharacteristic.uuid.toString(),
            writeUuid = channel.writeCharacteristic.uuid.toString(),
            writeType = if (channel.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                "writeNoResponse"
            } else {
                "write"
            },
        )
    }

    private fun recordDiagnosticNotification(
        value: ByteArray,
        batch: ProtocolNotificationBatch,
        timestamp: Long,
    ) {
        val controlCount = batch.frames.count { it.parsed?.controlFrame != null }.toLong()
        val parsedCount = batch.frames.count { it.parsed != null && it.parsed.controlFrame == null }.toLong()
        val rejectedCount = batch.frames.count { it.parsed == null }.toLong()
        val frameSamples = batch.frames.asReversed().map { result ->
            DiagnosticPacketSample(
                timestamp = timestamp,
                length = result.bytes.size,
                preview = buildFramePreview(result.bytes, diagnostics.profile),
                accepted = result.parsed != null,
            )
        }
        val notificationSample = DiagnosticPacketSample(
            timestamp = timestamp,
            length = value.size,
            preview = value.toDiagnosticHex(notificationHeaderLength(diagnostics.profile)),
        )
        updateDiagnostics {
            it.copy(
                rxNotifications = it.rxNotifications + 1,
                rxBytes = it.rxBytes + value.size,
                partialNotifications = it.partialNotifications + if (batch.frames.isEmpty()) 1 else 0,
                assembledFrames = it.assembledFrames + batch.frames.size,
                controlFrames = it.controlFrames + controlCount,
                parsedFrames = it.parsedFrames + parsedCount,
                rejectedFrames = it.rejectedFrames + rejectedCount,
                lastNotifyAt = timestamp,
                lastFrameAt = if (batch.frames.isNotEmpty()) timestamp else it.lastFrameAt,
                lastParsedAt = if (parsedCount > 0) timestamp else it.lastParsedAt,
                lastRejectedAt = if (rejectedCount > 0) timestamp else it.lastRejectedAt,
                notificationSamples = (listOf(notificationSample) + it.notificationSamples)
                    .take(MAX_DIAGNOSTIC_SAMPLES),
                frameSamples = (frameSamples + it.frameSamples).take(MAX_DIAGNOSTIC_SAMPLES),
            )
        }
    }

    private fun recordDiagnosticWrite(success: Boolean, message: String) = updateDiagnostics {
        val now = System.currentTimeMillis()
        val isConnectionCleanup = message == "蓝牙已断开" || message == "连接已关闭"
        // 连接清理可能再次回报队列失败，保留此前更有价值的系统返回码或 API 异常。
        val rememberFailure = !success && (!isConnectionCleanup || it.lastWriteFailure.isBlank())
        it.copy(
            writeCount = it.writeCount + 1,
            writeErrors = it.writeErrors + if (success) 0 else 1,
            lastError = if (!success && message.isNotBlank()) message else it.lastError,
            lastWriteFailure = if (rememberFailure) message.ifBlank { "写入失败" } else it.lastWriteFailure,
            lastWriteFailureAt = if (rememberFailure) now else it.lastWriteFailureAt,
        )
    }

    private fun recordDiagnosticGattState(status: Int, newState: Int) = updateDiagnostics(force = true) {
        it.copy(
            lastGattStatus = status,
            lastGattNewState = newState,
            lastGattEventAt = System.currentTimeMillis(),
        )
    }

    private fun recordDiagnosticReconnectProbe(rssi: Int?, scanErrorCode: Int?) = updateDiagnostics(force = true) {
        it.copy(
            reconnectProbeSeen = if (scanErrorCode == null) rssi != null else null,
            reconnectProbeRssi = rssi,
            reconnectProbeErrorCode = scanErrorCode,
            reconnectProbeAt = System.currentTimeMillis(),
        )
    }

    private fun recordDiagnosticRecovery(reason: String) = updateDiagnostics(force = true) {
        it.copy(recoveryCount = it.recoveryCount + 1, lastError = reason.ifBlank { it.lastError })
    }

    private fun recordDiagnosticError(message: String) = updateDiagnostics(force = true) {
        it.copy(lastError = message)
    }

    private fun updateDiagnostics(
        force: Boolean = false,
        transform: (BleDiagnosticsState) -> BleDiagnosticsState,
    ) {
        diagnostics = transform(diagnostics)
        publishDiagnostics(force)
    }

    /** 最多每 500ms 发布一次，避免 BLE 高频通知触发整页高频重组。 */
    private fun publishDiagnostics(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val elapsed = now - lastDiagnosticsPublishAt
        if (force || elapsed >= DIAGNOSTICS_PUBLISH_INTERVAL_MS) {
            diagnosticsPublishJob?.cancel()
            diagnosticsPublishJob = null
            lastDiagnosticsPublishAt = now
            applicationState.runtime.setDiagnostics(diagnostics)
            return
        }
        if (diagnosticsPublishJob?.isActive == true) return
        diagnosticsPublishJob = scope.launch {
            delay(DIAGNOSTICS_PUBLISH_INTERVAL_MS - elapsed)
            lastDiagnosticsPublishAt = System.currentTimeMillis()
            applicationState.runtime.setDiagnostics(diagnostics)
            diagnosticsPublishJob = null
        }
    }

    private fun resetControllerDiagnostics(profile: ControllerProfile) {
        controllerDiagnosticsPublishJob?.cancel()
        controllerDiagnosticsPublishJob = null
        controllerDiagnostics = ControllerBleDiagnosticsState(
            profile = profile,
            startedAt = System.currentTimeMillis(),
        )
        publishControllerDiagnostics(force = true)
    }

    private fun recordControllerDiagnosticStage(phase: ConnectionPhase, message: String) {
        val latest = controllerDiagnostics.stageHistory.firstOrNull()
        if (latest?.phase == phase && latest.message == message) return
        updateControllerDiagnostics {
            it.copy(
                stageHistory = (
                    listOf(DiagnosticStageEvent(System.currentTimeMillis(), phase, message)) + it.stageHistory
                    ).take(MAX_DIAGNOSTIC_STAGE_EVENTS),
            )
        }
    }

    private fun recordControllerDiagnosticChannel(channel: GattChannel) = updateControllerDiagnostics(force = true) {
        it.copy(
            serviceUuid = channel.service.uuid.toString(),
            notifyUuid = channel.notifyCharacteristics.joinToString(",") { characteristic ->
                characteristic.uuid.toString()
            },
            writeUuid = channel.writeCharacteristic.uuid.toString(),
            writeType = if (channel.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                "writeNoResponse"
            } else {
                "write"
            },
        )
    }

    private fun recordControllerDiagnosticNotification(
        value: ByteArray,
        results: List<com.bmshud.app.controller.ControllerFrameResult>,
        timestamp: Long,
    ) {
        val parsedCount = results.count { result ->
            result.metrics?.let(::hasControllerTelemetry) == true
        }.toLong()
        val rejectedCount = results.size.toLong() - parsedCount
        val notificationSample = DiagnosticPacketSample(
            timestamp = timestamp,
            length = value.size,
            preview = value.toDiagnosticHex(8),
        )
        val frameSamples = results.asReversed().map { result ->
            DiagnosticPacketSample(
                timestamp = timestamp,
                length = result.bytes.size,
                preview = result.bytes.toDiagnosticHex(MAX_DIAGNOSTIC_FRAME_BYTES),
                accepted = result.metrics?.let(::hasControllerTelemetry) == true,
            )
        }
        updateControllerDiagnostics {
            it.copy(
                rxNotifications = it.rxNotifications + 1,
                rxBytes = it.rxBytes + value.size,
                assembledFrames = it.assembledFrames + results.size,
                parsedFrames = it.parsedFrames + parsedCount,
                rejectedFrames = it.rejectedFrames + rejectedCount,
                lastNotifyAt = timestamp,
                lastFrameAt = if (results.isNotEmpty()) timestamp else it.lastFrameAt,
                lastParsedAt = if (parsedCount > 0) timestamp else it.lastParsedAt,
                notificationSamples = (listOf(notificationSample) + it.notificationSamples)
                    .take(MAX_DIAGNOSTIC_SAMPLES),
                frameSamples = (frameSamples + it.frameSamples).take(MAX_DIAGNOSTIC_SAMPLES),
            )
        }
    }

    private fun recordControllerDiagnosticWrite(success: Boolean, message: String) = updateControllerDiagnostics {
        it.copy(
            writeCount = it.writeCount + 1,
            writeErrors = it.writeErrors + if (success) 0 else 1,
            lastError = if (!success && message.isNotBlank()) message else it.lastError,
        )
    }

    private fun recordControllerDiagnosticError(message: String) = updateControllerDiagnostics(force = true) {
        it.copy(lastError = message)
    }

    private fun updateControllerDiagnostics(
        force: Boolean = false,
        transform: (ControllerBleDiagnosticsState) -> ControllerBleDiagnosticsState,
    ) {
        controllerDiagnostics = transform(controllerDiagnostics)
        publishControllerDiagnostics(force)
    }

    private fun publishControllerDiagnostics(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val elapsed = now - lastControllerDiagnosticsPublishAt
        if (force || elapsed >= DIAGNOSTICS_PUBLISH_INTERVAL_MS) {
            controllerDiagnosticsPublishJob?.cancel()
            controllerDiagnosticsPublishJob = null
            lastControllerDiagnosticsPublishAt = now
            applicationState.runtime.setControllerDiagnostics(controllerDiagnostics)
            return
        }
        if (controllerDiagnosticsPublishJob?.isActive == true) return
        controllerDiagnosticsPublishJob = scope.launch {
            delay(DIAGNOSTICS_PUBLISH_INTERVAL_MS - elapsed)
            lastControllerDiagnosticsPublishAt = System.currentTimeMillis()
            applicationState.runtime.setControllerDiagnostics(controllerDiagnostics)
            controllerDiagnosticsPublishJob = null
        }
    }

    private fun notificationHeaderLength(profile: BmsProfile): Int = when (profile) {
        BmsProfile.ANT -> 6
        BmsProfile.JK -> 5
        BmsProfile.DALY, BmsProfile.YYBMS -> 3
        BmsProfile.JBD, BmsProfile.MTXNY, BmsProfile.LANBAO, BmsProfile.FENGRUI, BmsProfile.LUXING -> 4
        BmsProfile.BAOLIAN, BmsProfile.HUAJIYUAN, BmsProfile.TIANNENG -> 3
    }

    private fun buildFramePreview(bytes: ByteArray, profile: BmsProfile): String = when {
        profile == BmsProfile.JK && bytes.size >= 5 && bytes[0].u8() == 0x55 && bytes[1].u8() == 0xaa &&
            bytes[2].u8() == 0xeb && bytes[3].u8() == 0x90 && bytes[4].u8() == 0x03 ->
            "${bytes.toDiagnosticHex(5)} [设备信息已脱敏]"
        profile == BmsProfile.JBD && bytes.size >= 4 && bytes[0].u8() == 0xff && bytes[1].u8() == 0xaa ->
            "${bytes.toDiagnosticHex(4)} [模块数据已脱敏]"
        else -> bytes.toDiagnosticHex(MAX_DIAGNOSTIC_FRAME_BYTES) +
            if (bytes.size > MAX_DIAGNOSTIC_FRAME_BYTES) " ...(${bytes.size}B)" else ""
    }

    private fun ByteArray.toDiagnosticHex(limit: Int): String =
        take(limit.coerceAtLeast(0)).joinToString(" ") { "%02X".format(Locale.US, it.u8()) }

    private fun Byte.u8(): Int = toInt() and 0xff

    private fun effectiveLanbaoMatchCode(value: String): String =
        value.filter(Char::isDigit).take(6).takeIf { it.length == 6 } ?: "666666"

    private fun handleParsedFrame(parsed: ParsedProtocolFrame, receivedAt: Long) {
        when (val control = parsed.controlFrame) {
            is ProtocolControlFrame.JbdModule -> lastJbdControl = control
            else -> Unit
        }
        if (parsed.message.isNotBlank() && parsed.message != lastProtocolMessage) {
            lastProtocolMessage = parsed.message
            applicationState.runtime.addLog(parsed.message, receivedAt)
        }
        val lanbaoError = parsed.metrics.alarms.firstOrNull()
            ?.takeIf { protocolEngine.profile == BmsProfile.LANBAO && !hasTelemetry(parsed.metrics) }
        if (lanbaoError != null) {
            currentMetrics = currentMetrics.merge(parsed.metrics).copy(speedKmh = currentGps.speedKmh)
            applicationState.runtime.setMetrics(currentMetrics)
            updateDiagnostics { it.copy(lastError = lanbaoError) }
            val connection = applicationState.runtime.state.value.connection
            if (connection.phase != ConnectionPhase.WAITING_DATA || connection.message != lanbaoError) {
                setConnection(ConnectionPhase.WAITING_DATA, lanbaoError, true, lastDataAt = 0)
                updateNotification("${activeDeviceName.ifBlank { "BMS" }} · $lanbaoError")
            }
            return
        }
        if (!hasMetrics(parsed.metrics)) return
        currentMetrics = currentMetrics.merge(parsed.metrics).copy(speedKmh = currentGps.speedKmh)
        applicationState.runtime.setMetrics(currentMetrics)
        if (hasTelemetry(parsed.metrics)) {
            if (protocolEngine.profile == BmsProfile.LANBAO) updateDiagnostics { it.copy(lastError = "") }
            lastTelemetryAt = receivedAt
            reconnectAttempt = 0
            if (applicationState.runtime.state.value.connection.phase != ConnectionPhase.CONNECTED ||
                receivedAt - lastConnectionPublishAt >= CONNECTION_PUBLISH_INTERVAL_MS
            ) {
                lastConnectionPublishAt = receivedAt
                setConnection(ConnectionPhase.CONNECTED, "数据正常", true, receivedAt)
            }
            updateNotification("${activeDeviceName.ifBlank { "BMS" }} · 数据正常")
        }
    }

    private fun hasMetrics(metrics: BmsMetrics): Boolean = metrics != BmsMetrics()
    private fun hasTelemetry(metrics: BmsMetrics): Boolean = metrics.voltageV != null || metrics.currentA != null ||
        metrics.soc != null || metrics.cells.isNotEmpty()

    private fun handleControllerChannelReady(channel: GattChannel) {
        controllerConnectTimeoutJob?.cancel()
        controllerChannelReadyAt = System.currentTimeMillis()
        lastControllerNotificationAt = 0
        lastControllerTelemetryAt = 0
        controllerProtocol?.reset()
        recordControllerDiagnosticChannel(channel)
        setControllerConnection(ConnectionPhase.WAITING_DATA, "已连接，等待控制器数据", true, lastDataAt = 0)
        applicationState.runtime.addLog(
            "控制器通道：${channel.service.uuid} / ${channel.notifyCharacteristics.joinToString { it.uuid.toString() }} / " +
                channel.writeCharacteristic.uuid,
        )
        updateCombinedNotification()
        startControllerProtocolLoop()
    }

    private fun handleControllerNotification(value: ByteArray) {
        val protocol = controllerProtocol ?: return
        if (protocol.profile == ControllerProfile.XIAOHAO) {
            val password = applicationState.runtime.state.value.settings.xiaohaoControllerPassword
            protocol.updatePassword(password)
            activeXiaohaoPassword = password
        }
        if (protocol.profile == ControllerProfile.GERUITE) {
            val password = applicationState.runtime.state.value.settings.geruiteControllerPassword
            protocol.updatePassword(password)
            activeGeruitePassword = password
        }
        val now = System.currentTimeMillis()
        lastControllerNotificationAt = now
        val results = protocol.pushNotification(value)
        recordControllerDiagnosticNotification(value, results, now)
        protocol.consumeNotice()?.let { notice ->
            applicationState.runtime.addLog(notice)
            setControllerConnection(ConnectionPhase.WAITING_DATA, notice, true, lastDataAt = 0)
            if (notice.contains("需要") || notice.contains("失败")) {
                recordControllerDiagnosticError(notice)
            }
        }
        results.forEach { result ->
            val metrics = result.metrics ?: return@forEach
            if (!hasControllerTelemetry(metrics)) return@forEach
            currentControllerMetrics = currentControllerMetrics.merge(metrics)
            applicationState.runtime.setControllerMetrics(currentControllerMetrics)
            lastControllerTelemetryAt = now
            publishSelectedSpeed(now)
            controllerReconnectAttempt = 0
            setControllerConnection(ConnectionPhase.CONNECTED, "数据正常", true, now)
            updateCombinedNotification()
        }
    }

    private fun hasControllerTelemetry(metrics: ControllerMetrics): Boolean =
        metrics.busVoltageV != null || metrics.busCurrentA != null || metrics.motorRpm != null ||
            metrics.controllerSpeedKmh != null || metrics.controllerTemperatureC != null ||
            metrics.mosTemperatureC != null || metrics.motorTemperatureC != null

    private fun handleControllerDisconnected(status: Int) {
        controllerProtocolJob?.cancel()
        controllerConnectTimeoutJob?.cancel()
        controllerChannelReadyAt = 0
        lastControllerTelemetryAt = 0
        publishSelectedSpeed(System.currentTimeMillis())
        if (controllerUserRequestedDisconnect) {
            setControllerConnection(ConnectionPhase.IDLE, "已断开", false)
            updateCombinedNotification()
        } else {
            requestControllerReconnect("控制器连接已断开（$status）", closeCurrent = false)
        }
    }

    private fun requestReconnect(reason: String, closeCurrent: Boolean, resetAttempts: Boolean = false) {
        if (batteryChannelSwitching || userRequestedDisconnect || activeDeviceAddress.isBlank() || reconnectJob?.isActive == true) return
        restoreJob?.cancel()
        restoreJob = null
        if (!bleClient.hasPermissions()) {
            userRequestedDisconnect = true
            saveConnectionPreference(resume = false)
            setError("蓝牙权限已关闭，请打开应用后重新授权")
            return
        }
        if (!bleClient.isBluetoothEnabled()) {
            setError("系统蓝牙未开启，请开启后手动重连")
            return
        }
        recordDiagnosticRecovery(reason)
        if (resetAttempts) reconnectAttempt = 0
        protocolJob?.cancel()
        connectTimeoutJob?.cancel()
        if (closeCurrent) bleClient.disconnect()
        reconnectAttempt += 1
        if (reconnectAttempt > MAX_RECONNECT_ATTEMPTS) {
            setError("多次重连失败，请手动重新连接")
            saveConnectionPreference(resume = false)
            return
        }
        applicationState.runtime.addLog("$reason，准备第 $reconnectAttempt 次重连")
        setConnection(ConnectionPhase.RECONNECTING, "已断开，正在重连", false)
        val delayMs = RECONNECT_DELAYS_MS.getOrElse(reconnectAttempt - 1) { RECONNECT_DELAYS_MS.last() }
        val probeDurationMs = (delayMs - 100L).coerceIn(400L, 1_200L)
        bleClient.probeRssi(activeDeviceAddress, probeDurationMs) { rssi, scanErrorCode ->
            scope.launch {
                recordDiagnosticReconnectProbe(rssi, scanErrorCode)
                val message = when {
                    scanErrorCode != null -> "重连探测失败（扫描错误码 $scanErrorCode）"
                    rssi != null -> "重连探测：设备可见，RSSI $rssi dBm"
                    else -> "重连探测：未发现目标设备"
                }
                applicationState.runtime.addLog(message)
            }
        }
        reconnectJob = scope.launch {
            delay(delayMs)
            connectCurrentDevice(isReconnect = true)
        }
    }

    private fun requestControllerReconnect(reason: String, closeCurrent: Boolean, resetAttempts: Boolean = false) {
        if (controllerUserRequestedDisconnect || activeControllerAddress.isBlank() ||
            controllerReconnectJob?.isActive == true
        ) return
        controllerRestoreJob?.cancel()
        controllerRestoreJob = null
        if (!controllerBleClient.hasPermissions()) {
            controllerUserRequestedDisconnect = true
            saveControllerConnectionPreference(resume = false)
            setControllerError("蓝牙权限已关闭，请打开应用后重新授权")
            return
        }
        if (!controllerBleClient.isBluetoothEnabled()) {
            setControllerError("系统蓝牙未开启，请开启后手动重连")
            return
        }
        if (resetAttempts) controllerReconnectAttempt = 0
        controllerProtocolJob?.cancel()
        controllerConnectTimeoutJob?.cancel()
        controllerReconnectScanning = false
        if (closeCurrent) controllerBleClient.disconnect()
        controllerReconnectAttempt += 1
        if (controllerReconnectAttempt > MAX_RECONNECT_ATTEMPTS) {
            setControllerError("控制器多次重连失败，请手动重新连接")
            saveControllerConnectionPreference(resume = false)
            return
        }
        applicationState.runtime.addLog("$reason，准备第 $controllerReconnectAttempt 次重连")
        setControllerConnection(ConnectionPhase.RECONNECTING, "已断开，正在重连", false)
        val delayMs = RECONNECT_DELAYS_MS.getOrElse(controllerReconnectAttempt - 1) { RECONNECT_DELAYS_MS.last() }
        val scanWaitMs = delayMs.coerceAtLeast(CONTROLLER_RECONNECT_SCAN_MIN_MS)
        controllerReconnectScanning = true
        controllerBleClient.startScan("")
        controllerReconnectJob = scope.launch {
            delay(scanWaitMs)
            controllerReconnectScanning = false
            controllerBleClient.stopScan()
            applicationState.runtime.addLog("重连扫描暂未发现控制器，尝试上次蓝牙地址")
            controllerReconnectJob = null
            connectCurrentController(isReconnect = true)
        }
    }

    private fun isControllerReconnectTarget(device: ScannedDevice): Boolean {
        if (device.address.equals(activeControllerAddress, ignoreCase = true)) return true
        val targetName = activeControllerName.trim()
        return targetName.isNotEmpty() && targetName !in setOf("控制器", "未命名设备") &&
            device.name.trim().equals(targetName, ignoreCase = true)
    }

    private fun setConnection(
        phase: ConnectionPhase,
        message: String,
        connected: Boolean,
        lastDataAt: Long = applicationState.runtime.state.value.connection.lastDataAt,
    ) {
        recordDiagnosticStage(phase, message)
        applicationState.runtime.setConnection(
            ConnectionStatus(
                phase = phase,
                deviceAddress = activeDeviceAddress,
                deviceName = activeDeviceName,
                message = message,
                connected = connected,
                lastDataAt = lastDataAt,
                reconnectAttempt = reconnectAttempt,
            ),
        )
    }

    private fun setError(message: String) {
        recordDiagnosticError(message)
        setConnection(ConnectionPhase.ERROR, message, false)
        applicationState.runtime.addLog(message)
        updateNotification(message)
    }

    private fun setControllerConnection(
        phase: ConnectionPhase,
        message: String,
        connected: Boolean,
        lastDataAt: Long = applicationState.runtime.state.value.controllerConnection.lastDataAt,
    ) {
        recordControllerDiagnosticStage(phase, message)
        applicationState.runtime.setControllerConnection(
            ConnectionStatus(
                phase = phase,
                deviceAddress = activeControllerAddress,
                deviceName = activeControllerName,
                message = message,
                connected = connected,
                lastDataAt = lastDataAt,
                reconnectAttempt = controllerReconnectAttempt,
            ),
        )
    }

    private fun setControllerError(message: String) {
        recordControllerDiagnosticError(message)
        setControllerConnection(ConnectionPhase.ERROR, message, false)
        applicationState.runtime.addLog("控制器：$message")
        updateCombinedNotification()
    }

    private fun saveConnectionPreference(resume: Boolean) {
        val current = applicationState.runtime.state.value.settings
        val next = current.copy(
            lastDeviceAddress = activeDeviceAddress,
            lastDeviceName = activeDeviceName,
            resumeConnection = resume,
            antBleChannelsByDevice = if (current.profile == BmsProfile.ANT && activeDeviceAddress.isNotBlank()) {
                current.antBleChannelsByDevice + (activeDeviceAddress.uppercase(Locale.ROOT) to current.antBleChannel)
            } else current.antBleChannelsByDevice,
        )
        applicationState.preferences.save(next)
        applicationState.runtime.setSettings(next)
    }

    private fun saveControllerConnectionPreference(resume: Boolean) {
        val current = applicationState.runtime.state.value.settings
        val next = current.copy(
            controllerLastDeviceAddress = activeControllerAddress,
            controllerLastDeviceName = activeControllerName,
            resumeControllerConnection = resume,
        )
        applicationState.preferences.save(next)
        applicationState.runtime.setSettings(next)
    }

    override fun onDeviceFound(device: ScannedDevice) {
        scope.launch {
            devices[device.address] = device
            val now = System.currentTimeMillis()
            if (now - lastDevicePublishAt >= DEVICE_PUBLISH_INTERVAL_MS) {
                publishDevices(now)
            } else if (devicePublishJob?.isActive != true) {
                devicePublishJob = scope.launch {
                    delay(DEVICE_PUBLISH_INTERVAL_MS - (now - lastDevicePublishAt))
                    publishDevices(System.currentTimeMillis())
                }
            }
        }
    }

    override fun onConnectionState(message: String, connected: Boolean) {
        launchBatteryEvent {
            val phase = if (connected) ConnectionPhase.DISCOVERING else ConnectionPhase.CONNECTING
            setConnection(phase, message, connected)
        }
    }

    override fun onChannelReady(channel: GattChannel) {
        launchBatteryEvent {
            if (!bleClient.isCurrentChannel(channel)) return@launchBatteryEvent
            connectTimeoutJob?.cancel()
            channelReadyAt = System.currentTimeMillis()
            lastNotificationAt = 0
            lastTelemetryAt = 0
            protocolEngine.configureGatt(
                channel.service.uuid.toString(),
                channel.notifyCharacteristics.map { it.uuid.toString() },
                channel.writeCharacteristic.uuid.toString(),
            )
            protocolEngine.reset()
            recordDiagnosticChannel(channel)
            setConnection(ConnectionPhase.WAITING_DATA, "已连接，等待 BMS 数据", true, lastDataAt = 0)
            applicationState.runtime.addLog(
                "BLE 通道：通知 ${channel.notifyService.uuid}/${channel.notifyCharacteristic.uuid}；写入 ${channel.writeService.uuid}/${channel.writeCharacteristic.uuid}",
            )
            if (protocolEngine.profile == BmsProfile.ANT) {
                applicationState.runtime.addLog("蚂蚁${activeAntBleChannel.displayName}已订阅，等待有效实时数据")
            }
            updateNotification("${activeDeviceName.ifBlank { "BMS" }} · 等待数据")
            protocolEngine.bootstrapCommand()?.let(bleClient::writeBootstrap)
            startProtocolLoop()
        }
    }

    override fun onNotification(value: ByteArray) {
        launchBatteryEvent {
            val now = System.currentTimeMillis()
            lastNotificationAt = now
            val batch = protocolEngine.pushNotificationDetailed(value)
            if (protocolEngine.profile == BmsProfile.LANBAO && batch.parsedFrames.isNotEmpty()) {
                lastLanbaoResponseAt = now
            }
            recordDiagnosticNotification(value, batch, now)
            batch.parsedFrames.forEach { handleParsedFrame(it, now) }
        }
    }

    override fun onWrite(success: Boolean, value: ByteArray, message: String) {
        launchBatteryEvent {
            recordDiagnosticWrite(success, message)
            if (!success && message.isNotBlank()) applicationState.runtime.addLog("BLE 写入失败：$message")
        }
    }

    override fun onGattState(status: Int, newState: Int) {
        launchBatteryEvent { recordDiagnosticGattState(status, newState) }
    }

    override fun onDisconnected(status: Int) {
        launchBatteryEvent {
            protocolJob?.cancel()
            connectTimeoutJob?.cancel()
            channelReadyAt = 0
            resetRangeEstimate()
            val now = System.currentTimeMillis()
            applicationState.runtime.setRide(
                correctedRideSnapshot(rideManager.update(RideUpdateInput(timestamp = now, offlineAt = now, online = false))),
            )
            if (userRequestedDisconnect) {
                setConnection(ConnectionPhase.IDLE, "已断开", false)
            } else {
                requestReconnect("蓝牙连接已断开（$status）", closeCurrent = false)
            }
        }
    }

    override fun onError(message: String) {
        launchBatteryEvent {
            applicationState.runtime.addLog(message)
            val phase = applicationState.runtime.state.value.connection.phase
            if (activeDeviceAddress.isNotBlank() && !userRequestedDisconnect && phase != ConnectionPhase.SCANNING) {
                requestReconnect(message, closeCurrent = true)
            }
            else setError(message)
        }
    }

    private fun launchBatteryEvent(block: () -> Unit) {
        if (batteryChannelSwitching) return
        val generation = batteryEventGeneration
        val bleGeneration = bleClient.connectionGeneration
        scope.launch {
            if (!batteryChannelSwitching && generation == batteryEventGeneration &&
                bleGeneration == bleClient.connectionGeneration
            ) block()
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.service_channel_name), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.service_channel_description)
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, BmsForegroundService::class.java).setAction(ACTION_STOP_SERVICE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_bms)
            .setContentTitle("BMS-HUD 后台运行中")
            .setContentText(content)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "停止", stopIntent)
            .build()
    }

    private fun updateNotification(content: String) {
        if (content == lastNotificationContent) return
        lastNotificationContent = content
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(content))
    }

    private fun updateCombinedNotification() {
        val state = applicationState.runtime.state.value
        val bmsText = if (state.connection.phase == ConnectionPhase.CONNECTED) "电池正常" else "电池未连接"
        val controllerText = if (state.controllerConnection.phase == ConnectionPhase.CONNECTED) {
            "控制器正常"
        } else {
            "控制器未连接"
        }
        updateNotification("$controllerText · $bmsText")
    }

    private fun publishDevices(timestamp: Long) {
        lastDevicePublishAt = timestamp
        applicationState.runtime.setDevices(devices.values.sortedByDescending(ScannedDevice::rssi))
    }

    private fun startForegroundSafely(notification: Notification) {
        var serviceType = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (hasBluetoothConnectPermission()) serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (locationPermissionGranted()) serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        val resolvedType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && serviceType == 0) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST
        } else {
            serviceType
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, resolvedType)
    }

    private fun hasBluetoothConnectPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun locationPermissionGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        val powerManager = getSystemService(PowerManager::class.java)
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BMS-HUD:RideService").apply {
            setReferenceCounted(false)
            // 前台服务存活期间持续采集 BLE/GPS；onDestroy 和停止按钮负责成对释放。
            acquire()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    private fun correctedRideSnapshot(snapshot: RideSnapshot): RideSnapshot {
        val correction = applicationState.runtime.state.value.settings.speedCorrectionPercent
        return snapshot.copy(
            maxSpeedKmh = SpeedCalculator.correctSpeed(snapshot.maxSpeedKmh, correction),
            averageSpeedKmh = SpeedCalculator.correctSpeed(snapshot.averageSpeedKmh, correction),
        )
    }

    /** BLE 断开时立即清空动态样本，看板自动回退到用户设置的固定续航系数。 */
    private fun resetRangeEstimate() {
        pendingRangeDistanceMeters = 0.0
        hasPendingRangeDistance = false
        applicationState.runtime.setRangeEstimate(rangeEstimator.reset())
    }

    /** 单个 BLE/GPS/统计任务异常只记录诊断，不再交给线程默认处理器终止整个进程。 */
    private fun reportUnexpectedTaskError(throwable: Throwable) {
        Log.e(TAG, "后台采集任务异常", throwable)
        val detail = throwable.message?.take(160).orEmpty()
        val message = buildString {
            append("后台任务异常：")
            append(throwable.javaClass.simpleName)
            if (detail.isNotBlank()) append(" - ").append(detail)
        }
        runCatching { applicationState.runtime.addLog(message) }
    }

    private data class DistanceSample(val timestamp: Long, val distanceMeters: Double)

    companion object {
        const val ACTION_START = "com.bmshud.app.action.START"
        const val ACTION_RESTORE = "com.bmshud.app.action.RESTORE"
        const val ACTION_START_SCAN = "com.bmshud.app.action.START_SCAN"
        const val ACTION_STOP_SCAN = "com.bmshud.app.action.STOP_SCAN"
        const val ACTION_CONNECT = "com.bmshud.app.action.CONNECT"
        const val ACTION_DISCONNECT = "com.bmshud.app.action.DISCONNECT"
        const val ACTION_START_CONTROLLER_SCAN = "com.bmshud.app.action.START_CONTROLLER_SCAN"
        const val ACTION_STOP_CONTROLLER_SCAN = "com.bmshud.app.action.STOP_CONTROLLER_SCAN"
        const val ACTION_CONNECT_CONTROLLER = "com.bmshud.app.action.CONNECT_CONTROLLER"
        const val ACTION_DISCONNECT_CONTROLLER = "com.bmshud.app.action.DISCONNECT_CONTROLLER"
        const val ACTION_STOP_SERVICE = "com.bmshud.app.action.STOP_SERVICE"
        const val ACTION_SETTINGS_CHANGED = "com.bmshud.app.action.SETTINGS_CHANGED"
        const val ACTION_TOGGLE_SPEED = "com.bmshud.app.action.TOGGLE_SPEED"
        const val ACTION_RESET_SPEED = "com.bmshud.app.action.RESET_SPEED"
        const val ACTION_DELETE_RIDE = "com.bmshud.app.action.DELETE_RIDE"
        const val ACTION_CLEAR_RIDES = "com.bmshud.app.action.CLEAR_RIDES"
        const val ACTION_CLEAR_SPEEDS = "com.bmshud.app.action.CLEAR_SPEEDS"
        const val ACTION_CLEAR_LOGS = "com.bmshud.app.action.CLEAR_LOGS"
        const val ACTION_CLEAR_DIAGNOSTICS = "com.bmshud.app.action.CLEAR_DIAGNOSTICS"
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_NAME = "name"
        const val EXTRA_INDEX = "index"

        private const val CHANNEL_ID = "bms_ride_service"
        private const val TAG = "BmsHudService"
        private const val NOTIFICATION_ID = 1001
        private const val SCAN_TIMEOUT_MS = 12_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val RESTORE_DELAY_MS = 800L
        private const val TICK_INTERVAL_MS = 1_000L
        private const val GPS_FRESH_MS = 5_000L
        private const val NATIVE_GPS_SPEED_FRESH_MS = 2_500L
        private const val GPS_DISTANCE_WINDOW_MS = 30_000L
        private const val GPS_ENSURE_INTERVAL_MS = 15_000L
        private const val GPS_START_FAILURE_LOG_INTERVAL_MS = 30_000L
        // 粗定位只用于地图蓝点；测速、里程和轨迹仍沿用 GpsSpeedFilter 的严格精度门槛。
        private const val MAX_DISPLAY_COORDINATE_ACCURACY_M = 1_000.0
        private const val BMS_OFFLINE_TIMEOUT_MS = 30_000L
        private const val LANBAO_RESPONSE_TIMEOUT_MS = 1_200L
        private const val LANBAO_REQUEST_GAP_MS = 60L
        private const val LANBAO_REALTIME_POLL_MS = 400L
        private const val LANBAO_STATIC_RETRY_MS = 5_000L
        private const val LANBAO_CELL_POLL_MS = 2_000L
        private const val CONTROLLER_OFFLINE_TIMEOUT_MS = 30_000L
        private const val CONNECTION_PUBLISH_INTERVAL_MS = 1_000L
        private const val DEVICE_PUBLISH_INTERVAL_MS = 300L
        private const val DIAGNOSTICS_PUBLISH_INTERVAL_MS = 500L
        private const val MAX_DIAGNOSTIC_SAMPLES = 6
        private const val MAX_DIAGNOSTIC_STAGE_EVENTS = 20
        private const val MAX_DIAGNOSTIC_FRAME_BYTES = 96
        private const val MAX_RECONNECT_ATTEMPTS = 6
        private val RECONNECT_DELAYS_MS = listOf(1_000L, 2_000L, 4_000L, 8_000L, 12_000L, 20_000L)
        private const val CONTROLLER_RECONNECT_SCAN_MIN_MS = 2_500L
        private const val CONTROLLER_RECONNECT_SETTLE_MS = 250L

        fun start(context: Context) = ContextCompat.startForegroundService(
            context,
            Intent(context, BmsForegroundService::class.java).setAction(ACTION_START),
        )

        fun send(context: Context, action: String, configure: Intent.() -> Unit = {}) {
            val intent = Intent(context, BmsForegroundService::class.java).setAction(action).apply(configure)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
