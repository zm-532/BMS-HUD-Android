package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import com.bmshud.app.model.BmsProfile

class ProtocolEngine(
    val profile: BmsProfile,
    deviceName: String = "",
    lanbaoMatchCode: String = "",
    antV2Only: Boolean = false,
) {
    private val assembler = FrameAssembler()
    private val ant = AntProtocol(v2Only = antV2Only)
    private val jk = JkProtocol()
    private val daly = DalyProtocol()
    private val yybms = YybmsProtocol()
    private val jbd = JbdProtocol()
    private val mtxny = MtxnyProtocol()
    private val baolian = BaolianProtocol()
    private val huajiyuan = HuajiyuanProtocol(deviceName)
    private val tianneng = TiannengProtocol()

    init {
        if (profile == BmsProfile.LANBAO) LanbaoProtocol.configureMatchCode(lanbaoMatchCode)
    }

    fun reset() {
        assembler.reset()
        ant.reset()
        daly.reset()
        yybms.reset()
        LanbaoProtocol.reset()
        LuxingProtocol.reset()
        baolian.reset()
        huajiyuan.reset()
        tianneng.reset()
    }

    fun pushNotification(chunk: ByteArray): List<ParsedProtocolFrame> =
        pushNotificationDetailed(chunk).parsedFrames

    /** 同时返回完整帧与解析结果，供诊断计数使用，不改变原有解析行为。 */
    fun pushNotificationDetailed(chunk: ByteArray): ProtocolNotificationBatch {
        val directResults = when (profile) {
            BmsProfile.BAOLIAN -> baolian.push(chunk)
            BmsProfile.HUAJIYUAN -> huajiyuan.push(chunk)
            BmsProfile.TIANNENG -> tianneng.push(chunk)
            else -> null
        }
        if (directResults != null) return ProtocolNotificationBatch(directResults)
        val results = assembler.push(chunk, profile).map { frame ->
            ProtocolFrameResult(frame, parseFrame(frame))
        }
        return ProtocolNotificationBatch(results)
    }

    fun parseFrame(bytes: ByteArray): ParsedProtocolFrame? = when (profile) {
        BmsProfile.ANT -> ant.parse(bytes)?.let {
            ParsedProtocolFrame(
                metrics = it,
                message = if (ant.variant == AntVariant.LEGACY) "已识别蚂蚁 BMS 旧协议" else "已识别蚂蚁 BMS 新协议",
            )
        }
        BmsProfile.JK -> jk.parse(bytes)
        BmsProfile.DALY -> daly.parse(bytes)
        BmsProfile.YYBMS -> yybms.parse(bytes)
        BmsProfile.JBD -> jbd.parse(bytes)
        BmsProfile.MTXNY -> mtxny.parse(bytes)
        BmsProfile.LANBAO -> LanbaoProtocol.parse(bytes)?.let {
            ParsedProtocolFrame(it, it.alarms.firstOrNull() ?: "解析到蓝宝计量数据")
        }
        BmsProfile.FENGRUI -> FengruiProtocol.parse(bytes)?.let { ParsedProtocolFrame(it, "解析到峰锐计量数据") }
        BmsProfile.LUXING -> LuxingProtocol.parse(bytes)?.let { ParsedProtocolFrame(it, "解析到陆行计量数据") }
        BmsProfile.BAOLIAN -> baolian.parse(bytes)
        BmsProfile.HUAJIYUAN -> huajiyuan.push(bytes).firstOrNull()?.parsed
        BmsProfile.TIANNENG -> tianneng.parse(bytes)
    } ?: parseTextMetrics(bytes)?.let { ParsedProtocolFrame(it, "解析到文本数据") }

    fun pollCommands(): List<ByteArray> = when (profile) {
        BmsProfile.ANT -> ant.commands()
        BmsProfile.JK -> jk.commands()
        BmsProfile.DALY -> daly.commands()
        BmsProfile.YYBMS -> yybms.commands()
        BmsProfile.JBD -> jbd.commands()
        BmsProfile.MTXNY -> mtxny.commands()
        BmsProfile.LANBAO -> listOf(LanbaoProtocol.realtimeCommand()) + LanbaoProtocol.auxiliaryCommands()
        BmsProfile.FENGRUI -> listOf(FengruiProtocol.snapshotCommand())
        BmsProfile.LUXING -> LuxingProtocol.commands()
        BmsProfile.BAOLIAN -> baolian.commands()
        BmsProfile.HUAJIYUAN -> huajiyuan.commands()
        BmsProfile.TIANNENG -> tianneng.commands()
    }

    fun configureGatt(serviceUuid: String, notifyUuids: List<String>, writeUuid: String) {
        if (profile == BmsProfile.HUAJIYUAN) huajiyuan.configureGatt(serviceUuid, notifyUuids, writeUuid)
    }

    fun bootstrapCommand(): ByteArray? = if (profile == BmsProfile.HUAJIYUAN) huajiyuan.bootstrapCommand() else null

    fun lanbaoStaticCommand(): ByteArray = LanbaoProtocol.staticCommand()
    fun lanbaoRealtimeCommand(): ByteArray = LanbaoProtocol.realtimeCommand()
    fun lanbaoCellCommands(): List<ByteArray> = LanbaoProtocol.cellCommands()
    fun hasLanbaoStaticData(): Boolean = LanbaoProtocol.hasStaticData()

    private fun parseTextMetrics(bytes: ByteArray): BmsMetrics? {
        val text = bytes.toAscii().trim()
        if (text.isEmpty() || !text.contains(Regex("[=:]"))) return null
        val values = mutableMapOf<String, Double>()
        text.split(Regex("[,\n;]")).forEach { part ->
            val pair = part.split(Regex("[=:]"), limit = 2)
            if (pair.size == 2) pair[1].trim().toDoubleOrNull()?.let { values[pair[0].trim().lowercase()] = it }
        }
        if (values.isEmpty()) return null
        fun value(vararg keys: String): Double? = keys.firstNotNullOfOrNull(values::get)
        return BmsMetrics(
            voltageV = value("v", "voltage"),
            currentA = value("i", "a", "current"),
            soc = value("soc"),
            remainingAh = value("ah", "remain"),
            capacityAh = value("cap", "capacity"),
            temperatureC = value("t", "temp"),
            speedKmh = value("speed"),
        )
    }
}

data class ProtocolFrameResult(
    val bytes: ByteArray,
    val parsed: ParsedProtocolFrame?,
)

data class ProtocolNotificationBatch(
    val frames: List<ProtocolFrameResult>,
) {
    val parsedFrames: List<ParsedProtocolFrame>
        get() = frames.mapNotNull(ProtocolFrameResult::parsed)
}
