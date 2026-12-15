package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs
import kotlin.math.roundToInt

internal class GeruiteControllerProtocol(password: String = "") : ControllerProtocol {
    override val profile = ControllerProfile.GERUITE
    override val pollIntervalMs = 250L
    private val pending = ArrayList<Byte>()
    private val commandQueue = ArrayDeque<ByteArray>()
    private var password = normalizePassword(password)
    private var stage = Stage.PASSWORD_CHECK
    private var stageTicks = 0
    private var passwordProbeCount = 1
    private var passwordRequired = false
    private var notice = ""

    override fun reset() {
        pending.clear()
        commandQueue.clear()
        stage = Stage.PASSWORD_CHECK
        stageTicks = 0
        passwordProbeCount = 1
        passwordRequired = false
        notice = ""
    }

    override fun initialCommands(): List<ByteArray> = listOf(byteArrayOf(0x95.toByte()))

    override fun nextCommand(): ByteArray? {
        commandQueue.removeFirstOrNull()?.let { return it }
        stageTicks += 1
        return when {
            stage == Stage.PASSWORD_CHECK && stageTicks >= 2 -> {
                stageTicks = 0
                if (passwordProbeCount >= 3) {
                    queueTelemetry("格锐特调未返回密码状态，正在兼容模式启动数据")
                    commandQueue.removeFirstOrNull()
                } else {
                    passwordProbeCount += 1
                    byteArrayOf(0x95.toByte())
                }
            }
            else -> null
        }
    }

    override fun updatePassword(password: String) {
        val normalized = normalizePassword(password)
        if (normalized == this.password) return
        this.password = normalized
        if (passwordRequired || stage == Stage.PASSWORD_REQUIRED || stage == Stage.PASSWORD_VERIFY) {
            queuePassword()
        }
    }

    override fun consumeNotice(): String? = notice.takeIf(String::isNotBlank)?.also { notice = "" }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val output = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val realtimeStart = findHeader(0xec, 0x9f)
            val passwordStart = findHeader(0xf5, 0x04)
            val start = listOf(realtimeStart, passwordStart).filter { it >= 0 }.minOrNull()
            if (start == null) {
                val tail = pending.last().toInt() and 0xff
                pending.clear()
                if (tail == 0xec || tail == 0xf5) pending += tail.toByte()
                break
            }
            repeat(start) { pending.removeAt(0) }
            val length = if (pending[0].toInt() and 0xff == 0xec) 25 else 3
            if (pending.size < length) break
            val frame = ByteArray(length) { pending[it] }
            repeat(length) { pending.removeAt(0) }
            output += ControllerFrameResult(frame, if (length == 3) consumePassword(frame) else parseRealtime(frame))
        }
        return output
    }

    private fun consumePassword(frame: ByteArray): ControllerMetrics? {
        when (frame[2].toInt() and 0xff) {
            0xff -> {
                passwordRequired = false
                queueTelemetry("格锐特调无需连接密码")
            }
            0x80 -> {
                passwordRequired = true
                queuePassword()
            }
            0x88 -> {
                passwordRequired = false
                queueTelemetry("格锐特调密码验证成功")
            }
            0xee -> {
                passwordRequired = true
                stage = Stage.PASSWORD_REQUIRED
                commandQueue.clear()
                notice = "格锐特调密码验证失败，请检查6位连接密码"
            }
        }
        return null
    }

    private fun parseRealtime(frame: ByteArray): ControllerMetrics? {
        if (frame.size != 25 || frame[0].u8() != 0xec || frame[1].u8() != 0x9f) return null
        stage = Stage.STREAMING
        stageTicks = 0
        passwordRequired = false
        val faultByte = frame[2].u8()
        val controllerTemperatureRaw = frame[3].u8()
        val voltage = frame.u16be(4) / 100.0
        val current = frame.i16be(6) / 10.0
        val electricalRpm = frame.u16be(8)
        val phaseCurrent = frame.u16be(10).toDouble()
        val modes = frame[12].u8()
        val extended = frame[13].u8()
        val polePairs = frame[14].u8().coerceAtLeast(1)
        val motorTemperatureRaw = frame[15].u8()
        val gear = modes and 0x03
        val modeBits = modes ushr 2
        val pGear = modeBits and 0x01 != 0
        val reversing = modeBits and 0x02 != 0
        val braking = faultByte and 0x10 != 0
        val hillHold = extended and 0x04 != 0
        val rpm = (electricalRpm.toDouble() / polePairs).roundToInt().toDouble()
        val faultCode = faultByte and 0xef
        val faultText = FAULTS.mapIndexedNotNull { bit, label ->
            label?.takeIf { faultByte and (1 shl bit) != 0 }
        }.joinToString("、")
        val motorTemperatureMissing = abs(controllerTemperatureRaw - motorTemperatureRaw) > 20 && motorTemperatureRaw < 40
        return ControllerMetrics(
            busVoltageV = voltage,
            busCurrentA = current,
            powerW = voltage * current,
            motorRpm = rpm,
            phaseCurrentSingleA = phaseCurrent,
            controllerTemperatureC = controllerTemperatureRaw - 40.0,
            motorTemperatureC = if (motorTemperatureMissing) null else motorTemperatureRaw - 40.0,
            throttleVoltageV = frame[16].u8() / 10.0,
            weakeningCurrentA = frame[17].u8().toDouble(),
            gearText = if (pGear) "P 档" else if (gear in 1..3) "$gear 档" else "",
            directionText = if (reversing) "倒车" else if (rpm != 0.0) "前进" else "停止",
            runtimeStateText = when {
                faultText.isNotBlank() -> "故障"
                braking -> "制动"
                pGear || hillHold -> "驻车"
                rpm != 0.0 -> "运行"
                else -> "待机"
            },
            motorEnabled = rpm != 0.0,
            braking = braking,
            tcsEnabled = extended and 0x08 != 0,
            fieldWeakening = frame[17].u8() > 0,
            parked = pGear || hillHold,
            pGearProtectionActive = pGear,
            sideStandActive = extended and 0x01 != 0,
            seatBucketActive = extended and 0x02 != 0,
            theftProtectionEnabled = modeBits and 0x10 != 0,
            speedLimited = modeBits and 0x08 != 0,
            cruiseEnabled = modeBits and 0x04 != 0,
            hdcEnabled = extended and 0x20 != 0,
            rawFaultCode = if (faultCode == 0) "" else "0x${faultCode.toString(16).uppercase().padStart(2, '0')}",
            faultText = faultText,
            lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun queuePassword() {
        stageTicks = 0
        commandQueue.clear()
        if (password.length != 6) {
            stage = Stage.PASSWORD_REQUIRED
            notice = "格锐特调需要6位连接密码，请在设置页填写"
            return
        }
        stage = Stage.PASSWORD_VERIFY
        val body = byteArrayOf(0x95.toByte(), 0x06) + password.map { it.digitToInt().toByte() }
        val checksum = body.fold(0) { value, byte -> value xor byte.u8() }
        commandQueue += body + checksum.toByte()
        notice = "格锐特调正在验证连接密码"
    }

    private fun queueTelemetry(message: String) {
        stage = Stage.WAIT_TELEMETRY
        stageTicks = 0
        commandQueue.clear()
        commandQueue += byteArrayOf(0x96.toByte())
        notice = message
    }

    private fun findHeader(first: Int, second: Int): Int = (0 until pending.lastIndex).firstOrNull {
        pending[it].u8() == first && pending[it + 1].u8() == second
    } ?: -1

    private fun normalizePassword(value: String): String = value.filter(Char::isDigit).take(6)
    private fun Byte.u8(): Int = toInt() and 0xff

    private enum class Stage { PASSWORD_CHECK, PASSWORD_REQUIRED, PASSWORD_VERIFY, WAIT_TELEMETRY, STREAMING }

    companion object {
        private val FAULTS = listOf("欠压", "转把故障", "短路", "霍尔故障", null, "过压", "堵转", "缺相")
    }
}
