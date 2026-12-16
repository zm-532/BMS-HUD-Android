package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics

internal object FengruiProtocol {
    private const val HEADER = 0x55
    private const val FUNCTION = 0x03
    private const val REGISTERS = 37
    private const val BYTE_COUNT = REGISTERS * 2

    fun snapshotCommand(): ByteArray {
        val body = byteArrayOf(HEADER.toByte(), FUNCTION.toByte(), 0, 0, 0, REGISTERS.toByte())
        val crc = crc16Modbus(body)
        return body + byteArrayOf(crc.toByte(), (crc ushr 8).toByte())
    }
    fun streamCommands(): List<ByteArray> = listOf("stop".asciiBytes(), "start".asciiBytes())

    fun parse(bytes: ByteArray): BmsMetrics? {
        if (bytes.size != 3 + BYTE_COUNT + 2 || bytes.u8(0) != HEADER || bytes.u8(1) != FUNCTION ||
            bytes.u8(2) != BYTE_COUNT || crc16Modbus(bytes, bytes.size - 2) != (bytes.u8(bytes.size - 2) or (bytes.u8(bytes.size - 1) shl 8))
        ) return null
        fun u(index: Int) = bytes.readU16BE(3 + index * 2)
        val soc = u(0).toDouble().coerceIn(0.0, 100.0)
        val voltage = u(1) / 100.0
        val temperature = u(2) / 100.0
        val series = u(3)
        val capacity = u(4) / 100.0
        val currentRaw = u(9)
        val current = if (currentRaw <= 300000) currentRaw / 100.0 else bytes.readI16BE(3 + 9 * 2) / 100.0
        return BmsMetrics(
            voltageV = voltage.takeIf { it in 5.0..220.0 },
            currentA = current.takeIf { it in -3000.0..3000.0 },
            soc = soc,
            temperatureC = temperature.takeIf { it in -80.0..200.0 },
            seriesCount = series.takeIf { it in 1..64 },
            capacityAh = capacity.takeIf { it in 0.0..5000.0 },
            remainingAh = (capacity * soc / 100.0).takeIf { capacity in 0.0..5000.0 },
            remainingFromSoc = true,
            cycleCount = u(7),
        )
    }

    fun expectedLength(bytes: ByteArray): Int = if (bytes.size >= 3 && bytes.u8(0) == HEADER && bytes.u8(1) == FUNCTION && bytes.u8(2) == BYTE_COUNT) bytes.size.coerceAtLeast(3 + BYTE_COUNT + 2) else 0
}
