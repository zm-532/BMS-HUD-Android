package com.bmshud.app.data

import android.content.Context
import com.bmshud.app.model.CapacityReading
import com.bmshud.app.model.CapacityStatus
import com.bmshud.app.model.RideCapacity
import com.bmshud.app.model.RideEnergy
import com.bmshud.app.model.RideRecord
import com.bmshud.app.model.RideTelemetryPoint
import com.bmshud.app.model.SpeedRecord
import com.bmshud.app.model.TrackPoint
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 统计记录使用应用私有 JSON 文件保存。写入先落到临时文件再替换，避免进程被杀时留下半个文件。
 */
class HistoryStore internal constructor(private val directory: File, private val version: String) {
    constructor(context: Context) : this(File(context.filesDir, "history").apply { mkdirs() },
        context.getString(com.bmshud.app.R.string.app_version))

    private val pendingFile = File(directory, "current.json")
    private val rideFile = File(directory, "rides.json")
    private val speedFile = File(directory, "speeds.json")

    @Synchronized
    fun loadRides(): List<RideRecord> = readArray(rideFile).map { requireNotNull(decodeRide(it)) { "骑行记录损坏" } }

    @Synchronized
    fun saveRides(records: List<RideRecord>) {
        writeArray(rideFile, JSONArray().apply {
            records.forEach { put(encodeRide(it)) }
        })
    }

    @Synchronized
    fun savePending(record: RideRecord) {
        writeArray(pendingFile, JSONArray().put(encodeRide(record)))
    }

    @Synchronized
    fun recoverRide() {
        val saved = readArray(pendingFile).firstOrNull()?.let(::decodeRide) ?: return
        if (loadRides().any { it.startTime == saved.startTime && it.endTime >= saved.endTime }) {
            pendingFile.delete()
        } else prependRide(saved)
    }

    @Synchronized
    fun prependRide(record: RideRecord) {
        val existing = loadRides().filterNot { it.startTime == record.startTime && it.endTime == record.endTime }
        saveRides(listOf(record) + existing)
        pendingFile.delete()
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
            records.forEach { put(encodeSpeed(it)) }
        })
    }

    @Synchronized
    fun exportBackup(category: String): String {
        val root = JSONObject().apply {
            put("format", BACKUP_FORMAT)
            put("version", BACKUP_VERSION)
            put("category", category)
            put("appVersion", version)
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
        return root.toString()
    }

    @Synchronized
    fun importBackup(expectedCategory: String, content: String): ImportResult {
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_IMPORT_BYTES) { "备份文件超过 5 MB，已取消导入" }
        val root = JSONObject(content.removePrefix("\uFEFF").trim())
        require(root.optString("format") == BACKUP_FORMAT) { "不是 BMS-HUD 历史备份文件" }
        require(root.getInt("version") == BACKUP_VERSION) { "不支持的历史备份版本" }
        val actualCategory = root.optString("category")
        require(actualCategory in setOf("ride", "speed", "all")) { "备份类别无效" }
        if (expectedCategory != "all") require(actualCategory == expectedCategory) {
            if (expectedCategory == "ride") "请选择骑行历史备份文件" else "请选择测速历史备份文件"
        }

        var ridesAdded = 0
        var speedsAdded = 0
        var newRides: List<RideRecord>? = null
        var newSpeeds: List<SpeedRecord>? = null
        if (actualCategory == "ride" || actualCategory == "all") {
            val array = if (actualCategory == "all") root.optJSONArray("rides") else root.optJSONArray("records")
            val imported = decodeRideArray(requireNotNull(array) { "缺少骑行记录" })
            require(imported.size == array.length() && (actualCategory == "all" || root.optInt("recordCount", imported.size) == imported.size)) { "骑行记录不完整" }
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
                    val fillsEnergy = record.energy != null && (current.energy == null ||
                        (current.energy.reconstructed && !record.energy.reconstructed))
                    val fillsCapacity = current.capacity == null && record.capacity != null
                    if (fillsTrack || fillsTelemetry || fillsEnergy || fillsCapacity) {
                        val base = if (fillsEnergy) current.copy(
                            consumedWh = record.consumedWh, energy = record.energy, energyIncomplete = record.energyIncomplete,
                        ) else current
                        merged[key] = base.copy(
                            capacity = current.capacity ?: record.capacity,
                            track = if (fillsTrack) record.track else current.track,
                            telemetry = if (fillsTelemetry) record.telemetry else current.telemetry,
                        )
                    }
                }
            }
            require(merged.size <= MAX_HISTORY || ridesAdded == 0) { "合并后共 ${merged.size} 条骑行记录，超过 100 条上限，已取消导入" }
            newRides = merged.values.sortedByDescending(RideRecord::startTime)
        }
        if (actualCategory == "speed" || actualCategory == "all") {
            val array = if (actualCategory == "all") root.optJSONArray("speeds") else root.optJSONArray("records")
            val imported = decodeSpeedArray(requireNotNull(array) { "缺少测速记录" })
            require(imported.size == array.length()) { "测速记录不完整" }
            val existing = loadSpeeds()
            val merged = linkedMapOf<String, SpeedRecord>()
            existing.forEach { merged[it.id] = it }
            imported.forEach { record ->
                if (!merged.containsKey(record.id)) {
                    merged[record.id] = record
                    speedsAdded += 1
                }
            }
            require(merged.size <= MAX_HISTORY || speedsAdded == 0) { "合并后超过 100 条测速记录，已取消导入" }
            newSpeeds = merged.values.sortedByDescending(SpeedRecord::startTime)
        }
        val previousRides = if (newRides != null && newSpeeds != null) loadRides() else null
        newRides?.let(::saveRides)
        try {
            newSpeeds?.let(::saveSpeeds)
        } catch (failure: Exception) {
            previousRides?.let(::saveRides)
            throw failure
        }
        return ImportResult(ridesAdded, speedsAdded)
    }

    private fun readArray(file: File): List<JSONObject> {
        if (!file.isFile) return emptyList()
        val array = JSONArray(file.readText(Charsets.UTF_8))
        return List(array.length()) { array.getJSONObject(it) }
    }

    private fun writeArray(file: File, array: JSONArray) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.outputStream().use {
            it.write(array.toString().toByteArray(Charsets.UTF_8))
            it.fd.sync()
        }
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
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
        put("energyIncomplete", record.energyIncomplete)
        record.energy?.let { energy ->
            put("energy", JSONObject().apply {
                put("dischargedAh", energy.dischargedAh)
                put("recoveredAh", energy.recoveredAh)
                put("recoveredWh", energy.recoveredWh)
                put("reconstructed", energy.reconstructed)
                put("estimated", energy.estimated)
            })
        }
        record.capacity?.let { capacity ->
            put("capacity", JSONObject().apply {
                put("start", encodeReading(capacity.start))
                put("end", encodeReading(capacity.end))
                capacity.confirmation?.let { put("confirmation", encodeReading(it)) }
                put("suspectedJump", capacity.suspectedJump)
                put("batteryChanged", capacity.batteryChanged)
            })
        }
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

    private fun encodeReading(reading: CapacityReading) = JSONObject().apply {
        put("ah", reading.ah)
        put("receivedAt", reading.receivedAt)
        put("status", reading.status.name)
    }

    private fun decodeReading(value: JSONObject): CapacityReading {
        val status = CapacityStatus.valueOf(value.getString("status"))
        val reading = CapacityReading(value.optNullableDouble("ah"),
            if (value.isNull("receivedAt")) null else value.getLong("receivedAt"), status)
        require(status != CapacityStatus.VALID || (reading.validAh != null && reading.receivedAt != null))
        return reading
    }

    private fun decodeEnergy(value: JSONObject, dischargedWh: Double): RideEnergy {
        val result = RideEnergy(
            dischargedAh = value.getDouble("dischargedAh"),
            recoveredAh = value.getDouble("recoveredAh"),
            dischargedWh = dischargedWh,
            recoveredWh = value.getDouble("recoveredWh"),
            reconstructed = value.optBoolean("reconstructed"),
            estimated = value.optBoolean("estimated"),
        )
        require(listOf(result.dischargedAh, result.recoveredAh, result.dischargedWh, result.recoveredWh)
            .all { it.isFinite() && it >= 0 })
        return result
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
        val consumedWh = value.getDouble("consumedWh")
        val record = RideRecord(
            startTime = value.getLong("startTime"),
            endTime = value.getLong("endTime"),
            ridingDurationMs = value.optLong("ridingDurationMs"),
            distanceKm = value.optDouble("distanceKm"),
            maxSpeedKmh = value.optDouble("maxSpeedKmh"),
            averageSpeedKmh = value.optDouble("averageSpeedKmh"),
            maxPowerW = value.optDouble("maxPowerW"),
            averagePowerW = value.optDouble("averagePowerW"),
            consumedWh = consumedWh,
            energy = value.optJSONObject("energy")?.let { decodeEnergy(it, consumedWh) },
            capacity = value.optJSONObject("capacity")?.let {
                RideCapacity(
                    start = decodeReading(it.getJSONObject("start")),
                    end = decodeReading(it.getJSONObject("end")),
                    confirmation = it.optJSONObject("confirmation")?.let(::decodeReading),
                    suspectedJump = it.optBoolean("suspectedJump"),
                    batteryChanged = it.optBoolean("batteryChanged"),
                )
            },
            energyIncomplete = value.optBoolean("energyIncomplete", false),
            track = track,
            telemetry = telemetry,
        ).also { ride ->
            require(ride.endTime >= ride.startTime && ride.ridingDurationMs >= 0)
            require(listOf(ride.distanceKm, ride.averageSpeedKmh, ride.maxSpeedKmh, ride.averagePowerW,
                ride.maxPowerW, ride.consumedWh).all { it.isFinite() })
            require(ride.track.all { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 })
        }
        if (record.energy == null && record.capacity == null) reconstructEnergy(record) else record
    }.getOrNull()

    /** 旧版只存放电 Wh，且达到点数上限时可能已抽样。保留原始 Wh，按旧版右端点规则补算。 */
    private fun reconstructEnergy(ride: RideRecord): RideRecord {
        val points = ride.telemetry
        if (points.size < 2) return ride
        val compressed = points.size == MAX_TELEMETRY_POINTS
        val gapLimit = if (compressed && !ride.energyIncomplete) {
            val intervals = points.zipWithNext { previous, next -> next.timestamp - previous.timestamp }.sorted()
            maxOf(3000L, intervals[intervals.size / 2] * 2)
        } else 3000L
        var incomplete = ride.energyIncomplete || points.first().timestamp != ride.startTime || points.last().timestamp != ride.endTime
        var totals: RideEnergy? = null
        for (index in 1 until points.size) {
            val previous = points[index - 1]
            val sample = points[index]
            val elapsed = sample.timestamp - previous.timestamp
            if (elapsed !in 1..gapLimit || previous.voltageV <= 0 || sample.voltageV <= 0) {
                incomplete = true
                continue
            }
            totals = (totals ?: RideEnergy()).integrate(sample.voltageV, sample.currentA, elapsed / 3_600_000.0)
        }
        return ride.copy(energyIncomplete = incomplete, energy = totals?.copy(
            dischargedWh = ride.consumedWh, reconstructed = true, estimated = compressed,
        ))
    }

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
        const val MAX_IMPORT_BYTES = 5 * 1024 * 1024
        private const val MAX_TELEMETRY_POINTS = 12_000
        private const val BACKUP_FORMAT = "bms-hud-history-backup"
        private const val BACKUP_VERSION = 1
        fun readBackup(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                require(bytes.size() + count <= MAX_IMPORT_BYTES) { "备份文件超过 5 MB，已取消导入" }
                bytes.write(buffer, 0, count)
            }
            return bytes.toString("UTF-8")
        }
        private val HISTORY_TIME_FORMAT = ThreadLocal.withInitial {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        }
        private val TIME_FORMAT = ThreadLocal.withInitial {
            SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        }
    }
}

data class ImportResult(val ridesAdded: Int, val speedsAdded: Int)
