package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

internal class XiaohaoControllerProtocol(password: String = "") : ControllerProtocol {
    override val profile = ControllerProfile.XIAOHAO
    override val startDelayMs = 1_000L
    override val pollIntervalMs = 200L
    override val initialCommandGapMs = 80L

    private val pending = ArrayList<Byte>()
    private val queuedCommands = ArrayDeque<ByteArray>()
    private var initStage = InitStage.WAIT_HANDSHAKE
    private var stagePollTicks = 0
    private var sessionKey = PAYLOAD_OFFSET
    private var handshakeKey: Int? = null
    private var legacyVerifySent = false
    private var habeVerifyFallbackStarted = false
    private var passwordBytes = normalizePassword(password)
    private var passwordRequired = false
    private var pendingNotice: String? = null

    override fun reset() {
        pending.clear()
        queuedCommands.clear()
        initStage = InitStage.WAIT_HANDSHAKE
        stagePollTicks = 0
        sessionKey = PAYLOAD_OFFSET
        handshakeKey = null
        legacyVerifySent = false
        habeVerifyFallbackStarted = false
        passwordRequired = false
        pendingNotice = null
    }

    override fun updatePassword(password: String) {
        val nextPassword = normalizePassword(password)
        if (passwordBytes.contentEquals(nextPassword)) return
        passwordBytes = nextPassword

        val challenge = handshakeKey ?: return
        if (!passwordRequired) return

        queuedCommands.clear()
        val verifyPassword = verificationPassword()
        if (verifyPassword.size == PASSWORD_LENGTH) {
            stagePollTicks = 0
            queuedCommands.addLast(buildOfficialVerifyFrame(challenge, verifyPassword))
            pendingNotice = if (passwordBytes.isEmpty()) {
                "小号控制器正在使用默认密码验证"
            } else {
                "小号控制器连接密码已更新，正在验证"
            }
        } else {
            pendingNotice = "小号控制器需要完整6位连接密码，请在设置页填写"
        }
    }

    override fun initialCommands(): List<ByteArray> = listOf(buildFrame(COMMAND_HANDSHAKE))

    override fun nextCommand(): ByteArray? {
        if (queuedCommands.isNotEmpty()) return queuedCommands.removeFirst()
        stagePollTicks += 1
        return when (initStage) {
            InitStage.WAIT_HANDSHAKE ->
                buildFrame(COMMAND_HANDSHAKE).takeIf { stagePollTicks % HANDSHAKE_RETRY_TICKS == 0 }
            InitStage.WAIT_VERIFY -> when {
                passwordRequired -> null
                !legacyVerifySent && stagePollTicks >= VERIFY_FALLBACK_TICKS -> {
                    legacyVerifySent = true
                    stagePollTicks = 0
                    buildWechatVerifyFrame(handshakeKey ?: sessionKey)
                }
                else -> null
            }
            InitStage.WAIT_READ ->
                buildFrame(COMMAND_READ_PARAMETERS).takeIf { stagePollTicks % READ_RETRY_TICKS == 0 }
            InitStage.WAIT_PDU -> if (stagePollTicks >= PDU_WAIT_TICKS) {
                transitionTo(InitStage.MONITOR)
                buildFrame(COMMAND_MONITOR)
            } else {
                null
            }
            InitStage.MONITOR -> buildFrame(COMMAND_MONITOR)
        }
    }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val results = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val start = findFrameStart()
            if (start < 0) {
                val keepAa = pending.last().u8() == 0xaa
                pending.clear()
                if (keepAa) pending += 0xaa.toByte()
                break
            }
            repeat(start) { pending.removeAt(0) }
            if (pending.first().u8() == 0x68) {
                if (!consume68Frame(results)) break
            } else if (!consumeAa55Frame(results)) {
                break
            }
        }
        if (pending.size > MAX_PENDING_BYTES) {
            pending.subList(0, pending.size - MAX_PENDING_BYTES / 2).clear()
        }
        return results
    }

    override fun consumeNotice(): String? = pendingNotice.also { pendingNotice = null }

    private fun findFrameStart(): Int {
        var aa55Start = -1
        for (index in 0 until pending.lastIndex) {
            if (pending[index].u8() == 0xaa && pending[index + 1].u8() == 0x55) {
                aa55Start = index
                break
            }
        }
        val frame68Start = pending.indexOfFirst { it.u8() == 0x68 }
        return when {
            frame68Start < 0 -> aa55Start
            aa55Start < 0 -> frame68Start
            else -> minOf(frame68Start, aa55Start)
        }
    }

    private fun consume68Frame(results: MutableList<ControllerFrameResult>): Boolean {
        if (pending.size < 5) return false
        val payloadLength = pending[4].u8()
        val frameLength = payloadLength + 7
        if (payloadLength > MAX_PAYLOAD_BYTES) {
            pending.removeAt(0)
            return true
        }
        if (pending.size < frameLength) return false

        val frame = ByteArray(frameLength) { pending[it] }
        val command = frame[3].u8()
        val wirePayload = frame.copyOfRange(5, frame.lastIndex - 1)
        val decoded = decodeStandardFrame(frame)
        val metrics = if (decoded != null && isMonitorResponse(command) &&
            frame[1].u8() == 0x10 && frame[2].u8() == 0x02
        ) {
            parseRealtimePayload(wirePayload, decoded?.payload)
        } else {
            null
        }

        if (decoded != null) {
            handleDecodedResponse(command, decoded)
            if (metrics != null) transitionTo(InitStage.MONITOR)
        }

        val accepted = decoded != null || metrics != null
        if (accepted) {
            results += ControllerFrameResult(frame, metrics)
            repeat(frameLength) { pending.removeAt(0) }
        } else {
            pending.removeAt(0)
        }
        return true
    }

    private fun consumeAa55Frame(results: MutableList<ControllerFrameResult>): Boolean {
        if (pending.size < 3) return false
        val frameLength = pending[2].u8() + 3
        if (frameLength !in 5..MAX_AA55_FRAME_BYTES) {
            pending.removeAt(0)
            return true
        }
        if (pending.size < frameLength) return false
        val frame = ByteArray(frameLength) { pending[it] }
        val checksum = frame.dropLast(1).sumOf { it.u8() } and 0xff
        if (checksum != frame.last().u8()) {
            pending.removeAt(0)
            return true
        }
        val command = frame[3].u8()
        val payload = frame.copyOfRange(4, frame.lastIndex)
        val metrics = if (command and 0x3f == 0x22) parseRealtimePayload(payload, null) else null
        results += ControllerFrameResult(frame, metrics)
        repeat(frameLength) { pending.removeAt(0) }
        return true
    }

    private fun decodeStandardFrame(frame: ByteArray): DecodedFrame? {
        if (frame.size < 7 || frame[0].u8() != 0x68) return null
        val payloadLength = frame[4].u8()
        if (frame.size != payloadLength + 7) return null
        val wirePayload = frame.copyOfRange(5, 5 + payloadLength)
        val keys = linkedSetOf(sessionKey, PAYLOAD_OFFSET, 0)
        val actualBe = frame.u16be(frame.lastIndex - 1)
        val actualLe = frame.u16le(frame.lastIndex - 1)
        keys.forEach { key ->
            val payload = ByteArray(wirePayload.size) {
                (wirePayload[it].u8() - key).and(0xff).toByte()
            }
            val expected = crc16(frame.copyOfRange(0, 5) + payload)
            if (expected == actualBe || expected == actualLe) {
                return DecodedFrame(frame[3].u8(), payload, key)
            }
        }
        return null
    }

    private fun handleDecodedResponse(command: Int, decoded: DecodedFrame) {
        when (command) {
            RESPONSE_HANDSHAKE -> {
                if (decoded.payload.size in HANDSHAKE_RESPONSE_LENGTHS) {
                    val challenge = decoded.payload[0].u8()
                    sessionKey = challenge
                    handshakeKey = challenge
                    passwordRequired = decoded.payload.size == PASSWORD_HANDSHAKE_LENGTH
                    transitionTo(InitStage.WAIT_VERIFY)
                    queuedCommands.clear()
                    if (passwordRequired) {
                        val verifyPassword = verificationPassword()
                        if (verifyPassword.size == PASSWORD_LENGTH) {
                            queuedCommands.addLast(buildOfficialVerifyFrame(challenge, verifyPassword))
                            pendingNotice = if (passwordBytes.isEmpty()) {
                                "小号控制器正在使用默认密码验证"
                            } else {
                                "小号控制器已启用连接密码，正在验证"
                            }
                        } else {
                            pendingNotice = "小号控制器需要6位连接密码，请在设置页填写"
                        }
                    } else {
                        queuedCommands.addLast(buildOfficialVerifyFrame(challenge))
                    }
                } else {
                    transitionTo(InitStage.WAIT_HANDSHAKE)
                }
            }
            RESPONSE_VERIFY -> {
                if (decoded.payload.size == 1 && decoded.payload[0].u8() in VERIFY_SUCCESS_VALUES) {
                    sessionKey = decoded.key
                    passwordRequired = false
                    transitionTo(InitStage.WAIT_READ)
                    queuedCommands.clear()
                    queuedCommands.addLast(buildFrame(COMMAND_READ_PARAMETERS))
                    pendingNotice = "小号控制器身份验证成功"
                } else if (passwordRequired) {
                    queuedCommands.clear()
                    pendingNotice = "小号控制器密码验证失败，请检查6位连接密码"
                } else {
                    queueVerifyFallback()
                }
            }
            RESPONSE_READ_PARAMETERS -> {
                if (decoded.payload.size == PARAMETER_PAYLOAD_LENGTH) {
                    sessionKey = decoded.key
                    transitionTo(InitStage.WAIT_PDU)
                    queuedCommands.clear()
                    queuedCommands.addLast(buildFrame(COMMAND_PDU))
                }
            }
            RESPONSE_PDU -> {
                sessionKey = decoded.key
                transitionTo(InitStage.MONITOR)
                queuedCommands.clear()
                queuedCommands.addLast(buildFrame(COMMAND_MONITOR))
            }
            RESPONSE_MONITOR -> sessionKey = decoded.key
        }
    }

    private fun queueVerifyFallback() {
        queuedCommands.clear()
        stagePollTicks = 0
        if (!legacyVerifySent) {
            legacyVerifySent = true
            queuedCommands.addLast(buildWechatVerifyFrame(handshakeKey ?: sessionKey))
            return
        }
        if (!habeVerifyFallbackStarted) {
            habeVerifyFallbackStarted = true
            HABE_VERIFY_VALUES.forEach { value -> queuedCommands.addLast(buildHabeVerifyFrame(value)) }
        }
    }

    private fun transitionTo(stage: InitStage) {
        initStage = stage
        stagePollTicks = 0
    }

    private fun parseRealtimePayload(wirePayload: ByteArray, decodedPayload: ByteArray?): ControllerMetrics? {
        val candidates = mutableListOf<MetricCandidate>()
        decodedPayload?.let(::parseOfficialLayout)?.let { official ->
            if (official.score >= MIN_PLAUSIBILITY_SCORE) return official.metrics
            candidates += official
        }
        parseOffsetOfficialLayout(wirePayload)?.let(candidates::add)
        parseHabeLayouts(wirePayload).forEach(candidates::add)
        return candidates.maxByOrNull(MetricCandidate::score)?.takeIf { it.score >= MIN_PLAUSIBILITY_SCORE }?.metrics
    }

    private fun parseOfficialLayout(payload: ByteArray): MetricCandidate? {
        if (payload.size != 12 && payload.size != 14) return null
        val voltage = payload.u16be(0) / 10.0
        val current = payload.i16be(2) / 10.0
        val rpm = payload.i16be(4).toDouble()
        val functionHigh = payload[8].u8()
        val functionLow = payload[9].u8()
        val faultLow = payload[10].u8()
        val faultHigh = payload[11].u8()
        val fault = (faultHigh shl 8) or faultLow
        val reversing = functionLow and 0x80 != 0
        val parked = functionHigh and 0x01 != 0
        val braking = functionLow and 0x08 != 0
        val metrics = ControllerMetrics(
            busVoltageV = voltage,
            busCurrentA = current,
            powerW = voltage * current,
            motorRpm = rpm,
            controllerTemperatureC = payload[6].u8() - 25.0,
            motorTemperatureC = payload[7].u8() - 25.0,
            gearText = if (parked) "P 档" else when (functionLow and 0x03) {
                1 -> "1 档"
                2 -> "2 档"
                3 -> "1/2 档"
                else -> ""
            },
            directionText = directionText(rpm, reversing),
            runtimeStateText = if (parked) "驻车" else if (braking) "制动" else runtimeText(rpm),
            parked = parked,
            chargeProtectionActive = functionHigh and 0x02 != 0,
            sideStandActive = functionHigh and 0x04 != 0,
            tcsEnabled = functionHigh and 0x08 != 0,
            hdcEnabled = functionHigh and 0x10 != 0,
            arbEnabled = functionHigh and 0x20 != 0,
            braking = braking,
            theftProtectionEnabled = functionLow and 0x10 != 0,
            speedLimited = functionLow and 0x20 != 0,
            cruiseEnabled = functionLow and 0x40 != 0,
            rawFaultCode = faultHex(fault.toLong()),
            faultText = officialFaultText(faultLow, faultHigh),
            lastUpdatedAt = System.currentTimeMillis(),
        )
        return MetricCandidate(metrics, plausibilityScore(metrics, 0.0))
    }

    private fun parseOffsetOfficialLayout(payload: ByteArray): MetricCandidate? {
        if (payload.size < 8) return null
        val offsets = linkedSetOf<Int>()
        val frequencies = mutableMapOf<Int, Int>()
        payload.forEach { byte ->
            val value = byte.u8()
            frequencies[value] = (frequencies[value] ?: 0) + 1
        }
        frequencies.maxByOrNull { it.value }?.key?.let(offsets::add)
        listOf(2, 3, 8, 9, 10, 11, 12, 13, 0, 1).forEach { index ->
            payload.getOrNull(index)?.u8()?.let(offsets::add)
        }
        return offsets.mapNotNull { offset ->
            val decoded = ByteArray(payload.size) { (payload[it].u8() - offset).and(0xff).toByte() }
            if (decoded.size < 8) return@mapNotNull null
            val voltage = decoded.u16be(0) / 10.0
            val current = decoded.i16be(2) / 10.0
            val rpm = decoded.i16be(4).toDouble()
            val controllerTemperature = decoded[6].u8() - 25.0
            val motorTemperature = decoded[7].u8() - 25.0
            val fault = if (decoded.size >= 12) decoded.u16be(10).toLong() else 0L
            val metrics = basicMetrics(
                voltage = voltage,
                current = current,
                rpm = rpm,
                controllerTemperature = controllerTemperature,
                motorTemperature = motorTemperature,
                phaseCurrent = 0.0,
                fault = fault,
            )
            MetricCandidate(metrics, plausibilityScore(metrics, 0.0))
        }.maxByOrNull(MetricCandidate::score)
    }

    private fun parseHabeLayouts(payload: ByteArray): List<MetricCandidate> = buildList {
        if (payload.size >= 18) {
            val phaseSquare = payload.i32le(2)
            val phaseCurrent = if (phaseSquare >= 0) sqrt(phaseSquare.toDouble()) / 2.0 else 0.0
            val metrics = basicMetrics(
                voltage = payload.u16le(6) / 100.0,
                current = payload.i16le(8) / 50.0,
                rpm = payload.i16le(0).toDouble(),
                controllerTemperature = payload.i16le(10).toDouble(),
                motorTemperature = payload.i16le(12).toDouble(),
                phaseCurrent = phaseCurrent,
                fault = payload.u32le(14),
            )
            add(MetricCandidate(metrics, plausibilityScore(metrics, phaseCurrent)))
        }
        if (payload.size >= 14) {
            val phaseCurrent = abs(payload.i16le(6).toDouble())
            val metrics = basicMetrics(
                voltage = payload.u16le(0) / 10.0,
                current = payload.i16le(2) / 10.0,
                rpm = payload.i16le(4).toDouble(),
                controllerTemperature = payload.i16le(8) / 10.0,
                motorTemperature = payload.i16le(10) / 10.0,
                phaseCurrent = phaseCurrent,
                fault = payload.u16le(12).toLong(),
            )
            add(MetricCandidate(metrics, plausibilityScore(metrics, phaseCurrent)))
        }
    }

    private fun basicMetrics(
        voltage: Double,
        current: Double,
        rpm: Double,
        controllerTemperature: Double,
        motorTemperature: Double,
        phaseCurrent: Double,
        fault: Long,
    ) = ControllerMetrics(
        busVoltageV = voltage,
        busCurrentA = current,
        powerW = voltage * current,
        motorRpm = rpm,
        phaseCurrentSingleA = phaseCurrent,
        controllerTemperatureC = controllerTemperature,
        motorTemperatureC = motorTemperature,
        directionText = directionText(rpm),
        runtimeStateText = runtimeText(rpm),
        motorEnabled = abs(rpm) > 5,
        rawFaultCode = faultHex(fault),
        faultText = if (fault == 0L) "" else "控制器故障",
        lastUpdatedAt = System.currentTimeMillis(),
    )

    private fun plausibilityScore(metrics: ControllerMetrics, phaseCurrent: Double): Int {
        var score = 0
        val voltage = metrics.busVoltageV
        val current = metrics.busCurrentA
        val rpm = metrics.motorRpm
        val controllerTemperature = metrics.controllerTemperatureC
        val motorTemperature = metrics.motorTemperatureC
        if (voltage != null && voltage in 20.0..200.0) score += 3
        if (current != null && abs(current) <= 1200.0) score += 2
        if (rpm != null && abs(rpm) <= 20_000.0) score += 2
        if (controllerTemperature != null && controllerTemperature in -60.0..220.0) score += 1
        if (motorTemperature != null && motorTemperature in -60.0..220.0) score += 1
        if (phaseCurrent in 0.0..3000.0) score += 1
        if (voltage != null && voltage in 40.0..120.0) score += 2
        if (current != null && abs(current) <= 200.0) score += 1
        if (rpm != null) score += if (abs(rpm) <= 8_000.0) 2 else if (abs(rpm) <= 20_000.0) 1 else 0
        if (phaseCurrent in 0.0..500.0) score += 1
        return score
    }

    private fun buildFrame(
        command: Int,
        payload: ByteArray = byteArrayOf(),
        encryptionKey: Int = sessionKey,
    ): ByteArray {
        val header = byteArrayOf(0x68, 0x02, 0x10, command.toByte(), payload.size.toByte())
        val wirePayload = ByteArray(payload.size) {
            (payload[it].u8() + encryptionKey).and(0xff).toByte()
        }
        val crc = crc16(header + wirePayload)
        return header + wirePayload + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
    }

    private fun buildOfficialVerifyFrame(
        challenge: Int,
        password: ByteArray = byteArrayOf(),
    ): ByteArray {
        val random = Random.nextInt(0x10000)
        val randomLow = random and 0xff
        val randomHigh = random ushr 8
        val challengePayload = byteArrayOf(
            randomLow.toByte(),
            (GUI_MODE_CODE - randomLow).and(0xff).toByte(),
            randomHigh.toByte(),
            ((challenge xor GUI_MODE_CODE) - randomHigh).and(0xff).toByte(),
        )
        return buildLegacyFrame(COMMAND_VERIFY, challengePayload + password, challenge)
    }

    private fun buildWechatVerifyFrame(challenge: Int): ByteArray {
        val digit = Random.nextInt(10)
        val plain = byteArrayOf(digit.toByte(), (-digit).and(0xff).toByte(), 0, challenge.toByte())
        return buildLegacyFrame(COMMAND_VERIFY, plain, challenge)
    }

    private fun buildHabeVerifyFrame(value: Int): ByteArray = buildLegacyFrame(
        COMMAND_VERIFY,
        byteArrayOf(value.toByte(), (205 - value).toByte(), 102, 205.toByte()),
        PAYLOAD_OFFSET,
    )

    private fun buildLegacyFrame(command: Int, payload: ByteArray, encryptionKey: Int): ByteArray {
        val header = byteArrayOf(0x68, 0x02, 0x10, command.toByte(), payload.size.toByte())
        val crc = crc16(header + payload)
        val wirePayload = ByteArray(payload.size) {
            (payload[it].u8() + encryptionKey).and(0xff).toByte()
        }
        return header + wirePayload + byteArrayOf((crc ushr 8).toByte(), crc.toByte())
    }

    private fun crc16(bytes: ByteArray): Int {
        var crc = 0xffff
        bytes.forEach { byte ->
            crc = crc xor byte.u8()
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xa001 else crc ushr 1 }
        }
        return crc and 0xffff
    }

    private fun isMonitorResponse(command: Int): Boolean =
        command == COMMAND_MONITOR || command == 0x67 || command == RESPONSE_MONITOR || command and 0x3f == COMMAND_MONITOR

    private fun directionText(rpm: Double, reversing: Boolean = false): String = when {
        reversing || rpm < 0 -> "倒车"
        rpm == 0.0 -> "停止"
        else -> "前进"
    }

    private fun runtimeText(rpm: Double): String = if (abs(rpm) > 5) "运行" else "待机"

    private fun faultHex(value: Long): String = if (value == 0L) "" else "0x${value.toString(16).uppercase()}"

    private fun normalizePassword(value: String): ByteArray =
        value.filter { it.code in 0x20..0x7e }.take(PASSWORD_LENGTH).encodeToByteArray()

    private fun verificationPassword(): ByteArray =
        if (passwordBytes.isEmpty()) DEFAULT_PASSWORD_BYTES else passwordBytes

    private fun officialFaultText(low: Int, high: Int): String {
        val lowNames = listOf("电机过温", "堵转", "转把故障", null, null, null, null, null)
        val highNames = listOf("MOS 自检故障", "过流", "过低压", "过高压", "过温", "欠压", "缺相", "HALL 故障")
        return (lowNames.mapIndexedNotNull { bit, name -> name?.takeIf { low and (1 shl bit) != 0 } } +
            highNames.mapIndexedNotNull { bit, name -> name.takeIf { high and (1 shl bit) != 0 } })
            .joinToString("、")
    }

    private fun ByteArray.i32le(offset: Int): Int =
        (this[offset].u8() or (this[offset + 1].u8() shl 8) or
            (this[offset + 2].u8() shl 16) or (this[offset + 3].u8() shl 24))

    private fun ByteArray.u32le(offset: Int): Long = i32le(offset).toLong() and 0xffffffffL

    private fun Byte.u8(): Int = toInt() and 0xff

    private data class DecodedFrame(val command: Int, val payload: ByteArray, val key: Int)
    private data class MetricCandidate(val metrics: ControllerMetrics, val score: Int)

    private enum class InitStage {
        WAIT_HANDSHAKE,
        WAIT_VERIFY,
        WAIT_READ,
        WAIT_PDU,
        MONITOR,
    }

    companion object {
        private const val COMMAND_HANDSHAKE = 0x20
        private const val COMMAND_VERIFY = 0x21
        private const val COMMAND_PDU = 0x25
        private const val COMMAND_MONITOR = 0x27
        private const val COMMAND_READ_PARAMETERS = 0x28
        private const val RESPONSE_HANDSHAKE = 0xa0
        private const val RESPONSE_VERIFY = 0xa1
        private const val RESPONSE_PDU = 0xa5
        private const val RESPONSE_MONITOR = 0xa7
        private const val RESPONSE_READ_PARAMETERS = 0xa8
        private val VERIFY_SUCCESS_VALUES = setOf(0x00, 0x01)
        private const val GUI_MODE_CODE = 0x02
        private val HANDSHAKE_RESPONSE_LENGTHS = 1..2
        private const val PASSWORD_HANDSHAKE_LENGTH = 2
        private const val PASSWORD_LENGTH = 6
        private val DEFAULT_PASSWORD_BYTES = "000000".encodeToByteArray()
        private const val PARAMETER_PAYLOAD_LENGTH = 128
        private const val HANDSHAKE_RETRY_TICKS = 5
        private const val VERIFY_FALLBACK_TICKS = 8
        private const val READ_RETRY_TICKS = 10
        private const val PDU_WAIT_TICKS = 8
        private val HABE_VERIFY_VALUES = 103..111
        private const val PAYLOAD_OFFSET = 0x66
        private const val MAX_PAYLOAD_BYTES = 200
        private const val MAX_AA55_FRAME_BYTES = 103
        private const val MAX_PENDING_BYTES = 4096
        private const val MIN_PLAUSIBILITY_SCORE = 8
    }
}
