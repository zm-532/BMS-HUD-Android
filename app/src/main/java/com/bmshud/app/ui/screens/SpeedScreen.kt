package com.bmshud.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.ui.components.MetricCard
import com.bmshud.app.ui.components.MetricItem
import com.bmshud.app.ui.components.SpeedGauge
import com.bmshud.app.ui.formatDuration
import com.bmshud.app.ui.formatValue

/**
 * GPS 测速主页面。
 *
 * 横屏沿用仪表在左、统计在右的车机布局；竖屏则按仪表、操作、车辆名称、
 * 六张统计卡的顺序排列。这里只负责界面排版，不参与测速、计时或历史保存逻辑。
 */
@Composable
fun SpeedScreen(
    state: AppRuntimeState,
    landscape: Boolean,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onOpenHistory: () -> Unit,
    onVehicleNameChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val speed = state.speedTest
    val primary = MaterialTheme.colorScheme.primary
    val cards = listOf(
        MetricItem("极速", formatValue(speed.maxSpeedKmh, 1), "km/h", primary),
        MetricItem("均速", formatValue(speed.averageSpeedKmh, 1), "km/h", primary),
        MetricItem("里程", formatValue(speed.distanceKm, 2), "km", primary),
        MetricItem("耗能", if (speed.energyWh == 0.0) "0" else formatValue(speed.energyWh, 2), "Wh", primary),
        MetricItem("精度", speed.accuracyM?.let { "±${formatValue(it, 0)}" } ?: "--", "m", primary),
        MetricItem("海拔", formatValue(speed.altitudeM, 0), "m", primary),
    )
    val vehicleName = state.settings.vehicleName.ifBlank { "车辆名称" }
    var showVehicleNameDialog by rememberSaveable { mutableStateOf(false) }
    var vehicleNameDraft by rememberSaveable(vehicleName) { mutableStateOf(vehicleName) }
    val editVehicleName = {
        vehicleNameDraft = vehicleName
        showVehicleNameDialog = true
    }

    if (landscape) {
        LandscapeSpeedLayout(
            speedKmh = speed.currentSpeedKmh,
            elapsedMs = speed.elapsedMs,
            running = speed.running,
            vehicleName = vehicleName,
            cards = cards,
            onToggle = onToggle,
            onReset = onReset,
            onOpenHistory = onOpenHistory,
            onEditVehicleName = editVehicleName,
            modifier = modifier,
        )
    } else {
        PortraitSpeedLayout(
            speedKmh = speed.currentSpeedKmh,
            elapsedMs = speed.elapsedMs,
            running = speed.running,
            vehicleName = vehicleName,
            cards = cards,
            onToggle = onToggle,
            onReset = onReset,
            onOpenHistory = onOpenHistory,
            onEditVehicleName = editVehicleName,
            modifier = modifier,
        )
    }

    if (showVehicleNameDialog) {
        VehicleNameDialog(
            value = vehicleNameDraft,
            onValueChange = { vehicleNameDraft = it.take(20) },
            onDismiss = { showVehicleNameDialog = false },
            onConfirm = {
                onVehicleNameChange(vehicleNameDraft.trim().ifBlank { "车辆名称" })
                showVehicleNameDialog = false
            },
        )
    }
}

@Composable
private fun LandscapeSpeedLayout(
    speedKmh: Double,
    elapsedMs: Long,
    running: Boolean,
    vehicleName: String,
    cards: List<MetricItem>,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onOpenHistory: () -> Unit,
    onEditVehicleName: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(
            modifier = Modifier.weight(0.44f).fillMaxHeight(),
            contentAlignment = Alignment.Center,
        ) {
            // 小程序横屏测速 Canvas 为 285 x 202，短屏时保持相同比例缩放。
            val gaugeHeight = minOf(202.dp, (maxHeight - 76.dp).coerceAtLeast(132.dp))
            val gaugeWidth = minOf(285.dp, maxWidth, gaugeHeight * (285f / 202f))
            SpeedDial(
                speedKmh = speedKmh,
                elapsedMs = elapsedMs,
                running = running,
                compact = true,
                gaugeWidth = gaugeWidth,
                gaugeHeight = gaugeHeight,
                onToggle = onToggle,
                onReset = onReset,
                onOpenHistory = onOpenHistory,
                modifier = Modifier.width(gaugeWidth),
            )
        }

        Column(
            modifier = Modifier.weight(0.56f).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            SpeedVehicleName(vehicleName, compact = true, onClick = onEditVehicleName)
            Spacer(Modifier.height(12.dp))
            SpeedMetricGrid(
                cards = cards,
                columns = 3,
                cardHeight = 72.dp,
                horizontalGap = 10.dp,
                verticalGap = 10.dp,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PortraitSpeedLayout(
    speedKmh: Double,
    elapsedMs: Long,
    running: Boolean,
    vehicleName: String,
    cards: List<MetricItem>,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onOpenHistory: () -> Unit,
    onEditVehicleName: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val shortScreen = maxHeight < 560.dp
        val longScreen = maxHeight >= 720.dp
        val pageTop = if (shortScreen) 15.dp else 30.dp
        // 小程序竖屏为 520rpx x 330rpx，即约占屏宽 69.3%，不再横向铺满。
        val gaugeWidth = minOf(maxWidth * (520f / 750f), 320.dp)
        val gaugeHeight = gaugeWidth * (if (shortScreen) 285f / 520f else 330f / 520f)
        val cardHeight = when {
            shortScreen -> 48.dp
            longScreen -> 72.dp
            else -> 60.dp
        }
        val cardGap = if (longScreen) 10.dp else 7.dp
        val dialGap = if (shortScreen) 12.dp else 24.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 15.dp, top = pageTop, end = 15.dp, bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SpeedDial(
                speedKmh = speedKmh,
                elapsedMs = elapsedMs,
                running = running,
                compact = false,
                gaugeWidth = gaugeWidth,
                gaugeHeight = gaugeHeight,
                onToggle = onToggle,
                onReset = onReset,
                onOpenHistory = onOpenHistory,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(dialGap))
            SpeedVehicleName(vehicleName, compact = false, onClick = onEditVehicleName)
            Spacer(Modifier.height(cardGap))
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.TopCenter,
            ) {
                SpeedMetricGrid(
                    cards = cards,
                    columns = 2,
                    cardHeight = cardHeight,
                    horizontalGap = cardGap,
                    verticalGap = cardGap,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** 仪表、骑行计时和测速控制按钮作为一个不可拆分的视觉组。 */
@Composable
private fun SpeedDial(
    speedKmh: Double,
    elapsedMs: Long,
    running: Boolean,
    compact: Boolean,
    gaugeWidth: Dp,
    gaugeHeight: Dp,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SpeedGauge(speedKmh, Modifier.width(gaugeWidth).height(gaugeHeight))
        Text(
            text = formatDuration(elapsedMs),
            color = MaterialTheme.colorScheme.primary,
            fontSize = if (compact) 24.sp else 28.sp,
            lineHeight = if (compact) 27.sp else 31.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(top = if (compact) 0.dp else 2.dp),
        )
        SpeedControls(
            running = running,
            compact = compact,
            onReset = onReset,
            onToggle = onToggle,
            onOpenHistory = onOpenHistory,
        )
    }
}

/** 车辆名称使用纯文字标题，避免占据统计区的一整条大圆角框。 */
@Composable
private fun SpeedVehicleName(name: String, compact: Boolean, onClick: () -> Unit) {
    Text(
        text = name,
        color = MaterialTheme.colorScheme.primary,
        fontSize = if (compact) 16.sp else 17.sp,
        lineHeight = if (compact) 19.sp else 20.sp,
        fontWeight = FontWeight.Black,
        maxLines = 1,
        textAlign = TextAlign.Center,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}

/** 车辆名称与小程序一致，从测速页标题处点击后编辑，不占用设置页。 */
@Composable
private fun VehicleNameDialog(
    value: String,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("车辆名称", fontWeight = FontWeight.Black) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                label = { Text("爱车昵称") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("保存", fontWeight = FontWeight.Black) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", fontWeight = FontWeight.Black) }
        },
    )
}

@Composable
private fun SpeedControls(
    running: Boolean,
    compact: Boolean,
    onReset: () -> Unit,
    onToggle: () -> Unit,
    onOpenHistory: () -> Unit,
) {
    val startSize = if (compact) 40.dp else 46.dp
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = if (compact) 3.dp else 5.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpeedSideButton("重置", compact, onReset)
        Surface(
            modifier = Modifier.size(startSize).clickable(onClick = onToggle),
            color = if (running) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            contentColor = if (running) Color.White else MaterialTheme.colorScheme.onPrimary,
            shape = CircleShape,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (running) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                    contentDescription = if (running) "停止测速" else "开始测速",
                    modifier = Modifier.size(if (compact) 22.dp else 25.dp),
                )
            }
        }
        SpeedSideButton("历史", compact, onOpenHistory)
    }
}

@Composable
private fun SpeedSideButton(text: String, compact: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .height(if (compact) 28.dp else 32.dp)
            .widthIn(min = if (compact) 60.dp else 70.dp)
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = CircleShape,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text, fontSize = if (compact) 12.sp else 13.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

/** 六项统计数量固定，用普通 Row/Column 网格替代 LazyGrid，减少页面重组开销。 */
@Composable
private fun SpeedMetricGrid(
    cards: List<MetricItem>,
    columns: Int,
    cardHeight: Dp,
    horizontalGap: Dp,
    verticalGap: Dp,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(verticalGap),
    ) {
        cards.chunked(columns).forEach { rowCards ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(horizontalGap),
            ) {
                rowCards.forEach { item ->
                    MetricCard(
                        item = item,
                        modifier = Modifier.weight(1f).height(cardHeight),
                        centered = true,
                    )
                }
                repeat(columns - rowCards.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
