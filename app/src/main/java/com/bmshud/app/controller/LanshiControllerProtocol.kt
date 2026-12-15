package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class LanshiControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.LANSHI
    override val pollIntervalMs = 200L

    private val pending = ArrayList<Byte>()
    private var realtimeReceived = false
    private var pollCount = 0
    private var fallbackSent = false

    override fun reset() {
        pending.clear()
        realtimeReceived = false
        pollCount = 0
        fallbackSent = false
    }

    override fun initialCommands() = listOf(classic(0x0670, 0x42, byteArrayOf(0, 0), 8))

    override fun nextCommand(): ByteArray {
        pollCount += 1
        if (!fallbackSent && !realtimeReceived && pollCount >= 8) {
            fallbackSent = true
            return classic(0x0670, 0x15, byteArrayOf(0x19, 0), 8)
        }
        return classic(0x0670, 0x40, byteArrayOf(1, 0), 8)
    }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val output = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val start = pending.indexOfFirst { it.u8Lanshi() == 0x55 }
            if (start < 0) {
                pending.clear()
                break
            }
            repeat(start) { pending.removeAt(0) }
            if (pending.size < 7) break

            val identifier = ByteArray(4) { pending[it + 1] }.u32leLanshi(0)
            val length = when {
                identifier != 0x02e0L -> 16
                pending[6].u8Lanshi() == 68 -> 80
                else -> 56
            }
            if (pending.size < length) break

            val frame = ByteArray(length) { pending[it] }
            if (valid(frame)) {
                output += ControllerFrameResult(frame, parse(frame))
                repeat(length) { pending.removeAt(0) }
            } else {
                pending.removeAt(0)
            }
        }
        return output
    }

    private fun valid(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes[0].u8Lanshi() != 0x55) return false
        return when (bytes.size) {
            16 -> bytes.take(15).sumOf { it.u8Lanshi() }.and(0xff) == bytes[15].u8Lanshi()
            56 -> bytes[1].u8Lanshi() == 0xe0 && bytes[2].u8Lanshi() == 0x02 &&
                bytes.take(55).sumOf { it.u8Lanshi() }.and(0xff) == bytes[55].u8Lanshi()
            80 -> bytes.u32leLanshi(1) == 0x02e0L && bytes[6].u8Lanshi() == 68 &&
                bytes.u16le(7) == crc32(bytes.copyOfRange(11, 75)).and(0xffff)
            else -> false
        }
    }

    private fun parse(bytes: ByteArray): ControllerMetrics? {
        if (bytes.size == 56) {
            realtimeReceived = true
            val rpm = floatAt(bytes, 11)
            val voltage = floatAt(bytes, 15)
            val current = floatAt(bytes, 19)
            return ControllerMetrics(
                motorRpm = rpm,
                busVoltageV = voltage,
                busCurrentA = current,
                powerW = if (voltage != null && current != null) voltage * current else null,
                phaseCurrentSingleA = floatAt(bytes, 23),
                mosTemperatureC = floatAt(bytes, 31),
                throttleVoltageV = floatAt(bytes, 39),
                directionText = when { rpm == null || rpm == 0.0 -> "停止"; rpm > 0 -> "前进"; else -> "倒车" },
                lastUpdatedAt = System.currentTimeMillis(),
            )
        }
        if (bytes.size != 80) return null

        realtimeReceived = true
        val payload = bytes.copyOfRange(11, 75)
        val rpm = floatAt(payload, 0)
        val voltage = floatAt(payload, 4)
        val current = floatAt(payload, 8)
        val fault = payload.u32leLanshi(24)
        val faultText = FAULTS.filterIndexed { bit, _ -> fault and (1L shl bit) != 0L }.joinToString("、")
        return ControllerMetrics(
            motorRpm = rpm,
            busVoltageV = voltage,
            busCurrentA = current,
            powerW = if (voltage != null && current != null) voltage * current else null,
            phaseCurrentSingleA = floatAt(payload, 12),
            motorTemperatureC = floatAt(payload, 16),
            mosTemperatureC = floatAt(payload, 20),
            throttleVoltageV = floatAt(payload, 28),
            braking = payload.u16le(32) != 0,
            theftProtectionEnabled = payload.u16le(34) != 0,
            sideStandActive = payload.u16le(36) != 0,
            seatOccupied = payload.u16le(38) != 0,
            controllerSpeedKmh = floatAt(payload, 40),
            directionText = when { rpm == null || rpm == 0.0 -> "停止"; rpm > 0 -> "前进"; else -> "倒车" },
            rawFaultCode = if (fault == 0L) "" else "0x${fault.toString(16).uppercase().padStart(8, '0')}",
            faultText = faultText,
            lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun floatAt(bytes: ByteArray, offset: Int): Double? {
        if (offset < 0 || offset + 4 > bytes.size) return null
        return ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).float.toDouble().takeIf { it.isFinite() }
    }

    private fun classic(identifier: Int, command: Int, payload: ByteArray, length: Int): ByteArray {
        val bytes = ByteArray(16)
        bytes[0] = 0x55
        for (index in 0..3) bytes[1 + index] = (identifier ushr (8 * index)).toByte()
        bytes[6] = length.toByte()
        bytes[7] = command.toByte()
        payload.copyInto(bytes, 8)
        bytes[15] = bytes.take(15).sumOf { it.u8Lanshi() }.and(0xff).toByte()
        return bytes
    }

    private fun crc32(bytes: ByteArray): Int {
        var crc = 0xffffffff.toInt()
        bytes.forEach { byte ->
            crc = crc xor byte.u8Lanshi()
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xedb88320.toInt() else crc ushr 1 }
        }
        return crc xor 0xffffffff.toInt()
    }

    companion object {
        private val FAULTS = listOf(
            "过流", "过压", "母线电压低", "母线欠压", "掉高压", "逻辑电异常", "启动锁止", "转把故障",
            "内部故障", "通讯丢失", "电机位置传感器故障", "相线故障", "电机过温警告", "电机过温故障",
            "功率板过温警告", "功率板过温故障", "逻辑板过温警告", "逻辑板过温故障", "电机堵转", "预充故障",
            "转把警告", "工厂参数", "电机传感器故障", "电机温度跳变", "相线温度传感器故障",
            "相线温度传感器警告", "内部故障警告", "水温传感器故障", "热管理系统故障", "电机位置传感器警告",
        )
    }
}

private fun Byte.u8Lanshi() = toInt() and 0xff
private fun ByteArray.u32leLanshi(offset: Int): Long =
    (u16le(offset).toLong() or (u16le(offset + 2).toLong() shl 16)) and 0xffffffffL
