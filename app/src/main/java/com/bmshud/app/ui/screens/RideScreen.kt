package com.bmshud.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.rememberNestedScrollInteropConnection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.components.MetricItem
import com.bmshud.app.ui.components.TrackPlot
import com.bmshud.app.ui.formatDuration
import com.bmshud.app.ui.formatValue

@Composable
fun RideScreen(
    state: AppRuntimeState,
    landscape: Boolean,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ride = state.ride
    val energy = ride.energy
    val incomplete = if (ride.energyIncomplete) "·缺失" else ""
    val metrics = listOf(
        MetricItem("骑行里程", formatValue(ride.distanceKm, 2), "km"),
        MetricItem("净消耗$incomplete", formatValue(energy?.netAh, 3), "Ah"),
        MetricItem("BMS 差值", formatValue(ride.capacity?.netAh, 3), "Ah"),
        MetricItem("最高速度", formatValue(ride.maxSpeedKmh, 1), "km/h"),
        MetricItem("平均速度", formatValue(ride.averageSpeedKmh, 1), "km/h"),
        MetricItem("净电量$incomplete", formatValue(energy?.netWh, 2), "Wh"),
        MetricItem("最大功率", formatValue(ride.maxPowerW, 0), "W"),
        MetricItem("平均功率", formatValue(ride.averagePowerW, 0), "W"),
        MetricItem("放电量$incomplete", formatValue(energy?.dischargedWh, 2), "Wh"),
    )
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val pageScrollState = rememberScrollState()
        val nestedScrollInteropConnection = rememberNestedScrollInteropConnection()
        val shortScreen = !landscape && maxHeight < 540.dp
        val longScreen = !landscape && maxHeight >= 720.dp
        val trackHeight = when {
            landscape -> 178.dp
            shortScreen -> 185.dp
            longScreen -> 255.dp
            else -> 229.dp
        }
        val sectionGap = if (landscape) 8.dp else 9.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                // 与小程序 ride-stage 一致：横屏由整页负责纵向滚动。
                .then(
                    if (landscape) {
                        Modifier
                            .nestedScroll(nestedScrollInteropConnection)
                            .verticalScroll(pageScrollState)
                    } else {
                        Modifier
                    },
                )
                .padding(
                    start = if (landscape) 26.dp else 5.dp,
                    top = if (landscape) 5.dp else 0.dp,
                    end = if (landscape) 26.dp else 5.dp,
                    bottom = if (landscape) 16.dp else 11.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(sectionGap),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().height(if (landscape) 46.dp else 47.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(if (landscape) 10.dp else 8.dp).background(
                            if (ride.isRiding) Color(0xFF4CD475) else Color(0xFF6B706D),
                            CircleShape,
                        ),
                    )
                    Text(
                        "骑行统计",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = if (landscape) 24.sp else 18.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(start = if (landscape) 10.dp else 6.dp),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (ride.isRiding) "骑行中" else "等待骑行",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = if (landscape) 14.sp else 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Surface(
                        modifier = Modifier.padding(start = if (landscape) 14.dp else 7.dp)
                            .height(if (landscape) 28.dp else 27.dp)
                            .clickable(onClick = onOpenHistory),
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = CircleShape,
                    ) {
                        Box(
                            Modifier.padding(horizontal = if (landscape) 16.dp else 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("历史", fontSize = if (landscape) 14.sp else 12.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
            }
            HudGlassSurface(
                modifier = Modifier.fillMaxWidth().height(trackHeight),
                shape = MaterialTheme.shapes.small,
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(if (landscape) 34.dp else 29.dp)
                            .padding(horizontal = if (landscape) 13.dp else 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("骑行轨迹", fontSize = if (landscape) 14.sp else 14.sp, fontWeight = FontWeight.Black)
                        Text(
                            if (ride.isRiding) "正在记录" else if (state.activeTrack.size >= 2) "最近一次轨迹" else "等待有效轨迹",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = if (landscape) 12.sp else 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TrackPlot(
                        points = state.activeTrack,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        currentLatitude = state.gps.latitude,
                        currentLongitude = state.gps.longitude,
                        recordedMaxSpeedKmh = ride.maxSpeedKmh,
                    )
                }
            }
            RideMetricGrid(
                duration = formatDuration(ride.ridingDurationMs),
                metrics = metrics,
                columns = if (landscape) 4 else 3,
                portrait = !landscape,
                userScrollEnabled = !landscape,
                modifier = if (landscape) {
                    Modifier.fillMaxWidth().height(283.dp)
                } else {
                    Modifier.fillMaxWidth().weight(1f)
                },
            )
        }
    }
}

@Composable
private fun RideMetricGrid(
    duration: String,
    metrics: List<MetricItem>,
    columns: Int,
    portrait: Boolean,
    userScrollEnabled: Boolean,
    modifier: Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val rows = if (portrait) 4 else 3
        val gap = if (portrait) 6.dp else 12.dp
        val minimumCardHeight = if (portrait) 66.dp else 84.dp
        val cardHeight = ((maxHeight - gap * (rows - 1) - 7.dp) / rows).coerceAtLeast(minimumCardHeight)

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = userScrollEnabled,
            contentPadding = PaddingValues(bottom = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            item(span = { GridItemSpan(3) }) {
                RideStatCard(
                    label = "骑行时间",
                    value = duration,
                    unit = "",
                    large = true,
                    portrait = portrait,
                    modifier = Modifier.height(cardHeight),
                )
            }
            items(metrics) { item ->
                RideStatCard(
                    label = item.label,
                    value = item.value,
                    unit = item.unit,
                    portrait = portrait,
                    modifier = Modifier.height(cardHeight),
                )
            }
        }
    }
}

@Composable
private fun RideStatCard(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    portrait: Boolean = false,
) {
    HudGlassSurface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
    ) {
        Box(Modifier.fillMaxSize().padding(if (portrait) 8.dp else 12.dp)) {
            Text(
                label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.TopStart),
            )
            if (portrait) {
                Text(
                    value,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = if (large) 42.sp else if (value.length >= 6) 21.sp else 25.sp,
                    lineHeight = if (large) 44.sp else 27.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center),
                )
                if (unit.isNotBlank()) {
                    Text(
                        unit,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            } else {
                Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.Bottom) {
                    Text(
                        value,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = if (large) 34.sp else if (value.length >= 6) 23.sp else 28.sp,
                        lineHeight = if (large) 36.sp else 32.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (unit.isNotBlank()) {
                        Text(
                            unit,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(start = 5.dp, bottom = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
