package com.bmshud.app.data

import android.content.Context
import com.bmshud.app.location.SpeedCalculator
import com.bmshud.app.model.AppSettings
import com.bmshud.app.model.AntBleChannel
import com.bmshud.app.model.BmsProfile
import com.bmshud.app.model.ControllerProfile
import com.bmshud.app.model.DEFAULT_DASHBOARD_METRIC_KEYS
import com.bmshud.app.model.LastBatteryCapacity
import org.json.JSONObject

class AppPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("bms_hud_settings", Context.MODE_PRIVATE)
    private val batteryReadings = context.getSharedPreferences("battery_readings", Context.MODE_PRIVATE)

    fun loadBatteryCapacity(address: String): LastBatteryCapacity? {
        val raw = batteryReadings.getString(address.uppercase(), null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            LastBatteryCapacity(json.getDouble("ah"), json.getLong("receivedAt"), json.getBoolean("estimated"))
                .takeIf { it.ah.isFinite() && it.ah >= 0 && it.receivedAt > 0 }
        }.getOrNull()
    }

    fun saveBatteryCapacity(address: String, reading: LastBatteryCapacity?) {
        val json = reading?.let {
            JSONObject().put("ah", it.ah).put("receivedAt", it.receivedAt).put("estimated", it.estimated).toString()
        }
        batteryReadings.edit().putString(address.uppercase(), json).apply()
    }

    fun load(): AppSettings = AppSettings(
        profile = BmsProfile.fromKey(stringPreference(KEY_PROFILE, BmsProfile.ANT.key)),
        antBleChannel = AntBleChannel.fromKey(stringPreference(KEY_ANT_CHANNEL, "ffe1")),
        antBleChannelsByDevice = loadAntBleChannels(),
        bleNamePrefix = stringPreference(KEY_BLE_PREFIX, ""),
        lanbaoMatchCode = normalizeLanbaoMatchCode(stringPreference(KEY_LANBAO_MATCH_CODE, "")),
        controllerProfile = ControllerProfile.fromKey(stringPreference(KEY_CONTROLLER_PROFILE, "")),
        controllerBleNamePrefix = stringPreference(KEY_CONTROLLER_BLE_PREFIX, ""),
        yanxinControllerPassword = normalizeYanxinPassword(stringPreference(KEY_YANXIN_PASSWORD, "")),
        xiaohaoControllerPassword = normalizeXiaohaoPassword(stringPreference(KEY_XIAOHAO_PASSWORD, "")),
        geruiteControllerPassword = normalizeGeruitePassword(stringPreference(KEY_GERUITE_PASSWORD, "")),
        theme = stringPreference(KEY_THEME, "classic"),
        deltaUnit = stringPreference(KEY_DELTA_UNIT, "mv"),
        autoBrightnessEnabled = booleanPreference(KEY_AUTO_BRIGHTNESS, false),
        brightnessLevel = normalizeBrightnessLevel(floatPreference(KEY_BRIGHTNESS_LEVEL, 0.9f)),
        petVisible = booleanPreference(KEY_PET_VISIBLE, true),
        wallpaperUri = stringPreference(KEY_WALLPAPER_URI, ""),
        rangeCoefficientKmPerAh = nullableDoublePreference(KEY_RANGE_COEFFICIENT),
        speedCorrectionPercent = SpeedCalculator.normalizeCorrection(
            floatPreference(KEY_SPEED_CORRECTION_PERCENT, 0f).toDouble(),
        ),
        powerGaugeMaxW = intPreference(KEY_POWER_MAX, 10_000).coerceAtLeast(100),
        gaugeMode = normalizeGaugeMode(stringPreference(KEY_GAUGE_MODE, "power")),
        speedGaugeMaxKmh = normalizeSpeedGaugeMaxKmh(intPreference(KEY_SPEED_GAUGE_MAX, 120)),
        keepScreenOn = booleanPreference(KEY_KEEP_SCREEN_ON, true),
        vehicleName = stringPreference(KEY_VEHICLE_NAME, "车辆名称").ifBlank { "车辆名称" },
        lastDeviceAddress = stringPreference(KEY_LAST_DEVICE_ADDRESS, ""),
        lastDeviceName = stringPreference(KEY_LAST_DEVICE_NAME, ""),
        resumeConnection = booleanPreference(KEY_RESUME_CONNECTION, false),
        controllerLastDeviceAddress = stringPreference(KEY_CONTROLLER_LAST_DEVICE_ADDRESS, ""),
        controllerLastDeviceName = stringPreference(KEY_CONTROLLER_LAST_DEVICE_NAME, ""),
        resumeControllerConnection = booleanPreference(KEY_RESUME_CONTROLLER_CONNECTION, false),
        dashboardMetricKeys = dashboardMetricKeysPreference(
            stringPreference(KEY_DASHBOARD_METRICS, DEFAULT_DASHBOARD_METRIC_KEYS.joinToString(",")),
        ),
        speedSource = stringPreference(KEY_SPEED_SOURCE, "gps").takeIf { it in SPEED_SOURCES } ?: "gps",
        tirePreset = stringPreference(KEY_TIRE_PRESET, "custom"),
        wheelCircumferenceMm = stringPreference(KEY_WHEEL_CIRCUMFERENCE_MM, ""),
        controllerReductionRatio = stringPreference(KEY_CONTROLLER_REDUCTION_RATIO, "1").ifBlank { "1" },
        controllerRpmType = stringPreference(KEY_CONTROLLER_RPM_TYPE, "mechanical")
            .takeIf { it in RPM_TYPES } ?: "mechanical",
        controllerPolePairs = stringPreference(KEY_CONTROLLER_POLE_PAIRS, ""),
    )

    /** 兼容旧版本曾以不同类型写入的设置值，避免覆盖安装后 SharedPreferences 强转导致启动闪退。 */
    private fun stringPreference(key: String, default: String): String =
        preferenceString(preferences.all[key], default)

    private fun booleanPreference(key: String, default: Boolean): Boolean =
        preferenceBoolean(preferences.all[key], default)

    private fun floatPreference(key: String, default: Float): Float =
        preferenceFloat(preferences.all[key], default)

    private fun intPreference(key: String, default: Int): Int =
        preferenceInt(preferences.all[key], default)

    private fun nullableDoublePreference(key: String): Double? =
        preferenceDoubleOrNull(preferences.all[key])

    fun save(settings: AppSettings) {
        preferences.edit()
            .putString(KEY_PROFILE, settings.profile.key)
            .putString(KEY_ANT_CHANNEL, settings.antBleChannel.key)
            .putString(KEY_ANT_DEVICE_CHANNELS, JSONObject().apply {
                settings.antBleChannelsByDevice.forEach { (address, channel) -> put(address, channel.key) }
            }.toString())
            .putString(KEY_BLE_PREFIX, settings.bleNamePrefix.trim())
            .putString(KEY_LANBAO_MATCH_CODE, normalizeLanbaoMatchCode(settings.lanbaoMatchCode))
            .putString(KEY_CONTROLLER_PROFILE, settings.controllerProfile.key)
            .putString(KEY_CONTROLLER_BLE_PREFIX, settings.controllerBleNamePrefix.trim())
            .putString(KEY_YANXIN_PASSWORD, normalizeYanxinPassword(settings.yanxinControllerPassword))
            .putString(KEY_XIAOHAO_PASSWORD, normalizeXiaohaoPassword(settings.xiaohaoControllerPassword))
            .putString(KEY_GERUITE_PASSWORD, normalizeGeruitePassword(settings.geruiteControllerPassword))
            .putString(KEY_THEME, settings.theme)
            .putString(KEY_DELTA_UNIT, settings.deltaUnit)
            .putBoolean(KEY_AUTO_BRIGHTNESS, settings.autoBrightnessEnabled)
            .putFloat(KEY_BRIGHTNESS_LEVEL, normalizeBrightnessLevel(settings.brightnessLevel))
            .putBoolean(KEY_PET_VISIBLE, settings.petVisible)
            .putString(KEY_WALLPAPER_URI, settings.wallpaperUri)
            .putString(KEY_RANGE_COEFFICIENT, settings.rangeCoefficientKmPerAh?.toString())
            .putFloat(
                KEY_SPEED_CORRECTION_PERCENT,
                SpeedCalculator.normalizeCorrection(settings.speedCorrectionPercent).toFloat(),
            )
            .putInt(KEY_POWER_MAX, settings.powerGaugeMaxW.coerceAtLeast(100))
            .putString(KEY_GAUGE_MODE, normalizeGaugeMode(settings.gaugeMode))
            .putInt(KEY_SPEED_GAUGE_MAX, normalizeSpeedGaugeMaxKmh(settings.speedGaugeMaxKmh))
            .putBoolean(KEY_KEEP_SCREEN_ON, settings.keepScreenOn)
            .putString(KEY_VEHICLE_NAME, settings.vehicleName.take(20))
            .putString(KEY_LAST_DEVICE_ADDRESS, settings.lastDeviceAddress)
            .putString(KEY_LAST_DEVICE_NAME, settings.lastDeviceName)
            .putBoolean(KEY_RESUME_CONNECTION, settings.resumeConnection)
            .putString(KEY_CONTROLLER_LAST_DEVICE_ADDRESS, settings.controllerLastDeviceAddress)
            .putString(KEY_CONTROLLER_LAST_DEVICE_NAME, settings.controllerLastDeviceName)
            .putBoolean(KEY_RESUME_CONTROLLER_CONNECTION, settings.resumeControllerConnection)
            .putString(KEY_DASHBOARD_METRICS, settings.dashboardMetricKeys.take(9).joinToString(","))
            .putString(KEY_SPEED_SOURCE, settings.speedSource)
            .putString(KEY_TIRE_PRESET, settings.tirePreset)
            .putString(KEY_WHEEL_CIRCUMFERENCE_MM, settings.wheelCircumferenceMm)
            .putString(KEY_CONTROLLER_REDUCTION_RATIO, settings.controllerReductionRatio)
            .putString(KEY_CONTROLLER_RPM_TYPE, settings.controllerRpmType)
            .putString(KEY_CONTROLLER_POLE_PAIRS, settings.controllerPolePairs)
            .apply()
    }

    /** 启动迁移壁纸时只更新对应字段，避免覆盖其他已经保存的设置。 */
    fun saveWallpaperUri(uri: String) {
        preferences.edit().putString(KEY_WALLPAPER_URI, uri).apply()
    }

    private fun loadAntBleChannels(): Map<String, AntBleChannel> = runCatching {
        val json = JSONObject(stringPreference(KEY_ANT_DEVICE_CHANNELS, "{}"))
        buildMap {
            json.keys().forEach { address ->
                put(address.uppercase(java.util.Locale.ROOT), AntBleChannel.fromKey(json.optString(address)))
            }
        }
    }.getOrDefault(emptyMap())

    companion object {
        private const val KEY_PROFILE = "profile"
        private const val KEY_ANT_CHANNEL = "ant_ble_channel"
        private const val KEY_ANT_DEVICE_CHANNELS = "ant_ble_device_channels"
        private const val KEY_BLE_PREFIX = "ble_name_prefix"
        private const val KEY_LANBAO_MATCH_CODE = "lanbao_match_code"
        private const val KEY_CONTROLLER_PROFILE = "controller_profile"
        private const val KEY_CONTROLLER_BLE_PREFIX = "controller_ble_name_prefix"
        private const val KEY_YANXIN_PASSWORD = "yanxin_controller_password"
        private const val KEY_XIAOHAO_PASSWORD = "xiaohao_controller_password"
        private const val KEY_GERUITE_PASSWORD = "geruite_controller_password"
        private const val KEY_THEME = "theme"
        private const val KEY_DELTA_UNIT = "delta_unit"
        private const val KEY_AUTO_BRIGHTNESS = "auto_brightness_enabled"
        private const val KEY_BRIGHTNESS_LEVEL = "brightness_level"
        private const val KEY_PET_VISIBLE = "pet_visible"
        private const val KEY_WALLPAPER_URI = "wallpaper_uri"
        private const val KEY_RANGE_COEFFICIENT = "range_coefficient"
        private const val KEY_SPEED_CORRECTION_PERCENT = "speed_correction_percent"
        private const val KEY_POWER_MAX = "power_max"
        private const val KEY_GAUGE_MODE = "gauge_mode"
        private const val KEY_SPEED_GAUGE_MAX = "speed_gauge_max_kmh"
        private const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        private const val KEY_VEHICLE_NAME = "vehicle_name"
        private const val KEY_LAST_DEVICE_ADDRESS = "last_device_address"
        private const val KEY_LAST_DEVICE_NAME = "last_device_name"
        private const val KEY_RESUME_CONNECTION = "resume_connection"
        private const val KEY_CONTROLLER_LAST_DEVICE_ADDRESS = "controller_last_device_address"
        private const val KEY_CONTROLLER_LAST_DEVICE_NAME = "controller_last_device_name"
        private const val KEY_RESUME_CONTROLLER_CONNECTION = "resume_controller_connection"
        private const val KEY_DASHBOARD_METRICS = "dashboard_metric_keys"
        private const val KEY_SPEED_SOURCE = "speed_source"
        private const val KEY_TIRE_PRESET = "controller_tire_preset"
        private const val KEY_WHEEL_CIRCUMFERENCE_MM = "controller_wheel_circumference_mm"
        private const val KEY_CONTROLLER_REDUCTION_RATIO = "controller_reduction_ratio"
        private const val KEY_CONTROLLER_RPM_TYPE = "controller_rpm_type"
        private const val KEY_CONTROLLER_POLE_PAIRS = "controller_pole_pairs"
        private val SPEED_SOURCES = setOf("gps", "controller", "auto")
        private val RPM_TYPES = setOf("mechanical", "electrical")

        private fun normalizeYanxinPassword(value: String): String =
            value.filter { it.code in 0x20..0x7e }.take(4)

        private fun normalizeLanbaoMatchCode(value: String): String =
            value.filter(Char::isDigit).take(6)

        private fun normalizeXiaohaoPassword(value: String): String =
            value.filter { it.code in 0x20..0x7e }.take(6)

        private fun normalizeGeruitePassword(value: String): String =
            value.filter(Char::isDigit).take(6)

        private fun dashboardMetricKeysPreference(value: String): List<String> {
            val raw = value.split(',').map(String::trim).filter(String::isNotEmpty)
            val hadLegacyRemainingCapacity = raw.any { it == "remainingCapacity" }
            val normalized = raw.filterNot { it == "remainingCapacity" }.distinct().toMutableList()
            if (hadLegacyRemainingCapacity) DEFAULT_DASHBOARD_METRIC_KEYS.forEach { key ->
                if (normalized.size < 9 && key !in normalized) normalized += key
            }
            return normalized.take(9).ifEmpty { DEFAULT_DASHBOARD_METRIC_KEYS }
        }

        /** 防止旧版本或损坏偏好写入任意亮度数值。 */
        private fun normalizeBrightnessLevel(value: Float): Float = when {
            value >= 0.95f -> 1.0f
            value >= 0.85f -> 0.9f
            else -> 0.8f
        }
    }
}

internal fun normalizeGaugeMode(value: String): String = if (value == "speed") "speed" else "power"

internal fun normalizeSpeedGaugeMaxKmh(value: Int): Int =
    value.takeIf { it in setOf(80, 100, 120, 160, 200) } ?: 120

internal fun preferenceString(value: Any?, default: String): String = when (value) {
    is String -> value
    is Number, is Boolean -> value.toString()
    else -> default
}

internal fun preferenceBoolean(value: Any?, default: Boolean): Boolean = when (value) {
    is Boolean -> value
    is Number -> value.toInt() != 0
    is String -> when (value.trim().lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> default
    }
    else -> default
}

internal fun preferenceFloat(value: Any?, default: Float): Float = when (value) {
    is Number -> value.toFloat().takeIf(Float::isFinite) ?: default
    is String -> value.toFloatOrNull()?.takeIf(Float::isFinite) ?: default
    else -> default
}

internal fun preferenceInt(value: Any?, default: Int): Int = when (value) {
    is Number -> value.toInt()
    is String -> value.toDoubleOrNull()?.takeIf(Double::isFinite)?.toInt() ?: default
    else -> default
}

internal fun preferenceDoubleOrNull(value: Any?): Double? = when (value) {
    is Number -> value.toDouble().takeIf(Double::isFinite)
    is String -> value.toDoubleOrNull()?.takeIf(Double::isFinite)
    else -> null
}
