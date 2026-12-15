package com.bmshud.app.protocol

import com.bmshud.app.model.BmsProfile
import java.time.LocalDateTime

internal fun buildJkCommand(address: Int): ByteArray = ByteArray(20).apply {
    this[0] = 0xaa.toByte()
    this[1] = 0x55
    this[2] = 0x90.toByte()
    this[3] = 0xeb.toByte()
    this[4] = address.toByte()
    this[19] = checksum8(this, size - 1).toByte()
}

internal fun buildDalyReadCommand(start: Int, address: Int, count: Int): ByteArray {
    val bytes = byteArrayOf(
        start.toByte(), 0x03,
        (address ushr 8).toByte(), address.toByte(),
        (count ushr 8).toByte(), count.toByte(),
        0, 0,
    )
    val crc = crc16Modbus(bytes, 6)
    bytes[6] = (crc ushr 8).toByte()
    bytes[7] = crc.toByte()
    return bytes
}

internal fun buildDalyWriteSingleCommand(start: Int, address: Int, value: Int): ByteArray {
    val body = byteArrayOf(
        start.toByte(), 0x06,
        (address ushr 8).toByte(), address.toByte(),
        (value ushr 8).toByte(), value.toByte(),
    )
    val crc = crc16Modbus(body)
    return body + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
}

internal fun buildDalyWriteMultipleCommand(start: Int, address: Int, payload: ByteArray): ByteArray? {
    if (payload.isEmpty() || payload.size % 2 != 0) return null
    val count = payload.size / 2
    val body = byteArrayOf(
        start.toByte(), 0x10,
        (address ushr 8).toByte(), address.toByte(),
        (count ushr 8).toByte(), count.toByte(),
    ) + payload
    val crc = crc16Modbus(body)
    return body + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
}

internal fun buildDalyA5Command(command: Int): ByteArray = ByteArray(13).apply {
    this[0] = 0xa5.toByte()
    this[1] = 0x80.toByte()
    this[2] = command.toByte()
    this[3] = 0x08
    this[12] = checksum8(this, 12).toByte()
}

internal fun buildYybmsReadCommand(slave: Int, startRegister: Int, quantity: Int): ByteArray {
    val bytes = byteArrayOf(
        slave.toByte(), 0x03,
        (startRegister ushr 8).toByte(), startRegister.toByte(),
        (quantity ushr 8).toByte(), quantity.toByte(),
        0, 0,
    )
    val crc = crc16Modbus(bytes, 6)
    bytes[6] = crc.toByte()
    bytes[7] = (crc ushr 8).toByte()
    return bytes
}

fun buildDalyInitializationCommands(now: LocalDateTime = LocalDateTime.now()): List<ByteArray> = listOfNotNull(
    buildDalyWriteMultipleCommand(
        start = 0x81,
        address = 0x0123,
        payload = byteArrayOf(
            (now.year - 2000).toByte(), now.monthValue.toByte(), now.dayOfMonth.toByte(),
            now.hour.toByte(), now.minute.toByte(), now.second.toByte(),
        ),
    ),
    buildDalyWriteSingleCommand(0x81, 0x0174, 0x00a2),
)

fun pollIntervalMs(profile: BmsProfile): Long = when (profile) {
    BmsProfile.ANT -> 500
    BmsProfile.YYBMS -> 700
    BmsProfile.JK -> 5_000
    BmsProfile.FENGRUI -> 1_200
    BmsProfile.LANBAO, BmsProfile.LUXING -> 500
    BmsProfile.BAOLIAN, BmsProfile.HUAJIYUAN, BmsProfile.TIANNENG -> 500
    else -> 1_000
}
