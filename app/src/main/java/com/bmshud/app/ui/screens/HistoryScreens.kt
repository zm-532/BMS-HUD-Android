package com.bmshud.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.SpeedRecord
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.components.MetricItem
import com.bmshud.app.ui.components.TrackPlot
import com.bmshud.app.ui.formatDate
import com.bmshud.app.ui.formatDuration
import com.bmshud.app.ui.formatValue
import com.bmshud.app.ui.hudSolidSurface
import com.bmshud.app.ui.withMaxAlpha

@Composable
fun RideHistoryScreen(
    records: List<RideRecord>,
    landscape: Boolean,
    listState: LazyListState,
    onBack: () -> Unit,
    onOpenTrack: (RideRecord) -> Unit,
    onOpenTelemetry: (RideRecord) -> Unit,
    onDelete: (Int) -> Unit,
    onClear: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDelete by remember { mutableStateOf<Int?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        HistoryHeader(
            title = "骑行历史",
            onBack = onBack,
            onImport = onImport,
            onExport = onExport,
            onClear = { confirmClear = true },
            clearEnabled = records.isNotEmpty(),
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(horizontal = if (landscape) 16.dp else 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (records.isEmpty()) item { EmptyHistory("暂无骑行记录") }
            itemsIndexed(records) { index, record ->
                RideHistoryCard(
                    record = record,
                    landscape = landscape,
                    onOpenTrack = { onOpenTrack(record) },
                    onOpenTelemetry = { onOpenTelemetry(record) },
                    onDelete = { pendingDelete = index },
                )
            }
        }
    }
    pendingDelete?.let { index ->
        ConfirmDeleteDialog(
            title = "删除这条骑行记录？",
            onDismiss = { pendingDelete = null },
            onConfirm = {
                onDelete(index)
                pendingDelete = null
            },
        )
    }
    if (confirmClear) {
        ConfirmDeleteDialog(
            title = "清除全部骑行记录？",
            onDismiss = { confirmClear = false },
            onConfirm = {
                onClear()
                confirmClear = false
            },
        )
    }
}

@Composable
private fun RideHistoryCard(
    record: RideRecord,
    landscape: Boolean,
    onOpenTrack: () -> Unit,
    onOpenTelemetry: () -> Unit,
    onDelete: () -> Unit,
) {
    HudGlassSurface(
        shape = MaterialTheme.shapes.small,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    formatDate(record.startTime),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = if (landscape) 14.sp else 13.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    formatDuration(record.ridingDurationMs),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = if (landscape) 15.sp else 14.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "${if (record.track.size >= 2) "有轨迹" else "无轨迹"} · " +
                        if (record.telemetry.size >= 2) "有曲线" else "无曲线",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (record.track.size >= 2) {
                    SmallActionPill("查看轨迹", 72.dp, onOpenTrack)
                }
                SmallActionPill("数据曲线", 68.dp, onOpenTelemetry)
                SmallActionPill("删除", 50.dp, onDelete, destructive = true)
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 9.dp),
            )
            HistoryMetrics(
                metrics = rideMetrics(record),
                columns = if (landscape) 6 else 2,
                modifier = Modifier.padding(top = 9.dp),
            )
        }
    }
}

@Composable
fun RideDetailScreen(
    record: RideRecord,
    onBack: () -> Unit,
    landscape: Boolean,
    currentLatitude: Double? = null,
    currentLongitude: Double? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        HistoryHeader("历史轨迹", onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(horizontal = if (landscape) 16.dp else 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                // 竖屏地图按内容区高度自适应，接近小程序的视觉比例；横屏保持原布局。
                val mapModifier = if (landscape) {
                    Modifier.fillMaxWidth().height(190.dp)
                } else {
                    Modifier.fillMaxWidth().fillParentMaxHeight(0.68f)
                }
                HudGlassSurface(
                    modifier = mapModifier,
                    shape = MaterialTheme.shapes.small,
                ) {
                    TrackPlot(
                        points = record.track,
                        modifier = Modifier.fillMaxSize(),
                        currentLatitude = currentLatitude,
                        currentLongitude = currentLongitude,
                        focusCurrentPositionInitially = true,
                        recordedMaxSpeedKmh = record.maxSpeedKmh,
                    )
                }
            }
            item {
                HudGlassSurface(
                    shape = MaterialTheme.shapes.small,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(43.dp).padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(formatDate(record.startTime), fontSize = 14.sp, fontWeight = FontWeight.Black)
                        Text(
                            formatDuration(record.ridingDurationMs),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                }
            }
            item {
                HudGlassSurface(
                    shape = MaterialTheme.shapes.small,
                ) {
                    HistoryMetrics(
                        metrics = rideMetrics(record),
                        columns = if (landscape) 6 else 2,
                        italicValues = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SpeedHistoryScreen(
    records: List<SpeedRecord>,
    landscape: Boolean,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        HistoryHeader(
            title = "历史测速",
            onBack = onBack,
            onImport = onImport,
            onExport = onExport,
            onClear = { confirmClear = true },
            clearEnabled = records.isNotEmpty(),
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(horizontal = if (landscape) 16.dp else 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (records.isEmpty()) item { EmptyHistory("暂无测速记录") }
            itemsIndexed(records) { _, record ->
                HudGlassSurface(
                    shape = MaterialTheme.shapes.small,
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    record.name,
                                    fontSize = 15.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    formatDate(record.startTime),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                            Text(
                                formatDuration(record.elapsedMs),
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black,
                            )
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(top = 9.dp),
                        )
                        HistoryMetrics(
                            metrics = speedMetrics(record),
                            columns = if (landscape) 6 else 2,
                            modifier = Modifier.padding(top = 9.dp),
                        )
                    }
                }
            }
        }
    }
    if (confirmClear) {
        ConfirmDeleteDialog(
            title = "清除全部测速记录？",
            onDismiss = { confirmClear = false },
            onConfirm = {
                onClear()
                confirmClear = false
            },
        )
    }
}

private fun rideMetrics(record: RideRecord): List<MetricItem> = listOf(
    MetricItem("里程", formatValue(record.distanceKm, 2), "km"),
    MetricItem("最高速度", formatValue(record.maxSpeedKmh, 1), "km/h"),
    MetricItem("平均速度", formatValue(record.averageSpeedKmh, 1), "km/h"),
    MetricItem("最大功率", formatValue(record.maxPowerW, 0), "W"),
    MetricItem("平均功率", formatValue(record.averagePowerW, 0), "W"),
    MetricItem(if (record.energyIncomplete) "耗电（有缺失）" else "消耗电量", formatValue(record.consumedWh, 2), "Wh"),
)

private fun speedMetrics(record: SpeedRecord): List<MetricItem> = listOf(
    MetricItem("极速", formatValue(record.maxSpeedKmh, 1), "km/h"),
    MetricItem("均速", formatValue(record.averageSpeedKmh, 1), "km/h"),
    MetricItem("里程", formatValue(record.distanceKm, 2), "km"),
    MetricItem("耗能", formatValue(record.energyWh, 2), "Wh"),
    MetricItem("精度", record.accuracyM?.let { "±${formatValue(it, 0)}" } ?: "--", "m"),
    MetricItem("海拔", formatValue(record.altitudeM, 0), "m"),
)

@Composable
private fun HistoryMetrics(
    metrics: List<MetricItem>,
    columns: Int,
    modifier: Modifier = Modifier,
    italicValues: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (columns == 2) 10.dp else 5.dp)) {
        metrics.chunked(columns).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowItems.forEach { item ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            item.label,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = if (columns == 2) 12.sp else 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                        )
                        Text(
                            "${item.value} ${item.unit}".trim(),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = if (columns == 2) 14.sp else 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Black,
                            fontStyle = if (italicValues) FontStyle.Italic else FontStyle.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(columns - rowItems.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun HistoryHeader(
    title: String,
    onBack: () -> Unit,
    onImport: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    clearEnabled: Boolean = true,
) {
    Box(
        modifier = Modifier.fillMaxWidth().height(49.dp).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SmallActionPill("返回", 54.dp, onBack, filled = true)
            if (onImport != null && onExport != null && onClear != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    SmallActionPill("导入", 34.dp, onImport, outlined = true)
                    SmallActionPill("导出", 34.dp, onExport, outlined = true)
                    SmallActionPill("清除所有", 54.dp, onClear, destructive = true, enabled = clearEnabled)
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
}

@Composable
private fun SmallActionPill(
    text: String,
    width: Dp,
    onClick: () -> Unit,
    filled: Boolean = false,
    outlined: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (destructive) colors.error else colors.primary
    val background = when {
        !enabled -> colors.surfaceVariant.withMaxAlpha(0.45f)
        filled -> accent
        else -> accent.copy(alpha = 0.09f)
    }
    val foreground = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.55f)
        filled -> colors.onPrimary
        else -> accent
    }
    Surface(
        modifier = Modifier.width(width).height(27.dp).clickable(enabled = enabled, onClick = onClick),
        color = background,
        contentColor = foreground,
        border = if (filled) null else BorderStroke(1.dp, accent.copy(alpha = if (outlined || destructive) 0.38f else 0.22f)),
        shape = CircleShape,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text, color = foreground, fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Black, maxLines = 1)
        }
    }
}

@Composable
private fun EmptyHistory(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 42.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ConfirmDeleteDialog(title: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.hudSolidSurface,
        shape = MaterialTheme.shapes.large,
        title = { Text(title, fontWeight = FontWeight.Black) },
        text = { Text("删除后无法恢复。", color = MaterialTheme.colorScheme.onSurfaceVariant) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Black) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", fontWeight = FontWeight.Black) } },
    )
}
