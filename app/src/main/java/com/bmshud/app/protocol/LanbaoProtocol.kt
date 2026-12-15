package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.abs

internal object LanbaoProtocol {
    private const val END = 0xe5
    private const val TYPE = 0x15
    private const val MAX = 600
    private const val MAX_CELL_COUNT = 64
    private const val DEFAULT_MATCH_CODE = "666666"
    private var staticReceived = false
    private var supportedPacks = emptyList<Int>()
    private val packCellCounts = mutableMapOf<Int, Int>()
    private val packVoltages = mutableMapOf<Int, List<Double>>()
    private var matchCode = decodeMatchCode(DEFAULT_MATCH_CODE)

    fun reset() {
        staticReceived = false
        supportedPacks = emptyList()
        packCellCounts.clear()
        packVoltages.clear()
    }

    fun configureMatchCode(value: String) {
        matchCode = decodeMatchCode(value)
    }

    fun staticCommand(): ByteArray = readCommand(2, 0, 134)
    fun realtimeCommand(): ByteArray = readCommand(1, 0, 98)
    fun hasStaticData(): Boolean = staticReceived
    fun cellCommands(): List<ByteArray> = buildList {
        supportedPacks.forEach { pack ->
            val count = packCellCounts[pack]
            add(if (count != null && count > 0) {
                readCommand(pack, 1, minOf(255, count * 2))
            } else {
                readCommand(pack, 0, 1)
            })
        }
    }

    fun auxiliaryCommands(): List<ByteArray> = buildList {
        if (!staticReceived) add(staticCommand())
        addAll(cellCommands())
    }

    private fun readCommand(number: Int, address: Int, length: Int): ByteArray {
        val body = byteArrayOf(0xfa.toByte(), 0x50, 0x28, 0xa0.toByte(), TYPE.toByte(), 0, 9) +
            matchCode + byteArrayOf(number.toByte(), address.toByte(), length.toByte())
        val crc = crc16Lanbao(body)
        return body + byteArrayOf((crc ushr 8).toByte(), crc.toByte(), END.toByte())
    }

    fun parse(bytes: ByteArray): BmsMetrics? {
        if (bytes.size < 10 || bytes.u8(0) != 0xfa || bytes.u8(1) != 0x50 || bytes.u8(4) != TYPE || bytes.last().u8() != END) return null
        val length = bytes.readU16BE(5)
        if (length <= 0 || bytes.size != 7 + length + 3) return null
        val crc = (bytes[bytes.size - 3].u8() shl 8) or bytes[bytes.size - 2].u8()
        if (crc != crc16Lanbao(bytes, bytes.size - 3)) return null
        val payload = bytes.copyOfRange(7, 7 + length)
        if (payload.size == 7) {
            val code = payload[6].u8()
            return BmsMetrics(alarms = listOf(errorMessage(code)))
        }
        if (payload.size < 9) return null
        val number = payload[6].u8(); val address = payload[7].u8(); val readLength = payload[8].u8()
        val data = payload.copyOfRange(9, payload.size)
        if (data.size != readLength) return null
        if (number == 2 && address == 0) { staticReceived = true; return BmsMetrics(capacityAh = readU32(data, 48)?.div(1000.0), seriesCount = data.getOrNull(47)?.u8(), cycleCount = readU16(data, 57)) }
        if (number == 3 || number == 4) return parseCellTable(number, address, data)
        if (number != 1 || address != 0 || data.size < 45) return null
        val voltage = readU16(data, 0)?.div(100.0)
        val rawCurrent = readI32(data, 2)?.div(100.0)
        val soc = readU16(data, 6)?.div(10.0)
        val state = readU32(data, 8)
        val temp = data.getOrNull(14)?.let { if (it.u8() and 0x80 != 0) it.u8() - 256 else it.u8() }
        val remain = readU32(data, 15)?.div(100000.0)
        val rawPower = readI32(data, 19)
        val current = rawCurrent?.let { normalizeCurrent(it, rawPower, state) }
        readU16(data, 43)?.let(::updateSupportedPacks)
        return BmsMetrics(
            voltageV = voltage?.takeIf { it in 5.0..300.0 }, currentA = current,
            powerW = rawPower?.toDouble()?.let { -it }, soc = soc?.coerceIn(0.0, 100.0),
            temperatureC = temp?.toDouble()?.takeIf { it in -80.0..200.0 }, remainingAh = remain,
            remainingMileageKm = readU16(data, 37)?.toDouble(),
            highCellV = readU16(data, 82)?.div(1000.0), lowCellV = readU16(data, 84)?.div(1000.0), deltaV = readU16(data, 86)?.div(1000.0),
        )
    }

    private fun parseCellTable(number: Int, address: Int, data: ByteArray): BmsMetrics? {
        if (address == 0 && data.isNotEmpty()) {
            val count = data[0].u8().coerceIn(0, MAX_CELL_COUNT)
            if (count > 0) packCellCounts[number] = count
            return BmsMetrics()
        }
        if (address != 1 || data.size < 2) return null
        val cells = buildList {
            var offset = 0
            while (offset + 1 < data.size && size < MAX_CELL_COUNT) {
                val voltage = data.readU16BE(offset) / 1000.0
                if (voltage in 0.5..6.0) add((voltage * 1000).toInt() / 1000.0)
                offset += 2
            }
        }
        packVoltages[number] = cells
        return BmsMetrics(cells = composeCells())
    }

    private fun composeCells(): List<Double> = supportedPacks.sorted()
        .flatMap { packVoltages[it].orEmpty() }
        .take(MAX_CELL_COUNT)

    private fun updateSupportedPacks(flags: Int) {
        val next = buildList {
            if (flags and 0x04 != 0) add(3)
            if (flags and 0x08 != 0) add(4)
        }
        if (next == supportedPacks) return
        supportedPacks = next
        packCellCounts.keys.retainAll(next.toSet())
        packVoltages.keys.retainAll(next.toSet())
    }

    private fun normalizeCurrent(value: Double, power: Long?, state: Long?): Double = when {
        power != null && power < 0 -> abs(value)
        power != null && power > 0 -> -abs(value)
        state != null && state and 0x04 != 0L -> abs(value)
        state != null && state and 0x02 != 0L -> -abs(value)
        else -> -value
    }

    private fun decodeMatchCode(value: String): ByteArray {
        val normalized = value.filter(Char::isDigit).take(6).takeIf { it.length == 6 } ?: DEFAULT_MATCH_CODE
        return normalized.map { (it - '0').toByte() }.toByteArray()
    }

    private fun errorMessage(code: Int): String = when (code) {
        0x80 -> "蓝宝 CRC 校验失败"
        0x40 -> "蓝宝读取地址错误"
        0x20 -> "蓝宝不支持当前命令"
        0x10 -> "蓝宝当前没有数据"
        0x11 -> "蓝宝写入密码错误"
        0x12 -> "蓝宝匹配码错误，请在设置页填写正确的6位匹配码"
        0x1f -> "蓝宝写入认证错误"
        else -> "蓝宝设备异常 0x%02X".format(code)
    }
    private fun crc16Lanbao(bytes: ByteArray, length: Int = bytes.size): Int { var crc = 0xffff; repeat(length.coerceAtMost(bytes.size)) { i -> crc = crc xor bytes[i].u8(); repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xc328 else crc ushr 1 } }; return crc and 0xffff }
    private fun readU16(b: ByteArray, o: Int): Int? = if (o >= 0 && o + 1 < b.size) b.readU16BE(o) else null
    private fun readU32(b: ByteArray, o: Int): Long? = if (o >= 0 && o + 3 < b.size) b.readU32BE(o) else null
    private fun readI32(b: ByteArray, o: Int): Long? = if (o >= 0 && o + 3 < b.size) b.readI32BE(o) else null
}
