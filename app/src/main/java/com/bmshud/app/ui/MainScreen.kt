package com.bmshud.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.ElectricBike
import androidx.compose.material.icons.outlined.QueryStats
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.compose.BackHandler
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.ConnectionPhase
import com.bmshud.app.model.ScannedDevice
import com.bmshud.app.ui.components.HudPillButton
import com.bmshud.app.ui.components.DefaultHudBackground
import com.bmshud.app.ui.components.WallpaperBackground
import com.bmshud.app.ui.screens.BatteryScreen
import com.bmshud.app.ui.screens.ControllerScreen
import com.bmshud.app.ui.screens.DashboardScreen
import com.bmshud.app.ui.screens.RideDetailScreen
import com.bmshud.app.ui.screens.RideHistoryScreen
import com.bmshud.app.ui.screens.RideTelemetryScreen
import com.bmshud.app.ui.screens.RideScreen
import com.bmshud.app.ui.screens.SettingsScreen
import com.bmshud.app.ui.screens.SpeedHistoryScreen
import com.bmshud.app.ui.screens.SpeedScreen

enum class Destination(val label: String, val icon: ImageVector) {
    DASHBOARD("看板", Icons.Outlined.Dashboard),
    CONTROLLER("控制", Icons.Outlined.ElectricBike),
    BATTERY("电池", Icons.Outlined.BatteryChargingFull),
    RIDE("统计", Icons.Outlined.QueryStats),
    SPEED("测速", Icons.Outlined.Speed),
    SETTINGS("设置", Icons.Outlined.Settings),
}

data class AppActions(
    val startScan: () -> Unit,
    val stopScan: () -> Unit,
    val connect: (ScannedDevice) -> Unit,
    val disconnect: () -> Unit,
    val startControllerScan: () -> Unit,
    val stopControllerScan: () -> Unit,
    val connectController: (ScannedDevice) -> Unit,
    val disconnectController: () -> Unit,
    val updateSettings: (AppSettings) -> Unit,
    val toggleSpeed: (String) -> Unit,
    val resetSpeed: (String) -> Unit,
    val deleteRide: (Int) -> Unit,
    val clearRides: () -> Unit,
    val clearSpeeds: () -> Unit,
    val clearLogs: () -> Unit,
    val copyDiagnostics: (String) -> Unit,
    val clearDiagnostics: () -> Unit,
    val exportHistory: (String) -> Unit,
    val importHistory: (String) -> Unit,
    val requestPermissions: () -> Unit,
    val openBatterySettings: () -> Unit,
)

private enum class Subpage { NONE, RIDE_HISTORY, RIDE_DETAIL, RIDE_TELEMETRY, SPEED_HISTORY }
private enum class DeviceTarget { BMS, CONTROLLER }

@Composable
fun MainScreen(
    state: AppRuntimeState,
    landscape: Boolean,
    lightTheme: Boolean,
    permissionsGranted: Boolean,
    actions: AppActions,
) {
    var destination by rememberSaveable { mutableStateOf(Destination.DASHBOARD) }
    var subpage by rememberSaveable { mutableStateOf(Subpage.NONE) }
    var detailRideIndex by rememberSaveable { mutableIntStateOf(-1) }
    var deviceTarget by rememberSaveable { mutableStateOf<DeviceTarget?>(null) }
    var showConnectionManager by rememberSaveable { mutableStateOf(false) }
    // 历史页切换到轨迹或曲线时会离开组合，列表状态由上层持有才能在返回时恢复原位置。
    val rideHistoryListState = rememberLazyListState()

    // 拦截 Android 系统返回手势，与历史页面顶部返回按钮保持同一层级逻辑。
    BackHandler(enabled = subpage != Subpage.NONE) {
        when (subpage) {
            Subpage.RIDE_DETAIL, Subpage.RIDE_TELEMETRY -> subpage = Subpage.RIDE_HISTORY
            Subpage.RIDE_HISTORY, Subpage.SPEED_HISTORY -> subpage = Subpage.NONE
            Subpage.NONE -> Unit
        }
    }

    LaunchedEffect(state.connection.phase) {
        if (state.connection.phase == ConnectionPhase.SCANNING) deviceTarget = DeviceTarget.BMS
        if (state.connection.connected && state.connection.phase == ConnectionPhase.CONNECTED && deviceTarget == DeviceTarget.BMS) {
            deviceTarget = null
        }
    }
    LaunchedEffect(state.controllerConnection.phase) {
        if (state.controllerConnection.phase == ConnectionPhase.SCANNING) deviceTarget = DeviceTarget.CONTROLLER
        if (state.controllerConnection.connected && state.controllerConnection.phase == ConnectionPhase.CONNECTED &&
            deviceTarget == DeviceTarget.CONTROLLER
        ) {
            deviceTarget = null
        }
    }

    val hasWallpaper = state.settings.wallpaperUri.isNotBlank()
    BmsHudTheme(light = lightTheme, wallpaperEnabled = hasWallpaper) {
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize()) {
            // 与小程序一致：默认渐变始终作为最底层，壁纸和主题蒙版依次覆盖在其上。
            DefaultHudBackground(light = lightTheme)
            if (hasWallpaper) {
                WallpaperBackground(
                    uriText = state.settings.wallpaperUri,
                    light = lightTheme,
                )
            }
            Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                AppTopBar(
                    state = state,
                    landscape = landscape,
                    selected = destination,
                    onSelect = {
                        destination = it
                        subpage = Subpage.NONE
                    },
                    onConnect = {
                        if (!permissionsGranted) {
                            actions.requestPermissions()
                        } else if (state.settings.controllerProfile.key.isNotBlank()) {
                            showConnectionManager = true
                        } else if (state.connection.connected || state.connection.phase.isBusy()) {
                            actions.disconnect()
                        } else {
                            deviceTarget = DeviceTarget.BMS
                            actions.startScan()
                        }
                    },
                    onThemeSelect = { theme -> actions.updateSettings(state.settings.copy(theme = theme)) },
                )
            },
            bottomBar = {
                if (!landscape && subpage == Subpage.NONE) {
                    AppBottomBar(destination) { destination = it }
                }
            },
                // 默认渐变或自定义壁纸都由 Scaffold 下方统一绘制。
                containerColor = Color.Transparent,
            ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (!permissionsGranted) {
                    PermissionBanner(actions.requestPermissions)
                }
                Box(Modifier.fillMaxSize()) {
                    when (subpage) {
                        Subpage.RIDE_HISTORY -> RideHistoryScreen(
                            records = state.rideHistory,
                            landscape = landscape,
                            listState = rideHistoryListState,
                            onBack = { subpage = Subpage.NONE },
                            onOpenTrack = { record ->
                                detailRideIndex = state.rideHistory.indexOf(record)
                                subpage = Subpage.RIDE_DETAIL
                            },
                            onOpenTelemetry = { record ->
                                detailRideIndex = state.rideHistory.indexOf(record)
                                subpage = Subpage.RIDE_TELEMETRY
                            },
                            onDelete = actions.deleteRide,
                            onClear = actions.clearRides,
                            onExport = { actions.exportHistory("ride") },
                            onImport = { actions.importHistory("ride") },
                        )
                        Subpage.RIDE_DETAIL -> state.rideHistory.getOrNull(detailRideIndex)?.let { record ->
                            RideDetailScreen(
                                record = record,
                                onBack = { subpage = Subpage.RIDE_HISTORY },
                                landscape = landscape,
                                currentLatitude = state.gps.latitude,
                                currentLongitude = state.gps.longitude,
                            )
                        } ?: LaunchedEffect(Unit) { subpage = Subpage.RIDE_HISTORY }
                        Subpage.RIDE_TELEMETRY -> state.rideHistory.getOrNull(detailRideIndex)?.let { record ->
                            RideTelemetryScreen(
                                record = record,
                                onBack = { subpage = Subpage.RIDE_HISTORY },
                                landscape = landscape,
                            )
                        } ?: LaunchedEffect(Unit) { subpage = Subpage.RIDE_HISTORY }
                        Subpage.SPEED_HISTORY -> SpeedHistoryScreen(
                            records = state.speedHistory,
                            landscape = landscape,
                            onBack = { subpage = Subpage.NONE },
                            onClear = actions.clearSpeeds,
                            onExport = { actions.exportHistory("speed") },
                            onImport = { actions.importHistory("speed") },
                        )
                        Subpage.NONE -> when (destination) {
                            Destination.DASHBOARD -> DashboardScreen(state, landscape)
                            Destination.CONTROLLER -> ControllerScreen(state, landscape)
                            Destination.BATTERY -> BatteryScreen(state, landscape)
                            Destination.RIDE -> RideScreen(state, landscape, onOpenHistory = { subpage = Subpage.RIDE_HISTORY })
                            Destination.SPEED -> SpeedScreen(
                                state,
                                landscape,
                                onToggle = { actions.toggleSpeed(state.settings.vehicleName) },
                                onReset = { actions.resetSpeed(state.settings.vehicleName) },
                                onOpenHistory = { subpage = Subpage.SPEED_HISTORY },
                                onVehicleNameChange = { name ->
                                    actions.updateSettings(state.settings.copy(vehicleName = name))
                                },
                            )
                            Destination.SETTINGS -> SettingsScreen(
                                state = state,
                                landscape = landscape,
                                onChange = actions.updateSettings,
                                onClearLogs = actions.clearLogs,
                                onCopyDiagnostics = actions.copyDiagnostics,
                                onClearDiagnostics = actions.clearDiagnostics,
                                onOpenBatterySettings = actions.openBatterySettings,
                            )
                        }
                    }
                }
            }
            }
        }
        deviceTarget?.let { target ->
            DeviceDialog(
                state = state,
                target = target,
                landscape = landscape,
                onDismiss = {
                    deviceTarget = null
                    if (target == DeviceTarget.BMS) actions.stopScan() else actions.stopControllerScan()
                },
                onRefresh = if (target == DeviceTarget.BMS) actions.startScan else actions.startControllerScan,
                onSelect = {
                    if (target == DeviceTarget.BMS) actions.connect(it) else actions.connectController(it)
                    deviceTarget = null
                },
            )
        }
        if (showConnectionManager) {
            ConnectionManagerDialog(
                state = state,
                landscape = landscape,
                onDismiss = { showConnectionManager = false },
                onBms = {
                    if (state.connection.connected || state.connection.phase.isBusy()) actions.disconnect()
                    else {
                        deviceTarget = DeviceTarget.BMS
                        actions.startScan()
                    }
                    showConnectionManager = false
                },
                onController = {
                    if (state.controllerConnection.connected || state.controllerConnection.phase.isBusy()) {
                        actions.disconnectController()
                    } else {
                        deviceTarget = DeviceTarget.CONTROLLER
                        actions.startControllerScan()
                    }
                    showConnectionManager = false
                },
            )
        }
    }
}

@Composable
private fun AppTopBar(
    state: AppRuntimeState,
    landscape: Boolean,
    selected: Destination,
    onSelect: (Destination) -> Unit,
    onConnect: () -> Unit,
    onThemeSelect: (String) -> Unit,
) {
    var showMore by remember { mutableStateOf(false) }
    var showTheme by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val light = colors.background.luminance() > 0.5f
    val bmsBusy = state.connection.phase.isBusy()
    val controllerBusy = state.controllerConnection.phase.isBusy()
    val anyBusy = bmsBusy || controllerBusy
    val anyConnected = state.connection.connected || state.controllerConnection.connected
    val hasController = state.settings.controllerProfile.key.isNotBlank()
    // 默认渐变和自定义壁纸都覆盖整个页面，顶部栏保持透明。
    Surface(color = Color.Transparent) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                // 与小程序一致，竖屏在系统状态栏下方再保留一段呼吸空间。
                .padding(top = if (landscape) 0.dp else 10.dp)
                .height(if (landscape) 52.dp else 54.dp)
                .padding(horizontal = if (landscape) 12.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (landscape) 10.dp else 7.dp),
        ) {
            // 连接状态区固定窄宽度，避免 weight 把状态灯推到屏幕右侧；长名称在区内省略。
            Column(modifier = Modifier.width(if (landscape) 118.dp else 150.dp)) {
                ConnectionStatusLine(
                    name = state.controllerConnection.deviceName.ifBlank { "未连接控制" },
                    status = state.controllerConnection.message,
                    connected = state.controllerConnection.connected,
                    busy = controllerBusy,
                    light = light,
                    landscape = landscape,
                )
                ConnectionStatusLine(
                    name = state.connection.deviceName.ifBlank { "未连接电池" },
                    status = state.connection.message,
                    connected = state.connection.connected,
                    busy = bmsBusy,
                    light = light,
                    landscape = landscape,
                )
            }
            if (landscape) {
                Row(
                    Modifier.weight(1f).widthIn(max = 440.dp).height(40.dp)
                        .background(colors.surfaceVariant, CircleShape)
                        .border(1.dp, colors.outline, CircleShape)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    listOf(Destination.DASHBOARD, Destination.CONTROLLER, Destination.BATTERY).forEach { item ->
                        LandscapeNavItem(item, selected == item, Modifier.weight(1f)) {
                            showMore = false
                            onSelect(item)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        LandscapeNavItem(
                            item = Destination.SETTINGS,
                            selected = selected in listOf(Destination.RIDE, Destination.SPEED, Destination.SETTINGS) || showMore,
                            modifier = Modifier.fillMaxSize(),
                            label = "更多",
                            iconText = "...",
                        ) { showMore = true }
                        DropdownMenu(
                            expanded = showMore,
                            onDismissRequest = { showMore = false },
                            containerColor = colors.hudSolidSurface,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            listOf(Destination.RIDE, Destination.SPEED, Destination.SETTINGS).forEach { item ->
                                DropdownMenuItem(
                                    text = { Text(item.label, fontSize = 13.sp, fontWeight = FontWeight.Bold) },
                                    leadingIcon = { Icon(item.icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        showMore = false
                                        onSelect(item)
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            Box {
                Surface(
                    onClick = { showTheme = true },
                    modifier = Modifier.size(width = if (landscape) 36.dp else 31.dp, height = if (landscape) 30.dp else 27.dp),
                    color = if (showTheme) colors.primary else colors.surface,
                    contentColor = if (showTheme) colors.onPrimary else colors.onSurface,
                    border = BorderStroke(1.dp, if (showTheme) colors.primary else colors.outline),
                    shape = CircleShape,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        repeat(3) { Box(Modifier.fillMaxWidth().height(1.5.dp).background(if (showTheme) colors.onPrimary else colors.onSurface, CircleShape)) }
                    }
                }
                DropdownMenu(
                    expanded = showTheme,
                    onDismissRequest = { showTheme = false },
                    modifier = Modifier.width(104.dp),
                    containerColor = if (light) Color(0xF5F8F9FC) else Color(0xF5141716),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.dp,
                        if (light) Color(0xFF3C3C43).copy(alpha = 0.14f)
                        else Color.White.copy(alpha = 0.12f),
                    ),
                    tonalElevation = 0.dp,
                ) {
                    Column(Modifier.padding(horizontal = 6.dp)) {
                        listOf(
                            "system" to "跟随系统",
                            "classic" to "暗色",
                            "light" to "亮色",
                        ).forEach { (key, label) ->
                            val selectedTheme = state.settings.theme == key ||
                                (key == "light" && state.settings.theme == "ios")
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(32.dp)
                                    .clip(CircleShape)
                                    .background(if (selectedTheme) colors.primary else Color.Transparent)
                                    .clickable {
                                        showTheme = false
                                        onThemeSelect(key)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    color = when {
                                        selectedTheme && light -> Color.White
                                        selectedTheme -> Color(0xFF111312)
                                        light -> Color(0xFF3A3A3C)
                                        else -> Color(0xFFCFD2CC)
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                        }
                    }
                }
            }
            Surface(
                modifier = Modifier.height(if (landscape) 30.dp else 28.dp).widthIn(min = if (landscape) 70.dp else 58.dp)
                    .clickable(onClick = onConnect),
                color = when {
                    anyBusy -> Color(0xFFFFB21A)
                    anyConnected && !hasController -> Color.Transparent
                    else -> colors.primary
                },
                contentColor = when {
                    anyConnected && !hasController -> colors.primary
                    else -> colors.onPrimary
                },
                border = BorderStroke(1.dp, if (anyConnected && !hasController) colors.primary else Color.Transparent),
                shape = CircleShape,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        when {
                            hasController -> "管理"
                            anyBusy -> "停止"
                            state.connection.connected -> "断开"
                            else -> "连接"
                        },
                        fontSize = if (landscape) 12.sp else 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusLine(
    name: String,
    status: String,
    connected: Boolean,
    busy: Boolean,
    light: Boolean,
    landscape: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        // 压紧双设备状态行，视觉间距与小程序顶部保持一致。
        modifier = Modifier.fillMaxWidth().height(if (landscape) 14.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            color = if (connected || light) colors.primary else Color(0xFF77B9FF),
            fontSize = if (landscape) 10.sp else 9.sp,
            lineHeight = if (landscape) 11.sp else 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            modifier = Modifier.widthIn(max = if (landscape) 74.dp else 90.dp),
        )
        Box(
            Modifier.padding(start = 3.dp).size(6.dp).background(
                when {
                    connected -> Color(0xFF4CD475)
                    busy -> Color(0xFFFFB21A)
                    else -> if (light) Color(0xFF75B8F4) else Color(0xFF666B68)
                },
                CircleShape,
            ),
        )
        Text(
            status,
            color = colors.onSurfaceVariant,
            fontSize = if (landscape) 9.sp else 8.sp,
            lineHeight = if (landscape) 10.sp else 9.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 3.dp).widthIn(max = if (landscape) 58.dp else 48.dp),
        )
    }
}

@Composable
private fun LandscapeNavItem(
    item: Destination,
    selected: Boolean,
    modifier: Modifier = Modifier,
    label: String = item.label,
    iconText: String? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val contentColor = if (selected) colors.onPrimary else colors.onSurfaceVariant
    Row(
        modifier = modifier.fillMaxHeight().clip(CircleShape)
            .background(if (selected) colors.primary else Color.Transparent, CircleShape)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconText == null) {
            Icon(item.icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(15.dp))
        } else {
            Text(iconText, color = contentColor, fontSize = 13.sp, lineHeight = 10.sp, fontWeight = FontWeight.Black)
        }
        Text(
            label,
            color = contentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(start = 4.dp),
        )
    }
}

@Composable
private fun AppBottomBar(selected: Destination, onSelect: (Destination) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(color = if (colors.background.luminance() > 0.5f) Color(0xFFF8F9FC) else Color(0xFF151716), border = BorderStroke(1.dp, colors.outline)) {
        Row(
            modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).height(54.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Destination.entries.forEach { item ->
                val active = selected == item
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().clickable { onSelect(item) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        item.icon,
                        contentDescription = item.label,
                        tint = if (active) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        item.label,
                        color = if (active) colors.primary else colors.onSurfaceVariant,
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionBanner(onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("需要蓝牙与定位权限才能开始后台采集", color = MaterialTheme.colorScheme.onErrorContainer, fontSize = 13.sp)
            Text("去授权", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun DeviceDialog(
    state: AppRuntimeState,
    target: DeviceTarget,
    landscape: Boolean,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSelect: (ScannedDevice) -> Unit,
) {
    val connection = if (target == DeviceTarget.BMS) state.connection else state.controllerConnection
    val devices = if (target == DeviceTarget.BMS) state.devices else state.controllerDevices
    val targetLabel = if (target == DeviceTarget.BMS) "BMS" else "控制器"
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(if (landscape) 0.68f else 0.90f).widthIn(max = 560.dp),
            color = MaterialTheme.colorScheme.hudSolidSurface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "选择 $targetLabel 设备",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.weight(1f),
                    )
                    if (connection.phase == ConnectionPhase.SCANNING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            "搜索中",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 7.dp),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            if (devices.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().height(if (landscape) 150.dp else 240.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "正在搜索附近蓝牙设备",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxWidth().height(if (landscape) 180.dp else 300.dp),
                    ) {
                        items(devices, key = ScannedDevice::address) { device ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onSelect(device) }
                                    .padding(horizontal = 4.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    modifier = Modifier.size(34.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                    contentColor = MaterialTheme.colorScheme.primary,
                                    shape = CircleShape,
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Outlined.Bluetooth, contentDescription = null, modifier = Modifier.size(19.dp))
                                    }
                                }
                                Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                    Text(
                                        device.name,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                    )
                                    Text(
                                        device.address,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Text(
                                    "${device.rssi} dBm",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.withMaxAlpha(0.75f))
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HudPillButton("取消", onDismiss, outlined = true)
                    HudPillButton("重新搜索", onRefresh, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun ConnectionManagerDialog(
    state: AppRuntimeState,
    landscape: Boolean,
    onDismiss: () -> Unit,
    onBms: () -> Unit,
    onController: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(if (landscape) 0.62f else 0.88f).widthIn(max = 520.dp),
            color = MaterialTheme.colorScheme.hudSolidSurface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "蓝牙连接",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Black,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                ConnectionManagerRow(
                    label = "电池",
                    name = state.connection.deviceName.ifBlank { "未连接电池" },
                    connection = state.connection,
                    onClick = onBms,
                )
                ConnectionManagerRow(
                    label = "控制器",
                    name = state.controllerConnection.deviceName.ifBlank { "未连接控制" },
                    connection = state.controllerConnection,
                    onClick = onController,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    HudPillButton("关闭", onDismiss, outlined = true)
                }
            }
        }
    }
}

@Composable
private fun ConnectionManagerRow(
    label: String,
    name: String,
    connection: com.bmshud.app.model.ConnectionStatus,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(8.dp).background(
                when {
                    connection.connected -> Color(0xFF4CD475)
                    connection.phase.isBusy() -> Color(0xFFFFB21A)
                    else -> MaterialTheme.colorScheme.outline
                },
                CircleShape,
            ),
        )
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Text(
                name,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$label · ${connection.message}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HudPillButton(
            text = if (connection.connected || connection.phase.isBusy()) "断开" else "连接",
            onClick = onClick,
            outlined = connection.connected || connection.phase.isBusy(),
            height = 30.dp,
        )
    }
}

private fun ConnectionPhase.isBusy(): Boolean = this in listOf(
    ConnectionPhase.SCANNING,
    ConnectionPhase.CONNECTING,
    ConnectionPhase.DISCOVERING,
    ConnectionPhase.SUBSCRIBING,
    ConnectionPhase.WAITING_DATA,
    ConnectionPhase.RECONNECTING,
)
