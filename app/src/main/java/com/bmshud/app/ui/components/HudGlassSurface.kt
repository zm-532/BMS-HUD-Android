package com.bmshud.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Android 统一玻璃面板。
 *
 * Compose 没有与 iOS Material 完全等价的低成本背景模糊，因此这里使用共享背景透出、
 * 斜向主题反射、渐变边框和顶部高光组合出稳定的玻璃层次，避免每张数据卡实时模糊导致掉帧。
 */
@Composable
fun HudGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    border: BorderStroke? = null,
    shadowElevation: Dp = 5.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val light = colors.background.luminance() > 0.5f
    val wallpaperEnabled = colors.surface.alpha < 0.99f
    val accent = colors.primary
    // 数据会高频刷新，按主题缓存画笔，避免每张卡片反复创建渐变对象。
    val visuals = remember(light, wallpaperEnabled, colors.surface, accent) {
        glassVisuals(light, wallpaperEnabled, colors.surface, accent)
    }

    Box(
        modifier = modifier
            .shadow(
                elevation = shadowElevation,
                shape = shape,
                clip = false,
                ambientColor = visuals.shadowColor,
                spotColor = visuals.shadowColor,
            )
            .clip(shape)
            .background(visuals.baseColor)
            .background(visuals.glassGradient)
            .then(
                if (border != null) {
                    Modifier.border(border, shape)
                } else {
                    Modifier.border(width = 0.9.dp, brush = visuals.borderGradient, shape = shape)
                },
            )
            .drawWithContent {
                drawContent()
                val inset = 8.dp.toPx()
                if (size.width > inset * 2f) {
                    drawLine(
                        color = visuals.topHighlight,
                        start = Offset(inset, 0.5.dp.toPx()),
                        end = Offset(size.width - inset, 0.5.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            },
    ) {
        CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
            content()
        }
    }
}

private data class GlassVisuals(
    val baseColor: Color,
    val glassGradient: Brush,
    val borderGradient: Brush,
    val shadowColor: Color,
    val topHighlight: Color,
)

private fun glassVisuals(
    light: Boolean,
    wallpaperEnabled: Boolean,
    surface: Color,
    accent: Color,
): GlassVisuals {
    // 有壁纸时沿用主题中已调好的透明度；无壁纸时轻微透出默认渐变背景。
    val baseColor = when {
        wallpaperEnabled -> surface
        light -> surface.copy(alpha = 0.82f)
        else -> surface.copy(alpha = 0.76f)
    }
    val glassGradient = Brush.linearGradient(
        colors = if (light) {
            listOf(
                Color.White.copy(alpha = 0.22f),
                accent.copy(alpha = 0.030f),
                Color.White.copy(alpha = 0.06f),
            )
        } else {
            listOf(
                Color.White.copy(alpha = 0.060f),
                accent.copy(alpha = 0.024f),
                Color.Black.copy(alpha = 0.11f),
            )
        },
    )
    val borderGradient = Brush.linearGradient(
        colors = if (light) {
            listOf(
                Color.White.copy(alpha = 0.82f),
                accent.copy(alpha = 0.18f),
                Color.Black.copy(alpha = 0.09f),
            )
        } else {
            listOf(
                Color.White.copy(alpha = 0.22f),
                accent.copy(alpha = 0.12f),
                Color.White.copy(alpha = 0.055f),
            )
        },
    )
    return GlassVisuals(
        baseColor = baseColor,
        glassGradient = glassGradient,
        borderGradient = borderGradient,
        shadowColor = if (light) Color.Black.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.30f),
        topHighlight = if (light) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.22f),
    )
}
