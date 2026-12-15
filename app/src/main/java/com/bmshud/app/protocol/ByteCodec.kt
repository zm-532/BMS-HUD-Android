package com.bmshud.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

internal fun Byte.u8(): Int = toInt() and 0xff
internal fun ByteArray.u8(index: Int): Int = getOrNull(index)?.u8() ?: 0

internal fun ByteArray.readU16BE(offset: Int): Int =
    (u8(offset) shl 8) or u8(offset + 1)

internal fun ByteArray.readI16BE(offset: Int): Int = readU16BE(offset).let {
    if (it and 0x8000 != 0) it - 0x10000 else it
}

internal fun ByteArray.readU16LE(offset: Int): Int =
    u8(offset) or (u8(offset + 1) shl 8)

internal fun ByteArray.readI16LE(offset: Int): Int = readU16LE(offset).let {
    if (it and 0x8000 != 0) it - 0x10000 else it
}

internal fun ByteArray.readU32BE(offset: Int): Long =
    ((readU16BE(offset).toLong() and 0xffffL) shl 16) or
        (readU16BE(offset + 2).toLong() and 0xffffL)

internal fun ByteArray.readI32BE(offset: Int): Long = readU32BE(offset).let {
    if (it > 0x7fffffffL) it - 0x1_0000_0000L else it
}

internal fun ByteArray.readU32LE(offset: Int): Long =
    (readU16LE(offset).toLong() and 0xffffL) or
        ((readU16LE(offset + 2).toLong() and 0xffffL) shl 16)

internal fun ByteArray.readI32LE(offset: Int): Long = readU32LE(offset).let {
    if (it > 0x7fffffffL) it - 0x1_0000_0000L else it
}

internal fun ByteArray.readU32WordSwapBE(offset: Int): Long =
    ((readU16BE(offset + 2).toLong() and 0xffffL) shl 16) or
        (readU16BE(offset).toLong() and 0xffffL)

internal fun ByteArray.readFloatLE(offset: Int): Double {
    if (offset < 0 || offset + 4 > size) return Double.NaN
    return ByteBuffer.wrap(this, offset, 4).order(ByteOrder.LITTLE_ENDIAN).float.toDouble()
}

internal fun checksum8(bytes: ByteArray, length: Int = bytes.size): Int {
    var sum = 0
    for (index in 0 until min(length, bytes.size)) sum = (sum + bytes.u8(index)) and 0xff
    return sum
}

internal fun crc16Modbus(bytes: ByteArray, length: Int = bytes.size): Int {
    var crc = 0xffff
    for (index in 0 until min(length, bytes.size)) {
        crc = crc xor bytes.u8(index)
        repeat(8) {
            crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1
        }
    }
    return crc and 0xffff
}

internal fun String.hexToBytes(): ByteArray {
    val clean = filter { it.digitToIntOrNull(16) != null }
    require(clean.length % 2 == 0) { "十六进制字符串长度必须为偶数" }
    return ByteArray(clean.length / 2) { index ->
        clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

internal fun String.asciiBytes(): ByteArray = encodeToByteArray()

internal fun ByteArray.toHex(separator: String = " "): String =
    joinToString(separator) { "%02X".format(it.u8()) }

internal fun ByteArray.toAscii(): String = buildString {
    this@toAscii.forEach { value ->
        val byte = value.u8()
        if (byte in 32..126 || byte == 10 || byte == 13 || byte == 9) append(byte.toChar())
    }
}

internal fun ByteArray.indexOfSequence(sequence: ByteArray, startIndex: Int = 0): Int {
    if (sequence.isEmpty() || size < sequence.size) return -1
    for (index in startIndex.coerceAtLeast(0)..size - sequence.size) {
        var matches = true
        for (offset in sequence.indices) {
            if (this[index + offset] != sequence[offset]) {
                matches = false
                break
            }
        }
        if (matches) return index
    }
    return -1
}

internal fun MutableList<Byte>.toByteArrayFast(): ByteArray = ByteArray(size) { this[it] }

internal fun isPlausibleCellVoltage(value: Double): Boolean = value.isFinite() && value in 0.5..6.0
internal fun isPlausiblePackVoltage(value: Double): Boolean = value.isFinite() && value in 5.0..1000.0
internal fun isPlausibleTemperature(value: Double): Boolean = value.isFinite() && value in -60.0..150.0
internal fun isPlausibleSoc(value: Double): Boolean = value.isFinite() && value in 0.0..100.0
