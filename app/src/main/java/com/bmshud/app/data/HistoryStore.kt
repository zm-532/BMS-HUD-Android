package com.bmshud.app.data

import android.content.Context
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.RideTelemetryPoint
import com.bmshud.app.model.SpeedRecord
import com.bmshud.app.model.TrackPoint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 统计记录使用应用私有 JSON 文件保存。写入先落到临时文件再替换，避免进程被杀时留下半个文件。
 */
class HistoryStore(context: Context) {
    private val directory = File(context.filesDir, "history").apply { mkdirs() }
    private val rideFile = File(directory, "rides.json")
    private val speedFile = File(directory, "speeds.json")

    @Synchronized
    fun loadRides(): List<RideRecord> = readArray(rideFile).mapNotNull(::decodeRide)

    @Synchronized
    fun saveRides(records: List<RideRecord>) {
        writeArray(rideFile, JSONArray().apply {
            records.take(MAX_HISTORY).forEach { put(encodeRide(it)) }
        })
    }

    @Synchronized
    fun prependRide(record: RideRecord) {
        saveRides(listOf(record) + loadRides())
    }

    @Synchronized
    fun deleteRide(index: Int): Boolean {
        val records = loadRides().toMutableList()
        if (index !in records.indices) return false
        records.removeAt(index)
        saveRides(records)
        return true
    }

    @Synchronized
    fun loadSpeeds(): List<SpeedRecord> = readArray(speedFile).mapNotNull(::decodeSpeed)

    @Synchronized
    fun saveSpeeds(records: List<SpeedRecord>) {
        writeArray(speedFile, JSONArray().apply {
            records.take(MAX_HISTORY).forEach { put(encodeSpeed(it)) }
        })
    }

    @Synchronized
    fun exportBackup(category: String): String {
        val root = JSONObject().apply {
            put("format", BACKUP_FORMAT)
            put("version", BACKUP_VERSION)
            put("category", category)
            put("appVersion", APP_VERSION)
            put("exportedAt", System.currentTimeMillis())
        }
        when (category) {
            "ride" -> {
                val records = loadRides()
                root.put("recordCount", records.size)
                root.put("records", JSONArray().apply { records.forEach { put(encodeRideBackup(it)) } })
            }
            "speed" -> {
                val records = loadSpeeds()
                root.put("recordCount", records.size)
                root.put("records", JSONArray().apply { records.forEach { put(encodeSpeedBackup(it)) } })
            }
            "all" -> {
                root.put("rides", JSONArray().apply { loadRides().forEach { put(encodeRideBackup(it)) } })
                root.put("speeds", JSONArray().apply { loadSpeeds().forEach { put(encodeSpeedBackup(it)) } })
            }
            else -> error("不支持的历史数据类型")
        }
        return root.toString(2)
    }

    @Synchronized
    fun importBackup(expectedCategory: String, content: String): ImportResult {
        val root = JSONObject(content.removePrefix("\uFEFF").trim())
        require(root.optString("format") == BACKUP_FORMAT) { "不是 BMS-HUD 历史备份文件" }
        require(root.optInt("version", 1) <= BACKUP_VERSION) { "备份版本较新，请升级应用后再导入" }
        val actualCategory = root.optString("category")
        if (expectedCategory != "all") require(actualCategory == expectedCategory) {
            if (expectedCategory == "ride") "请选择骑行历史备份文件" else "请选择测速历史备份文件"
        }

        var ridesAdded = 0
        var speedsAdded = 0
        if (actualCategory == "ride" || actualCategory == "all") {
            val array = if (actualCategory == "all") root.optJSONArray("rides") else root.optJSONArray("records")
            val imported = decodeRideArray(array)
            val existing = loadRides()
            val merged = linkedMapOf<String, RideRecord>()
            existing.forEach { merged["${it.startTime}-${it.endTime}"] = it }
            imported.forEach { record ->
                val key = "${record.startTime}-${record.endTime}"
                val current = merged[key]
                if (current == null) {
                    merged[key] = record
                    ridesAdded += 1
                } else {
                    val fillsTrack = current.track.isEmpty() && record.track.isNotEmpty()
                    val fillsTelemetry = current.telemetry.isEmpty() && record.telemetry.isNotEmpty()
                    if (fillsTrack || fillsTelemetry) {
                        merged[key] = current.copy(
                            track = if (fillsTrack) record.track else current.track,
                            telemetry = if (fillsTelemetry) record.telemetry else current.telemetry,
                        )
                    }
                }
            }
            saveRides(merged.values.sortedByDescending(RideRecord::startTime))
        }
        if (actualCategory == "speed" || actualCategory == "all") {
            val array = if (actualCategory == "all") root.optJSONArray("speeds") else root.optJSONArray("records")
            val imported = decodeSpeedArray(array)
            val existing = loadSpeeds()
            val merged = linkedMapOf<String, SpeedRecord>()
            existing.forEach { merged[it.id] = it }
            imported.forEach { record ->
                if (!merged.containsKey(record.id)) {
                    merged[record.id] = record
                    speedsAdded += 1
                }
            }
            saveSpeeds(merged.values.sortedByDescending(SpeedRecord::startTime))
        }
        return ImportResult(ridesAdded, speedsAdded)
    }

    private fun readArray(file: File): List<JSONObject> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (index in 0 until array.length()) array.optJSONObject(index)?.let(::add)
            }
        }.getOrDefault(emptyList())
    }

    private fun writeArray(file: File, array: JSONArray) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeText(array.toString(), Charsets.UTF_8)
        if (file.exists() && !file.delete()) error("无法替换历史文件")
        if (!temporary.renameTo(file)) error("无法保存历史文件")
    }

    private fun encodeRide(record: RideRecord): JSONObject = JSONObject().apply {
        put("startTime", record.startTime)
        put("endTime", record.endTime)
        put("ridingDurationMs", record.ridingDurationMs)
        put("distanceKm", record.distanceKm)
        put("maxSpeedKmh", record.maxSpeedKmh)
        put("averageSpeedKmh", record.averageSpeedKmh)
        put("maxPowerW", record.maxPowerW)
        put("averagePowerW", record.averagePowerW)
        put("consumedWh", record.consumedWh)
        put("track", JSONArray().apply {
            record.track.forEach { point ->
                put(JSONArray().apply {
                    put(point.latitude)
                    put(point.longitude)
                    put(point.timestamp)
                    put(point.speedKmh)
                    put(point.accuracyM ?: JSONObject.NULL)
                })
            }
        })
        put("telemetry", JSONArray().apply {
            sanitizeTelemetry(record.telemetry, record.startTime, record.endTime).forEach { point ->
                put(JSONArray().apply {
                    put(point.timestamp)
                    put(point.speedKmh)
                    put(point.voltageV)
                    put(point.currentA)
                })
            }
        })
    }

    private fun decodeRide(value: JSONObject): RideRecord? = runCatching {
        val rawTrack = value.opt("track")
        val trackArray = when (rawTrack) {
            is JSONArray -> rawTrack
            is JSONObject -> rawTrack.optJSONArray("points") ?: JSONArray()
            else -> JSONArray()
        }
        val track = buildList {
            for (index in 0 until trackArray.length()) {
                val item = trackArray.optJSONArray(index) ?: continue
                add(
                    TrackPoint(
                        latitude = item.getDouble(0),
                        longitude = item.getDouble(1),
                        timestamp = item.optLong(2),
                        speedKmh = item.optDouble(3, 0.0),
                        accuracyM = if (item.isNull(4)) null else item.optDouble(4),
                    ),
                )
            }
        }
        val telemetry = decodeTelemetry(value.opt("telemetry"), value.getLong("startTime"), value.getLong("endTime"))
        RideRecord(
            startTime = value.getLong("startTime"),
            endTime = value.getLong("endTime"),
            ridingDurationMs = value.optLong("ridingDurationMs"),
            distanceKm = value.optDouble("distanceKm"),
            maxSpeedKmh = value.optDouble("maxSpeedKmh"),
            averageSpeedKmh = value.optDouble("averageSpeedKmh"),
            maxPowerW = value.optDouble("maxPowerW"),
            averagePowerW = value.optDouble("averagePowerW"),
            consumedWh = value.optDouble("consumedWh"),
            track = track,
            telemetry = telemetry,
        )
    }.getOrNull()

    private fun encodeSpeed(record: SpeedRecord): JSONObject = JSONObject().apply {
        put("id", record.id)
        put("name", record.name)
        put("startTime", record.startTime)
        put("endTime", record.endTime)
        put("elapsedMs", record.elapsedMs)
        put("maxSpeedKmh", record.maxSpeedKmh)
        put("averageSpeedKmh", record.averageSpeedKmh)
        put("distanceKm", record.distanceKm)
        put("energyWh", record.energyWh)
        put("accuracyM", record.accuracyM ?: JSONObject.NULL)
        put("altitudeM", record.altitudeM ?: JSONObject.NULL)
    }

    private fun decodeSpeed(value: JSONObject): SpeedRecord? = runCatching {
        val elapsedMs = value.optLong("elapsedMs").takeIf { it > 0 }
            ?: parseDuration(value.optString("elapsedText"))
        val startTime = value.optLong("startTime").takeIf { it > 0 }
            ?: parseHistoryTime(value.optString("dateText"))
            ?: value.optString("id").toLongOrNull()
            ?: System.currentTimeMillis()
        val endTime = value.optLong("endTime").takeIf { it >= startTime } ?: (startTime + elapsedMs)
        SpeedRecord(
            id = value.optString("id", endTime.toString()),
            name = value.optString("name", "车辆名称"),
            startTime = startTime,
            endTime = endTime,
            elapsedMs = elapsedMs,
            maxSpeedKmh = value.optDoubleCompat("maxSpeedKmh", "maxSpeedText"),
            averageSpeedKmh = value.optDoubleCompat("averageSpeedKmh", "avgSpeedText"),
            distanceKm = value.optDoubleCompat("distanceKm", "distanceKmText"),
            energyWh = value.optDoubleCompat("energyWh", "energyWhText"),
            accuracyM = value.optNullableDouble("accuracyM")
                ?: value.optString("gpsAccuracyText").filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull(),
            altitudeM = value.optNullableDouble("altitudeM")
                ?: value.optString("altitudeText").filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull(),
        )
    }.getOrNull()

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key).takeIf(Double::isFinite)

    private fun JSONObject.optDoubleCompat(numberKey: String, textKey: String): Double =
        if (has(numberKey) && !isNull(numberKey)) optDouble(numberKey, 0.0)
        else optString(textKey).toDoubleOrNull() ?: 0.0

    private fun decodeRideArray(array: JSONArray?): List<RideRecord> = buildList {
        if (array == null) return@buildList
        for (index in 0 until array.length()) array.optJSONObject(index)?.let(::decodeRide)?.let(::add)
    }

    private fun decodeTelemetry(raw: Any?, startTime: Long, endTime: Long): List<RideTelemetryPoint> {
        val array = when (raw) {
            is JSONArray -> raw
            is JSONObject -> raw.optJSONArray("points") ?: JSONArray()
            else -> JSONArray()
        }
        val points = buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONArray(index) ?: continue
                if (item.length() < 4) continue
                add(
                    RideTelemetryPoint(
                        timestamp = item.optLong(0),
                        speedKmh = item.optDouble(1, Double.NaN),
                        voltageV = item.optDouble(2, Double.NaN),
                        currentA = item.optDouble(3, Double.NaN),
                    ),
                )
            }
        }
        return sanitizeTelemetry(points, startTime, endTime)
    }

    /** 导入数据可能来自旧版本或手工编辑，统一过滤坏值、排序、去重并限制体积。 */
    private fun sanitizeTelemetry(
        points: List<RideTelemetryPoint>,
        startTime: Long,
        endTime: Long,
    ): List<RideTelemetryPoint> {
        val sorted = points.asSequence().filter { point ->
            point.timestamp in startTime..endTime &&
                point.speedKmh.isFinite() && point.speedKmh >= 0 &&
                point.voltageV.isFinite() && point.voltageV >= 0 &&
                point.currentA.isFinite()
        }.sortedBy(RideTelemetryPoint::timestamp).toList()
        val unique = ArrayList<RideTelemetryPoint>(minOf(sorted.size, MAX_TELEMETRY_POINTS))
        sorted.forEach { point ->
            if (unique.lastOrNull()?.timestamp == point.timestamp) {
                unique[unique.lastIndex] = point
            } else {
                unique += point
            }
        }
        if (unique.size <= MAX_TELEMETRY_POINTS) return unique
        val lastIndex = unique.lastIndex
        val step = lastIndex.toDouble() / (MAX_TELEMETRY_POINTS - 1)
        return List(MAX_TELEMETRY_POINTS) { index ->
            unique[(index * step).roundToInt().coerceIn(0, lastIndex)]
        }
    }

    private fun decodeSpeedArray(array: JSONArray?): List<SpeedRecord> = buildList {
        if (array == null) return@buildList
        for (index in 0 until array.length()) array.optJSONObject(index)?.let(::decodeSpeed)?.let(::add)
    }

    private fun encodeRideBackup(record: RideRecord): JSONObject = encodeRide(record).apply {
        val points = remove("track") as? JSONArray ?: JSONArray()
        put("track", JSONObject().put("version", 1).put("points", points))
        val telemetryPoints = remove("telemetry") as? JSONArray ?: JSONArray()
        put("telemetry", JSONObject().put("version", 1).put("points", telemetryPoints))
    }

    private fun encodeSpeedBackup(record: SpeedRecord): JSONObject = JSONObject().apply {
        put("id", record.id)
        put("name", record.name)
        put("dateText", requireNotNull(HISTORY_TIME_FORMAT.get()).format(Date(record.endTime)))
        put("time", requireNotNull(TIME_FORMAT.get()).format(Date(record.endTime)))
        put("elapsedText", formatDuration(record.elapsedMs))
        put("maxSpeedText", formatDecimal(record.maxSpeedKmh, 1))
        put("avgSpeedText", formatDecimal(record.averageSpeedKmh, 1))
        put("distanceKmText", formatDecimal(record.distanceKm, 2))
        put("energyWhText", formatDecimal(record.energyWh, 2))
        put("gpsAccuracyText", record.accuracyM?.let { "±${formatDecimal(it, 0)}" } ?: "±0")
        put("altitudeText", record.altitudeM?.let { formatDecimal(it, 0) } ?: "0")
        put("brakeCount", 0)
        put("accelCount", 0)
    }

    private fun parseHistoryTime(value: String): Long? = runCatching {
        requireNotNull(HISTORY_TIME_FORMAT.get()).parse(value)?.time
    }.getOrNull()

    private fun parseDuration(value: String): Long {
        val parts = value.split(':').mapNotNull(String::toLongOrNull)
        if (parts.size != 3) return 0
        return (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000
    }

    private fun formatDuration(value: Long): String {
        val seconds = value.coerceAtLeast(0) / 1000
        return "%02d:%02d:%02d".format(seconds / 3600, seconds % 3600 / 60, seconds % 60)
    }

    private fun formatDecimal(value: Double, digits: Int): String = String.format(Locale.US, "%.${digits}f", value)

    companion object {
        private const val MAX_HISTORY = 100
        private const val MAX_TELEMETRY_POINTS = 12_000
        private const val BACKUP_FORMAT = "bms-hud-history-backup"
        private const val BACKUP_VERSION = 1
        private const val APP_VERSION = "1.1.8"
        private val HISTORY_TIME_FORMAT = ThreadLocal.withInitial {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        }
        private val TIME_FORMAT = ThreadLocal.withInitial {
            SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        }
    }
}

data class ImportResult(val ridesAdded: Int, val speedsAdded: Int)
