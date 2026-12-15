package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics
import kotlin.math.abs
import kotlin.math.min

internal class TiannengProtocol {
    private var pending = byteArrayOf()
    private var resolvedAddress: Int? = null

    fun reset() {
        pending = byteArrayOf()
        resolvedAddress = null
    }

    fun commands(): List<ByteArray> = resolvedAddress?.let { address ->
        listOf(readCommand(address, 0x0095, 0x0030), readCommand(address, 0x0039, 0x0004))
    } ?: listOf(readCommand(0x01, 0x0095, 0x0030), readCommand(0xfe, 0x0095, 0x0030))

    fun push(chunk: ByteArray): List<ProtocolFrameResult> {
        pending += chunk
        val results = mutableListOf<ProtocolFrameResult>()
        while (pending.size >= 13) {
            val start = pending.indices.firstOrNull { index ->
                index + 1 < pending.size && pending.u8(index) in listOf(0x01, 0xfe) && pending.u8(index + 1) == 0x03
            } ?: -1
            if (start < 0) {
                pending = pending.takeLast(1).toByteArray()
                break
            }
            if (start > 0) pending = pending.copyOfRange(start, pending.size)
            if (pending.size < 13) break
            val length = pending.u8(10) + 13
            if (length !in 13..320) {
                pending = pending.drop(1).toByteArray()
                continue
            }
            if (pending.size < length) break
            val frame = pending.copyOfRange(0, length)
            if (isValid(frame)) {
                results += ProtocolFrameResult(frame, parse(frame))
                pending = pending.copyOfRange(length, pending.size)
            } else pending = pending.drop(1).toByteArray()
        }
        return results
    }

    fun parse(frame: ByteArray): ParsedProtocolFrame? {
        if (!isValid(frame)) return null
        resolvedAddress = frame.u8(0)
        val data = frame.copyOfRange(11, 11 + frame.u8(10))
        val metrics = when {
            frame.readU16BE(2) == 0x0095 && frame.readU16BE(4) == 0x0030 -> parseRealtime(data)
            frame.readU16BE(2) == 0x0039 && frame.readU16BE(4) == 0x0004 -> parseCapacity(data)
            else -> null
        } ?: return null
        return ParsedProtocolFrame(metrics, "解析到天能 BMS 数据（地址 %02X）".format(frame.u8(0)))
    }

    private fun parseRealtime(data: ByteArray): BmsMetrics? {
        if (data.size < 96) return null
        val status = data.readU16BE(0)
        val rawCurrent = data.readI16BE(2) / 100.0
        val current = when {
            statusBit(status, 12) -> abs(rawCurrent)
            statusBit(status, 14) -> -abs(rawCurrent)
            else -> rawCurrent
        }
        val cellCount = min(data.readU16BE(16), 24)
        val temperatureCount = min(data.readU16BE(18), 8)
        val cellBytes = data.copyOfRange(20, 60) + data.copyOfRange(88, 96)
        val cells = buildList {
            repeat(cellCount) { index ->
                val offset = index * 2
                if (offset + 1 < cellBytes.size) {
                    (cellBytes.readU16BE(offset) / 1000.0).takeIf { it in 0.5..6.0 }?.let(::add)
                }
            }
        }
        val temperatures = buildList {
            repeat(temperatureCount) { index ->
                val offset = 60 + index * 2
                if (offset + 1 < 76) {
                    ((data.readI16BE(offset) - 2731) / 10.0).takeIf { it in -80.0..200.0 }?.let(::add)
                }
            }
        }
        val voltage = data.readU16BE(14) / 100.0
        val alarmBits = data.readU16BE(12)
        val faultBits = data.readU16BE(8)
        return BmsMetrics(
            voltageV = voltage.takeIf { it in 5.0..300.0 },
            currentA = current.takeIf { abs(it) <= 3000 },
            soc = data.readU16BE(4).toDouble().takeIf { it in 0.0..100.0 },
            soh = data.readU16BE(6).toDouble().takeIf { it in 0.0..100.0 },
            cells = cells,
            seriesCount = cellCount.takeIf { it > 0 },
            temperatureC = temperatures.firstOrNull(),
            sensorTemperaturesC = temperatures,
            balanceState = statusBit(status, 10),
            chargeMosState = statusBit(status, 15),
            dischargeMosState = statusBit(status, 13),
            alarms = alarmList(alarmBits, faultBits, data.readU16BE(80)),
        )
    }

    private fun parseCapacity(data: ByteArray): BmsMetrics? {
        if (data.size < 8) return null
        return BmsMetrics(
            remainingAh = (data.readU16BE(0) / 100.0).takeIf { it in 0.0..5000.0 },
            capacityAh = (data.readU16BE(2) / 100.0).takeIf { it in 0.01..5000.0 },
            nominalCapacityAh = (data.readU16BE(4) / 100.0).takeIf { it in 0.01..5000.0 },
            cycleCount = data.readU16BE(6),
        )
    }

    companion object {
        fun readCommand(address: Int, register: Int, count: Int): ByteArray {
            val body = byteArrayOf(address.toByte(), 0x03, (register ushr 8).toByte(), register.toByte(), (count ushr 8).toByte(), count.toByte())
            val crc = crc16Modbus(body)
            return body + byteArrayOf(crc.toByte(), (crc ushr 8).toByte())
        }

        fun isValid(frame: ByteArray): Boolean = frame.size >= 13 && frame.u8(0) in listOf(0x01, 0xfe) &&
            frame.u8(1) == 0x03 && frame.size == frame.u8(10) + 13 && crc16Modbus(frame, frame.size - 2) == frame.readU16LE(frame.size - 2)

        private fun statusBit(value: Int, stringIndex: Int): Boolean {
            val bit = 15 - stringIndex
            return bit in 0..15 && value and (1 shl bit) != 0
        }

        private fun alarmList(alarm: Int, fault: Int, auxiliary: Int): List<String> = buildList {
            val alarmLabels = listOf("电芯0V告警", "电芯压差过大", "环境温度过低", "环境温度过高", "MOS高温保护", "短路保护", "放电过流", "充电过流", "放电温度过低", "放电温度过高", "充电温度过低", "充电温度过高", "电池包欠压", "电池包过压", "单体欠压", "单体过压")
            alarmLabels.forEachIndexed { index, label -> if (statusBit(alarm, index)) add(label) }
            mapOf(9 to "充电握手失败", 10 to "电池电压过低", 11 to "放电MOS失效", 12 to "充电MOS失效", 13 to "NTC失效", 14 to "电芯压差过大故障", 15 to "AFE失效")
                .forEach { (index, label) -> if (statusBit(fault, index)) add(label) }
            if (statusBit(auxiliary, 15)) add("低SOC")
            if (statusBit(auxiliary, 14)) add("均衡高温保护")
        }.distinct()
    }
}
