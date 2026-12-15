package com.bmshud.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.AntBleChannel
import com.bmshud.app.model.withAntBleChannel
import com.bmshud.app.R
import com.bmshud.app.model.BmsProfile
import com.bmshud.app.model.ControllerProfile
import com.bmshud.app.model.DashboardMetricDefinition
import com.bmshud.app.model.DEFAULT_DASHBOARD_METRIC_KEYS
import com.bmshud.app.model.availableDashboardMetrics
import com.bmshud.app.data.WallpaperStore
import com.bmshud.app.location.SpeedCalculator
import com.bmshud.app.diagnostics.buildDiagnosisText
import com.bmshud.app.diagnostics.buildControllerDiagnosisText
import com.bmshud.app.diagnostics.diagnosticPhaseText
import com.bmshud.app.diagnostics.formatDiagnosticClock
import com.bmshud.app.diagnostics.formatDiagnosticCount
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.components.HudPillButton
import com.bmshud.app.ui.components.HudSegmentedControl
import com.bmshud.app.ui.components.HudTextField
import com.bmshud.app.ui.withMaxAlpha
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    state: AppRuntimeState,
    landscape: Boolean,
    onChange: (AppSettings) -> Unit,
    onClearLogs: () -> Unit,
    onCopyDiagnostics: (String) -> Unit,
    onClearDiagnostics: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = state.settings
    var namePrefix by remember(settings.bleNamePrefix) { mutableStateOf(settings.bleNamePrefix) }
    var lanbaoMatchCode by remember(settings.lanbaoMatchCode) { mutableStateOf(settings.lanbaoMatchCode) }
    var controllerNamePrefix by remember(settings.controllerBleNamePrefix) {
        mutableStateOf(settings.controllerBleNamePrefix)
    }
    var yanxinPassword by remember(settings.yanxinControllerPassword) {
        mutableStateOf(settings.yanxinControllerPassword)
    }
    var xiaohaoPassword by remember(settings.xiaohaoControllerPassword) {
        mutableStateOf(settings.xiaohaoControllerPassword)
    }
    var geruitePassword by remember(settings.geruiteControllerPassword) {
        mutableStateOf(settings.geruiteControllerPassword)
    }
    var wheelCircumference by remember(settings.wheelCircumferenceMm) {
        mutableStateOf(settings.wheelCircumferenceMm)
    }
    var reductionRatio by remember(settings.controllerReductionRatio) {
        mutableStateOf(settings.controllerReductionRatio)
    }
    var polePairs by remember(settings.controllerPolePairs) { mutableStateOf(settings.controllerPolePairs) }
    var showBmsProtocolPicker by remember { mutableStateOf(false) }
    var showAntChannelPicker by remember(settings.profile) { mutableStateOf(false) }
    var pendingAntChannel by remember(settings.profile) { mutableStateOf<AntBleChannel?>(null) }
    var showControllerProtocolPicker by remember { mutableStateOf(false) }
    var showDashboardMetricPicker by remember { mutableStateOf(false) }
    var showTirePresetPicker by remember { mutableStateOf(false) }
    var showSpeedGaugeMaxPicker by remember { mutableStateOf(false) }
    var showUpdateLog by remember { mutableStateOf(false) }
    // 输入中的 "1." 不是最终 Double，文本状态不能跟随每次持久化结果重建，否则光标会跳动。
    var rangeCoefficient by rememberSaveable {
        mutableStateOf(settings.rangeCoefficientKmPerAh?.toString().orEmpty())
    }
    var powerMax by remember(settings.powerGaugeMaxW) { mutableStateOf(settings.powerGaugeMaxW.toString()) }
    var showSpeedCorrectionCalculator by remember { mutableStateOf(false) }
    var wallpaperImporting by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val wallpaperStore = remember(context) { WallpaperStore(context) }
    // 先复制到应用私有目录再更新设置，原相册图片删除后仍可继续显示。
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !wallpaperImporting) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            wallpaperImporting = true
            coroutineScope.launch {
                val privateUri = withContext(Dispatchers.IO) {
                    wallpaperStore.importWallpaper(uri)
                }
                wallpaperImporting = false
                if (privateUri == null) {
                    Toast.makeText(context, "壁纸保存失败，请重新选择", Toast.LENGTH_SHORT).show()
                } else {
                    onChange(settings.copy(wallpaperUri = privateUri))
                }
            }
        }
    }
    val clearWallpaper = {
        if (!wallpaperImporting) {
            wallpaperImporting = true
            coroutineScope.launch {
                withContext(Dispatchers.IO) { wallpaperStore.clearWallpaper() }
                wallpaperImporting = false
                onChange(settings.copy(wallpaperUri = ""))
            }
        }
    }

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 980.dp)
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = if (landscape) 18.dp else 8.dp,
                    vertical = if (landscape) 8.dp else 6.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 12.dp),
        ) {
            SettingsCard(title = "连接协议", landscape = landscape) {
                SettingPickerRow("BMS协议", settings.profile.displayName) { showBmsProtocolPicker = true }
                if (settings.profile == BmsProfile.ANT) {
                    SettingsDivider()
                    SettingPickerRow("蚂蚁通讯通道", settings.antBleChannel.displayName) { showAntChannelPicker = true }
                    Text(
                        "${settings.antBleChannel.description}切换会断开并重新连接电池。仅适用于支持多通道的保护板，不会自动轮换通道。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                SettingsDivider()
                SettingPickerRow("控制器协议", settings.controllerProfile.displayName) {
                    showControllerProtocolPicker = true
                }
            }
            if (settings.profile == BmsProfile.LANBAO) {
                SettingsCard(title = "蓝宝匹配码", landscape = landscape) {
                    HudTextField(
                        value = lanbaoMatchCode,
                        onValueChange = { value ->
                            val normalized = value.filter(Char::isDigit).take(6)
                            lanbaoMatchCode = normalized
                            onChange(settings.copy(lanbaoMatchCode = normalized))
                        },
                        placeholder = "留空使用默认 666666",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Text(
                        "这是蓝宝模块的6位匹配码，不是系统蓝牙配对密码。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            SettingsCard(title = "看板指标", landscape = landscape) {
                SettingPickerRow("指标排列", "已选 ${settings.dashboardMetricKeys.size.coerceAtMost(9)} / 9") {
                    showDashboardMetricPicker = true
                }
                Text(
                    "按选择顺序从左到右、从上到下排列。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (settings.controllerProfile == ControllerProfile.YANXIN) {
                SettingsCard(title = "雁鑫控制器密码", landscape = landscape) {
                    HudTextField(
                        value = yanxinPassword,
                        onValueChange = { value ->
                            yanxinPassword = value.filter { it.code in 0x20..0x7e }.take(4)
                            onChange(settings.copy(yanxinControllerPassword = yanxinPassword))
                        },
                        placeholder = "未设置时留空",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            }
            if (settings.controllerProfile == ControllerProfile.XIAOHAO) {
                SettingsCard(title = "小号控制器密码", landscape = landscape) {
                    HudTextField(
                        value = xiaohaoPassword,
                        onValueChange = { value ->
                            val normalized = value.filter { it.code in 0x20..0x7e }.take(6)
                            xiaohaoPassword = normalized
                            onChange(settings.copy(xiaohaoControllerPassword = normalized))
                        },
                        placeholder = "无密码时留空，需要密码时填写6位",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Text(
                        "控制器要求密码时必须填写完整6位。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (settings.controllerProfile == ControllerProfile.GERUITE) {
                SettingsCard(title = "格锐特调密码", landscape = landscape) {
                    HudTextField(
                        value = geruitePassword,
                        onValueChange = { value ->
                            val normalized = value.filter(Char::isDigit).take(6)
                            geruitePassword = normalized
                            onChange(settings.copy(geruiteControllerPassword = normalized))
                        },
                        placeholder = "需要密码时填写6位数字",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    Text(
                        "控制器提示需要密码时填写，未启用密码可留空。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsCard(modifier = Modifier.weight(1f), title = "BMS蓝牙名称过滤", landscape = landscape) {
                    BleNameField(namePrefix) {
                        namePrefix = it.take(24)
                        onChange(settings.copy(bleNamePrefix = namePrefix.trim()))
                    }
                }
                SettingsCard(modifier = Modifier.weight(1f), title = "控制器名称过滤", landscape = landscape) {
                    BleNameField(controllerNamePrefix) {
                        controllerNamePrefix = it.take(24)
                        onChange(settings.copy(controllerBleNamePrefix = controllerNamePrefix.trim()))
                    }
                }
            }
            SettingsCard(title = "仪表样式", landscape = landscape) {
                HudSegmentedControl(
                    options = listOf("power" to "功率", "speed" to "速度"),
                    selected = settings.gaugeMode,
                    onSelect = { onChange(settings.copy(gaugeMode = it)) },
                    columns = 2,
                    rowHeight = 34.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ControllerSpeedSettings(
                settings = settings,
                landscape = landscape,
                wheelCircumference = wheelCircumference,
                reductionRatio = reductionRatio,
                polePairs = polePairs,
                onWheelCircumferenceChange = {
                    wheelCircumference = filterDecimalInput(it).take(7)
                    onChange(settings.copy(wheelCircumferenceMm = wheelCircumference))
                },
                onReductionRatioChange = {
                    reductionRatio = filterDecimalInput(it).take(7)
                    onChange(settings.copy(controllerReductionRatio = reductionRatio))
                },
                onPolePairsChange = {
                    polePairs = it.filter(Char::isDigit).take(3)
                    onChange(settings.copy(controllerPolePairs = polePairs))
                },
                onChange = onChange,
                onOpenTirePreset = { showTirePresetPicker = true },
            )
            if (landscape) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsCard(modifier = Modifier.weight(1f), title = "里程系数", landscape = true) {
                        HudTextField(
                            value = rangeCoefficient,
                            onValueChange = {
                                val filtered = filterDecimalInput(it)
                                rangeCoefficient = filtered
                                val parsed = filtered.toDoubleOrNull()
                                if (filtered.isEmpty() || parsed != null) {
                                    val nextValue = parsed?.takeIf(Double::isFinite)
                                    if (nextValue != settings.rangeCoefficientKmPerAh) {
                                        onChange(settings.copy(rangeCoefficientKmPerAh = nextValue))
                                    }
                                }
                            },
                            placeholder = "0.0",
                            unit = "km/Ah",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    GaugeMaximumSettingsCard(
                        settings = settings,
                        landscape = true,
                        powerMax = powerMax,
                        onPowerMaxChange = {
                            powerMax = it.filter(Char::isDigit).take(7)
                            val parsed = powerMax.toIntOrNull()?.coerceAtLeast(100) ?: settings.powerGaugeMaxW
                            onChange(settings.copy(powerGaugeMaxW = parsed))
                        },
                        onOpenSpeedMax = { showSpeedGaugeMaxPicker = true },
                        modifier = Modifier.weight(1f),
                    )
                }
                SettingsCard(title = "速度修正", landscape = true) {
                    Text(
                        "用于修正 GPS 测速与车辆仪表之间的偏差。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    SpeedCorrectionControl(
                        percent = settings.speedCorrectionPercent,
                        compact = true,
                        onChange = { value ->
                            onChange(settings.copy(speedCorrectionPercent = SpeedCalculator.normalizeCorrection(value)))
                        },
                        onAutoCalculate = { showSpeedCorrectionCalculator = true },
                    )
                }
                SettingsCard(title = "显示设置", landscape = true) {
                    SettingControlRow("压差单位", true) {
                        HudSegmentedControl(
                            options = listOf("mv" to "mV", "v" to "V"),
                            selected = settings.deltaUnit,
                            onSelect = { onChange(settings.copy(deltaUnit = it)) },
                            modifier = Modifier.controlWidth(true),
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("自动高亮", true) {
                        HudSegmentedControl(
                            options = listOf(true to "开", false to "关"),
                            selected = settings.autoBrightnessEnabled,
                            onSelect = { onChange(settings.copy(autoBrightnessEnabled = it)) },
                            modifier = Modifier.controlWidth(true),
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("亮度值", true) {
                        HudSegmentedControl(
                            options = BRIGHTNESS_OPTIONS,
                            selected = settings.brightnessLevel,
                            onSelect = { onChange(settings.copy(brightnessLevel = it)) },
                            modifier = Modifier.controlWidth(true),
                        )
                    }
                    SettingsDivider()
                    // 与小程序保持一致，动图显隐使用等宽分段按钮。
                    SettingControlRow("月薪喵动图", true) {
                        HudSegmentedControl(
                            options = listOf(true to "显示", false to "隐藏"),
                            selected = settings.petVisible,
                            onSelect = { onChange(settings.copy(petVisible = it)) },
                            modifier = Modifier.controlWidth(true),
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("骑行时保持屏幕常亮", true) {
                        Switch(
                            checked = settings.keepScreenOn,
                            onCheckedChange = { onChange(settings.copy(keepScreenOn = it)) },
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("启动时恢复上次连接", true) {
                        Switch(
                            checked = settings.resumeConnection || settings.resumeControllerConnection,
                            onCheckedChange = {
                                onChange(
                                    settings.copy(
                                        resumeConnection = it,
                                        resumeControllerConnection = it,
                                    ),
                                )
                            },
                        )
                    }
                    if (settings.lastDeviceName.isNotBlank()) {
                        SettingControlRow("上次电池", true) {
                            LastDeviceName(settings.lastDeviceName, landscape = true)
                        }
                    }
                    if (settings.controllerLastDeviceName.isNotBlank()) {
                        SettingControlRow("上次控制器", true) {
                            LastDeviceName(settings.controllerLastDeviceName, landscape = true)
                        }
                    }
                }
                SettingsCard(title = "自定义壁纸", landscape = true) {
                    WallpaperControls(
                        hasWallpaper = settings.wallpaperUri.isNotBlank(),
                        busy = wallpaperImporting,
                        onChoose = { wallpaperPicker.launch(arrayOf("image/*")) },
                        onClear = clearWallpaper,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsCard(modifier = Modifier.weight(1f), title = "里程系数", landscape = false) {
                        HudTextField(
                            value = rangeCoefficient,
                            onValueChange = {
                                val filtered = filterDecimalInput(it)
                                rangeCoefficient = filtered
                                val parsed = filtered.toDoubleOrNull()
                                if (filtered.isEmpty() || parsed != null) {
                                    val nextValue = parsed?.takeIf(Double::isFinite)
                                    if (nextValue != settings.rangeCoefficientKmPerAh) {
                                        onChange(settings.copy(rangeCoefficientKmPerAh = nextValue))
                                    }
                                }
                            },
                            placeholder = "0.0",
                            unit = "km/Ah",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    GaugeMaximumSettingsCard(
                        settings = settings,
                        landscape = false,
                        powerMax = powerMax,
                        onPowerMaxChange = {
                            powerMax = it.filter(Char::isDigit).take(7)
                            val parsed = powerMax.toIntOrNull()?.coerceAtLeast(100) ?: settings.powerGaugeMaxW
                            onChange(settings.copy(powerGaugeMaxW = parsed))
                        },
                        onOpenSpeedMax = { showSpeedGaugeMaxPicker = true },
                        modifier = Modifier.weight(1f),
                    )
                }
                SettingsCard(title = "速度修正", landscape = false) {
                    Text(
                        "用于修正 GPS 测速与车辆仪表之间的偏差。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    SpeedCorrectionControl(
                        percent = settings.speedCorrectionPercent,
                        compact = true,
                        onChange = { value ->
                            onChange(settings.copy(speedCorrectionPercent = SpeedCalculator.normalizeCorrection(value)))
                        },
                        onAutoCalculate = { showSpeedCorrectionCalculator = true },
                    )
                }
                SettingsCard(title = "显示设置", landscape = false) {
                    SettingControlRow("压差单位", false) {
                        HudSegmentedControl(
                            options = listOf("mv" to "mV", "v" to "V"),
                            selected = settings.deltaUnit,
                            onSelect = { onChange(settings.copy(deltaUnit = it)) },
                            modifier = Modifier.controlWidth(false),
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("自动高亮", false) {
                        HudSegmentedControl(
                            options = listOf(true to "开", false to "关"),
                            selected = settings.autoBrightnessEnabled,
                            onSelect = { onChange(settings.copy(autoBrightnessEnabled = it)) },
                            modifier = Modifier.controlWidth(false),
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("亮度值", false) {
                        HudSegmentedControl(
                            options = BRIGHTNESS_OPTIONS,
                            selected = settings.brightnessLevel,
                            onSelect = { onChange(settings.copy(brightnessLevel = it)) },
                            modifier = Modifier.controlWidth(false),
                        )
                    }
                    SettingsDivider()
                    // 与小程序保持一致，动图显隐使用等宽分段按钮。
                    SettingControlRow("月薪喵动图", false) {
                        HudSegmentedControl(
                            options = listOf(true to "显示", false to "隐藏"),
                            selected = settings.petVisible,
                            onSelect = { onChange(settings.copy(petVisible = it)) },
                            modifier = Modifier.controlWidth(false),
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("骑行时保持屏幕常亮", false) {
                        Switch(
                            checked = settings.keepScreenOn,
                            onCheckedChange = { onChange(settings.copy(keepScreenOn = it)) },
                        )
                    }
                    SettingsDivider()
                    SettingControlRow("启动时恢复上次连接", false) {
                        Switch(
                            checked = settings.resumeConnection || settings.resumeControllerConnection,
                            onCheckedChange = {
                                onChange(
                                    settings.copy(
                                        resumeConnection = it,
                                        resumeControllerConnection = it,
                                    ),
                                )
                            },
                        )
                    }
                    if (settings.lastDeviceName.isNotBlank()) {
                        SettingControlRow("上次电池", false) {
                            LastDeviceName(settings.lastDeviceName, landscape = false)
                        }
                    }
                    if (settings.controllerLastDeviceName.isNotBlank()) {
                        SettingControlRow("上次控制器", false) {
                            LastDeviceName(settings.controllerLastDeviceName, landscape = false)
                        }
                    }
                }
                SettingsCard(title = "自定义壁纸", landscape = false) {
                    WallpaperControls(
                        hasWallpaper = settings.wallpaperUri.isNotBlank(),
                        busy = wallpaperImporting,
                        onChoose = { wallpaperPicker.launch(arrayOf("image/*")) },
                        onClear = clearWallpaper,
                    )
                }
            }

            ProtocolDiagnostics(
                state = state,
                landscape = landscape,
                onCopy = onCopyDiagnostics,
                onClear = onClearDiagnostics,
            )
            RuntimeLogPanel(state, landscape, onClearLogs)

            SettingsCard(title = "关于", landscape = landscape) {
                SettingPickerRow("更新日志", "v${stringResource(R.string.app_version)}") {
                    showUpdateLog = true
                }
                SettingsDivider()
                SettingPickerRow("BUG反馈", "在线反馈表") {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wj.hy301.com/s/FmQKay")))
                    }.onFailure {
                        Toast.makeText(context, "无法打开反馈页面", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            // 原生应用专有入口始终位于设置页末尾。
            SettingsCard(title = "后台运行", landscape = landscape, modifier = Modifier.padding(bottom = 18.dp)) {
                Text(
                    "切到后台后，通知栏中的 BMS-HUD 服务会继续接收蓝牙和 GPS 数据。强制停止应用会结束采集。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                HudPillButton(
                    text = "打开系统后台运行设置",
                    onClick = onOpenBatterySettings,
                    modifier = Modifier.align(Alignment.End),
                    outlined = true,
                    height = 32.dp,
                )
            }
        }
    }
    if (showSpeedCorrectionCalculator) {
        SpeedCorrectionDialog(
            currentGpsSpeedKmh = state.gps.rawSpeedKmh,
            onDismiss = { showSpeedCorrectionCalculator = false },
            onConfirm = { correction ->
                onChange(settings.copy(speedCorrectionPercent = correction))
                showSpeedCorrectionCalculator = false
            },
        )
    }
    if (showAntChannelPicker && settings.profile == BmsProfile.ANT) {
        OptionPickerDialog(
            title = "蚂蚁通讯通道",
            options = AntBleChannel.entries.map { it to "${it.displayName} · ${it.writeUuid.uppercase()} 发 / ${it.notifyUuid.uppercase()} 收" },
            selected = settings.antBleChannel,
            onDismiss = { showAntChannelPicker = false },
            onSelect = {
                showAntChannelPicker = false
                if (it != settings.antBleChannel) pendingAntChannel = it
            },
        )
    }
    pendingAntChannel?.takeIf { settings.profile == BmsProfile.ANT }?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingAntChannel = null },
            title = { Text("切换至${target.displayName}") },
            text = {
                Text("${target.description}\n切换会中断当前电池通讯并重新连接。备用通道不支持固件升级；若模块占用的是物理蓝牙连接名额，换通道也不一定能解决。请在停车且非充电状态下切换。")
            },
            confirmButton = {
                TextButton(onClick = {
                    onChange(settings.withAntBleChannel(target))
                    pendingAntChannel = null
                }) { Text("确认切换") }
            },
            dismissButton = { TextButton(onClick = { pendingAntChannel = null }) { Text("取消") } },
        )
    }
    if (showBmsProtocolPicker) {
        OptionPickerDialog(
            title = "BMS协议",
            options = BmsProfile.entries.map { it to it.displayName },
            selected = settings.profile,
            onDismiss = { showBmsProtocolPicker = false },
            onSelect = {
                onChange(settings.copy(profile = it))
                showBmsProtocolPicker = false
            },
        )
    }
    if (showControllerProtocolPicker) {
        OptionPickerDialog(
            title = "控制器协议",
            options = ControllerProfile.entries.map { it to it.displayName },
            selected = settings.controllerProfile,
            onDismiss = { showControllerProtocolPicker = false },
            onSelect = {
                val availableKeys = availableDashboardMetrics(it).map(DashboardMetricDefinition::key).toSet()
                onChange(
                    settings.copy(
                        controllerProfile = it,
                        dashboardMetricKeys = settings.dashboardMetricKeys.filter(availableKeys::contains),
                    ),
                )
                showControllerProtocolPicker = false
            },
        )
    }
    if (showDashboardMetricPicker) {
        DashboardMetricPickerDialog(
            profile = settings.controllerProfile,
            selectedKeys = settings.dashboardMetricKeys,
            onDismiss = { showDashboardMetricPicker = false },
            onConfirm = {
                onChange(settings.copy(dashboardMetricKeys = it))
                showDashboardMetricPicker = false
            },
        )
    }
    if (showTirePresetPicker) {
        OptionPickerDialog(
            title = "轮胎规格",
            options = TIRE_PRESETS.map { it.key to "${it.label}${it.circumferenceMm?.let { mm -> " · ${mm}mm" }.orEmpty()}" },
            selected = settings.tirePreset,
            onDismiss = { showTirePresetPicker = false },
            onSelect = { key ->
                val preset = TIRE_PRESETS.first { it.key == key }
                wheelCircumference = preset.circumferenceMm?.toString().orEmpty()
                onChange(settings.copy(tirePreset = key, wheelCircumferenceMm = wheelCircumference))
                showTirePresetPicker = false
            },
        )
    }
    if (showSpeedGaugeMaxPicker) {
        OptionPickerDialog(
            title = "仪表最大速度",
            options = SPEED_GAUGE_MAX_OPTIONS.map { it to "$it km/h" },
            selected = settings.speedGaugeMaxKmh,
            onDismiss = { showSpeedGaugeMaxPicker = false },
            onSelect = {
                onChange(settings.copy(speedGaugeMaxKmh = it))
                showSpeedGaugeMaxPicker = false
            },
        )
    }
    if (showUpdateLog) {
        UpdateLogDialog(onDismiss = { showUpdateLog = false })
    }
}

@Composable
private fun SettingPickerRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.weight(1f),
        )
        Text(
            value,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 220.dp),
        )
        Text(
            ">",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 16.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@Composable
private fun GaugeMaximumSettingsCard(
    settings: AppSettings,
    landscape: Boolean,
    powerMax: String,
    onPowerMaxChange: (String) -> Unit,
    onOpenSpeedMax: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsCard(
        title = if (settings.gaugeMode == "speed") "仪表最大速度" else "仪表最大功率",
        landscape = landscape,
        modifier = modifier,
    ) {
        if (settings.gaugeMode == "speed") {
            Surface(
                modifier = Modifier.fillMaxWidth().height(40.dp).clickable(onClick = onOpenSpeedMax),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = MaterialTheme.shapes.small,
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "${settings.speedGaugeMaxKmh} km/h",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Icon(
                        imageVector = Icons.Outlined.ExpandMore,
                        contentDescription = "选择最大速度",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            HudTextField(
                value = powerMax,
                onValueChange = onPowerMaxChange,
                placeholder = "10000",
                unit = "W",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ControllerSpeedSettings(
    settings: AppSettings,
    landscape: Boolean,
    wheelCircumference: String,
    reductionRatio: String,
    polePairs: String,
    onWheelCircumferenceChange: (String) -> Unit,
    onReductionRatioChange: (String) -> Unit,
    onPolePairsChange: (String) -> Unit,
    onChange: (AppSettings) -> Unit,
    onOpenTirePreset: () -> Unit,
) {
    SettingsCard(title = "速度来源", landscape = landscape) {
        HudSegmentedControl(
            options = listOf("gps" to "GPS", "controller" to "控制器", "auto" to "自动"),
            selected = settings.speedSource,
            onSelect = { onChange(settings.copy(speedSource = it)) },
            columns = 3,
            rowHeight = 34.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        when {
            settings.controllerProfile == ControllerProfile.NONE && settings.speedSource != "gps" -> Text(
                "请先选择控制器协议。",
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            settings.speedSource == "auto" -> Text(
                "优先使用控制器速度，控制器无数据时自动回退 GPS。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        if (settings.speedSource != "gps" && settings.controllerProfile.directSpeed) {
            Text(
                "当前协议直接提供车速，无需设置轮胎周长和转速参数。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
            )
        } else if (
            settings.speedSource != "gps" &&
            settings.controllerProfile != ControllerProfile.NONE
        ) {
            SettingsDivider()
            SettingPickerRow(
                "轮胎规格",
                TIRE_PRESETS.firstOrNull { it.key == settings.tirePreset }?.label ?: "自定义",
                onOpenTirePreset,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HudTextField(
                    value = wheelCircumference,
                    onValueChange = onWheelCircumferenceChange,
                    placeholder = "周长",
                    unit = "mm",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                HudTextField(
                    value = reductionRatio,
                    onValueChange = onReductionRatioChange,
                    placeholder = "减速比",
                    unit = ":1",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
            }
            SettingControlRow("转速类型", landscape) {
                HudSegmentedControl(
                    options = listOf("mechanical" to "机械转速", "electrical" to "电转速"),
                    selected = settings.controllerRpmType,
                    onSelect = { onChange(settings.copy(controllerRpmType = it)) },
                    modifier = Modifier.controlWidth(landscape),
                )
            }
            if (settings.controllerRpmType == "electrical") {
                HudTextField(
                    value = polePairs,
                    onValueChange = onPolePairsChange,
                    placeholder = "电机极对数",
                    unit = "对",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun <T> OptionPickerDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Black) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                options.forEach { (value, label) ->
                    val active = value == selected
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(42.dp).clickable { onSelect(value) },
                        color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f),
                        border = BorderStroke(
                            1.dp,
                            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        ),
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                label,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.weight(1f),
                            )
                            if (active) Text("已选择", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", fontWeight = FontWeight.Black) } },
    )
}

@Composable
private fun DashboardMetricPickerDialog(
    profile: ControllerProfile,
    selectedKeys: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val options = availableDashboardMetrics(profile)
    var selection by remember(profile, selectedKeys) {
        mutableStateOf(selectedKeys.filter { key -> options.any { it.key == key } }.distinct().take(9))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("看板指标", fontWeight = FontWeight.Black)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            selection = DEFAULT_DASHBOARD_METRIC_KEYS
                                .filter { key -> options.any { it.key == key } }
                                .take(9)
                        },
                    ) {
                        Text("默认", fontWeight = FontWeight.Black)
                    }
                    Text("${selection.size} / 9", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Black)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                options.groupBy(DashboardMetricDefinition::group).forEach { (group, groupOptions) ->
                    Text(
                        if (group == "bms") "电池" else {
                            if (profile != ControllerProfile.NONE) "控制器（${profile.displayName}）" else "控制器"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                    groupOptions.forEach { option ->
                        val order = selection.indexOf(option.key)
                        val active = order >= 0
                        Surface(
                            modifier = Modifier.fillMaxWidth().height(40.dp).clickable {
                                selection = if (active) selection - option.key
                                else if (selection.size < 9) selection + option.key else selection
                            },
                            color = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
                            border = BorderStroke(
                                1.dp,
                                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(option.label, fontSize = 13.sp, fontWeight = FontWeight.Black, modifier = Modifier.weight(1f))
                                Text(
                                    if (active) "${order + 1}" else "+",
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Black,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selection) }) { Text("保存", fontWeight = FontWeight.Black) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", fontWeight = FontWeight.Black) }
        },
    )
}

private data class TirePreset(val key: String, val label: String, val circumferenceMm: Int?)

private fun metricTire(label: String, widthMm: Double, aspectRatio: Double, rimInches: Double): TirePreset {
    val diameterMm = rimInches * 25.4 + 2.0 * widthMm * aspectRatio / 100.0
    return TirePreset(label, label, (diameterMm * PI).roundToInt())
}

private fun inchTire(label: String, widthInches: Double, rimInches: Double): TirePreset =
    TirePreset(label, label, ((rimInches + widthInches * 2.0) * 25.4 * PI).roundToInt())

private val TIRE_PRESETS = listOf(
    inchTire("2.75-10", 2.75, 10.0),
    inchTire("3.00-10", 3.0, 10.0),
    inchTire("3.50-10", 3.5, 10.0),
    metricTire("90/90-10", 90.0, 90.0, 10.0),
    metricTire("100/90-10", 100.0, 90.0, 10.0),
    metricTire("110/80-10", 110.0, 80.0, 10.0),
    metricTire("100/90-12", 100.0, 90.0, 12.0),
    metricTire("110/70-12", 110.0, 70.0, 12.0),
    metricTire("120/70-12", 120.0, 70.0, 12.0),
    metricTire("130/70-12", 130.0, 70.0, 12.0),
    metricTire("90/90-12", 90.0, 90.0, 12.0),
    metricTire("100/80-12", 100.0, 80.0, 12.0),
    metricTire("110/70-13", 110.0, 70.0, 13.0),
    metricTire("120/60-13", 120.0, 60.0, 13.0),
    metricTire("120/70-13", 120.0, 70.0, 13.0),
    metricTire("130/60-13", 130.0, 60.0, 13.0),
    metricTire("140/60-13", 140.0, 60.0, 13.0),
    metricTire("140/70-13", 140.0, 70.0, 13.0),
    TirePreset("custom", "自定义", null),
)

@Composable
private fun BleNameField(value: String, onValueChange: (String) -> Unit) {
    HudTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = "留空不过滤",
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SpeedCorrectionControl(
    percent: Double,
    compact: Boolean,
    onChange: (Double) -> Unit,
    onAutoCalculate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val normalized = SpeedCalculator.normalizeCorrection(percent)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (compact) Arrangement.End else Arrangement.Center,
        ) {
            HudPillButton(
                text = "−",
                onClick = { onChange(normalized - SpeedCalculator.CORRECTION_STEP_PERCENT) },
                enabled = normalized > SpeedCalculator.MIN_CORRECTION_PERCENT,
                outlined = true,
                height = 32.dp,
                modifier = Modifier.width(42.dp),
            )
            Surface(
                modifier = Modifier.padding(horizontal = 7.dp).width(82.dp).height(32.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.withMaxAlpha(0.52f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                shape = MaterialTheme.shapes.small,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        formatCorrectionPercent(normalized),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                    )
                }
            }
            HudPillButton(
                text = "+",
                onClick = { onChange(normalized + SpeedCalculator.CORRECTION_STEP_PERCENT) },
                enabled = normalized < SpeedCalculator.MAX_CORRECTION_PERCENT,
                outlined = true,
                height = 32.dp,
                modifier = Modifier.width(42.dp),
            )
            if (compact) {
                HudPillButton(
                    text = "归零",
                    onClick = { onChange(0.0) },
                    enabled = normalized != 0.0,
                    outlined = true,
                    height = 32.dp,
                    modifier = Modifier.padding(start = 8.dp),
                )
                HudPillButton(
                    text = "自动计算",
                    onClick = onAutoCalculate,
                    height = 32.dp,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        if (!compact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                HudPillButton(
                    text = "归零",
                    onClick = { onChange(0.0) },
                    enabled = normalized != 0.0,
                    outlined = true,
                    height = 30.dp,
                )
                HudPillButton(text = "自动计算", onClick = onAutoCalculate, height = 30.dp)
            }
        }
    }
}

@Composable
private fun SpeedCorrectionDialog(
    currentGpsSpeedKmh: Double,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit,
) {
    var instrumentSpeed by remember { mutableStateOf("") }
    var gpsSpeed by remember(currentGpsSpeedKmh) {
        mutableStateOf(currentGpsSpeedKmh.takeIf { it >= 1.0 }?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }
    var errorText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自动计算速度修正", fontWeight = FontWeight.Black) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "请在车辆匀速行驶时填写同一时刻的仪表速度和 GPS 速度。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                HudTextField(
                    value = instrumentSpeed,
                    onValueChange = { instrumentSpeed = filterDecimalInput(it); errorText = "" },
                    placeholder = "仪表速度",
                    unit = "km/h",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                HudTextField(
                    value = gpsSpeed,
                    onValueChange = { gpsSpeed = filterDecimalInput(it); errorText = "" },
                    placeholder = "GPS速度",
                    unit = "km/h",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (errorText.isNotEmpty()) {
                    Text(errorText, color = MaterialTheme.colorScheme.error, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val correction = SpeedCalculator.calculateCorrection(
                        instrumentSpeed.toDoubleOrNull() ?: Double.NaN,
                        gpsSpeed.toDoubleOrNull() ?: Double.NaN,
                    )
                    if (correction == null) errorText = "请输入有效速度，GPS 速度必须大于 0。"
                    else onConfirm(correction)
                },
            ) { Text("计算并保存", fontWeight = FontWeight.Black) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", fontWeight = FontWeight.Black) }
        },
    )
}

private fun filterDecimalInput(value: String): String {
    val filtered = value.replace(',', '.').filter { it.isDigit() || it == '.' }.take(8)
    val point = filtered.indexOf('.')
    return if (point < 0) filtered else filtered.take(point + 1) + filtered.drop(point + 1).replace(".", "")
}

private fun formatCorrectionPercent(value: Double): String =
    String.format(Locale.getDefault(), "%+.1f%%", value)

@Composable
private fun SettingsCard(
    title: String,
    landscape: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    HudGlassSurface(
        modifier = modifier,
        shape = RoundedCornerShape(if (landscape) 8.dp else 14.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(if (landscape) 12.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 10.dp),
        ) {
            Text(
                title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = if (landscape) 14.sp else 15.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Black,
            )
            content()
        }
    }
}

@Composable
private fun SettingControlRow(label: String, landscape: Boolean, control: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().height(if (landscape) 38.dp else 42.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 10.dp),
        )
        control()
    }
}

@Composable
private fun LastDeviceName(name: String, landscape: Boolean) {
    Text(
        text = name,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        fontWeight = FontWeight.ExtraBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.End,
        modifier = Modifier.controlWidth(landscape),
    )
}

private fun Modifier.controlWidth(landscape: Boolean): Modifier = if (landscape) {
    widthIn(min = 150.dp, max = 260.dp)
} else {
    width(205.dp)
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.withMaxAlpha(0.82f))
}

@Composable
private fun WallpaperControls(
    hasWallpaper: Boolean,
    busy: Boolean,
    onChoose: () -> Unit,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                busy -> "正在保存"
                hasWallpaper -> "已选择"
                else -> "默认"
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        HudPillButton(
            text = "选择",
            onClick = onChoose,
            enabled = !busy,
            outlined = true,
            height = 30.dp,
        )
        if (hasWallpaper) {
            HudPillButton(
                text = "清除",
                onClick = onClear,
                enabled = !busy,
                outlined = true,
                height = 30.dp,
            )
        }
    }
}

private val BRIGHTNESS_OPTIONS = listOf(
    0.8f to "80%",
    0.9f to "90%",
    1.0f to "100%",
)

private val SPEED_GAUGE_MAX_OPTIONS = listOf(80, 100, 120, 160, 200)

@Composable
private fun ProtocolDiagnostics(
    state: AppRuntimeState,
    landscape: Boolean,
    onCopy: (String) -> Unit,
    onClear: () -> Unit,
) {
    var target by rememberSaveable { mutableStateOf("bms") }
    val controller = target == "controller"
    val counters = if (controller) {
        val diagnostics = state.controllerDiagnostics
        listOf(
            "通知" to formatDiagnosticCount(diagnostics.rxNotifications),
            "字节" to formatDiagnosticCount(diagnostics.rxBytes),
            "完整帧" to formatDiagnosticCount(diagnostics.assembledFrames),
            "有效帧" to formatDiagnosticCount(diagnostics.parsedFrames),
            "拒绝帧" to formatDiagnosticCount(diagnostics.rejectedFrames),
            "写失败" to formatDiagnosticCount(diagnostics.writeErrors),
        )
    } else {
        val diagnostics = state.diagnostics
        listOf(
            "通知" to formatDiagnosticCount(diagnostics.rxNotifications),
            "字节" to formatDiagnosticCount(diagnostics.rxBytes),
            "完整帧" to formatDiagnosticCount(diagnostics.assembledFrames),
            "有效帧" to formatDiagnosticCount(diagnostics.parsedFrames),
            "拒绝帧" to formatDiagnosticCount(diagnostics.rejectedFrames),
            "恢复" to formatDiagnosticCount(diagnostics.recoveryCount),
        )
    }
    val lastParsedAt = if (controller) state.controllerDiagnostics.lastParsedAt else state.diagnostics.lastParsedAt
    val lastError = if (controller) state.controllerDiagnostics.lastError else state.diagnostics.lastError
    val frameSample = if (controller) {
        state.controllerDiagnostics.frameSamples.firstOrNull()
    } else {
        state.diagnostics.frameSamples.firstOrNull()
    }
    SettingsCard(title = "协议诊断", landscape = landscape) {
        HudSegmentedControl(
            options = listOf("bms" to "BMS", "controller" to "控制器"),
            selected = target,
            onSelect = { target = it },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                if (controller) state.settings.controllerProfile.displayName else state.settings.profile.displayName,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                diagnosticPhaseText(if (controller) state.controllerConnection.phase else state.connection.phase),
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
            )
        }
        counters.chunked(3).forEach { rowCounters ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                rowCounters.forEach { (label, value) ->
                    DiagnosticValue(label, value, Modifier.weight(1f))
                }
            }
        }
        SettingsDivider()
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                "最后有效：${formatDiagnosticClock(lastParsedAt)}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "最近错误：${lastError.ifBlank { "无" }}",
                color = if (lastError.isBlank()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            "判断：${if (controller) buildControllerDiagnosisText(state) else buildDiagnosisText(state)}",
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        frameSample?.let { sample ->
            Text(
                "RX ${sample.preview}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            HudPillButton(text = "复制诊断", onClick = { onCopy(target) }, height = 30.dp)
            HudPillButton(text = "清空", onClick = onClear, outlined = true, height = 30.dp)
        }
    }
}

@Composable
private fun RuntimeLogPanel(state: AppRuntimeState, landscape: Boolean, onClearLogs: () -> Unit) {
    SettingsCard(title = "运行日志", landscape = landscape) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            HudPillButton(
                text = "清空",
                onClick = onClearLogs,
                destructive = true,
                enabled = state.logs.isNotEmpty(),
                height = 28.dp,
            )
        }
        if (state.logs.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().height(54.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "暂无提示",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = if (landscape) 180.dp else 260.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                state.logs.take(60).forEachIndexed { index, log ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            formatSettingsLogTime(log.timestamp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.width(62.dp),
                        )
                        Text(
                            log.message,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (index != state.logs.take(60).lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.withMaxAlpha(0.66f))
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateLogDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("更新日志", fontWeight = FontWeight.Black) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                APP_UPDATE_LOGS.forEachIndexed { releaseIndex, release ->
                    if (releaseIndex > 0) SettingsDivider()
                    Text(
                        "v${release.version}",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Black,
                    )
                    release.notes.forEach { note ->
                        Column(Modifier.padding(top = 3.dp)) {
                            Text(note.title, fontSize = 13.sp, fontWeight = FontWeight.Black)
                            Text(
                                note.body,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭", fontWeight = FontWeight.Black) } },
    )
}

@Composable
private fun DiagnosticValue(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private fun formatSettingsLogTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
