package com.bmshud.app.controller

internal fun ByteArray.u16le(offset: Int): Int =
    (this[offset].toInt() and 0xff) or ((this[offset + 1].toInt() and 0xff) shl 8)

internal fun ByteArray.i16le(offset: Int): Int = u16le(offset).let { if (it and 0x8000 != 0) it - 0x10000 else it }

internal fun ByteArray.u16be(offset: Int): Int =
    ((this[offset].toInt() and 0xff) shl 8) or (this[offset + 1].toInt() and 0xff)

internal fun ByteArray.i16be(offset: Int): Int = u16be(offset).let { if (it and 0x8000 != 0) it - 0x10000 else it }

internal fun hexBytes(value: String): ByteArray {
    val normalized = value.filter(Char::isLetterOrDigit)
    return ByteArray(normalized.length / 2) { index ->
        normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

internal fun crc16CcittFalse(bytes: ByteArray, start: Int = 0, end: Int = bytes.size): Int {
    var crc = 0xffff
    for (index in start.coerceAtLeast(0) until end.coerceAtMost(bytes.size)) {
        crc = crc xor ((bytes[index].toInt() and 0xff) shl 8)
        repeat(8) {
            crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) else crc shl 1
            crc = crc and 0xffff
        }
    }
    return crc
}

internal fun ByteArray.hex(width: Int = 2): String = joinToString(" ") {
    (it.toInt() and 0xff).toString(16).uppercase().padStart(width, '0')
}
