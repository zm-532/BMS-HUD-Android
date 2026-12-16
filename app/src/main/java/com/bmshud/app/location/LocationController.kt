package com.bmshud.app.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.tencent.map.geolocation.TencentLocation
import com.tencent.map.geolocation.TencentLocationListener
import com.tencent.map.geolocation.TencentLocationManager
import com.tencent.map.geolocation.TencentLocationRequest

class LocationController(
    context: Context,
    private val onLocation: (GpsFix) -> Unit,
    private val onGpsSpeed: (GpsFix) -> Unit,
    private val onProviderState: (Boolean) -> Unit,
) : LocationListener {
    private val locationManager = context.getSystemService(LocationManager::class.java)
    private val appContext = context.applicationContext
    private var started = false
    private var registeredAtElapsedMs = 0L
    private var lastRegistrationAttemptElapsedMs = 0L
    private var lastLocationReceivedElapsedMs = 0L
    private var lastGpsFixElapsedMs = 0L
    private val registeredProviders = ProviderRegistry()

    private var tencentManager: TencentLocationManager? = null
    private var tencentThread: HandlerThread? = null
    private var tencentRequested = false
    private var tencentRequestStartedAtElapsedMs = 0L
    private var lastTencentFixElapsedMs = 0L
    private var lastTencentStatusLog = ""
    private var lastTencentStatusLogElapsedMs = 0L

    private val tencentListener = object : TencentLocationListener {
        override fun onLocationChanged(location: TencentLocation?, error: Int, reason: String?) {
            if (error != TencentLocation.ERROR_OK || location == null) {
                Log.w(TAG, "腾讯定位回调失败：$error ${reason.orEmpty()}")
                return
            }
            val receivedElapsedMs = SystemClock.elapsedRealtime()
            lastTencentFixElapsedMs = receivedElapsedMs
            lastLocationReceivedElapsedMs = receivedElapsedMs
            emitTencentLocation(location, receivedElapsedMs)
        }

        override fun onStatusUpdate(name: String?, status: Int, desc: String?) {
            if (status == TencentLocationListener.STATUS_LOCATION_SWITCH_OFF ||
                status == TencentLocationListener.STATUS_DISABLED ||
                status == TencentLocationListener.STATUS_DENIED
            ) {
                onProviderState(false)
            } else if (status == TencentLocationListener.STATUS_ENABLED ||
                status == TencentLocationListener.STATUS_GPS_AVAILABLE
            ) {
                onProviderState(true)
            }
            val statusLog = "${name.orEmpty()} $status ${desc.orEmpty()}"
            val now = SystemClock.elapsedRealtime()
            // 部分设备每秒重复上报同一状态，只记录变化或周期性心跳，避免日志长期刷屏。
            if (statusLog != lastTencentStatusLog ||
                now - lastTencentStatusLogElapsedMs >= TENCENT_STATUS_LOG_INTERVAL_MS
            ) {
                lastTencentStatusLog = statusLog
                lastTencentStatusLogElapsedMs = now
                Log.d(TAG, "腾讯定位状态：$statusLog")
            }
        }
    }

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
        appContext,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (!hasPermission()) return false
        val now = SystemClock.elapsedRealtime()
        if (started && !shouldRefresh(now)) return true
        if (started && now - lastRegistrationAttemptElapsedMs < REGISTRATION_RETRY_INTERVAL_MS) return true

        lastRegistrationAttemptElapsedMs = now
        stopUpdatesForRestart()

        // 腾讯定位负责 Wi-Fi、基站和 GPS 融合，坐标统一为腾讯地图使用的 GCJ-02。
        val tencentStarted = appContext.resources.getBoolean(com.bmshud.app.R.bool.has_location_key) && startTencentLocation(now)
        val nativeStarted = startNativeLocation()
        started = tencentStarted || nativeStarted
        if (started) {
            registeredAtElapsedMs = now
            publishTencentLastKnownLocation(now)
            publishBestLastKnownLocation(now)
        }
        onProviderState(started && (tencentStarted || anyNativeProviderEnabled()))
        return started
    }

    private fun startTencentLocation(now: Long): Boolean {
        val manager = runCatching {
            TencentLocationManager.getInstance(appContext).also {
                it.setCoordinateType(TencentLocationManager.COORDINATE_TYPE_GCJ02)
            }
        }.onFailure {
            Log.w(TAG, "腾讯定位 SDK 初始化失败", it)
        }.getOrNull() ?: run {
            tencentRequested = false
            return false
        }
        tencentManager = manager
        val thread = tencentThread ?: HandlerThread("bms-hud-tencent-location").also {
            it.start()
            tencentThread = it
        }
        if (tencentRequestStartedAtElapsedMs == 0L) tencentRequestStartedAtElapsedMs = now
        lastTencentFixElapsedMs = 0L
        val request = TencentLocationRequest.create()
            .setInterval(TENCENT_INTERVAL_MS)
            .setRequestLevel(TencentLocationRequest.REQUEST_LEVEL_GEO)
            .setAllowCache(true)
            .setAllowGPS(true)
            .setAllowEnhancedFeatures(true)
        val result = runCatching {
            manager.requestLocationUpdates(request, tencentListener, thread.looper)
        }.onFailure {
            Log.w(TAG, "腾讯定位 SDK 请求失败", it)
        }.getOrDefault(TENCENT_REQUEST_FAILED)
        tencentRequested = result == TencentLocation.ERROR_OK
        if (!tencentRequested) {
            Log.w(TAG, "腾讯定位 SDK 返回错误码：$result")
            tencentRequestStartedAtElapsedMs = 0L
        }
        return tencentRequested
    }

    @SuppressLint("MissingPermission")
    private fun startNativeLocation(): Boolean {
        val newlyRegisteredProviders = linkedSetOf<String>()
        providerCandidates().forEach { provider ->
            val intervalMs = if (provider == LocationManager.GPS_PROVIDER) GPS_INTERVAL_MS else FALLBACK_INTERVAL_MS
            if (registerNativeProvider(provider, intervalMs)) newlyRegisteredProviders += provider
        }
        registeredProviders.replace(newlyRegisteredProviders)
        return newlyRegisteredProviders.isNotEmpty()
    }

    @SuppressLint("MissingPermission")
    private fun registerNativeProvider(provider: String, intervalMs: Long): Boolean = runCatching {
        // 显式指定主线程 Looper，避免服务工作线程重试时旧安卓无法创建回调 Handler。
        locationManager.requestLocationUpdates(provider, intervalMs, 0f, this, Looper.getMainLooper())
        true
    }.getOrDefault(false)

    private fun providerCandidates(): List<String> {
        val available = runCatching { locationManager.allProviders.toSet() }.getOrDefault(emptySet())
        return listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            FUSED_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).filter { it in available }.distinct()
    }

    private fun anyNativeProviderEnabled(): Boolean = registeredProviders.snapshot().any { provider ->
        provider != LocationManager.PASSIVE_PROVIDER &&
            runCatching { locationManager.isProviderEnabled(provider) }.getOrDefault(false)
    }

    private fun shouldRefresh(now: Long): Boolean {
        val reference = lastLocationReceivedElapsedMs.takeIf { it > 0 } ?: registeredAtElapsedMs
        return reference <= 0 || now - reference >= LOCATION_CALLBACK_STALE_MS
    }

    @SuppressLint("MissingPermission")
    private fun publishTencentLastKnownLocation(now: Long) {
        val location = runCatching { tencentManager?.lastKnownLocation }.getOrNull() ?: return
        val locationTime = location.time
        if (locationTime > 0 && System.currentTimeMillis() - locationTime > MAX_LAST_KNOWN_AGE_MS) return
        lastTencentFixElapsedMs = now
        lastLocationReceivedElapsedMs = now
        emitTencentLocation(location, now)
    }

    @SuppressLint("MissingPermission")
    private fun publishBestLastKnownLocation(now: Long) {
        if (!shouldAcceptNativeLocation(now)) return
        val best = registeredProviders.snapshot().mapNotNull { provider ->
            runCatching { locationManager.getLastKnownLocation(provider) }.getOrNull()
        }.filter(::hasValidCoordinate)
            .map { location -> location to locationAgeMs(location, now) }
            .filter { (_, ageMs) -> ageMs <= MAX_LAST_KNOWN_AGE_MS }
            .minWithOrNull(
                compareBy<Pair<Location, Long>> { it.second }.thenBy { pair ->
                    if (pair.first.hasAccuracy()) pair.first.accuracy else Float.MAX_VALUE
                },
            )
            ?.first
            ?: return

        // 原生历史定位只负责兜底把地图放到用户附近，不复用其中可能过期的速度。
        emitNativeLocation(best, allowStale = true, receivedElapsedMs = now)
    }

    private fun shouldAcceptNativeLocation(now: Long): Boolean {
        if (!tencentRequested) return true
        if (lastTencentFixElapsedMs > 0) {
            return now - lastTencentFixElapsedMs >= TENCENT_STALE_MS
        }
        return now - tencentRequestStartedAtElapsedMs >= TENCENT_NATIVE_FALLBACK_DELAY_MS
    }

    private fun stopUpdatesForRestart() {
        runCatching { tencentManager?.removeUpdates(tencentListener) }
        runCatching { locationManager.removeUpdates(this) }
        registeredProviders.clear()
        tencentRequested = false
        lastTencentFixElapsedMs = 0L
        tencentRequestStartedAtElapsedMs = 0L
    }

    fun stop() {
        stopUpdatesForRestart()
        started = false
        registeredAtElapsedMs = 0L
        lastRegistrationAttemptElapsedMs = 0L
        lastLocationReceivedElapsedMs = 0L
        lastGpsFixElapsedMs = 0L
        tencentManager = null
        tencentThread?.quitSafely()
        tencentThread = null
        lastTencentStatusLog = ""
        lastTencentStatusLogElapsedMs = 0L
        onProviderState(false)
    }

    override fun onLocationChanged(location: Location) {
        emitNativeLocation(location, allowStale = false, receivedElapsedMs = SystemClock.elapsedRealtime())
    }

    private fun emitNativeLocation(location: Location, allowStale: Boolean, receivedElapsedMs: Long) {
        val sampleElapsedMs = (location.elapsedRealtimeNanos / 1_000_000L)
            .takeIf { it > 0 }
            ?: receivedElapsedMs
        val sampleAgeMs = (receivedElapsedMs - sampleElapsedMs).coerceAtLeast(0L)
        if (!hasValidCoordinate(location)) return
        if (!allowStale && sampleAgeMs > MAX_LOCATION_AGE_MS) return
        val provider = location.provider.orEmpty()
        val speed = if (!allowStale && location.hasSpeed()) location.speed.toDouble() else null
        val speedAccuracy = if (!allowStale && location.hasSpeedAccuracy()) {
            location.speedAccuracyMetersPerSecond.toDouble().takeIf { it.isFinite() && it >= 0 }
        } else null
        val sampleWallTime = if (allowStale) {
            location.time.takeIf { it > 0 } ?: (System.currentTimeMillis() - sampleAgeMs)
        } else {
            System.currentTimeMillis() - sampleAgeMs
        }

        if (provider == LocationManager.GPS_PROVIDER) {
            lastGpsFixElapsedMs = sampleElapsedMs
            if (speed != null) {
                // 系统 GPS 多普勒速度通常比地图 SDK 的融合速度更新更快；这里只取速度，避免坐标系混用。
                onGpsSpeed(
                    GpsFix(
                        latitude = location.latitude,
                        longitude = location.longitude,
                        timestamp = sampleWallTime,
                        accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
                        reportedSpeedMps = speed,
                        altitudeM = if (location.hasAltitude()) location.altitude else null,
                        elapsedRealtimeMs = sampleElapsedMs,
                        speedAccuracyMps = speedAccuracy,
                        provider = provider,
                        coordinateUsable = false,
                    ),
                )
            }
        }

        if (!shouldAcceptNativeLocation(receivedElapsedMs)) return
        lastLocationReceivedElapsedMs = receivedElapsedMs
        if (provider != LocationManager.GPS_PROVIDER &&
            lastGpsFixElapsedMs > 0 && sampleElapsedMs - lastGpsFixElapsedMs <= GPS_PROVIDER_FRESH_MS
        ) {
            // 卫星定位正常时不混入其他原生定位源，避免定位源交替造成速度和坐标跳变。
            return
        }
        // Android Location 坐标为 WGS-84；进入腾讯地图、里程和轨迹链路前统一转成 GCJ-02。
        // 上方 onGpsSpeed 只读取多普勒速度且禁用坐标，因此不参与转换。
        val mapCoordinate = Gcj02CoordinateConverter.fromWgs84(
            latitude = location.latitude,
            longitude = location.longitude,
        )
        onLocation(
            GpsFix(
                latitude = mapCoordinate.latitude,
                longitude = mapCoordinate.longitude,
                timestamp = sampleWallTime,
                accuracyM = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
                reportedSpeedMps = speed,
                altitudeM = if (location.hasAltitude()) location.altitude else null,
                elapsedRealtimeMs = sampleElapsedMs,
                speedAccuracyMps = speedAccuracy,
                provider = provider,
            ),
        )
    }

    private fun emitTencentLocation(location: TencentLocation, receivedElapsedMs: Long) {
        val latitude = location.latitude
        val longitude = location.longitude
        if (!latitude.isFinite() || !longitude.isFinite() ||
            latitude !in -90.0..90.0 || longitude !in -180.0..180.0 ||
            (latitude == 0.0 && longitude == 0.0)
        ) return
        val elapsedRealtimeMs = location.elapsedRealtime.takeIf { it > 0 } ?: receivedElapsedMs
        val speed = location.speed.toDouble().takeIf { it.isFinite() && it >= 0.0 }
        val timestamp = location.time.takeIf { it > 0 } ?: System.currentTimeMillis()
        onLocation(
            GpsFix(
                latitude = latitude,
                longitude = longitude,
                timestamp = timestamp,
                accuracyM = location.accuracy.toDouble().takeIf { it.isFinite() && it >= 0f },
                reportedSpeedMps = speed,
                altitudeM = location.altitude.takeIf { it.isFinite() },
                elapsedRealtimeMs = elapsedRealtimeMs,
                speedAccuracyMps = null,
                provider = "tencent",
            ),
        )
    }

    private fun hasValidCoordinate(location: Location): Boolean =
        location.latitude.isFinite() && location.longitude.isFinite() &&
            location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0 &&
            !(location.latitude == 0.0 && location.longitude == 0.0)

    private fun locationAgeMs(location: Location, nowElapsedMs: Long): Long {
        val elapsedMs = (location.elapsedRealtimeNanos / 1_000_000L).takeIf { it > 0 }
        if (elapsedMs != null) return (nowElapsedMs - elapsedMs).coerceAtLeast(0L)
        val wallTime = location.time.takeIf { it > 0 } ?: return Long.MAX_VALUE
        return (System.currentTimeMillis() - wallTime).coerceAtLeast(0L)
    }

    override fun onProviderEnabled(provider: String) = onProviderState(true)

    override fun onProviderDisabled(provider: String) {
        onProviderState(tencentRequested || anyNativeProviderEnabled())
    }

    @Deprecated("兼容旧版 LocationListener")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    companion object {
        private const val TAG = "BmsHudLocation"
        private const val FUSED_PROVIDER = "fused"
        private const val GPS_INTERVAL_MS = 500L
        private const val FALLBACK_INTERVAL_MS = 1_000L
        private const val TENCENT_INTERVAL_MS = 1_000L
        private const val GPS_PROVIDER_FRESH_MS = 5_000L
        private const val MAX_LOCATION_AGE_MS = 15_000L
        private const val MAX_LAST_KNOWN_AGE_MS = 30 * 60_000L
        private const val LOCATION_CALLBACK_STALE_MS = 15_000L
        private const val REGISTRATION_RETRY_INTERVAL_MS = 15_000L
        private const val TENCENT_NATIVE_FALLBACK_DELAY_MS = 8_000L
        private const val TENCENT_STALE_MS = 30_000L
        private const val TENCENT_STATUS_LOG_INTERVAL_MS = 60_000L
        private const val TENCENT_REQUEST_FAILED = -1
    }
}
