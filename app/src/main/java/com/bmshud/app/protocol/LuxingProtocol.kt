package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics

internal object LuxingProtocol {
    private const val SNAPSHOT = 0x6c
    private const val STATUS = 0x60
    private var charging: Boolean? = null
    fun reset() { charging = null }
    fun commands(): List<ByteArray> = listOf(command(0x0ffc, 0x36), command(0x1038, 0x30))
    private fun command(address: Int, count: Int): ByteArray { val body = byteArrayOf(1, 3, (address ushr 8).toByte(), address.toByte(), (count ushr 8).toByte(), count.toByte()); val crc = crc16Modbus(body); return body + byteArrayOf(crc.toByte(), (crc ushr 8).toByte()) }
    fun parse(bytes: ByteArray): BmsMetrics? {
        if (bytes.size < 5 || bytes.u8(0) != 1 || bytes.u8(1) != 3 || bytes.u8(2) !in listOf(SNAPSHOT, STATUS)) return null
        val expected = 3 + bytes.u8(2) + 2
        if (bytes.size != expected) return null
        val crc = bytes.u8(expected - 2) or (bytes.u8(expected - 1) shl 8); if (crc != crc16Modbus(bytes, expected - 2)) return null
        if (bytes.u8(2) == STATUS) { val state = bytes.getOrNull(94)?.u8(); if (state == 0 || state == 1) charging = state == 1; return BmsMetrics(cycleCount = bytes.readU16LE(3)) }
        val series = bytes.u8(3).coerceAtMost(30); val soc = bytes.u8(109).toDouble(); val rated = bytes.readU16LE(105) / 10.0; val actual = bytes.readU16LE(107) / 10.0; val capacity = rated.takeIf { it > 0 && it <= 5000 } ?: actual.takeIf { it > 0 && it <= 5000 }
        val voltage = bytes.readI32LE(25) / 1000.0; val current = bytes.readI32LE(29) / 100.0; val power = bytes.readI16LE(23).toDouble(); val cells = (0 until series).map { bytes.readU16LE(33 + it * 2) / 1000.0 }.filter { it in 0.5..6.0 }
        return BmsMetrics(
            voltageV = voltage.takeIf { it in 5.0..300.0 }, currentA = normalize(current), powerW = normalize(power),
            soc = soc.takeIf { it in 0.0..100.0 }, capacityAh = capacity, remainingAh = capacity?.times(soc / 100.0),
            remainingFromSoc = capacity != null, seriesCount = series, cells = cells, temperatureC = decodeTemp(bytes.u8(21)),
        )
    }
    private fun normalize(value: Double): Double = if (charging == true) -kotlin.math.abs(value) else kotlin.math.abs(value)
    private fun decodeTemp(value: Int): Double? { val signed = if (value and 0x80 != 0) value - 256 else value; return (signed - 40).toDouble().takeIf { it in -80.0..200.0 } }
}
