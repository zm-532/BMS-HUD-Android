@file:Suppress("DEPRECATION")

package com.bmshud.app.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bmshud.app.R
import kotlin.math.min

@Composable
fun AnimatedPet(modifier: Modifier = Modifier) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var imageView by remember { mutableStateOf<ImageView?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                setImageDrawable(decodeGifDrawable(context))
                imageView = this
            }
        },
        update = { view ->
            val animation = view.drawable as? Animatable
            if (
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                animation != null &&
                !animation.isRunning
            ) {
                animation.start()
            }
        },
    )

    DisposableEffect(imageView, lifecycleOwner) {
        val animation = imageView?.drawable as? Animatable
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> animation?.start()
                Lifecycle.Event.ON_STOP -> animation?.stop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            animation?.start()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            animation?.stop()
        }
    }
}

private fun decodeGifDrawable(context: Context): Drawable {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        runCatching { decodeGifWithImageDecoder(context) }
            .getOrNull()
            ?.let { return it }
    }

    return decodeGifWithMovie(context)
}

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeGifWithImageDecoder(context: Context): Drawable {
    val source = ImageDecoder.createSource(context.resources, R.drawable.maoxinmiao)
    return ImageDecoder.decodeDrawable(source).also { drawable ->
        (drawable as? AnimatedImageDrawable)?.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
    }
}

@SuppressLint("ResourceType")
private fun decodeGifWithMovie(context: Context): Drawable {
    val movie = context.resources.openRawResource(R.drawable.maoxinmiao).use(Movie::decodeStream)
    return MovieGifDrawable(requireNotNull(movie) { "无法解码动态图片 maoxinmiao.gif" })
}

/** Android 8 不支持 ImageDecoder，使用 Movie 保持动态图片兼容。 */
private class MovieGifDrawable(
    private val movie: Movie,
) : Drawable(), Animatable {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val durationMs = movie.duration().takeIf { it > 0 } ?: DEFAULT_DURATION_MS
    private var running = false
    private var startTimeMs = 0L
    private var pausedTimeMs = 0

    private val nextFrame = object : Runnable {
        override fun run() {
            if (!running) return
            invalidateSelf()
            scheduleSelf(this, SystemClock.uptimeMillis() + FRAME_DELAY_MS)
        }
    }

    override fun draw(canvas: Canvas) {
        val frameTime = if (running) {
            ((SystemClock.uptimeMillis() - startTimeMs) % durationMs).toInt()
        } else {
            pausedTimeMs
        }
        movie.setTime(frameTime)

        val movieWidth = movie.width().coerceAtLeast(1)
        val movieHeight = movie.height().coerceAtLeast(1)
        val scale = min(
            bounds.width().toFloat() / movieWidth,
            bounds.height().toFloat() / movieHeight,
        )
        val left = bounds.left + (bounds.width() - movieWidth * scale) / 2f
        val top = bounds.top + (bounds.height() - movieHeight * scale) / 2f

        val saveCount = canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        movie.draw(canvas, 0f, 0f, paint)
        canvas.restoreToCount(saveCount)
    }

    override fun start() {
        if (running) return
        running = true
        startTimeMs = SystemClock.uptimeMillis() - pausedTimeMs
        scheduleSelf(nextFrame, SystemClock.uptimeMillis())
        invalidateSelf()
    }

    override fun stop() {
        if (!running) return
        pausedTimeMs = ((SystemClock.uptimeMillis() - startTimeMs) % durationMs).toInt()
        running = false
        unscheduleSelf(nextFrame)
    }

    override fun isRunning(): Boolean = running

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Android")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = movie.width()

    override fun getIntrinsicHeight(): Int = movie.height()

    private companion object {
        const val FRAME_DELAY_MS = 16L
        const val DEFAULT_DURATION_MS = 1_000
    }
}
