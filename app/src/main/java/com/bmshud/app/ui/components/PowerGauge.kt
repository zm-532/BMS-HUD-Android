package com.bmshud.app.ui.components

import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 与小程序看板一致的 180 度功率环或速度刻度环。 */
@Composable
fun PowerGauge(
    speedKmh: Double,
    powerW: Double,
    maxPowerW: Int,
    gaugeMode: String,
    speedGaugeMaxKmh: Int,
    capacityText: String,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.background.luminance() > 0.5f
    val speedMode = gaugeMode == "speed"
    val normalizedSpeedMax = speedGaugeMaxKmh.takeIf { it in DASHBOARD_SPEED_MAX_VALUES } ?: 120
    val targetRatio = if (speedMode) {
        (speedKmh.coerceAtLeast(0.0) / normalizedSpeedMax).coerceIn(0.0, 1.0).toFloat()
    } else {
        (powerW.coerceAtLeast(0.0) / maxPowerW.coerceAtLeast(100)).coerceIn(0.0, 1.0).toFloat()
    }
    val animatedRatio = remember { Animatable(0f) }
    LaunchedEffect(targetRatio, connected, speedMode) {
        if (!speedMode && !connected) {
            // 断连时不能保留旧功率视觉，直接归零；真实功率数据从未经过动画处理。
            animatedRatio.snapTo(0f)
        } else {
            animatedRatio.animateTo(
                targetValue = targetRatio,
                animationSpec = tween(
                    durationMillis = if (targetRatio >= animatedRatio.value) 320 else 480,
                    easing = FastOutSlowInEasing,
                ),
            )
        }
    }
    val labelColor = colors.onSurface.toArgb()
    val speedLabelPaint = remember(labelColor) {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = labelColor
            textAlign = AndroidPaint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            isSubpixelText = true
        }
    }
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val ratio = animatedRatio.value
            val diameter = min(size.width, size.height * 2f).coerceAtLeast(1f)
            val centerX = size.width / 2f
            val lineWidth = if (speedMode) {
                (diameter * 0.06f).coerceAtLeast(8f)
            } else {
                (diameter * 0.125f).coerceAtLeast(8f)
            }
            val labelFontSize = (diameter * 0.036f).coerceAtLeast(9f)
            val centerY = if (speedMode) {
                min(size.height - labelFontSize * 0.7f - 4f, diameter / 2f)
            } else {
                diameter / 2f
            }
            val labelReserve = max(labelFontSize * 3.1f, diameter * 0.155f)
            val radius = if (speedMode) {
                (diameter / 2f - labelReserve - lineWidth / 2f - 2f).coerceAtLeast(1f)
            } else {
                (diameter / 2f - lineWidth / 2f).coerceAtLeast(0f)
            }
            val bounds = Size(radius * 2f, radius * 2f)
            val topLeft = Offset(centerX - radius, centerY - radius)
            drawArc(
                color = if (light) {
                    if (speedMode) Color(0xFFD5D9DF) else Color(0xFFD7DBE2)
                } else {
                    Color(0xFF242827)
                },
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = topLeft,
                size = bounds,
                style = Stroke(lineWidth, cap = StrokeCap.Round),
            )
            if (ratio > 0) {
                val brush = Brush.linearGradient(
                    colors = if (speedMode && light) {
                        listOf(Color(0xFF007AFF), Color(0xFF0A84FF))
                    } else if (speedMode) {
                        listOf(colors.primary, colors.primary)
                    } else if (light) {
                        listOf(Color(0xFF007AFF), Color(0xFF5E5CE6), Color(0xFFAF52DE), Color(0xFFFF2D55))
                    } else {
                        listOf(Color(0xFFFFD000), Color(0xFFFFB21A), Color(0xFFFF6B00), Color(0xFFFF3B30))
                    },
                    start = Offset(topLeft.x, 0f),
                    end = Offset(topLeft.x + bounds.width, 0f),
                )
                drawArc(
                    brush = brush,
                    startAngle = 180f,
                    sweepAngle = 180f * ratio,
                    useCenter = false,
                    topLeft = topLeft,
                    size = bounds,
                    style = Stroke(lineWidth, cap = StrokeCap.Round),
                )
            }
            if (speedMode) {
                val majorStep = if (normalizedSpeedMax <= 120) 20 else 40
                val minorStep = majorStep / 4
                val outerRadius = radius + lineWidth / 2f + max(3f, diameter * 0.012f)
                val majorLength = max(8f, diameter * 0.033f)
                val minorLength = max(4f, diameter * 0.018f)
                val rawLabelRadius = outerRadius + majorLength + labelFontSize * 0.82f
                val horizontalLabelRadius = size.width / 2f - max(labelFontSize * 1.8f, 18f) - 4f
                val verticalLabelRadius = centerY - labelFontSize * 0.7f - 4f
                val labelRadius = min(rawLabelRadius, min(horizontalLabelRadius, verticalLabelRadius)).coerceAtLeast(1f)
                val currentSpeed = normalizedSpeedMax * ratio
                val activeTickColor = colors.primary
                val inactiveTickColor = if (light) Color(0xFF6B7280) else Color(0xFF8F9691)
                speedLabelPaint.textSize = labelFontSize
                var value = 0
                while (value <= normalizedSpeedMax) {
                    val major = value % majorStep == 0 || value == normalizedSpeedMax
                    val angle = PI + value.toDouble() / normalizedSpeedMax * PI
                    val cosine = cos(angle).toFloat()
                    val sine = sin(angle).toFloat()
                    val tickLength = if (major) majorLength else minorLength
                    val tickStart = Offset(centerX + cosine * outerRadius, centerY + sine * outerRadius)
                    val tickEnd = Offset(
                        centerX + cosine * (outerRadius + tickLength),
                        centerY + sine * (outerRadius + tickLength),
                    )
                    drawLine(
                        color = if (value <= currentSpeed + 0.001f) activeTickColor else inactiveTickColor,
                        start = tickStart,
                        end = tickEnd,
                        strokeWidth = if (major) max(2f, diameter * 0.008f) else max(1f, diameter * 0.0045f),
                    )
                    if (major) {
                        val x = centerX + cosine * labelRadius
                        val y = centerY + sine * labelRadius
                        val baseline = y - (speedLabelPaint.ascent() + speedLabelPaint.descent()) / 2f
                        drawContext.canvas.nativeCanvas.drawText(value.toString(), x, baseline, speedLabelPaint)
                    }
                    value += minorStep
                }
            }
        }
        val compact = maxWidth < 390.dp
        val tallGauge = maxHeight >= 200.dp
        val wideSpeedGauge = speedMode && maxWidth > maxHeight * 1.6f
        val roundedSpeed = speedKmh.coerceAtLeast(0.0).roundToInt()
        val threeDigitSpeed = roundedSpeed >= 100
        val speedFontSize = when {
            !speedMode -> if (compact) 58.sp else 84.sp
            threeDigitSpeed && tallGauge -> 50.sp
            threeDigitSpeed -> 44.sp
            tallGauge -> 58.sp
            else -> 50.sp
        }
        Column(
            modifier = Modifier.padding(
                top = maxHeight * when {
                    wideSpeedGauge -> 0.46f
                    speedMode -> 0.34f
                    compact -> 0.31f
                    else -> 0.34f
                },
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = roundedSpeed.toString(),
                color = colors.primary,
                fontSize = speedFontSize,
                lineHeight = speedFontSize * 1.02f,
                fontWeight = FontWeight.Black,
            )
            if (speedMode) {
                Column(
                    modifier = if (wideSpeedGauge) Modifier.offset(y = (-6).dp) else Modifier,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "km/h",
                        color = colors.onSurfaceVariant,
                        fontSize = if (tallGauge) 11.sp else 9.sp,
                        lineHeight = if (tallGauge) 12.sp else 10.sp,
                        fontWeight = FontWeight.Black,
                    )
                    Text(
                        text = capacityText,
                        color = if (light) Color(0xFF0A84FF) else Color(0xFFFFB21A),
                        fontSize = if (tallGauge) 14.sp else 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            } else {
                Text(
                    text = capacityText,
                    color = if (light) Color(0xFF0A84FF) else Color(0xFFFFB21A),
                    fontSize = if (compact) 14.sp else 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

/**
 * 测速页半圆速度环。
 *
 * 圆弧、数字和单位均使用小程序 drawSpeedGauge 的同一套尺寸公式，避免使用
 * Compose 文本叠层后因字体行高造成速度数字位置漂移。
 */
@Composable
fun SpeedGauge(speedKmh: Double, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val light = colors.background.luminance() > 0.5f
    val ratio = (speedKmh.coerceAtLeast(0.0) / 160.0).coerceIn(0.0, 1.0)
    val speedColor = colors.primary.toArgb()
    val unitColor = colors.onSurfaceVariant.toArgb()
    val speedPaint = remember(speedColor) {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = speedColor
            textAlign = AndroidPaint.Align.CENTER
            typeface = SpeedGaugeTypeface
            isSubpixelText = true
        }
    }
    val unitPaint = remember(unitColor) {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = unitColor
            textAlign = AndroidPaint.Align.CENTER
            typeface = SpeedGaugeTypeface
            isSubpixelText = true
        }
    }

    Canvas(modifier) {
        val lineWidth = max(20.dp.toPx(), min(size.width, size.height * 2f) * 0.064f)
        val centerX = size.width / 2f
        val centerY = min(size.height - lineWidth / 2f, size.height * 0.88f)
        val radius = min((size.width - lineWidth) / 2f, centerY - lineWidth / 2f).coerceAtLeast(0f)
        val bounds = Size(radius * 2f, radius * 2f)
        val topLeft = Offset(centerX - radius, centerY - radius)
        drawArc(
            color = if (light) Color(0xFFD5D9DF) else Color(0xFF242827),
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = topLeft,
            size = bounds,
            style = Stroke(lineWidth, cap = StrokeCap.Round),
        )
        if (ratio > 0) {
            drawArc(
                brush = if (light) {
                    Brush.horizontalGradient(listOf(Color(0xFF007AFF), Color(0xFF0A84FF)))
                } else {
                    Brush.horizontalGradient(listOf(colors.primary, colors.primary))
                },
                startAngle = 180f,
                sweepAngle = 180f * ratio.toFloat(),
                useCenter = false,
                topLeft = topLeft,
                size = bounds,
                style = Stroke(lineWidth, cap = StrokeCap.Round),
            )
        }

        val speedFontSize = max(68.dp.toPx(), size.height * 0.40f)
        val unitFontSize = max(12.dp.toPx(), size.height * 0.065f)
        val valueY = centerY - radius * 0.32f
        val unitY = valueY + speedFontSize * 0.50f
        speedPaint.textSize = speedFontSize
        unitPaint.textSize = unitFontSize
        val speedBaseline = valueY - (speedPaint.ascent() + speedPaint.descent()) / 2f
        val unitBaseline = unitY - (unitPaint.ascent() + unitPaint.descent()) / 2f
        drawContext.canvas.nativeCanvas.drawText(
            speedKmh.coerceAtLeast(0.0).roundToInt().toString(),
            centerX,
            speedBaseline,
            speedPaint,
        )
        drawContext.canvas.nativeCanvas.drawText("km/h", centerX, unitBaseline, unitPaint)
    }
}

private val SpeedGaugeTypeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
private val DASHBOARD_SPEED_MAX_VALUES = setOf(80, 100, 120, 160, 200)
