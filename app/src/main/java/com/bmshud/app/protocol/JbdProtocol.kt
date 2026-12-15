package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.floor
import kotlin.math.min

internal class JbdProtocol {
    fun commands(): List<ByteArray> = listOf(
        "DDA50300FFFD77".hexToBytes(),
        "DDA50400FFFC77".hexToBytes(),
    )

    fun parse(bytes: ByteArray): ParsedProtocolFrame? {
        parseControl(bytes)?.let {
            return ParsedProtocolFrame(
                message = "嘉佰达蓝牙模块已响应",
                controlFrame = it,
            )
        }
        val metrics = parseTelemetry(bytes) ?: return null
        return ParsedProtocolFrame(metrics, "解析到 JBD 兼容数据")
    }

    private fun parseTelemetry(bytes: ByteArray): BmsMetrics? {
        if (bytes.size < 7 || bytes.u8(0) != 0xdd || bytes.u8(bytes.lastIndex) != 0x77) return null
        val command = bytes.u8(1)
        val status = bytes.u8(2)
        val length = bytes.u8(3)
        if (status != 0 || bytes.size != length + 7 || !hasValidTelemetryChecksum(bytes)) return null
        val data = bytes.copyOfRange(4, 4 + length)

        if (command == 0x03 && data.size >= 23) {
            val voltage = data.readU16BE(0) / 100.0
            val soc = data.u8(19).toDouble()
            val mosState = data.u8(20)
            val protectionMask = data.readU16BE(16)
            val cycleCount = data.readU16BE(8)
            val balanceState = data.copyOfRange(12, min(16, data.size)).any { it.u8() != 0 }
            val ntcCount = data.u8(22)
            val ntcStart = 23
            val humidityOffset = ntcStart + ntcCount * 2
            val humidity = data.getOrNull(humidityOffset)?.u8()
            val scale = if (mosState and 0x80 != 0 || humidity == 136) 10.0 else 100.0
            // 嘉佰达原始协议充电为正、放电为负；应用内部统一为放电正值。
            val current = -data.readI16BE(2) / scale
            val remaining = data.readU16BE(4) / scale
            val capacity = data.readU16BE(6) / scale
            val fullChargeOffset = humidityOffset + 3
            val fullCharge = if (fullChargeOffset + 1 < data.size) {
                data.readU16BE(fullChargeOffset) / scale
            } else {
                null
            }
            val temperatures = buildList {
                repeat(ntcCount) { index ->
                    val offset = ntcStart + index * 2
                    if (offset + 1 >= data.size) return@repeat
                    val value = (data.readU16BE(offset) - 2731) / 10.0
                    if (value in -60.0..150.0) add(value)
                }
            }
            if (!isPlausiblePackVoltage(voltage) || !isPlausibleSoc(soc)) return null
            val soh = if (fullCharge != null && fullCharge > 0 && fullCharge <= 5000 && capacity > 0) {
                if (cycleCount <= 100) 100.0 else min(100.0, floor(fullCharge / capacity * 100))
            } else {
                null
            }
            return BmsMetrics(
                voltageV = voltage,
                currentA = current,
                soc = soc,
                remainingAh = remaining.takeIf { it in 0.0..5000.0 },
                capacityAh = capacity.takeIf { it > 0 && it <= 5000 },
                temperatureC = temperatures.firstOrNull(),
                balanceTemperatureC = temperatures.getOrNull(1),
                sensorTemperaturesC = temperatures,
                chargeMosState = mosState and 0x01 != 0,
                dischargeMosState = mosState and 0x02 != 0,
                balanceState = balanceState,
                alarms = buildAlarmLabels(protectionMask),
                soh = soh,
            )
        }

        if (command == 0x04 && data.size >= 2) {
            val cells = buildList {
                var offset = 0
                while (offset + 1 < data.size) {
                    val value = data.readU16BE(offset) / 1000.0
                    if (isPlausibleCellVoltage(value)) add(value)
                    offset += 2
                }
            }
            return cells.takeIf { it.isNotEmpty() }?.let { BmsMetrics(cells = it) }
        }
        return null
    }

    private fun parseControl(bytes: ByteArray): ProtocolControlFrame.JbdModule? {
        if (!hasValidControlChecksum(bytes)) return null
        val command = bytes.u8(2)
        val data = bytes.copyOfRange(4, bytes.size - 1)
        val moduleInfo = if (command == 0x19 && data.size >= 5) {
            val rawStatus = data.u8(4)
            JbdModuleInfo(
                moduleType = data.copyOfRange(0, 2).toHex(""),
                productType = data.copyOfRange(2, 3).toHex(""),
                protocolVersion = data.copyOfRange(3, 4).toHex(""),
                appKeyStatus = rawStatus and 0x0f,
                rawAppKeyStatus = rawStatus,
                supportsTimestamp = rawStatus and 0xf0 != 0,
                isNewAppKey = true,
            )
        } else {
            null
        }
        return ProtocolControlFrame.JbdModule(
            command = command,
            response = data.lastOrNull()?.u8(),
            dataLength = data.size,
            moduleInfo = moduleInfo,
        )
    }

    private fun buildAlarmLabels(mask: Int): List<String> = ALARM_LABELS.filterIndexed { bit, _ ->
        (mask ushr bit) and 1 == 1
    }

    companion object {
        const val FRAME_MAX_LENGTH = 180
        private val ALARM_LABELS = listOf(
            "单体过压", "单体欠压", "总压过压", "总压欠压",
            "充电高温", "充电低温", "放电高温", "放电低温",
            "充电过流", "放电过流", "短路保护", "采集芯片异常", "MOS 软件锁定",
            "充电 MOS 击穿", "放电 MOS 击穿", "PCB 高温",
        )

        fun telemetryExpectedLength(bytes: ByteArray): Int =
            if (bytes.size >= 4 && bytes.u8(0) == 0xdd) bytes.u8(3) + 7 else 0

        fun controlExpectedLength(bytes: ByteArray): Int =
            if (bytes.size >= 4 && bytes.u8(0) == 0xff && bytes.u8(1) == 0xaa) bytes.u8(3) + 5 else 0

        fun streamExpectedLength(bytes: ByteArray): Int = when (bytes.firstOrNull()?.u8()) {
            0xff -> controlExpectedLength(bytes)
            0xdd -> telemetryExpectedLength(bytes)
            else -> 0
        }

        fun hasValidTelemetryChecksum(bytes: ByteArray): Boolean {
            val expected = telemetryExpectedLength(bytes)
            if (expected == 0 || bytes.size != expected || bytes.u8(expected - 1) != 0x77) return false
            val checksumOffset = expected - 3
            var sum = 0
            for (index in 2 until checksumOffset) sum = (sum + bytes.u8(index)) and 0xffff
            return bytes.readU16BE(checksumOffset) == ((0x10000 - sum) and 0xffff)
        }

        fun hasValidControlChecksum(bytes: ByteArray): Boolean {
            val expected = controlExpectedLength(bytes)
            if (expected == 0 || bytes.size != expected) return false
            var checksum = 0
            for (index in 2 until expected - 1) checksum = (checksum + bytes.u8(index)) and 0xff
            return checksum == bytes.u8(expected - 1)
        }

        fun hasValidStreamChecksum(bytes: ByteArray): Boolean =
            if (bytes.firstOrNull()?.u8() == 0xff) hasValidControlChecksum(bytes)
            else hasValidTelemetryChecksum(bytes)

        fun buildControlCommand(command: Int, payload: ByteArray): ByteArray? {
            if (payload.size > 0xff) return null
            val body = byteArrayOf(0xff.toByte(), 0xaa.toByte(), command.toByte(), payload.size.toByte()) + payload
            var checksum = 0
            for (index in 2 until body.size) checksum = (checksum + body.u8(index)) and 0xff
            return body + checksum.toByte()
        }

        fun buildModuleInfoCommand(): ByteArray = buildControlCommand(0x19, byteArrayOf(0x01))!!

        fun buildLegacyAppKeyCommand(appKey: String): ByteArray? {
            if (appKey.length != 6) return null
            return buildControlCommand(0x15, appKey.asciiBytes())
        }

        fun buildNewAppKeyCommand(macAddress: String, appKey: String, randomValue: Int): ByteArray? {
            val normalizedMac = normalizeMacAddress(macAddress)
            if (normalizedMac.isEmpty() || appKey.length != 6) return null
            val mac = normalizedMac.split(':').map { it.toInt(16) }
            val key = appKey.map { it.code and 0xff }
            val random = randomValue.coerceIn(1, 99)
            val payload = ByteArray(7)
            repeat(6) { index -> payload[index] = (((mac[index] xor key[index]) + random) and 0xff).toByte() }
            payload[6] = random.toByte()
            return buildControlCommand(0x21, payload)
        }

        fun extractAdvertisementInfo(address: String, advertisement: ByteArray): JbdModuleInfo {
            // 原生 Android 可直接取得 GATT 设备地址，优先使用它，避免把完整广播包的 AD 头误当 MAC。
            var mac = normalizeMacAddress(address)
            if (mac.isEmpty() && advertisement.size >= 6) {
                val source = advertisement.copyOfRange(0, 6).toMutableList()
                val suffix = source.takeLast(2).toByteArray().toHex("")
                if (suffix in listOf("C1A4", "C2A5", "C2A8")) source.reverse()
                mac = source.toByteArray().toHex(":")
            }
            val rawStatus = advertisement.getOrNull(11)?.u8()
            val rawVersion = advertisement.getOrNull(10)?.u8()
            val version = if (rawVersion != null && mac.startsWith("A5:C2") && rawVersion <= 35) 1 else rawVersion
            return JbdModuleInfo(
                macAddress = mac,
                advertisementHex = advertisement.toHex(""),
                moduleType = if (advertisement.size >= 8) advertisement.copyOfRange(6, 8).toHex("") else "",
                productType = if (advertisement.size >= 10) advertisement.copyOfRange(9, 10).toHex("") else "",
                protocolVersion = version?.let { "%02X".format(it) }.orEmpty(),
                appKeyStatus = rawStatus?.and(0x0f),
                rawAppKeyStatus = rawStatus,
                isNewAppKey = advertisement.size >= 12,
            )
        }

        private fun normalizeMacAddress(value: String): String {
            val clean = value.filter { it.digitToIntOrNull(16) != null }.uppercase()
            if (clean.length != 12) return ""
            return clean.chunked(2).joinToString(":")
        }
    }
}
