package com.bmshud.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.bmshud.app.connection.DeviceRole
import com.bmshud.app.connection.DeviceBinding
import com.bmshud.app.connection.binding
import com.bmshud.app.connection.canRestore
import com.bmshud.app.connection.withBinding
import com.bmshud.app.data.HistoryStore
import com.bmshud.app.data.HistoryStore.Companion.MAX_IMPORT_BYTES
import com.bmshud.app.model.ConnectionStatus
import com.bmshud.app.model.ConnectionPhase
import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.model.ControllerMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.ScannedDevice
import com.bmshud.app.diagnostics.buildBleDiagnosticsReport
import com.bmshud.app.diagnostics.buildControllerBleDiagnosticsReport
import com.bmshud.app.service.BmsForegroundService
import com.bmshud.app.ui.AppActions
import com.bmshud.app.ui.MainScreen
import com.bmshud.app.ui.resolveLightTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var app: BmsHudApplication
    private var permissionsGranted by mutableStateOf(false)
    private var pendingExportCategory = "all"
    private var pendingImportCategory = "all"
    private var entered = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionsGranted = hasEssentialPermissions()
        if (permissionsGranted) enterOnce()
        else toast("需要蓝牙和定位权限才能采集数据")
    }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val category = pendingExportCategory
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val data = app.historyStore.exportBackup(category).toByteArray(Charsets.UTF_8)
                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(data) } ?: error("无法写入所选文件")
                    data.size
                }
            }.onSuccess { size ->
                toast(if (size > MAX_IMPORT_BYTES) "已导出，文件超过 5 MB 导入上限" else "历史数据已导出")
            }.onFailure { toast(it.message ?: "导出失败") }
        }
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val category = pendingImportCategory
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val result = app.historyStore.importBackup(category, readText(uri))
                    app.runtime.setRideHistory(app.historyStore.loadRides())
                    app.runtime.setSpeedHistory(app.historyStore.loadSpeeds())
                    result
                }
            }.onSuccess { result ->
                toast("已导入骑行 ${result.ridesAdded} 条、测速 ${result.speedsAdded} 条")
            }.onFailure { toast(it.message ?: "导入失败") }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as BmsHudApplication
        WindowCompat.setDecorFitsSystemWindows(window, false)
        updateStatusBarVisibility()
        permissionsGranted = hasEssentialPermissions()
        val initial = app.runtime.state.value
        val coldRestore = permissionsGranted && !initial.serviceRunning &&
            initial.connection.phase != ConnectionPhase.SLEEPING && DeviceRole.entries.any(initial.settings::canRestore)
        if (permissionsGranted) {
            entered = true
            if (savedInstanceState == null || !initial.serviceRunning && initial.connection.phase != ConnectionPhase.SLEEPING) {
                BmsForegroundService.start(this)
            }
            requestNotificationPermissionIfNeeded()
        } else requestRuntimePermissions()

        // 冷启动优先让主线程处理两路 GATT 请求，避免首帧布局阻塞连接。
        if (coldRestore) lifecycleScope.launch {
            withTimeoutOrNull(650L) { app.runtime.state.first { it.serviceRunning } }
            showDashboard()
        } else showDashboard()
    }

    private fun showDashboard() {
        setContent {
            val state by app.runtime.state.collectAsStateWithLifecycle()
            val configuration = LocalConfiguration.current
            val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val lightTheme = resolveLightTheme(
                theme = state.settings.theme,
                systemDarkTheme = isSystemInDarkTheme(),
            )
            LaunchedEffect(lightTheme, landscape) {
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    isAppearanceLightStatusBars = lightTheme
                    isAppearanceLightNavigationBars = lightTheme
                }
                updateStatusBarVisibility(configuration)
            }
            DisposableEffect(state.settings.keepScreenOn, state.ride.isRiding) {
                // 设置项语义与 iOS 一致：仅在自动骑行状态成立时保持当前 Activity 常亮。
                if (state.settings.keepScreenOn && state.ride.isRiding) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            // 与小程序的“自动高亮”一致：只覆盖本应用窗口亮度，关闭后立即交还系统。
            DisposableEffect(state.settings.autoBrightnessEnabled, state.settings.brightnessLevel) {
                applyWindowBrightness(
                    enabled = state.settings.autoBrightnessEnabled,
                    level = state.settings.brightnessLevel,
                )
                onDispose { applyWindowBrightness(enabled = false, level = 0.9f) }
            }
            MainScreen(
                state = state,
                landscape = landscape,
                lightTheme = lightTheme,
                permissionsGranted = permissionsGranted,
                actions = buildActions(),
            )
        }
    }

    override fun onResume() {
        super.onResume()
        updateStatusBarVisibility()
        permissionsGranted = hasEssentialPermissions()
        if (permissionsGranted) enterOnce() else entered = false
    }

    private fun enterOnce() {
        if (entered || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        entered = true
        BmsForegroundService.start(this)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // 快速按 Home 再打开时，系统可能只回调 onPause/onResume。
        entered = false
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && getSystemService(android.os.PowerManager::class.java).isInteractive) entered = false
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateStatusBarVisibility(newConfig)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) updateStatusBarVisibility()
    }

    private fun buildActions() = AppActions(
        retry = { role ->
            if (!hasEssentialPermissions()) requestRuntimePermissions()
            else BmsForegroundService.send(this, if (role == DeviceRole.BATTERY) BmsForegroundService.ACTION_RETRY
                else BmsForegroundService.ACTION_RETRY_CONTROLLER)
        },
        stopSession = { sendIfRunning(BmsForegroundService.ACTION_STOP_SERVICE) },
        changeBinding = { role, enabled ->
            app.changeSettings { current ->
                val binding = if (enabled == null) DeviceBinding("", "", false) else current.binding(role).copy(enabled = enabled)
                current.withBinding(role, binding)
            }
            if (enabled == null && !app.runtime.state.value.serviceRunning) {
                if (role == DeviceRole.BATTERY) {
                    app.runtime.setConnection(ConnectionStatus())
                    app.runtime.setMetrics(BmsMetrics())
                } else {
                    app.runtime.setControllerConnection(ConnectionStatus())
                    app.runtime.setControllerMetrics(ControllerMetrics())
                }
            }
            sendIfRunning(BmsForegroundService.ACTION_SETTINGS_CHANGED)
        },
        startScan = { startScan(BmsForegroundService.ACTION_START_SCAN) },
        stopScan = { sendIfRunning(BmsForegroundService.ACTION_STOP_SCAN) },
        connect = ::connectDevice,
        disconnect = { sendIfRunning(BmsForegroundService.ACTION_DISCONNECT) },
        startControllerScan = {
            startScan(BmsForegroundService.ACTION_START_CONTROLLER_SCAN)
        },
        stopControllerScan = {
            sendIfRunning(BmsForegroundService.ACTION_STOP_CONTROLLER_SCAN)
        },
        connectController = ::connectControllerDevice,
        disconnectController = {
            sendIfRunning(BmsForegroundService.ACTION_DISCONNECT_CONTROLLER)
        },
        updateSettings = ::updateSettings,
        toggleSpeed = { name ->
            if (!permissionsGranted) requestRuntimePermissions() else {
                BmsForegroundService.send(this, BmsForegroundService.ACTION_TOGGLE_SPEED) {
                    putExtra(BmsForegroundService.EXTRA_NAME, name)
                }
            }
        },
        resetSpeed = { name ->
            if (!permissionsGranted) requestRuntimePermissions()
            else BmsForegroundService.send(this, BmsForegroundService.ACTION_RESET_SPEED)
        },
        deleteRide = { index ->
            runCatching {
                app.historyStore.deleteRide(index)
                app.runtime.setRideHistory(app.historyStore.loadRides())
            }
        },
        clearRides = {
            runCatching { app.historyStore.saveRides(emptyList()) }
                .onSuccess { app.runtime.setRideHistory(emptyList()) }
                .onFailure { toast(it.message ?: "清空失败") }
        },
        clearSpeeds = {
            runCatching { app.historyStore.saveSpeeds(emptyList()) }
                .onSuccess { app.runtime.setSpeedHistory(emptyList()) }
                .onFailure { toast(it.message ?: "清空失败") }
        },
        clearLogs = app.runtime::clearLogs,
        copyDiagnostics = ::copyDiagnostics,
        clearDiagnostics = {
            app.crashRecorder.clear()
            sendIfRunning(BmsForegroundService.ACTION_CLEAR_DIAGNOSTICS)
            toast("诊断已清空")
        },
        exportHistory = ::exportHistory,
        importHistory = ::importHistory,
        requestPermissions = ::requestRuntimePermissions,
        openBatterySettings = {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                .onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        },
    )

    private fun connectDevice(device: ScannedDevice) {
        if (!hasEssentialPermissions()) {
            requestRuntimePermissions()
            return
        }
        BmsForegroundService.send(this, BmsForegroundService.ACTION_CONNECT) {
            putExtra(BmsForegroundService.EXTRA_ADDRESS, device.address)
            putExtra(BmsForegroundService.EXTRA_NAME, device.name)
        }
    }

    private fun connectControllerDevice(device: ScannedDevice) {
        if (!hasEssentialPermissions()) {
            requestRuntimePermissions()
            return
        }
        BmsForegroundService.send(this, BmsForegroundService.ACTION_CONNECT_CONTROLLER) {
            putExtra(BmsForegroundService.EXTRA_ADDRESS, device.address)
            putExtra(BmsForegroundService.EXTRA_NAME, device.name)
        }
    }

    private fun updateSettings(settings: AppSettings) {
        app.changeSettings { current ->
            DeviceRole.entries.fold(settings) { updated, role -> updated.withBinding(role, current.binding(role)) }
        }
        sendIfRunning(BmsForegroundService.ACTION_SETTINGS_CHANGED)
    }

    private fun sendIfRunning(action: String) {
        if (app.runtime.state.value.serviceRunning) BmsForegroundService.send(this, action)
    }

    private fun startScan(action: String) {
        if (hasEssentialPermissions()) BmsForegroundService.send(this, action) else requestRuntimePermissions()
    }

    private fun copyDiagnostics(target: String) {
        val metrics = resources.displayMetrics
        val state = app.runtime.state.value
        val platform = "Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT} / ${Build.MODEL}"
        val windowSize = "${metrics.widthPixels}x${metrics.heightPixels}"
        val report = if (target == "controller") {
            buildControllerBleDiagnosticsReport(
                state = state,
                version = getString(R.string.app_version),
                buildId = getString(R.string.app_build_id),
                platform = platform,
                windowSize = windowSize,
            )
        } else {
            buildBleDiagnosticsReport(
                state = state,
                version = getString(R.string.app_version),
                platform = platform,
                windowSize = windowSize,
                lastCrash = app.crashRecorder.read(),
            )
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(
            ClipData.newPlainText("BMS-HUD 匿名诊断报告", report),
        )
        toast("诊断已复制")
    }

    private fun applyWindowBrightness(enabled: Boolean, level: Float) {
        val attributes = window.attributes
        attributes.screenBrightness = if (enabled) level.coerceIn(0.01f, 1.0f)
        else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = attributes
    }

    /** 横屏隐藏顶部状态栏，竖屏恢复；用户仍可从顶部滑动临时查看系统状态。 */
    private fun updateStatusBarVisibility(configuration: Configuration = resources.configuration) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                hide(WindowInsetsCompat.Type.statusBars())
            } else {
                show(WindowInsetsCompat.Type.statusBars())
            }
        }
    }

    private fun exportHistory(category: String) {
        pendingExportCategory = category
        val suffix = when (category) {
            "ride" -> "ride"
            "speed" -> "speed"
            else -> "all"
        }
        val date = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        exportLauncher.launch("BMS-HUD-$suffix-$date.json")
    }

    private fun importHistory(category: String) {
        pendingImportCategory = category
        // 部分 Android 文件管理器会把 .json 标记为未知类型，按 MIME 筛选会导致文件不可选。
        // 选择范围放宽后仍由 HistoryStore 严格校验 JSON 内容和历史数据类型。
        importLauncher.launch(arrayOf("*/*"))
    }

    private fun readText(uri: Uri): String {
        val descriptor = contentResolver.openAssetFileDescriptor(uri, "r") ?: error("无法读取所选文件")
        descriptor.use {
            if (it.length > MAX_IMPORT_BYTES) error("备份文件超过 5 MB")
        }
        return contentResolver.openInputStream(uri)?.use { HistoryStore.readBackup(it) }
            ?: error("无法读取所选文件")
    }

    private fun hasEssentialPermissions(): Boolean = essentialPermissions().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestRuntimePermissions() {
        val missing = requestedPermissions().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            permissionsGranted = true
            enterOnce()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    private fun essentialPermissions(): List<String> = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    private fun requestedPermissions(): List<String> = buildList {
        addAll(essentialPermissions())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

}
