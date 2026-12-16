package com.bmshud.app.ui.screens

import android.graphics.Paint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.RideTelemetryPoint
import com.bmshud.app.ui.components.HudGlassSurface
import com.bmshud.app.ui.formatDate
import com.bmshud.app.ui.formatDuration
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** 骑行历史中的同步数据曲线，四张图共享同一个选择时间戳。 */
@Composable
fun RideTelemetryScreen(
    record: RideRecord,
    onBack: () -> Unit,
    landscape: Boolean,
    modifier: Modifier = Modifier,
) {
    var selectedTimestamp by remember(record.startTime, record.endTime) { mutableStateOf<Long?>(null) }
    val selectedPoint = remember(record.telemetry, selectedTimestamp) {
        selectedTimestamp?.let { nearestTelemetryPoint(record.telemetry, it) }
    }
    val speedColor = MaterialTheme.colorScheme.tertiary
    val voltageColor = Color(0xFFFFB21A)
    val currentColor = Color(0xFF0A84FF)

    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        TelemetryPageHeader(onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(horizontal = if (landscape) 16.dp else 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                TelemetrySummary(record, selectedPoint, selectedTimestamp)
            }
            if (record.telemetry.size < 2) {
                item { EmptyTelemetry(landscape) }
            } else {
                item {
                    CombinedTelemetryCard(
                        points = record.telemetry,
                        startTime = record.startTime,
                        endTime = record.endTime,
                        selectedTimestamp = selectedTimestamp,
                        onSelected = { selectedTimestamp = it },
                        landscape = landscape,
                        voltageColor = voltageColor,
                        currentColor = currentColor,
                        speedColor = speedColor,
                    )
                }
                items(TelemetryMetric.entries) { metric ->
                    TelemetryChartCard(
                        points = record.telemetry,
                        startTime = record.startTime,
                        endTime = record.endTime,
                        metric = metric,
                        color = when (metric) {
                            TelemetryMetric.SPEED -> speedColor
                            TelemetryMetric.VOLTAGE -> voltageColor
                            TelemetryMetric.CURRENT -> currentColor
                        },
                        selectedTimestamp = selectedTimestamp,
                        onSelected = { selectedTimestamp = it },
                        landscape = landscape,
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryPageHeader(onBack: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().height(49.dp).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "数据曲线",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
        )
        Surface(
            modifier = Modifier.align(Alignment.CenterStart).width(54.dp).height(27.dp).clickable(onClick = onBack),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = CircleShape,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text("返回", fontSize = 10.sp, fontWeight = FontWeight.Black)
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
}

@Composable
private fun TelemetrySummary(
    record: RideRecord,
    selectedPoint: RideTelemetryPoint?,
    selectedTimestamp: Long?,
) {
    ChartSurface {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(formatDate(record.startTime), fontSize = 14.sp, fontWeight = FontWeight.Black)
                Text(
                    "共 ${record.telemetry.size} 个同步采样点",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    selectedTimestamp?.let { chartElapsed(it - record.startTime) }
                        ?: formatDuration(record.ridingDurationMs),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                )
                if (selectedPoint != null) {
                    Text(
                        "${telemetryValue(selectedPoint.speedKmh, 1)} km/h · " +
                            "${telemetryValue(selectedPoint.voltageV, 2)} V · " +
                            "${telemetryValue(selectedPoint.currentA, 2, signed = true)} A",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyTelemetry(landscape: Boolean) {
    ChartSurface {
        Column(
            modifier = Modifier.fillMaxWidth().height(if (landscape) 180.dp else 300.dp).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("⌁", color = MaterialTheme.colorScheme.primary, fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text("暂无曲线数据", fontSize = 17.sp, fontWeight = FontWeight.Black)
            Text(
                "旧版本骑行记录未保存速度、电压和电流采样。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 7.dp),
            )
        }
    }
}

@Composable
private fun CombinedTelemetryCard(
    points: List<RideTelemetryPoint>,
    startTime: Long,
    endTime: Long,
    selectedTimestamp: Long?,
    onSelected: (Long) -> Unit,
    landscape: Boolean,
    voltageColor: Color,
    currentColor: Color,
    speedColor: Color,
) {
    val selected = selectedTimestamp?.let { nearestTelemetryPoint(points, it) }
    val displayPoints = remember(points) { downsampleTelemetry(points, 900) }
    ChartSurface {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("综合曲线", fontSize = 14.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.weight(1f))
                Text(
                    selected?.let {
                        "${telemetryValue(it.voltageV, 2)} V · ${telemetryValue(it.currentA, 2, true)} A · " +
                            "${telemetryValue(it.speedKmh, 1)} km/h"
                    } ?: "三项趋势",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                )
            }
            CombinedTelemetryPlot(
                points = displayPoints,
                startTime = startTime,
                endTime = max(startTime + 1, endTime),
                selectedTimestamp = selectedTimestamp,
                onSelected = onSelected,
                voltageColor = voltageColor,
                currentColor = currentColor,
                speedColor = speedColor,
                modifier = Modifier.fillMaxWidth().height(if (landscape) 148.dp else 178.dp),
            )
            Timeline(startTime, max(startTime + 1, endTime))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ChartLegend("电压", voltageColor)
                ChartLegend("电流", currentColor)
                ChartLegend("速度", speedColor)
            }
        }
    }
}

@Composable
private fun TelemetryChartCard(
    points: List<RideTelemetryPoint>,
    startTime: Long,
    endTime: Long,
    metric: TelemetryMetric,
    color: Color,
    selectedTimestamp: Long?,
    onSelected: (Long) -> Unit,
    landscape: Boolean,
) {
    val selected = selectedTimestamp?.let { nearestTelemetryPoint(points, it) }
    val axis = remember(points, metric) { telemetryAxisScale(points, metric) }
    val displayPoints = remember(points) { downsampleTelemetry(points, 900) }
    ChartSurface {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp), contentAlignment = Alignment.Center) {
                    Surface(Modifier.fillMaxSize(), color = color, shape = CircleShape) {}
                }
                Text(metric.title, modifier = Modifier.padding(start = 7.dp), fontSize = 14.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.weight(1f))
                Text(
                    selected?.let { "${telemetryValue(metric.value(it), metric.digits, metric.signed)} ${metric.unit}" }
                        ?: "${telemetryValue(axis.minimum, metric.digits, metric.signed)} – " +
                            "${telemetryValue(axis.maximum, metric.digits, metric.signed)} ${metric.unit}",
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                )
            }
            TelemetryLinePlot(
                points = displayPoints,
                startTime = startTime,
                endTime = max(startTime + 1, endTime),
                metric = metric,
                axis = axis,
                color = color,
                selectedTimestamp = selectedTimestamp,
                onSelected = onSelected,
                modifier = Modifier.fillMaxWidth().height(if (landscape) 138.dp else 168.dp),
            )
            Timeline(startTime, max(startTime + 1, endTime))
        }
    }
}

@Composable
private fun ChartSurface(content: @Composable () -> Unit) {
    HudGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
    ) {
        content()
    }
}

@Composable
private fun ChartLegend(title: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Surface(Modifier.width(18.dp).height(3.dp), color = color, shape = CircleShape) {}
        Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Timeline(startTime: Long, endTime: Long) {
    Row(Modifier.fillMaxWidth()) {
        Text("00:00")
        Spacer(Modifier.weight(1f))
        Text(chartElapsed((endTime - startTime) / 2))
        Spacer(Modifier.weight(1f))
        Text(chartElapsed(endTime - startTime))
    }
}

@Composable
private fun CombinedTelemetryPlot(
    points: List<RideTelemetryPoint>,
    startTime: Long,
    endTime: Long,
    selectedTimestamp: Long?,
    onSelected: (Long) -> Unit,
    voltageColor: Color,
    currentColor: Color,
    speedColor: Color,
    modifier: Modifier = Modifier,
) {
    val axisWidth = 34.dp
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val markerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val ranges = remember(points) { TelemetryMetric.entries.associateWith { telemetryValueRange(points, it) } }
    Canvas(modifier.telemetryPointerInput(axisWidth, startTime, endTime, onSelected)) {
        val left = axisWidth.toPx()
        val top = 7.dp.toPx()
        val right = size.width
        val bottom = size.height - top
        val width = max(1f, right - left)
        val height = max(1f, bottom - top)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColor.toArgb()
            textSize = 8.5.dp.toPx()
            textAlign = Paint.Align.RIGHT
        }
        repeat(5) { index ->
            val y = top + height * index / 4f
            drawLine(gridColor, Offset(left, y), Offset(right, y), 0.6.dp.toPx())
            drawContext.canvas.nativeCanvas.drawText("${100 - index * 25}%", left - 5.dp.toPx(), y + 3.dp.toPx(), paint)
        }
        fun x(timestamp: Long): Float = left + width * ((timestamp - startTime).toDouble() / max(1, endTime - startTime))
            .coerceIn(0.0, 1.0).toFloat()
        fun y(point: RideTelemetryPoint, metric: TelemetryMetric): Float {
            val range = ranges.getValue(metric)
            val ratio = ((metric.value(point) - range.start) / max(0.000001, range.endInclusive - range.start))
                .coerceIn(0.0, 1.0)
            return bottom - height * ratio.toFloat()
        }
        fun drawSeries(metric: TelemetryMetric, color: Color) {
            val path = Path()
            points.forEachIndexed { index, point ->
                val position = Offset(x(point.timestamp), y(point, metric))
                if (points.startsSegment(index)) path.moveTo(position.x, position.y) else path.lineTo(position.x, position.y)
            }
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawSeries(TelemetryMetric.VOLTAGE, voltageColor)
        drawSeries(TelemetryMetric.CURRENT, currentColor)
        drawSeries(TelemetryMetric.SPEED, speedColor)
        selectedTimestamp?.let { timestamp ->
            val markerX = x(timestamp)
            drawLine(
                markerColor,
                Offset(markerX, top),
                Offset(markerX, bottom),
                1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
            )
            nearestTelemetryPoint(points, timestamp)?.let { point ->
                listOf(
                    TelemetryMetric.VOLTAGE to voltageColor,
                    TelemetryMetric.CURRENT to currentColor,
                    TelemetryMetric.SPEED to speedColor,
                ).forEach { (metric, color) ->
                    drawCircle(color, 3.5.dp.toPx(), Offset(x(point.timestamp), y(point, metric)))
                }
            }
        }
    }
}

@Composable
private fun TelemetryLinePlot(
    points: List<RideTelemetryPoint>,
    startTime: Long,
    endTime: Long,
    metric: TelemetryMetric,
    axis: TelemetryAxisScale,
    color: Color,
    selectedTimestamp: Long?,
    onSelected: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val axisWidth = 47.dp
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val markerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
    Canvas(modifier.telemetryPointerInput(axisWidth, startTime, endTime, onSelected)) {
        val left = axisWidth.toPx()
        val top = 7.dp.toPx()
        val right = size.width
        val bottom = size.height - top
        val width = max(1f, right - left)
        val height = max(1f, bottom - top)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = labelColor.toArgb()
            textSize = 9.dp.toPx()
            textAlign = Paint.Align.RIGHT
        }
        fun x(timestamp: Long): Float = left + width * ((timestamp - startTime).toDouble() / max(1, endTime - startTime))
            .coerceIn(0.0, 1.0).toFloat()
        fun y(value: Double): Float {
            val ratio = ((value - axis.minimum) / max(0.000001, axis.maximum - axis.minimum)).coerceIn(0.0, 1.0)
            return bottom - height * ratio.toFloat()
        }
        axis.ticks.forEach { tick ->
            val tickY = y(tick)
            drawLine(gridColor, Offset(left, tickY), Offset(right, tickY), 0.6.dp.toPx())
            drawContext.canvas.nativeCanvas.drawText(axisLabel(tick, axis.step), left - 6.dp.toPx(), tickY + 3.dp.toPx(), paint)
        }
        val path = Path()
        points.forEachIndexed { index, point ->
            val position = Offset(x(point.timestamp), y(metric.value(point)))
            if (points.startsSegment(index)) path.moveTo(position.x, position.y) else path.lineTo(position.x, position.y)
        }
        drawPath(path, color, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        selectedTimestamp?.let { timestamp ->
            val markerX = x(timestamp)
            drawLine(
                markerColor,
                Offset(markerX, top),
                Offset(markerX, bottom),
                1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
            )
            nearestTelemetryPoint(points, timestamp)?.let { point ->
                drawCircle(color, 4.dp.toPx(), Offset(x(point.timestamp), y(metric.value(point))))
            }
        }
    }
}

private fun Modifier.telemetryPointerInput(
    axisWidth: Dp,
    startTime: Long,
    endTime: Long,
    onSelected: (Long) -> Unit,
): Modifier = pointerInput(axisWidth, startTime, endTime) {
    val axisPixels = axisWidth.toPx()
    fun selectAt(x: Float) {
        val plotWidth = max(1f, size.width - axisPixels)
        val ratio = ((x - axisPixels) / plotWidth).coerceIn(0f, 1f)
        onSelected(startTime + ((endTime - startTime) * ratio).toLong())
    }
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        selectAt(down.position.x)
        down.consume()
        do {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            selectAt(change.position.x)
            change.consume()
        } while (change.pressed)
    }
}

private enum class TelemetryMetric(
    val title: String,
    val unit: String,
    val digits: Int,
    val includesZero: Boolean,
    val signed: Boolean,
) {
    SPEED("GPS 速度", "km/h", 1, true, false),
    VOLTAGE("电压", "V", 2, false, false),
    CURRENT("电流", "A", 2, true, true),
    ;

    fun value(point: RideTelemetryPoint): Double = when (this) {
        SPEED -> point.speedKmh
        VOLTAGE -> point.voltageV
        CURRENT -> point.currentA
    }
}

private data class TelemetryAxisScale(
    val minimum: Double,
    val maximum: Double,
    val ticks: List<Double>,
    val step: Double,
)

private fun telemetryAxisScale(points: List<RideTelemetryPoint>, metric: TelemetryMetric): TelemetryAxisScale {
    val rawRange = telemetryValueRange(points, metric)
    val span = max(0.000001, rawRange.endInclusive - rawRange.start)
    var step = niceStep(span / 4)
    var lower = floor(rawRange.start / step) * step
    var upper = ceil(rawRange.endInclusive / step) * step
    if (metric.includesZero) {
        lower = min(0.0, lower)
        upper = max(0.0, upper)
    }
    while (((upper - lower) / step).roundToInt() > 6) {
        step = niceStep(step * 1.6)
        lower = floor(rawRange.start / step) * step
        upper = ceil(rawRange.endInclusive / step) * step
        if (metric.includesZero) {
            lower = min(0.0, lower)
            upper = max(0.0, upper)
        }
    }
    if (upper - lower < 0.000001) upper = lower + step
    val intervals = max(1, ((upper - lower) / step).roundToInt())
    val ticks = (0..intervals).map { index ->
        val value = lower + index * step
        if (abs(value) < step * 0.000001) 0.0 else value
    }
    return TelemetryAxisScale(lower, upper, ticks, step)
}

private fun niceStep(value: Double): Double {
    if (!value.isFinite() || value <= 0) return 1.0
    val magnitude = 10.0.pow(floor(log10(value)))
    val normalized = value / magnitude
    val factor = when {
        normalized <= 1 -> 1.0
        normalized <= 2 -> 2.0
        normalized <= 2.5 -> 2.5
        normalized <= 5 -> 5.0
        else -> 10.0
    }
    return factor * magnitude
}

private fun axisLabel(value: Double, step: Double): String {
    val digits = when {
        step >= 1 && abs(step - step.roundToInt()) < 0.000001 -> 0
        step >= 0.1 -> 1
        else -> 2
    }
    return String.format(Locale.US, "%.${digits}f", value)
}

private fun telemetryValueRange(
    points: List<RideTelemetryPoint>,
    metric: TelemetryMetric,
): ClosedFloatingPointRange<Double> {
    val values = points.map(metric::value)
    var minimum = values.minOrNull() ?: 0.0
    var maximum = values.maxOrNull() ?: 1.0
    if (metric.includesZero) {
        minimum = min(0.0, minimum)
        maximum = max(0.0, maximum)
    }
    val span = maximum - minimum
    if (span < 0.000001) {
        val padding = max(abs(maximum) * 0.03, if (metric == TelemetryMetric.VOLTAGE) 0.1 else 1.0)
        minimum -= padding
        maximum += padding
    } else {
        val padding = span * 0.08
        if (!metric.includesZero || minimum < 0) minimum -= padding
        maximum += padding
    }
    return minimum..maximum
}

private fun nearestTelemetryPoint(points: List<RideTelemetryPoint>, timestamp: Long): RideTelemetryPoint? {
    if (points.isEmpty()) return null
    var lower = 0
    var upper = points.size
    while (lower < upper) {
        val middle = (lower + upper) / 2
        if (points[middle].timestamp < timestamp) lower = middle + 1 else upper = middle
    }
    if (lower == 0) return points.first()
    if (lower == points.size) return points.last()
    val previous = points[lower - 1]
    val next = points[lower]
    return if (timestamp - previous.timestamp <= next.timestamp - timestamp) previous else next
}

private fun List<RideTelemetryPoint>.startsSegment(index: Int): Boolean {
    if (index == 0) return true
    val interval = (last().timestamp - first().timestamp) / (size - 1)
    return this[index].timestamp - this[index - 1].timestamp > max(5_000L, 3 * interval)
}

private fun downsampleTelemetry(points: List<RideTelemetryPoint>, maximum: Int): List<RideTelemetryPoint> {
    if (points.size <= maximum || maximum <= 1) return points
    val lastIndex = points.lastIndex
    val step = lastIndex.toDouble() / (maximum - 1)
    return List(maximum) { index -> points[(index * step).roundToInt().coerceIn(0, lastIndex)] }
}

private fun chartElapsed(milliseconds: Long): String {
    val seconds = max(0, milliseconds / 1000)
    return if (seconds >= 3600) {
        "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        "%02d:%02d".format(seconds / 60, seconds % 60)
    }
}

internal fun telemetryValue(value: Double, digits: Int, signed: Boolean = false): String {
    if (!value.isFinite()) return "--"
    // Java Formatter 不支持 C 风格的 %.*f；Android 9 会把 '*'(ASCII 42) 当成非法精度并崩溃。
    val safeDigits = digits.coerceIn(0, 6)
    val format = if (signed) "%+.${safeDigits}f" else "%.${safeDigits}f"
    return String.format(Locale.US, format, value)
}
