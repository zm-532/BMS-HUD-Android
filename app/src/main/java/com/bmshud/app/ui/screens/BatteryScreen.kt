package com.bmshud.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.R
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.formatValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class BatteryMetricItem(
    val label: String,
    val value: String,
    val unit: String,
    val tint: Color,
    val icon: ImageVector? = null,
    val iconRes: Int? = null,
)

@Composable
fun BatteryScreen(state: AppRuntimeState, landscape: Boolean, modifier: Modifier = Modifier) {
    val metrics = state.metrics
    val cells = metrics.cells.filter { it.isFinite() && it > 0.0 }.take(64)
    val high = cells.maxOrNull() ?: metrics.highCellV
    val low = cells.minOrNull() ?: metrics.lowCellV
    val average = cells.takeIf { it.isNotEmpty() }?.average() ?: metrics.averageCellV
    val delta = if (high != null && low != null) high - low else metrics.deltaV
    val deltaInVolts = state.settings.deltaUnit == "v"
    val totalCapacity = metrics.nominalCapacityAh ?: metrics.capacityAh
    val remaining = metrics.remainingAh ?: if (totalCapacity != null && metrics.soc != null) {
        totalCapacity * metrics.soc / 100.0
    } else null
    val summary = listOf(
        BatteryMetricItem("总容量", formatValue(totalCapacity, 2), "Ah", Blue, icon = Icons.Outlined.BatteryChargingFull),
        BatteryMetricItem("剩余容量", formatValue(remaining, 2), "Ah", Teal, icon = Icons.Outlined.BatteryChargingFull),
        BatteryMetricItem("SOC", formatValue(metrics.soc, 0), "%", Blue, icon = Icons.Outlined.BatteryChargingFull),
        BatteryMetricItem("电池功率", formatValue(metrics.powerW, 0), "W", Violet, iconRes = R.drawable.metric_power),
        BatteryMetricItem("电池电压", formatValue(metrics.voltageV, 2), "V", Blue, iconRes = R.drawable.metric_voltage),
        BatteryMetricItem("电池电流", formatValue(metrics.currentA, 2), "A", Teal, iconRes = R.drawable.metric_current),
        BatteryMetricItem("电芯压差", formatValue(if (deltaInVolts) delta else delta?.times(1000), if (deltaInVolts) 3 else 0), if (deltaInVolts) "V" else "mV", Violet, iconRes = R.drawable.metric_delta),
        BatteryMetricItem("电池温度", formatValue(metrics.temperatureC, 0), "°C", Red, iconRes = R.drawable.metric_temperature),
        BatteryMetricItem("均衡温度", formatValue(metrics.balanceTemperatureC, 0), "°C", Lime, iconRes = R.drawable.metric_balance),
        BatteryMetricItem("最高单体", formatValue(high, 3), "V", Red, iconRes = R.drawable.metric_high_cell),
        BatteryMetricItem("最低单体", formatValue(low, 3), "V", Amber, iconRes = R.drawable.metric_low_cell),
        BatteryMetricItem("平均单体", formatValue(average, 3), "V", Lime, iconRes = R.drawable.metric_average_cell),
    )
    val columns = if (landscape) 12 else 6
    val capacityText = "${formatValue(remaining, 2)} AH / ${formatValue(totalCapacity, 2)} AH"
    val cellSummary = if (cells.isEmpty()) {
        "等待电芯数据"
    } else if (state.settings.deltaUnit == "v") {
        "${cells.size} 串 · 压差 ${formatValue(delta, 3)} V"
    } else {
        "${cells.size} 串 · 压差 ${formatValue(delta?.times(1000), 0)} mV"
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxSize().padding(horizontal = if (landscape) 16.dp else 12.dp),
        contentPadding = PaddingValues(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (landscape) 7.dp else 5.dp),
        verticalArrangement = Arrangement.spacedBy(if (landscape) 7.dp else 5.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            BatteryOverview(
                profileName = state.settings.profile.displayName,
                updatedAt = state.connection.lastDataAt,
                connected = state.connection.connected && state.connection.lastDataAt > 0,
                landscape = landscape,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.20f))
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            BatterySectionHeader("电池数据", capacityText, landscape)
        }
        summary.forEach { metric ->
            item(span = { GridItemSpan(3) }) { BatteryMetricCard(metric, landscape) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            BatterySectionHeader("电芯电压", cellSummary, landscape, divided = true)
        }
        if (cells.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    Modifier.fillMaxWidth().height(if (landscape) 76.dp else 100.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "连接电池后显示各串电压",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        } else {
            itemsIndexed(cells, span = { _, _ -> GridItemSpan(2) }) { index, value ->
                BatteryCellCard(index + 1, value, value == high, value == low, landscape)
            }
        }
    }
}

@Composable
private fun BatteryOverview(profileName: String, updatedAt: Long, connected: Boolean, landscape: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = if (landscape) 4.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "BMS 协议",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                profileName,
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
                        if (connected) "实时数据" else "未连接",
                        fontSize = if (landscape) 11.sp else 9.sp,
                        lineHeight = if (landscape) 12.sp else 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
            Text(
                if (updatedAt > 0) "更新 ${formatBatteryClock(updatedAt)}" else "更新 --",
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
private fun BatterySectionHeader(title: String, subtitle: String, landscape: Boolean, divided: Boolean = false) {
    Column(Modifier.fillMaxWidth()) {
        if (divided) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.20f))
        }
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
private fun BatteryMetricCard(item: BatteryMetricItem, landscape: Boolean) {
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
                    when {
                        item.icon != null -> Icon(
                            item.icon,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(if (landscape) 15.dp else 16.dp),
                        )
                        item.iconRes != null -> Image(
                            painter = painterResource(item.iconRes),
                            contentDescription = null,
                            modifier = Modifier.size(if (landscape) 15.dp else 16.dp),
                        )
                    }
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
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = if (landscape) 4.dp else 3.dp),
                )
            }
        }
    }
}

@Composable
private fun BatteryCellCard(index: Int, value: Double, high: Boolean, low: Boolean, landscape: Boolean) {
    val accent = when {
        high -> Red
        low -> Lime
        else -> MaterialTheme.colorScheme.outline
    }
    HudGlassSurface(
        modifier = Modifier.fillMaxWidth().height(if (landscape) 56.dp else 52.dp),
        border = BorderStroke(1.dp, accent),
        shape = MaterialTheme.shapes.small,
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                "#$index",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.TopStart),
            )
            Text(
                "${formatValue(value, 3)} V",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = if (landscape) 17.sp else 19.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.End,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

private fun formatBatteryClock(timestamp: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp))

private val Blue = Color(0xFF4AA3FF)
private val Teal = Color(0xFF42D1C8)
private val Lime = Color(0xFF4CD475)
private val Red = Color(0xFFEF6677)
private val Violet = Color(0xFF9A63F5)
private val Amber = Color(0xFFFFB33C)
