package com.bmshud.app

import android.app.Application
import com.bmshud.app.data.AppPreferences
import com.bmshud.app.data.HistoryStore
import com.bmshud.app.data.WallpaperStore
import com.bmshud.app.diagnostics.CrashRecorder
import com.bmshud.app.runtime.BmsRuntime
import com.bmshud.app.model.AppSettings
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
        val updated = transform(runtime.state.value.settings)
        preferences.save(updated)
        runtime.setSettings(updated)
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
        runtime = BmsRuntime(savedSettings.copy(wallpaperUri = migratedWallpaperUri))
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
