package com.bmshud.app

import android.app.Application
import com.bmshud.app.data.AppPreferences
import com.bmshud.app.data.HistoryStore
import com.bmshud.app.data.WallpaperStore
import com.bmshud.app.diagnostics.CrashRecorder
import com.bmshud.app.runtime.BmsRuntime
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

    override fun onCreate() {
        super.onCreate()
        // 尽早安装，覆盖地图、设置读取和运行时初始化阶段的未捕获异常。
        crashRecorder = CrashRecorder(this).also(CrashRecorder::install)
        // 腾讯地图要求在创建任何 MapView 前同步隐私协议状态，否则不会加载底图。
        TencentMapInitializer.setAgreePrivacy(true)
        preferences = AppPreferences(this)
        historyStore = HistoryStore(this)
        val savedSettings = preferences.load()
        // 旧版本只保存相册 Uri；升级时复制到私有目录，避免原图删除后壁纸消失。
        val migratedWallpaperUri = WallpaperStore(this).migrateLegacyWallpaper(savedSettings.wallpaperUri)
        if (migratedWallpaperUri != savedSettings.wallpaperUri) {
            preferences.saveWallpaperUri(migratedWallpaperUri)
        }
        runtime = BmsRuntime(savedSettings.copy(wallpaperUri = migratedWallpaperUri)).also {
            val rides = historyStore.loadRides()
            it.setRideHistory(rides)
            it.setTrack(rides.firstOrNull { record -> record.track.size >= 2 }?.track.orEmpty())
            it.setSpeedHistory(historyStore.loadSpeeds())
        }
    }
}
