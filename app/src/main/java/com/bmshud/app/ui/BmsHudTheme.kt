package com.bmshud.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFD000),
    onPrimary = Color(0xFF111312),
    secondary = Color(0xFFFFB21A),
    tertiary = Color(0xFF4CD475),
    background = Color(0xFF111312),
    onBackground = Color(0xFFF6F7F3),
    surface = Color(0xFF1A1D1B),
    onSurface = Color(0xFFF5F6F1),
    surfaceVariant = Color(0xFF242827),
    onSurfaceVariant = Color(0xFF8D918C),
    outline = Color(0xFF2B2F2D),
    error = Color(0xFFFF6B70),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF007AFF),
    onPrimary = Color.White,
    secondary = Color(0xFF0A84FF),
    tertiary = Color(0xFF34C759),
    background = Color(0xFFF5F7FB),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFDFEFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = Color(0xFF8E8E93),
    outline = Color(0xFFD5D9DF),
    error = Color(0xFFFF3B30),
)

/* 壁纸模式沿用小程序的半透明材质参数，未设置壁纸时仍使用原有实色主题。 */
private val DarkWallpaperColors = DarkColors.copy(
    surface = Color.White.copy(alpha = 0.055f),
    surfaceVariant = Color.White.copy(alpha = 0.055f),
    outline = Color.White.copy(alpha = 0.08f),
)

private val LightWallpaperColors = LightColors.copy(
    surface = Color.White.copy(alpha = 0.78f),
    surfaceVariant = Color(0xFFE5E5EA).copy(alpha = 0.78f),
    outline = Color(0xFF3C3C43).copy(alpha = 0.10f),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(8.dp),
)

@Composable
fun BmsHudTheme(
    light: Boolean,
    wallpaperEnabled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = when {
        wallpaperEnabled && light -> LightWallpaperColors
        wallpaperEnabled -> DarkWallpaperColors
        light -> LightColors
        else -> DarkColors
    }
    MaterialTheme(
        colorScheme = colors,
        shapes = AppShapes,
        content = content,
    )
}

/** 将用户主题选项解析成当前实际使用的亮暗模式。 */
internal fun resolveLightTheme(theme: String, systemDarkTheme: Boolean): Boolean = when (theme) {
    "system" -> !systemDarkTheme
    "light", "ios" -> true
    else -> false
}

/** 弹窗、菜单等浮层必须保持实色，不能跟随卡片透明度。 */
val ColorScheme.hudSolidSurface: Color
    get() = if (background.luminance() > 0.5f) LightColors.surface else DarkColors.surface

/** 只允许继续降低透明度，避免壁纸主题的低透明颜色被 copy(alpha) 意外改回实色。 */
fun Color.withMaxAlpha(maxAlpha: Float): Color = copy(alpha = minOf(alpha, maxAlpha))
