package com.bmshud.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.R
import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.model.ConnectionPhase
import com.bmshud.app.model.LastBatteryCapacity
import com.bmshud.app.ui.components.AnimatedPet
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.components.MetricCard
import com.bmshud.app.ui.components.MetricItem
import com.bmshud.app.ui.components.PowerGauge
import com.bmshud.app.ui.formatValue
import com.bmshud.app.ui.formatDate

internal fun AppRuntimeState.offlineCapacity(now: Long): LastBatteryCapacity? {
    val reading = lastBatteryCapacity ?: return null
    val address = settings.lastDeviceAddress
    if (address.isBlank() || (connection.deviceAddress.isNotBlank() && !connection.deviceAddress.equals(address, true))) return null
    val live = serviceRunning && connection.phase == ConnectionPhase.CONNECTED && connection.connected &&
        metrics.remainingAh != null && now - reading.receivedAt in 0..5_000L
    return reading.takeUnless { live }
}

@Composable
fun DashboardScreen(state: AppRuntimeState, landscape: Boolean, modifier: Modifier = Modifier) {
    val lastCapacity = state.offlineCapacity(System.currentTimeMillis())
    val metrics = if (state.connection.stale) state.metrics.copy(powerW = null, soc = null, capacityAh = null,
        nominalCapacityAh = null, remainingAh = null) else state.metrics
    val settings = state.settings
    val capacity = metrics.nominalCapacityAh ?: metrics.capacityAh
    val remaining = metrics.remainingAh ?: if (capacity != null && metrics.soc != null) capacity * metrics.soc / 100 else null
    val capacityText = if (lastCapacity != null) state.settings.lastDeviceName.ifBlank { "BMS" }
        else "${formatValue(remaining, 2)} AH / ${formatValue(capacity, 2)} AH"
    val delta = metrics.deltaV
    val deltaItem = if (settings.deltaUnit == "v") {
        MetricItem("压差", formatValue(delta, 3), "V", Violet, "Δ", R.drawable.metric_delta)
    } else {
        MetricItem("压差", formatValue(delta?.times(1000), 0), "mV", Violet, "Δ", R.drawable.metric_delta)
    }
    val coefficientRange = if (remaining != null && settings.rangeCoefficientKmPerAh != null) {
        remaining * settings.rangeCoefficientKmPerAh
    } else null
    // 有足够真实骑行样本后优先显示动态续航，刚连接或数据不足时继续沿用固定系数。
    val range = if (state.connection.stale) null else state.rangeEstimate.dynamicRangeKm?.takeIf { it.isFinite() && it >= 0 } ?: coefficientRange
    val metricMap = dashboardMetricMap(state, deltaItem)
    val selectedCards = settings.dashboardMetricKeys.mapNotNull(metricMap::get).take(9)
    val cards = if (selectedCards.isNotEmpty()) selectedCards else listOfNotNull(
        metricMap["batteryVoltage"],
        metricMap["batteryCurrent"],
        metricMap["batteryPower"],
        metricMap["cellDelta"],
        metricMap["batteryTemperature"],
        metricMap["balanceTemperature"],
        metricMap["highCell"],
        metricMap["lowCell"],
        metricMap["averageCell"],
    )
    // 里程是竖屏固定补充项，不占用户可配置的九个看板指标名额。
    val portraitCards = cards + MetricItem("里程", formatValue(range, 1), "km", Blue, "R")

    if (landscape) {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
            // Galaxy Tab S (SM-T700): 2560x1600 at roughly 359 dpi is about
            // 713x446 dp in landscape. Keep this above normal phone landscape.
            val largeLandscapeTablet = maxWidth >= 680.dp && maxHeight >= 420.dp
            val stageGap = if (largeLandscapeTablet) 20.dp else 12.dp
            val gaugeWeight = if (largeLandscapeTablet) 0.44f else 0.42f
            val metricsWeight = if (largeLandscapeTablet) 0.56f else 0.58f
            val gaugeLimit = if (largeLandscapeTablet) 380.dp else 320.dp
            val socHeight = if (largeLandscapeTablet) 84.dp else 62.dp
            val metricGap = if (largeLandscapeTablet) 12.dp else 8.dp
            val metricGridHeight = if (largeLandscapeTablet) {
                (maxHeight - socHeight - 22.dp).coerceAtLeast(280.dp)
            } else {
                202.dp
            }
            val metricCardHeight = if (largeLandscapeTablet) {
                ((metricGridHeight - metricGap * 2 - 6.dp) / 3f).coerceAtLeast(112.dp)
            } else {
                62.dp
            }

            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(stageGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BoxWithConstraints(
                    modifier = Modifier.weight(gaugeWeight).fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    val gaugeWidth = minOf(gaugeLimit, maxWidth, maxHeight * (4f / 3f))
                    PowerGauge(
                        speedKmh = state.gps.speedKmh,
                        powerW = metrics.powerW ?: 0.0,
                        maxPowerW = settings.powerGaugeMaxW,
                        gaugeMode = settings.gaugeMode,
                        speedGaugeMaxKmh = settings.speedGaugeMaxKmh,
                        capacityText = capacityText,
                        connected = state.connection.connected && !state.connection.stale,
                        modifier = Modifier.width(gaugeWidth).height(gaugeWidth * 0.75f),
                    )
                }
                Column(
                    modifier = Modifier.weight(metricsWeight).fillMaxHeight(),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (lastCapacity != null) LastCapacityStrip(lastCapacity, socHeight)
                    else LandscapeSocStrip(metrics.soc, range, settings.petVisible, height = socHeight)
                    MetricGrid(
                        cards = cards,
                        columns = 3,
                        landscape = true,
                        cardHeight = metricCardHeight,
                        horizontalGap = metricGap,
                        verticalGap = metricGap,
                        large = largeLandscapeTablet,
                        modifier = Modifier.padding(top = if (largeLandscapeTablet) 16.dp else 10.dp)
                            .height(metricGridHeight),
                    )
                }
            }
        }
    } else {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
            val shortScreen = maxHeight < 590.dp
            val longScreen = maxHeight >= 720.dp
            val topPadding = when {
                shortScreen -> 4.dp
                longScreen -> 14.dp
                else -> 9.dp
            }
            val speedGauge = settings.gaugeMode == "speed"
            val gaugeWidth = if (speedGauge) {
                when {
                    shortScreen -> minOf(maxWidth, 278.dp)
                    longScreen -> minOf(maxWidth, 360.dp)
                    else -> minOf(maxWidth, 330.dp)
                }
            } else {
                when {
                    shortScreen -> 229.dp
                    longScreen -> 305.dp
                    else -> 272.dp
                }
            }
            val gaugeHeight = if (speedGauge) {
                when {
                    shortScreen -> 146.dp
                    longScreen -> 190.dp
                    else -> 174.dp
                }
            } else {
                when {
                    shortScreen -> 128.dp
                    longScreen -> 174.dp
                    else -> 154.dp
                }
            }
            val gap = if (longScreen) 8.dp else 6.dp
            val gaugeSocGap = when {
                shortScreen -> 8.dp
                longScreen -> 14.dp
                else -> 11.dp
            }
            val bottomPadding = 8.dp
            // 与 iOS 一致：SOC 与五行卡片共同分配剩余高度，高屏设备不再挤在上半屏。
            val availableSharedHeight = (
                maxHeight - topPadding - bottomPadding - gaugeHeight - gaugeSocGap -
                    gap - gap * 4f
                ) / 6f
            val minimumSharedHeight = if (shortScreen) 46.dp else 58.dp
            val maximumSharedHeight = when {
                shortScreen -> 56.dp
                longScreen -> 74.dp
                else -> 68.dp
            }
            val sharedHeight = availableSharedHeight.coerceIn(minimumSharedHeight, maximumSharedHeight)
            val gridRows = (portraitCards.size + 1) / 2
            val gridHeight = sharedHeight * gridRows + gap * (gridRows - 1).coerceAtLeast(0) + 6.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 15.dp, top = topPadding, end = 15.dp, bottom = bottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(gaugeHeight),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    PowerGauge(
                        speedKmh = state.gps.speedKmh,
                        powerW = metrics.powerW ?: 0.0,
                        maxPowerW = settings.powerGaugeMaxW,
                        gaugeMode = settings.gaugeMode,
                        speedGaugeMaxKmh = settings.speedGaugeMaxKmh,
                        capacityText = capacityText,
                        connected = state.connection.connected && !state.connection.stale,
                        modifier = Modifier.width(gaugeWidth).height(gaugeHeight),
                    )
                }
                Spacer(Modifier.height(gaugeSocGap))
                if (lastCapacity != null) LastCapacityStrip(lastCapacity, sharedHeight)
                else PortraitSocStrip(metrics.soc, sharedHeight, settings.petVisible)
                Spacer(Modifier.height(gap))
                MetricGrid(
                    cards = portraitCards,
                    columns = 2,
                    landscape = false,
                    cardHeight = sharedHeight,
                    horizontalGap = gap,
                    verticalGap = gap,
                    // 固定为完整五行高度，整页负责小屏滚动，避免嵌套网格裁剪。
                    modifier = Modifier.fillMaxWidth().height(gridHeight),
                )
            }
        }
    }
}

@Composable
private fun LastCapacityStrip(reading: LastBatteryCapacity, height: Dp) {
    HudGlassSurface(modifier = Modifier.fillMaxWidth().height(height.coerceAtLeast(60.dp)), shape = MaterialTheme.shapes.small) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(if (reading.estimated) "上次剩余容量 · 估算" else "上次剩余容量", fontWeight = FontWeight.Bold,
                    fontSize = 13.sp, lineHeight = 18.sp)
                Text(formatDate(reading.receivedAt), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp, lineHeight = 16.sp)
            }
            Text("${formatValue(reading.ah, 3)} Ah", color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Black, fontSize = 21.sp, maxLines = 1)
        }
    }
}

@Composable
private fun LandscapeSocStrip(
    soc: Double?,
    range: Double?,
    petVisible: Boolean,
    height: Dp = 62.dp,
) {
    HudGlassSurface(
        modifier = Modifier.fillMaxWidth().height(height),
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.width(122.dp), verticalAlignment = Alignment.Bottom) {
                Text(formatValue(soc, 0) + "%", color = MaterialTheme.colorScheme.primary, fontSize = 31.sp, fontWeight = FontWeight.Black)
                Text("SOC", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 5.dp, bottom = 4.dp))
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.Bottom,
                // 与小程序一致：隐藏动图时占用释放出的右侧空间，重新显示后恢复左对齐。
                horizontalArrangement = if (petVisible) Arrangement.Start else Arrangement.End,
            ) {
                Text("剩余里程：", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
                Text("${formatValue(range, 1)} km", color = MaterialTheme.colorScheme.primary, fontSize = 17.sp, fontWeight = FontWeight.Black)
            }
            if (petVisible) {
                AnimatedPet(
                    modifier = Modifier.size(width = 64.dp, height = 36.dp),
                )
            }
        }
    }
}

@Composable
private fun PortraitSocStrip(soc: Double?, height: Dp, petVisible: Boolean) {
    HudGlassSurface(
        modifier = Modifier.fillMaxWidth().height(height),
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("SOC：", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, fontWeight = FontWeight.Black)
                Text(formatValue(soc, 0) + "%", color = MaterialTheme.colorScheme.primary, fontSize = 20.sp, lineHeight = 21.sp, fontWeight = FontWeight.Black)
            }
            if (petVisible) {
                AnimatedPet(
                    modifier = Modifier.size(width = 38.dp, height = 26.dp),
                )
            }
        }
    }
}

@Composable
private fun MetricGrid(
    cards: List<MetricItem>,
    columns: Int,
    landscape: Boolean,
    cardHeight: Dp,
    horizontalGap: Dp,
    verticalGap: Dp,
    large: Boolean = false,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(horizontalGap),
        verticalArrangement = Arrangement.spacedBy(verticalGap),
    ) {
        items(cards) { item ->
            MetricCard(item, Modifier.height(cardHeight), inline = false, large = large)
        }
    }
}

private val Blue = Color(0xFF4AA3FF)
private val Teal = Color(0xFF42D1C8)
private val Lime = Color(0xFF4CD475)
private val Red = Color(0xFFEF6677)
private val Violet = Color(0xFF9A63F5)
private val Amber = Color(0xFFFFB33C)

private fun dashboardMetricMap(state: AppRuntimeState, deltaItem: MetricItem): Map<String, MetricItem> {
    val bms = state.metrics
    val controller = state.controllerMetrics
    val controllerTemperature = controller.controllerTemperatureC ?: controller.mosTemperatureC
    val values = linkedMapOf(
        "batteryVoltage" to MetricItem("电池电压", formatValue(bms.voltageV, 2), "V", Blue, "V", R.drawable.metric_voltage),
        "batteryCurrent" to MetricItem("电池电流", formatValue(bms.currentA, 2), "A", Teal, "A", R.drawable.metric_current),
        "batteryPower" to MetricItem("电池功率", formatValue(bms.powerW, 0), "W", Violet, "W", R.drawable.metric_power),
        "remainingCapacity" to MetricItem("剩余容量", formatValue(bms.remainingAh, 2), "Ah", Blue, "R", R.drawable.metric_balance),
        "cellDelta" to deltaItem.copy(label = "电芯压差"),
        "batteryTemperature" to MetricItem("电池温度", formatValue(bms.temperatureC, 0), "°C", Red, "T", R.drawable.metric_temperature),
        "balanceTemperature" to MetricItem("均衡温度", formatValue(bms.balanceTemperatureC, 0), "°C", Lime, "B", R.drawable.metric_balance),
        "batteryMosTemperature" to MetricItem("MOS温度", formatValue(bms.mosTemperatureC, 0), "°C", Amber, "M", R.drawable.metric_temperature),
        "highCell" to MetricItem("最高单体", formatValue(bms.highCellV, 3), "V", Red, "H", R.drawable.metric_high_cell),
        "lowCell" to MetricItem("最低单体", formatValue(bms.lowCellV, 3), "V", Amber, "L", R.drawable.metric_low_cell),
        "averageCell" to MetricItem("平均单体", formatValue(bms.averageCellV, 3), "V", Lime, "M", R.drawable.metric_average_cell),
        "controllerVoltage" to controllerMetric("母线电压", controller.busVoltageV, 1, "V", Blue, "V", R.drawable.metric_voltage),
        "controllerCurrent" to controllerMetric("母线电流", controller.busCurrentA, 1, "A", Teal, "A", R.drawable.metric_current),
        "controllerPower" to controllerMetric("控制器功率", controller.powerW, 0, "W", Violet, "W", R.drawable.metric_power),
        "motorRpm" to controllerMetric("电机转速", controller.motorRpm, 0, "RPM", Amber, "R", R.drawable.metric_rpm),
        "controllerTemperature" to controllerMetric("控制器温度", controllerTemperature, 0, "°C", Red, "T", R.drawable.metric_temperature),
        "motorTemperature" to controllerMetric("电机温度", controller.motorTemperatureC, 0, "°C", Red, "M", R.drawable.metric_temperature),
        "phaseCurrent" to controllerMetric("相电流", controller.phaseCurrentSingleA, 1, "A", Amber, "P", R.drawable.metric_phase_current),
        "phaseCurrentPeak" to controllerMetric("峰值相电流", controller.phaseCurrentPeakA, 1, "A", Amber, "P", R.drawable.metric_phase_current),
        "phaseCurrentRms" to controllerMetric("RMS 相电流", controller.phaseCurrentRmsA, 1, "A", Violet, "R", R.drawable.metric_phase_current),
        "phaseCurrentA" to controllerMetric("A 相电流", controller.phaseCurrentA, 1, "A", Amber, "A", R.drawable.metric_phase_current),
        "phaseCurrentC" to controllerMetric("C 相电流", controller.phaseCurrentC, 1, "A", Amber, "C", R.drawable.metric_phase_current),
        "weakeningCurrent" to controllerMetric("弱磁电流", controller.weakeningCurrentA, 1, "A", Violet, "W", R.drawable.metric_phase_current),
        "controllerSupplyVoltage" to controllerMetric("15V 电源", controller.controllerSupplyVoltageV, 1, "V", Blue, "15", R.drawable.metric_voltage),
        "throttleVoltage" to controllerMetric("油门电压", controller.throttleVoltageV, 2, "V", Teal, "T", R.drawable.metric_throttle),
        "throttlePercent" to controllerMetric("油门开度", controller.throttlePercent, 0, "%", Lime, "%", R.drawable.metric_throttle),
        "controllerGear" to MetricItem("当前档位", controller.gearText.ifBlank { "--" }, "", Amber, "G", R.drawable.metric_gear),
        "controllerDirection" to MetricItem("行驶方向", controller.directionText.ifBlank { "--" }, "", Blue, "D", R.drawable.metric_direction),
    )
    return (values + mapOf(
        "voltage" to values.getValue("batteryVoltage"),
        "current" to values.getValue("batteryCurrent"),
        "power" to values.getValue("batteryPower"),
        "delta" to values.getValue("cellDelta"),
        "temperature" to values.getValue("batteryTemperature"),
    )).mapValues { (key, item) ->
        item.copy(stale = if (key.startsWith("controller")) state.controllerConnection.stale else state.connection.stale)
    }
}

private fun controllerMetric(
    label: String,
    value: Double?,
    decimals: Int,
    unit: String,
    color: Color,
    badge: String,
    iconRes: Int,
): MetricItem = MetricItem(label, formatValue(value, decimals), unit, color, badge, iconRes)
