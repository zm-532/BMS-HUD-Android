package com.bmshud.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 绘制与小程序一致的无壁纸默认背景。
 *
 * 暗色和亮色主题都由一层斜向微光与右上角径向微光叠加在基础色上。
 */
@Composable
fun DefaultHudBackground(light: Boolean, modifier: Modifier = Modifier) {
    val baseColor = if (light) Color(0xFFF5F7FB) else Color(0xFF111312)
    val diagonalColor = if (light) {
        Color(0xFF007AFF).copy(alpha = 0.12f)
    } else {
        Color(0xFFFFD000).copy(alpha = 0.07f)
    }
    val radialColor = if (light) {
        Color(0xFF5AC8FA).copy(alpha = 0.18f)
    } else {
        Color(0xFF2CCFC4).copy(alpha = 0.10f)
    }
    val diagonalStop = if (light) 0.36f else 0.34f
    val radialStop = if (light) 0.28f else 0.27f

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(baseColor)

        val radialCenter = Offset(size.width * 0.82f, size.height * 0.12f)
        val farthestX = max(radialCenter.x, size.width - radialCenter.x)
        val farthestY = max(radialCenter.y, size.height - radialCenter.y)
        val radialRadius = (sqrt(farthestX * farthestX + farthestY * farthestY) * radialStop)
            .coerceAtLeast(1f)
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(radialColor, Color.Transparent),
                center = radialCenter,
                radius = radialRadius,
            ),
        )

        // CSS 的 140deg 以正上方为 0 度；Compose 坐标的 Y 轴向下。
        val radians = Math.toRadians(140.0)
        val direction = Offset(sin(radians).toFloat(), -cos(radians).toFloat())
        val halfLength = abs(direction.x) * size.width / 2f +
            abs(direction.y) * size.height / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawRect(
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0f to diagonalColor,
                    diagonalStop to Color.Transparent,
                    1f to Color.Transparent,
                ),
                start = center - direction * halfLength,
                end = center + direction * halfLength,
            ),
        )
    }
}

/**
 * 显示用户选择的自定义壁纸。
 *
 * 图片通过后台线程按显示尺寸采样解码，避免原图很大时在主线程卡顿或占用过多内存。
 */
@Composable
fun WallpaperBackground(
    uriText: String,
    light: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var bitmap by remember(uriText) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uriText) {
        bitmap = withContext(Dispatchers.IO) { decodeSampledWallpaper(context, uriText) }
    }

    Box(modifier = modifier.fillMaxSize()) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = WALLPAPER_IMAGE_ALPHA,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 完整复刻小程序 wallpaper-tint 的左右和上下两层主题蒙版。
        val tint = if (light) Color(0xFFF5F7FB) else Color(0xFF111312)
        val horizontalStartAlpha = if (light) 0.82f else 0.78f
        val horizontalEndAlpha = if (light) 0.56f else 0.48f
        val verticalEndAlpha = if (light) 0.42f else 0.38f
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        tint.copy(alpha = 0.18f),
                        tint.copy(alpha = verticalEndAlpha),
                    ),
                ),
            )
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        tint.copy(alpha = horizontalStartAlpha),
                        tint.copy(alpha = horizontalEndAlpha),
                    ),
                ),
            )
        }
    }
}

private fun decodeSampledWallpaper(context: Context, uriText: String): Bitmap? = runCatching {
    val uri = Uri.parse(uriText)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    openWallpaperInput(context, uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, bounds)
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

    val options = BitmapFactory.Options().apply {
        inSampleSize = calculateInSampleSize(bounds, MAX_WALLPAPER_WIDTH, MAX_WALLPAPER_HEIGHT)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    openWallpaperInput(context, uri)?.use { input ->
        BitmapFactory.decodeStream(input, null, options)
    }
}.getOrNull()

/** 私有壁纸使用 file Uri，旧版本迁移前仍兼容 content Uri。 */
private fun openWallpaperInput(context: Context, uri: Uri) = when (uri.scheme?.lowercase()) {
    "file" -> uri.path?.let(::File)?.takeIf(File::isFile)?.let(::FileInputStream)
    else -> context.contentResolver.openInputStream(uri)
}

private fun calculateInSampleSize(
    options: BitmapFactory.Options,
    requestedWidth: Int,
    requestedHeight: Int,
): Int {
    var sampleSize = 1
    var width = options.outWidth
    var height = options.outHeight
    while (width / 2 >= requestedWidth || height / 2 >= requestedHeight) {
        width /= 2
        height /= 2
        sampleSize *= 2
    }
    return sampleSize
}

private const val MAX_WALLPAPER_WIDTH = 1440
private const val MAX_WALLPAPER_HEIGHT = 2560
private const val WALLPAPER_IMAGE_ALPHA = 0.92f
