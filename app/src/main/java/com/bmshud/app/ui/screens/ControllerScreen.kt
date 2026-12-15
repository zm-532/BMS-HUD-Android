package com.bmshud.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.ElectricMeter
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerPhaseMode
import com.bmshud.app.model.ControllerProfile
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.formatValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

private data class ControllerMetricItem(
    val label: String,
    val value: String,
    val unit: String,
    val icon: ImageVector,
    val tint: Color,
)

@Composable
fun ControllerScreen(state: AppRuntimeState, landscape: Boolean, modifier: Modifier = Modifier) {
    val metrics = state.controllerMetrics
    val profile = state.settings.controllerProfile
    val primary = controllerLiveMetrics(profile, metrics)
    val phase = buildList {
        val derivedPeak = metrics.phaseCurrentPeakA ?: listOfNotNull(metrics.phaseCurrentA, metrics.phaseCurrentC)
            .map(::abs).maxOrNull()
        val derivedRms = metrics.phaseCurrentRmsA ?: when {
            metrics.phaseCurrentA != null && metrics.phaseCurrentC != null -> sqrt(
                (metrics.phaseCurrentA * metrics.phaseCurrentA + metrics.phaseCurrentC * metrics.phaseCurrentC) / 2,
            )
            metrics.phaseCurrentA != null -> abs(metrics.phaseCurrentA)
            metrics.phaseCurrentC != null -> abs(metrics.phaseCurrentC)
            else -> null
        }
        val derivedSingle = metrics.phaseCurrentSingleA ?: derivedPeak
        when (profile.phaseMode) {
            ControllerPhaseMode.DUAL -> {
                add(ControllerMetricItem("A 相电流", formatValue(metrics.phaseCurrentA, 1), "A", Icons.Outlined.Bolt, Amber))
                add(ControllerMetricItem("C 相电流", formatValue(metrics.phaseCurrentC, 1), "A", Icons.Outlined.Bolt, Amber))
                add(ControllerMetricItem("峰值相电流", formatValue(derivedPeak, 1), "A", Icons.Outlined.Bolt, Amber))
                add(ControllerMetricItem("RMS 相电流", formatValue(derivedRms, 1), "A", Icons.Outlined.Bolt, Amber))
            }
            ControllerPhaseMode.PEAK -> add(
                ControllerMetricItem("峰值相电流", formatValue(derivedPeak, 1), "A", Icons.Outlined.Bolt, Amber),
            )
            ControllerPhaseMode.SINGLE -> add(
                ControllerMetricItem("相电流", formatValue(derivedSingle, 1), "A", Icons.Outlined.Bolt, Amber),
            )
            ControllerPhaseMode.NONE -> Unit
        }
        if (profile == ControllerProfile.YANXIN) {
            add(ControllerMetricItem("弱磁电流", formatValue(metrics.weakeningCurrentA, 1), "A", Icons.Outlined.Bolt, Amber))
        }
    }
    val statuses = controllerStatuses(profile, metrics)
    val columns = if (landscape) 4 else 2

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxSize().padding(horizontal = if (landscape) 16.dp else 12.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (landscape) 7.dp else 5.dp),
        verticalArrangement = Arrangement.spacedBy(if (landscape) 7.dp else 5.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            ControllerOverview(
                profile = profile,
                connected = state.controllerConnection.connected && metrics.lastUpdatedAt > 0,
                updatedAt = metrics.lastUpdatedAt,
                landscape = landscape,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.20f))
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            SectionHeader(
                title = "实时电气",
                subtitle = if (profile == ControllerProfile.NONE) "请选择控制器协议" else "${profile.displayName}实时数据",
                landscape = landscape,
            )
        }
        primary.forEachIndexed { index, item ->
            item(span = {
                if (!landscape && primary.size % 2 == 1 && index == primary.lastIndex) GridItemSpan(maxLineSpan)
                else GridItemSpan(1)
            }) { ControllerMetricCard(item, landscape) }
        }
        if (phase.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                SectionHeader("相电流", phaseSummary(profile), landscape)
            }
            phase.forEachIndexed { index, item ->
                item(span = {
                    if (!landscape && phase.size % 2 == 1 && index == phase.lastIndex) GridItemSpan(maxLineSpan)
                    else GridItemSpan(1)
                }) { ControllerMetricCard(item, landscape) }
            }
        }
        if (statuses.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionHeader("运行状态", "", landscape) }
            item(span = { GridItemSpan(maxLineSpan) }) {
                StatusPanel(statuses = statuses, landscape = landscape)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            FaultPanel(
                metrics = metrics,
                connected = state.controllerConnection.connected && metrics.lastUpdatedAt > 0,
                landscape = landscape,
            )
        }
    }
}

@Composable
private fun ControllerMetricCard(item: ControllerMetricItem, landscape: Boolean) {
    HudGlassSurface(
        modifier = Modifier.fillMaxWidth().height(if (landscape) 64.dp else 56.dp),
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = if (landscape) 9.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (landscape) 8.dp else 7.dp),
        ) {
            Surface(
                modifier = Modifier.size(if (landscape) 28.dp else 30.dp),
                color = item.tint,
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        item.icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(if (landscape) 15.dp else 16.dp),
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        item.value,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.unit,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(start = 3.dp, bottom = 1.dp),
                    )
                }
                Text(
                    item.label,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = if (landscape) 11.sp else 12.sp,
                    lineHeight = if (landscape) 13.sp else 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = if (landscape) 4.dp else 3.dp),
                )
            }
        }
    }
}

@Composable
private fun ControllerOverview(
    profile: ControllerProfile,
    connected: Boolean,
    updatedAt: Long,
    landscape: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = if (landscape) 4.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "控制器",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                profile.displayName,
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = if (landscape) 16.sp else 14.sp,
                lineHeight = if (landscape) 18.sp else 16.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Surface(
                color = (if (connected) Lime else Blue).copy(alpha = 0.10f),
                contentColor = if (connected) Lime else Blue,
                border = BorderStroke(1.dp, (if (connected) Lime else Blue).copy(alpha = 0.30f)),
                shape = androidx.compose.foundation.shape.CircleShape,
            ) {
                Row(
                    modifier = Modifier.height(if (landscape) 26.dp else 22.dp).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(Modifier.size(5.dp).background(if (connected) Lime else Blue, androidx.compose.foundation.shape.CircleShape))
                    Text(
                        if (connected) "实时数据" else if (profile == ControllerProfile.NONE) "未选择协议" else "未连接",
                        fontSize = if (landscape) 11.sp else 9.sp,
                        lineHeight = if (landscape) 12.sp else 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
            Text(
                if (updatedAt > 0) "更新 ${formatClock(updatedAt)}" else "更新 --",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.sp,
                lineHeight = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String, landscape: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().height(if (landscape) 30.dp else 28.dp).padding(horizontal = 3.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            title,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = if (landscape) 16.sp else 14.sp,
            lineHeight = if (landscape) 18.sp else 16.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.weight(1f),
        )
        if (subtitle.isNotBlank()) {
            Text(
                subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = if (landscape) 11.sp else 9.sp,
                lineHeight = if (landscape) 13.sp else 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StatusPanel(statuses: List<Pair<String, String>>, landscape: Boolean) {
    val columnCount = if (landscape) 4 else 2
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (landscape) 6.dp else 5.dp)) {
        statuses.chunked(columnCount).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (landscape) 6.dp else 5.dp)) {
                rowItems.forEach { (label, value) ->
                    Surface(
                        modifier = Modifier.weight(if (!landscape && rowItems.size == 1) 2f else 1f)
                            .height(if (landscape) 40.dp else 46.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
                        shape = MaterialTheme.shapes.extraSmall,
                    ) {
                        Row(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxHeight().width(3.dp).background(Teal.copy(alpha = 0.62f)))
                            Column(
                                Modifier.fillMaxHeight().weight(1f).padding(horizontal = 7.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    value,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = if (landscape) 13.sp else 15.sp,
                                    lineHeight = if (landscape) 14.sp else 16.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    label,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = if (landscape) 10.sp else 12.sp,
                                    lineHeight = if (landscape) 11.sp else 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (landscape && rowItems.size < columnCount) {
                    repeat(columnCount - rowItems.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun FaultPanel(metrics: ControllerMetrics, connected: Boolean, landscape: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth().height(if (landscape) 44.dp else 48.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        shape = MaterialTheme.shapes.extraSmall,
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = if (landscape) 10.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "故障状态",
                color = Red,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Black,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    metrics.faultText.ifBlank { if (connected) "无故障" else "等待控制器数据" },
                    color = if (metrics.faultText.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metrics.rawFaultCode.isNotBlank()) {
                    Text(
                        metrics.rawFaultCode,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun controllerLiveMetrics(profile: ControllerProfile, metrics: ControllerMetrics): List<ControllerMetricItem> = buildList {
    val controllerTemperatureMode = profile in setOf(
        ControllerProfile.APT,
        ControllerProfile.ZHIKE,
        ControllerProfile.LANDE,
        ControllerProfile.SUNIU,
        ControllerProfile.XIAOHAO,
        ControllerProfile.METIS,
        ControllerProfile.GERUITE,
    )
    val power = metrics.powerW ?: if (metrics.busVoltageV != null && metrics.busCurrentA != null) {
        metrics.busVoltageV * metrics.busCurrentA
    } else null
    add(ControllerMetricItem("母线电压", formatValue(metrics.busVoltageV, 1), "V", Icons.Outlined.ElectricMeter, Blue))
    add(ControllerMetricItem("母线电流", formatValue(metrics.busCurrentA, 1), "A", Icons.Outlined.Bolt, Teal))
    add(ControllerMetricItem("控制器功率", formatValue(power, 0), "W", Icons.Outlined.Speed, Blue))
    add(ControllerMetricItem("电机转速", formatValue(metrics.motorRpm, 0), "rpm", Icons.Outlined.RotateRight, Violet))
    add(
        ControllerMetricItem(
            if (controllerTemperatureMode) "电控温度" else "MOS 温度",
            formatValue(
                if (controllerTemperatureMode) metrics.controllerTemperatureC else metrics.mosTemperatureC,
                0,
            ),
            "°C",
            Icons.Outlined.DeviceThermostat,
            Red,
        ),
    )
    add(ControllerMetricItem("电机温度", formatValue(metrics.motorTemperatureC, 0), "°C", Icons.Outlined.Thermostat, Red))
    when (profile) {
        ControllerProfile.DATAI, ControllerProfile.SUNIU -> add(
            ControllerMetricItem("油门开度", formatValue(metrics.throttlePercent, 1), "%", Icons.Outlined.Speed, Lime),
        )
        ControllerProfile.APT,
        ControllerProfile.AUSI,
        ControllerProfile.YUANQU,
        ControllerProfile.DUNEN,
        ControllerProfile.ZHIKE,
        ControllerProfile.LINGBO,
        ControllerProfile.LANSHI,
        ControllerProfile.YANXIN,
        ControllerProfile.METIS,
        ControllerProfile.GERUITE,
        -> add(ControllerMetricItem("油门电压", formatValue(metrics.throttleVoltageV, 2), "V", Icons.Outlined.ElectricMeter, Lime))
        else -> Unit
    }
    if (profile in setOf(ControllerProfile.AUSI, ControllerProfile.YANXIN)) {
        add(ControllerMetricItem("15V 电源", formatValue(metrics.controllerSupplyVoltageV, 2), "V", Icons.Outlined.ElectricMeter, Blue))
    }
}

private fun phaseSummary(profile: ControllerProfile): String = when (profile.phaseMode) {
    ControllerPhaseMode.DUAL -> "A / C / Peak / RMS"
    ControllerPhaseMode.PEAK -> "协议提供峰值"
    ControllerPhaseMode.SINGLE -> if (profile == ControllerProfile.YANXIN) "相电流 / 弱磁电流" else "协议提供单项"
    ControllerPhaseMode.NONE -> "协议未提供"
}

private fun controllerStatuses(profile: ControllerProfile, metrics: ControllerMetrics): List<Pair<String, String>> {
    fun flag(value: Boolean?): String = when (value) { true -> "开"; false -> "关"; null -> "--" }
    val values = mapOf(
        "gear" to ("档位" to metrics.gearText.ifBlank { "--" }),
        "speedMode" to ("速度档" to metrics.speedModeText.ifBlank { "--" }),
        "direction" to ("方向" to metrics.directionText.ifBlank { "--" }),
        "runtime" to ("运行状态" to metrics.runtimeStateText.ifBlank { "--" }),
        "motor" to ("电机使能" to flag(metrics.motorEnabled)),
        "brake" to ("刹车" to flag(metrics.braking)),
        "tcs" to ("TCS" to flag(metrics.tcsEnabled)),
        "weakening" to ("弱磁" to flag(metrics.fieldWeakening)),
        "learning" to ("自学习" to flag(metrics.selfLearning)),
        "learningProtection" to ("自学习保护" to flag(metrics.learningProtectionActive)),
        "remote" to ("远程调控" to flag(metrics.remoteControlEnabled)),
        "parked" to ("驻车" to flag(metrics.parked)),
        "pGearProtection" to ("P档保护" to flag(metrics.pGearProtectionActive)),
        "sideStand" to ("边撑" to flag(metrics.sideStandActive)),
        "theft" to ("防盗" to flag(metrics.theftProtectionEnabled)),
        "seat" to ("座垫" to flag(metrics.seatOccupied)),
        "seatBucket" to ("座桶" to flag(metrics.seatBucketActive)),
        "speedLimit" to ("限速" to flag(metrics.speedLimited)),
        "cruise" to ("巡航" to flag(metrics.cruiseEnabled)),
        "charging" to ("充电" to flag(metrics.charging)),
        "chargeProtection" to ("充电保护" to flag(metrics.chargeProtectionActive)),
        "recovery" to ("动能回收" to flag(metrics.powerRecoveryActive)),
        "hdc" to ("HDC" to flag(metrics.hdcEnabled)),
        "arb" to ("ARB" to flag(metrics.arbEnabled)),
    )
    val keys = when (profile) {
        ControllerProfile.APT -> listOf("gear", "direction", "runtime", "brake", "tcs", "learning", "theft", "sideStand", "cruise", "chargeProtection", "parked", "speedLimit")
        ControllerProfile.AUSI -> listOf("gear", "direction", "runtime", "motor", "brake", "tcs", "weakening", "learning", "sideStand", "cruise", "charging", "recovery")
        ControllerProfile.YUANQU -> listOf("gear", "direction", "motor", "brake", "weakening", "learning")
        ControllerProfile.DUNEN -> listOf("gear", "speedMode", "direction", "runtime", "brake", "cruise", "theft", "seatBucket", "sideStand", "charging")
        ControllerProfile.ZHIKE -> listOf("gear", "direction", "runtime", "brake", "tcs", "learning", "theft", "sideStand", "cruise", "parked", "pGearProtection", "recovery")
        ControllerProfile.LINGBO -> listOf("gear", "direction", "runtime", "brake", "weakening", "cruise", "sideStand", "charging", "recovery")
        ControllerProfile.LANDE -> listOf("gear", "direction", "runtime", "brake", "remote", "parked", "sideStand", "theft")
        ControllerProfile.LANSHI -> listOf("direction", "brake", "theft", "sideStand", "seat")
        ControllerProfile.DATAI -> listOf("gear", "direction", "runtime", "motor", "brake", "tcs", "parked", "theft", "sideStand", "seat", "cruise", "charging", "recovery", "hdc")
        ControllerProfile.YANXIN -> listOf("gear", "direction", "runtime", "motor", "brake", "tcs", "weakening", "learning", "theft", "sideStand", "seat", "speedLimit", "cruise", "charging", "recovery", "hdc")
        ControllerProfile.SUNIU -> listOf("gear", "direction", "runtime", "motor", "pGearProtection", "brake", "tcs", "learningProtection", "theft", "sideStand", "seat", "cruise", "chargeProtection", "recovery")
        ControllerProfile.XIAOHAO -> listOf("gear", "direction", "runtime", "brake", "tcs", "parked", "sideStand", "theft", "speedLimit", "cruise", "chargeProtection", "hdc", "arb")
        ControllerProfile.METIS -> listOf("gear", "brake", "tcs")
        ControllerProfile.GERUITE -> listOf("gear", "direction", "runtime", "motor", "brake", "tcs", "weakening", "parked", "pGearProtection", "sideStand", "theft", "seatBucket", "speedLimit", "cruise", "hdc")
        ControllerProfile.JINGHUI -> listOf("direction", "runtime", "motor", "brake", "cruise", "theft")
        ControllerProfile.NONE -> emptyList()
    }
    return keys.mapNotNull(values::get)
}

private fun formatClock(timestamp: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp))

private val Blue = Color(0xFF4AA3FF)
private val Teal = Color(0xFF42D1C8)
private val Lime = Color(0xFF4CD475)
private val Red = Color(0xFFEF6677)
private val Violet = Color(0xFF9A63F5)
private val Amber = Color(0xFFFFB33C)
