package com.bmshud.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bmshud.app.model.TrackPoint
import com.bmshud.app.ui.hudSolidSurface
import com.tencent.tencentmap.mapsdk.maps.CameraUpdateFactory
import com.tencent.tencentmap.mapsdk.maps.MapView
import com.tencent.tencentmap.mapsdk.maps.TencentMap
import com.tencent.tencentmap.mapsdk.maps.model.BitmapDescriptorFactory
import com.tencent.tencentmap.mapsdk.maps.model.BitmapDescriptor
import com.tencent.tencentmap.mapsdk.maps.model.CameraPosition
import com.tencent.tencentmap.mapsdk.maps.model.LatLng
import com.tencent.tencentmap.mapsdk.maps.model.LatLngBounds
import com.tencent.tencentmap.mapsdk.maps.model.Marker
import com.tencent.tencentmap.mapsdk.maps.model.MarkerOptions
import com.tencent.tencentmap.mapsdk.maps.model.Polyline
import com.tencent.tencentmap.mapsdk.maps.model.PolylineOptions
import kotlin.math.roundToInt

@Composable
fun TrackPlot(
    points: List<TrackPoint>,
    modifier: Modifier = Modifier,
    currentLatitude: Double? = null,
    currentLongitude: Double? = null,
    focusCurrentPositionInitially: Boolean = false,
    recordedMaxSpeedKmh: Double? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    if (!context.resources.getBoolean(com.bmshud.app.R.bool.has_map_key)) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text("未配置腾讯地图密钥，仍可使用系统 GPS 记录轨迹")
        }
        return
    }
    val mapViewResult = remember(context) {
        runCatching { MapView(context) }
            .onFailure { Log.e(TRACK_MAP_TAG, "腾讯地图初始化失败", it) }
    }
    val mapView = mapViewResult.getOrNull()
    if (mapView == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = "地图暂时无法加载",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        return
    }
    val loadingSlow = remember(mapView) { mutableStateOf(false) }
    val controller = remember(mapView) { TrackMapController(mapView) { loadingSlow.value = false } }
    LaunchedEffect(controller) {
        delay(15_000L)
        loadingSlow.value = !controller.mapLoaded
    }
    val mapHost = remember(context, mapView) {
        TouchAwareMapHost(context).also { host ->
            host.addView(
                mapView,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
    }
    val routeWidthPx = with(density) { 5.dp.toPx() }
    val viewportPaddingPx = with(density) { 84.dp.roundToPx() }
    val darkMap = MaterialTheme.colorScheme.background.luminance() < 0.45f

    DisposableEffect(mapHost, controller) {
        mapHost.onUserInteraction = controller::markUserInteracted
        onDispose { mapHost.onUserInteraction = null }
    }

    // MapView 没有 Compose 版本，显式转发生命周期以防页面切换后继续占用渲染资源。
    DisposableEffect(mapView, lifecycleOwner) {
        controller.attach(lifecycleOwner.lifecycle)
        onDispose { controller.detach(lifecycleOwner.lifecycle) }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { mapHost },
            update = {
                controller.render(
                    points = points,
                    currentPosition = validLatLng(currentLatitude, currentLongitude),
                    routeWidthPx = routeWidthPx,
                    viewportPaddingPx = viewportPaddingPx,
                    darkMap = darkMap,
                    focusCurrentPositionInitially = focusCurrentPositionInitially,
                    recordedMaxSpeedKmh = recordedMaxSpeedKmh,
                )
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (loadingSlow.value) {
            Surface(color = MaterialTheme.colorScheme.hudSolidSurface, modifier = Modifier.align(Alignment.TopCenter)) {
                Text("底图加载超时，请检查网络或地图授权", modifier = Modifier.padding(8.dp))
            }
        }

        Surface(
            onClick = {
                if (!controller.locate()) {
                    Toast.makeText(
                        context,
                        "尚未取得定位，请确认系统定位已开启并到室外等待 GPS 定位",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            color = MaterialTheme.colorScheme.hudSolidSurface.copy(alpha = 0.94f),
            contentColor = MaterialTheme.colorScheme.primary,
            shape = MaterialTheme.shapes.small,
            shadowElevation = 3.dp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(9.dp).size(38.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = "回到当前位置",
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

/** 在触摸事件进入地图前锁定父级滚动，避免真机单指拖拽被外层页面抢走。 */
private class TouchAwareMapHost(context: Context) : FrameLayout(context) {
    var onUserInteraction: (() -> Unit)? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val releaseParent = event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                onUserInteraction?.invoke()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
        }
        val handled = super.dispatchTouchEvent(event)
        if (releaseParent) parent?.requestDisallowInterceptTouchEvent(false)
        return handled
    }
}

private class TrackMapController(private val mapView: MapView, private val onLoaded: () -> Unit) {
    private var map: TencentMap? = null
    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> start()
            Lifecycle.Event.ON_RESUME -> resume()
            Lifecycle.Event.ON_PAUSE -> pause()
            Lifecycle.Event.ON_STOP -> stop()
            Lifecycle.Event.ON_DESTROY -> destroy()
            else -> Unit
        }
    }

    private var attachedLifecycle: Lifecycle? = null
    private var started = false
    private var resumed = false
    private var destroyed = false
    var mapLoaded = false
        private set
    private var userInteracted = false
    private var dataCameraApplied = false
    private var fallbackCameraApplied = false
    private var cameraPostPending = false
    private var initialCameraRetryCount = 0
    private var locateRequested = false
    private var locateRetryCount = 0
    private var darkMap: Boolean? = null
    private var viewportPaddingPx = 0
    private var routeWidthPx = 0f
    private var pendingPoints: List<TrackPoint> = emptyList()
    private var pendingDarkMap = false
    private var focusCurrentPositionInitially = false
    private var pendingRecordedMaxSpeedKmh: Double? = null
    private var sourcePoints: List<TrackPoint>? = null
    private var renderedRecordedMaxSpeedKmh: Double? = null
    private var renderedPoints: List<TrackPoint> = emptyList()
    private var currentPosition: LatLng? = null
    private val routeLines = mutableListOf<Polyline>()
    private var startMarker: Marker? = null
    private var endMarker: Marker? = null
    private var maxSpeedMarker: Marker? = null
    private var currentMarker: Marker? = null
    private val markerDensity = mapView.resources.displayMetrics.density
    private var markerScaleBucket = scaleBucketForZoom(DEFAULT_MARKER_ZOOM)
    private var markerScale = markerScaleForBucket(markerScaleBucket)
    private val startMarkerIcons = mutableMapOf<Int, BitmapDescriptor>()
    private val endMarkerIcons = mutableMapOf<Int, BitmapDescriptor>()
    private val currentMarkerIcons = mutableMapOf<Int, BitmapDescriptor>()
    private var maxSpeedIconValue: String? = null
    private val maxSpeedIcons = mutableMapOf<Int, BitmapDescriptor>()

    fun markUserInteracted() {
        userInteracted = true
        locateRequested = false
        locateRetryCount = 0
    }

    fun attach(lifecycle: Lifecycle) {
        if (destroyed || attachedLifecycle === lifecycle) return
        attachedLifecycle?.removeObserver(lifecycleObserver)
        attachedLifecycle = lifecycle
        lifecycle.addObserver(lifecycleObserver)
        when {
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> resume()
            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) -> start()
        }
    }

    fun detach(lifecycle: Lifecycle) {
        if (attachedLifecycle === lifecycle) {
            lifecycle.removeObserver(lifecycleObserver)
            attachedLifecycle = null
        }
        destroy()
    }

    fun render(
        points: List<TrackPoint>,
        currentPosition: LatLng?,
        routeWidthPx: Float,
        viewportPaddingPx: Int,
        darkMap: Boolean,
        focusCurrentPositionInitially: Boolean,
        recordedMaxSpeedKmh: Double?,
    ) {
        if (destroyed) return
        pendingPoints = points
        pendingDarkMap = darkMap
        pendingRecordedMaxSpeedKmh = recordedMaxSpeedKmh?.takeIf { it.isFinite() && it >= 0.0 }
        val currentPositionBecameAvailable = this.currentPosition == null && currentPosition != null
        val initialFocusEnabled = !this.focusCurrentPositionInitially && focusCurrentPositionInitially
        this.focusCurrentPositionInitially = focusCurrentPositionInitially
        this.currentPosition = currentPosition
        // 历史轨迹可能先显示路线、稍后才收到 GPS；仅在用户未拖动地图时自动定位一次。
        if ((currentPositionBecameAvailable || initialFocusEnabled) &&
            focusCurrentPositionInitially && currentPosition != null && !userInteracted
        ) {
            dataCameraApplied = false
        }
        this.routeWidthPx = routeWidthPx
        this.viewportPaddingPx = viewportPaddingPx
        renderPending()
    }

    private fun renderPending() {
        val map = ensureMap() ?: return
        if (this.darkMap != pendingDarkMap) {
            this.darkMap = pendingDarkMap
            map.setMapType(if (pendingDarkMap) TencentMap.MAP_TYPE_DARK else TencentMap.MAP_TYPE_NORMAL)
        }
        if (sourcePoints !== pendingPoints || renderedRecordedMaxSpeedKmh != pendingRecordedMaxSpeedKmh) {
            sourcePoints = pendingPoints
            renderedRecordedMaxSpeedKmh = pendingRecordedMaxSpeedKmh
            val validPoints = pendingPoints.filter(::isValidTrackPoint)
            if (validPoints != renderedPoints || maxSpeedMarker == null) {
                renderedPoints = validPoints
                redrawTrack(map)
            } else {
                redrawMaxSpeedMarker(map)
            }
        }
        updateCurrentMarker(map, currentPosition)
        if (locateRequested) applyLocate(map) else applyInitialCamera(map)
    }

    fun locate(): Boolean {
        if (destroyed) return false
        if (currentPosition == null && renderedPoints.isEmpty()) return false
        userInteracted = false
        locateRequested = true
        locateRetryCount = 0
        applyLocate()
        return true
    }

    private fun applyLocate(map: TencentMap? = ensureMap()) {
        map ?: return
        if (destroyed) return
        val target = currentPosition ?: renderedPoints.lastOrNull()?.toLatLng() ?: return
        if (mapView.width <= 0 || mapView.height <= 0) {
            mapView.post { applyLocate(map) }
            return
        }
        val currentZoom = map.cameraPosition?.zoom ?: DEFAULT_LOCATION_ZOOM
        runCatching {
            val update = CameraUpdateFactory.newLatLngZoom(target, currentZoom.coerceAtLeast(DEFAULT_LOCATION_ZOOM))
            if (mapLoaded) map.animateCamera(update) else map.moveCamera(update)
        }.onSuccess {
            dataCameraApplied = true
            scheduleLocateRetry()
        }
    }

    private fun redrawTrack(map: TencentMap) {
        routeLines.forEach(Polyline::remove)
        routeLines.clear()
        startMarker?.remove()
        startMarker = null
        endMarker?.remove()
        endMarker = null
        maxSpeedMarker?.remove()
        maxSpeedMarker = null

        if (renderedPoints.isEmpty()) return
        if (renderedPoints.size >= 2) addColoredRoute(map, renderedPoints)

        val first = renderedPoints.first()
        startMarker = map.addMarker(
            MarkerOptions(first.toLatLng())
                .icon(startMarkerDescriptor())
                .anchor(0.5f, 1f)
                .zIndex(4f),
        )

        val last = renderedPoints.last()
        endMarker = map.addMarker(
            MarkerOptions(last.toLatLng())
                .icon(endMarkerDescriptor())
                .anchor(0.27f, 1f)
                .zIndex(7f),
        )

        redrawMaxSpeedMarker(map)
    }

    private fun redrawMaxSpeedMarker(map: TencentMap) {
        maxSpeedMarker?.remove()
        maxSpeedMarker = null
        val fastest = renderedPoints.maxByOrNull(TrackPoint::speedKmh) ?: return
        // 历史汇总会完整保留本次骑行极速，而轨迹点会经过间隔过滤和压缩，可能错过短暂峰值。
        // 标签以历史汇总为准，位置仍使用轨迹中最快的有效坐标点，避免两处极速显示不一致。
        val markerSpeed = renderedRecordedMaxSpeedKmh ?: fastest.speedKmh
        val maxSpeedText = markerSpeedText(markerSpeed)
        maxSpeedMarker = map.addMarker(
            MarkerOptions(fastest.toLatLng())
                .icon(maxSpeedDescriptor(maxSpeedText))
                .anchor(0.90f, 1f)
                .zIndex(8f),
        )
    }

    private fun startMarkerDescriptor(): BitmapDescriptor = startMarkerIcons.getOrPut(markerScaleBucket) {
        BitmapDescriptorFactory.fromBitmap(createStartMarkerBitmap(markerDensity, markerScale))
    }

    private fun endMarkerDescriptor(): BitmapDescriptor = endMarkerIcons.getOrPut(markerScaleBucket) {
        BitmapDescriptorFactory.fromBitmap(createEndMarkerBitmap(markerDensity, markerScale))
    }

    private fun currentMarkerDescriptor(): BitmapDescriptor = currentMarkerIcons.getOrPut(markerScaleBucket) {
        BitmapDescriptorFactory.fromBitmap(createCurrentLocationMarkerBitmap(markerDensity, markerScale))
    }

    private fun maxSpeedDescriptor(speedText: String): BitmapDescriptor {
        if (maxSpeedIconValue != speedText) {
            maxSpeedIconValue = speedText
            maxSpeedIcons.clear()
        }
        return maxSpeedIcons.getOrPut(markerScaleBucket) {
            BitmapDescriptorFactory.fromBitmap(
                createMaxSpeedMarkerBitmap(markerDensity, speedText, markerScale),
            )
        }
    }

    private fun updateMarkerScale(zoom: Float) {
        val nextBucket = scaleBucketForZoom(zoom)
        if (nextBucket == markerScaleBucket) return
        markerScaleBucket = nextBucket
        markerScale = markerScaleForBucket(nextBucket)

        startMarker?.setIcon(startMarkerDescriptor())
        endMarker?.setIcon(endMarkerDescriptor())
        currentMarker?.setIcon(currentMarkerDescriptor())
        val maxSpeed = renderedRecordedMaxSpeedKmh
            ?: renderedPoints.maxByOrNull(TrackPoint::speedKmh)?.speedKmh
        if (maxSpeed != null) maxSpeedMarker?.setIcon(maxSpeedDescriptor(markerSpeedText(maxSpeed)))
    }

    private fun addColoredRoute(map: TencentMap, points: List<TrackPoint>) {
        var groupColor = speedColor((points[0].speedKmh + points[1].speedKmh) / 2)
        var groupPoints = mutableListOf(points[0].toLatLng(), points[1].toLatLng())
        for (index in 2 until points.size) {
            val color = speedColor((points[index - 1].speedKmh + points[index].speedKmh) / 2)
            if (color == groupColor) {
                groupPoints += points[index].toLatLng()
            } else {
                addRouteLine(map, groupPoints, groupColor)
                groupColor = color
                groupPoints = mutableListOf(points[index - 1].toLatLng(), points[index].toLatLng())
            }
        }
        addRouteLine(map, groupPoints, groupColor)
    }

    private fun addRouteLine(map: TencentMap, points: List<LatLng>, color: Int) {
        routeLines += map.addPolyline(
            PolylineOptions()
                .addAll(points)
                .width(routeWidthPx)
                .color(color)
                .lineCap(true)
                .zIndex(2),
        )
    }

    private fun updateCurrentMarker(map: TencentMap, position: LatLng?) {
        if (position == null) {
            currentMarker?.remove()
            currentMarker = null
            return
        }
        val marker = currentMarker
        if (marker == null) {
            currentMarker = map.addMarker(
                MarkerOptions(position)
                    .icon(currentMarkerDescriptor())
                    .title("当前位置")
                    .anchor(0.5f, 0.5f)
                    .zIndex(9f),
            )
        } else if (marker.position != position) {
            marker.position = position
        }
    }

    private fun applyInitialCamera(map: TencentMap? = ensureMap()) {
        map ?: return
        if (destroyed || userInteracted || locateRequested || dataCameraApplied) return
        if (mapView.width <= 0 || mapView.height <= 0) {
            if (!cameraPostPending) {
                cameraPostPending = true
                mapView.post {
                    cameraPostPending = false
                    applyInitialCamera(map)
                }
            }
            return
        }

        val routePositions = renderedPoints.map(TrackPoint::toLatLng)
        when {
            focusCurrentPositionInitially && currentPosition != null -> {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(currentPosition, DEFAULT_LOCATION_ZOOM))
                dataCameraApplied = true
                scheduleInitialCameraRetry()
            }
            routePositions.size >= 2 && hasSpan(routePositions) -> {
                val bounds = LatLngBounds.builder().include(routePositions).build()
                runCatching {
                    val update = CameraUpdateFactory.newLatLngBounds(bounds, viewportPaddingPx)
                    if (mapLoaded) map.animateCamera(update) else map.moveCamera(update)
                }.onSuccess {
                    dataCameraApplied = true
                    scheduleInitialCameraRetry()
                }
            }
            routePositions.isNotEmpty() -> {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(routePositions.last(), DEFAULT_LOCATION_ZOOM))
                dataCameraApplied = true
                scheduleInitialCameraRetry()
            }
            currentPosition != null -> {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(currentPosition, DEFAULT_LOCATION_ZOOM))
                dataCameraApplied = true
                scheduleInitialCameraRetry()
            }
            !fallbackCameraApplied -> {
                // 尚未取得 GPS 时先显示中国全图，定位到达后仍会自动切到真实位置一次。
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(DEFAULT_MAP_CENTER, DEFAULT_MAP_ZOOM))
                fallbackCameraApplied = true
            }
        }
    }

    private fun scheduleInitialCameraRetry() {
        if (mapLoaded || destroyed || userInteracted || locateRequested ||
            initialCameraRetryCount >= MAX_CAMERA_RETRY_COUNT
        ) return
        initialCameraRetryCount += 1
        mapView.postDelayed({
            if (destroyed || mapLoaded || userInteracted || locateRequested) return@postDelayed
            dataCameraApplied = false
            applyInitialCamera()
        }, CAMERA_RETRY_DELAY_MS * initialCameraRetryCount)
    }

    private fun scheduleLocateRetry() {
        if (destroyed) return
        if (mapLoaded || locateRetryCount >= MAX_CAMERA_RETRY_COUNT) {
            locateRequested = false
            return
        }
        locateRetryCount += 1
        mapView.postDelayed({
            if (!destroyed && locateRequested && !userInteracted) applyLocate()
        }, CAMERA_RETRY_DELAY_MS * locateRetryCount)
    }

    private fun start() {
        if (destroyed || started) return
        mapView.onStart()
        started = true
        renderPending()
    }

    private fun resume() {
        if (destroyed || resumed) return
        start()
        mapView.onResume()
        resumed = true
        renderPending()
    }

    private fun pause() {
        if (!resumed || destroyed) return
        mapView.onPause()
        resumed = false
    }

    private fun stop() {
        if (!started || destroyed) return
        pause()
        mapView.onStop()
        started = false
    }

    private fun destroy() {
        if (destroyed) return
        stop()
        mapView.onDestroy()
        map = null
        destroyed = true
    }

    private fun ensureMap(): TencentMap? {
        if (destroyed) return null
        map?.let { return it }
        val readyMap: TencentMap? = mapView.map
        if (readyMap == null) return null
        map = readyMap
        readyMap.uiSettings.apply {
            setAllGesturesEnabled(true)
            setZoomControlsEnabled(false)
            setMyLocationButtonEnabled(false)
            setCompassEnabled(false)
            setScaleViewEnabled(true)
        }
        readyMap.setOnCameraChangeListener(object : TencentMap.OnCameraChangeListener {
            override fun onCameraChange(position: CameraPosition) {
                updateMarkerScale(position.zoom)
            }

            override fun onCameraChangeFinished(position: CameraPosition) {
                updateMarkerScale(position.zoom)
            }
        })
        readyMap.setOnMapLoadedCallback {
            mapLoaded = true
            onLoaded()
            initialCameraRetryCount = 0
            currentMarker?.remove()
            currentMarker = null
            if (!userInteracted) dataCameraApplied = false
            renderPending()
        }
        return readyMap
    }
}

/** 自绘当前位置圆点，避免部分旧设备无法显示 SDK 默认定位图标。 */
private fun createCurrentLocationMarkerBitmap(density: Float, scale: Float): Bitmap {
    fun px(value: Float) = value * density * scale
    val size = px(30f).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = size / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    paint.color = AndroidColor.argb(55, 0, 122, 255)
    canvas.drawCircle(center, center, px(14f), paint)
    paint.color = AndroidColor.WHITE
    canvas.drawCircle(center, center, px(9f), paint)
    paint.color = AndroidColor.rgb(0, 122, 255)
    canvas.drawCircle(center, center, px(6.5f), paint)
    return bitmap
}

/** 轨迹标记使用位图直接绘制，保证进入地图后无需点击即可看到完整信息。 */
private fun createStartMarkerBitmap(density: Float, scale: Float): Bitmap {
    fun px(value: Float) = value * density * scale
    val width = px(44f).toInt().coerceAtLeast(1)
    val height = px(52f).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val centerX = width / 2f
    val centerY = px(20f)
    val radius = px(18f)
    val green = AndroidColor.rgb(26, 174, 122)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = green
        style = Paint.Style.FILL
    }
    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.STROKE
        strokeWidth = px(2f)
    }
    val tail = Path().apply {
        moveTo(centerX - px(7f), px(34f))
        lineTo(centerX, px(51f))
        lineTo(centerX + px(7f), px(34f))
        close()
    }
    canvas.drawPath(tail, fill)
    canvas.drawPath(tail, border)
    canvas.drawCircle(centerX, centerY, radius, fill)
    canvas.drawCircle(centerX, centerY, radius, border)

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textAlign = Paint.Align.CENTER
        textSize = px(20f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val metrics = textPaint.fontMetrics
    val baseline = centerY - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText("起", centerX, baseline, textPaint)
    return bitmap
}

private fun createEndMarkerBitmap(density: Float, scale: Float): Bitmap {
    fun px(value: Float) = value * density * scale
    val width = px(46f).toInt().coerceAtLeast(1)
    val height = px(54f).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val poleX = px(12f)
    val poleTop = px(4f)
    val poleBottom = px(48f)
    val polePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(70, 70, 76)
        style = Paint.Style.STROKE
        strokeWidth = px(2.2f)
        strokeCap = Paint.Cap.ROUND
    }
    canvas.drawLine(poleX, poleTop, poleX, poleBottom, polePaint)

    val flagLeft = poleX + px(1f)
    val flagTop = px(5f)
    val cellWidth = px(7f)
    val cellHeight = px(7f)
    val flagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawRect(flagLeft, flagTop, flagLeft + cellWidth * 4, flagTop + cellHeight * 3, flagPaint)
    flagPaint.color = AndroidColor.rgb(30, 30, 34)
    for (row in 0 until 3) {
        for (column in 0 until 4) {
            if ((row + column) % 2 == 0) {
                val left = flagLeft + cellWidth * column
                val top = flagTop + cellHeight * row
                canvas.drawRect(left, top, left + cellWidth, top + cellHeight, flagPaint)
            }
        }
    }
    flagPaint.style = Paint.Style.STROKE
    flagPaint.strokeWidth = px(1f)
    canvas.drawRect(flagLeft, flagTop, flagLeft + cellWidth * 4, flagTop + cellHeight * 3, flagPaint)

    val endpointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.rgb(231, 65, 60)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(poleX, poleBottom, px(5f), endpointPaint)
    endpointPaint.color = AndroidColor.WHITE
    endpointPaint.style = Paint.Style.STROKE
    endpointPaint.strokeWidth = px(1.5f)
    canvas.drawCircle(poleX, poleBottom, px(5f), endpointPaint)
    return bitmap
}

private fun createMaxSpeedMarkerBitmap(density: Float, speedText: String, scale: Float): Bitmap {
    fun px(value: Float) = value * density * scale
    val label = "极速 $speedText km/h"
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textSize = px(13f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val horizontalPadding = px(10f)
    val iconDiameter = px(23f)
    val iconGap = px(6f)
    val measuredWidth = horizontalPadding * 2 + iconDiameter + iconGap + textPaint.measureText(label)
    val width = maxOf(px(126f), measuredWidth).toInt().coerceAtLeast(1)
    val height = px(52f).toInt().coerceAtLeast(1)
    val bubbleBottom = px(40f)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val red = AndroidColor.rgb(232, 57, 63)
    val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = red
        style = Paint.Style.FILL
    }
    val tailTipX = width * 0.90f
    val tail = Path().apply {
        moveTo(tailTipX - px(10f), bubbleBottom - px(2f))
        lineTo(tailTipX, px(51f))
        lineTo(tailTipX + px(2f), bubbleBottom - px(2f))
        close()
    }
    canvas.drawPath(tail, bubblePaint)
    canvas.drawRoundRect(
        RectF(0f, 0f, width.toFloat(), bubbleBottom),
        px(18f),
        px(18f),
        bubblePaint,
    )

    val iconCenterX = horizontalPadding + iconDiameter / 2f
    val iconCenterY = bubbleBottom / 2f
    val gaugePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.STROKE
        strokeWidth = px(1.8f)
        strokeCap = Paint.Cap.ROUND
    }
    val gaugeRadius = iconDiameter * 0.34f
    canvas.drawArc(
        RectF(
            iconCenterX - gaugeRadius,
            iconCenterY - gaugeRadius,
            iconCenterX + gaugeRadius,
            iconCenterY + gaugeRadius,
        ),
        200f,
        140f,
        false,
        gaugePaint,
    )
    canvas.drawLine(
        iconCenterX,
        iconCenterY,
        iconCenterX + gaugeRadius * 0.68f,
        iconCenterY - gaugeRadius * 0.56f,
        gaugePaint,
    )
    canvas.drawCircle(iconCenterX, iconCenterY, px(1.4f), gaugePaint)

    val metrics = textPaint.fontMetrics
    val baseline = iconCenterY - (metrics.ascent + metrics.descent) / 2f
    canvas.drawText(label, horizontalPadding + iconDiameter + iconGap, baseline, textPaint)
    return bitmap
}

private fun markerSpeedText(speedKmh: Double): String =
    (speedKmh.coerceAtLeast(0.0) * 10.0).roundToInt().div(10.0).toString()

private fun validLatLng(latitude: Double?, longitude: Double?): LatLng? {
    if (latitude == null || longitude == null) return null
    if (!latitude.isFinite() || !longitude.isFinite()) return null
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
    if (latitude == 0.0 && longitude == 0.0) return null
    return LatLng(latitude, longitude)
}

private fun isValidTrackPoint(point: TrackPoint): Boolean =
    validLatLng(point.latitude, point.longitude) != null

private fun TrackPoint.toLatLng(): LatLng = LatLng(latitude, longitude)

private fun speedColor(speedKmh: Double): Int = when {
    speedKmh >= 45 -> AndroidColor.rgb(255, 59, 48)
    speedKmh >= 20 -> AndroidColor.rgb(255, 196, 0)
    else -> AndroidColor.rgb(49, 200, 90)
}

private fun hasSpan(points: List<LatLng>): Boolean {
    val first = points.first()
    return points.any { point ->
        kotlin.math.abs(point.latitude - first.latitude) > 0.000001 ||
            kotlin.math.abs(point.longitude - first.longitude) > 0.000001
    }
}

private fun scaleBucketForZoom(zoom: Float): Int = when {
    zoom < 12f -> 0
    zoom < 14f -> 1
    zoom < 16f -> 2
    zoom < 18f -> 3
    else -> 4
}

private fun markerScaleForBucket(bucket: Int): Float = when (bucket) {
    0 -> 0.62f
    1 -> 0.70f
    2 -> 0.76f
    3 -> 0.84f
    else -> 0.92f
}

private val DEFAULT_MAP_CENTER = LatLng(35.8617, 104.1954)
private const val DEFAULT_MAP_ZOOM = 3.8f
private const val DEFAULT_LOCATION_ZOOM = 16f
private const val DEFAULT_MARKER_ZOOM = 15f
private const val MAX_CAMERA_RETRY_COUNT = 3
private const val CAMERA_RETRY_DELAY_MS = 250L
private const val TRACK_MAP_TAG = "BmsHudTrackMap"
