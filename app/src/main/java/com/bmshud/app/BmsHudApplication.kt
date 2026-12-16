package com.bmshud.app

import android.app.Application
import com.bmshud.app.data.AppPreferences
import com.bmshud.app.data.HistoryStore
import com.bmshud.app.data.WallpaperStore
import com.bmshud.app.diagnostics.CrashRecorder
import com.bmshud.app.runtime.BmsRuntime
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.LastBatteryCapacity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.tencent.tencentmap.mapsdk.maps.TencentMapInitializer

class BmsHudApplication : Application() {
    lateinit var crashRecorder: CrashRecorder
        private set
    lateinit var preferences: AppPreferences
        private set
    lateinit var historyStore: HistoryStore
        private set
    lateinit var runtime: BmsRuntime
        private set

    @Synchronized
    fun changeSettings(transform: (AppSettings) -> AppSettings) {
        val state = runtime.state.value
        val previous = state.settings.lastDeviceAddress
        val updated = transform(state.settings)
        val changed = !previous.equals(updated.lastDeviceAddress, ignoreCase = true)
        if (changed && previous.isNotBlank()) {
            preferences.saveBatteryCapacity(previous, state.lastBatteryCapacity.takeIf { updated.lastDeviceAddress.isNotBlank() })
        }
        preferences.save(updated)
        runtime.setSettings(updated, if (changed) preferences.loadBatteryCapacity(updated.lastDeviceAddress) else state.lastBatteryCapacity)
    }

    private var lastCapacityWriteAt = 0L

    @Synchronized
    fun rememberCapacity(address: String, reading: LastBatteryCapacity) {
        val state = runtime.state.value
        if (address.isBlank() || !address.equals(state.settings.lastDeviceAddress, ignoreCase = true)) return
        runtime.setLastBatteryCapacity(reading)
        // 同一连接中限制写盘频率，断开时再保存最后一帧。
        if (state.lastBatteryCapacity == null || reading.receivedAt - lastCapacityWriteAt !in 0L until 30_000L) {
            preferences.saveBatteryCapacity(address, reading)
            lastCapacityWriteAt = reading.receivedAt
        }
    }

    @Synchronized
    fun flushCapacity() {
        val state = runtime.state.value
        val address = state.settings.lastDeviceAddress
        if (address.isNotBlank() && state.lastBatteryCapacity != null && lastCapacityWriteAt != 0L) {
            preferences.saveBatteryCapacity(address, state.lastBatteryCapacity)
        }
        lastCapacityWriteAt = 0L
    }

    override fun onCreate() {
        super.onCreate()
        // 尽早安装，覆盖地图、设置读取和运行时初始化阶段的未捕获异常。
        crashRecorder = CrashRecorder(this).also(CrashRecorder::install)
        // 腾讯地图要求在创建任何 MapView 前同步隐私协议状态，否则不会加载底图。
        if (resources.getBoolean(R.bool.has_map_key)) TencentMapInitializer.setAgreePrivacy(true)
        preferences = AppPreferences(this)
        historyStore = HistoryStore(this)
        val savedSettings = preferences.load()
        // 旧版本只保存相册 Uri；升级时复制到私有目录，避免原图删除后壁纸消失。
        val migratedWallpaperUri = WallpaperStore(this).migrateLegacyWallpaper(savedSettings.wallpaperUri)
        if (migratedWallpaperUri != savedSettings.wallpaperUri) {
            preferences.saveWallpaperUri(migratedWallpaperUri)
        }
        runtime = BmsRuntime(savedSettings.copy(wallpaperUri = migratedWallpaperUri),
            preferences.loadBatteryCapacity(savedSettings.lastDeviceAddress))
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                synchronized(historyStore) {
                    historyStore.recoverRide()
                    runtime.loadHistory(historyStore.loadRides(), historyStore.loadSpeeds())
                }
            }.onFailure { runtime.addLog("读取历史失败：${it.message}") }
        }
    }
}
