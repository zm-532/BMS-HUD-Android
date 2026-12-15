package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile
import kotlin.math.min

internal class AptControllerProtocol : ControllerProtocol {
    override val profile = ControllerProfile.APT
    override val startDelayMs = 500L
    override val pollIntervalMs = 200L
    private val pending = ArrayList<Byte>()
    private var variant = Variant.UNKNOWN
    private var probeIndex = 0
    private var lastLegacyCommand = LEGACY_PRIMARY_COMMAND
    private var activeLegacyCommand = LEGACY_PRIMARY_COMMAND
    private var initializationStage = InitializationStage.CONTROLLER_INFO
    private var initializationAttempts = 0
    private var nextInitializationCommandAt = 0L
    private var legacyGearEncoding = LegacyGearEncoding.UNKNOWN

    override fun reset() {
        pending.clear()
        variant = Variant.UNKNOWN
        probeIndex = 0
        lastLegacyCommand = LEGACY_PRIMARY_COMMAND
        activeLegacyCommand = LEGACY_PRIMARY_COMMAND
        initializationStage = InitializationStage.CONTROLLER_INFO
        initializationAttempts = 0
        nextInitializationCommandAt = 0L
        legacyGearEncoding = LegacyGearEncoding.UNKNOWN
    }

    override fun nextCommand(): ByteArray? {
        if (variant == Variant.UNKNOWN) return nextProbeCommand()
        if (variant == Variant.LEGACY) return activeLegacyCommand.copyOf()

        val now = System.currentTimeMillis()
        return when (initializationStage) {
            InitializationStage.CONTROLLER_INFO -> nextInitializationCommand(
                now = now,
                command = 0x22,
                subcommand = 0x0a,
                expectedLength = 42,
                maxAttempts = 10,
                nextStage = InitializationStage.CAR_CONFIG,
            )
            InitializationStage.CAR_CONFIG -> nextInitializationCommand(
                now = now,
                command = 0x22,
                subcommand = 0x09,
                expectedLength = 33,
                maxAttempts = 3,
                nextStage = InitializationStage.REALTIME,
            )
            InitializationStage.REALTIME -> buildReadCommand(0x24, 0x01, 31)
        }
    }

    override fun pushNotification(chunk: ByteArray): List<ControllerFrameResult> {
        pending.addAll(chunk.toList())
        val results = mutableListOf<ControllerFrameResult>()
        while (pending.isNotEmpty()) {
            val header = pending.indexOfFirst {
                val value = it.toInt() and 0xff
                when (variant) {
                    Variant.UNKNOWN -> value == A8_HEADER || value == LEGACY_REALTIME_HEADER
                    Variant.A8 -> value == A8_HEADER
                    Variant.LEGACY -> value == LEGACY_REALTIME_HEADER
                }
            }
            if (header < 0) {
                pending.clear()
                break
            }
            if (header > 0) repeat(header) { pending.removeAt(0) }
            val consumed = when (pending.first().toInt() and 0xff) {
                A8_HEADER -> consumeA8Frame(results)
                LEGACY_REALTIME_HEADER -> consumeLegacyFrame(results)
                else -> {
                    pending.removeAt(0)
                    true
                }
            }
            if (!consumed) break
        }
        return results
    }

    private fun nextProbeCommand(): ByteArray {
        val step = probeIndex
        probeIndex = (probeIndex + 1) % PROBE_CYCLE_LENGTH
        return when (step) {
            in 0..8 -> legacyProbe(LEGACY_PRIMARY_COMMAND)
            in 9..17 -> if ((step - 9) % 2 == 0) {
                buildReadCommand(0x22, 0x0a, 42)
            } else {
                buildReadCommand(0x24, 0x01, 31)
            }
            in 18..27 -> legacyProbe(LEGACY_ALTERNATE_COMMAND)
            else -> legacyProbe(LEGACY_AUSI_COMMAND)
        }
    }

    private fun legacyProbe(command: ByteArray): ByteArray {
        lastLegacyCommand = command
        return command.copyOf()
    }

    private fun consumeA8Frame(results: MutableList<ControllerFrameResult>): Boolean {
        if (pending.size < 6) return false
        val dataLength = pending[5].toInt() and 0xff
        if (dataLength > MAX_A8_DATA_LENGTH) {
            pending.removeAt(0)
            return true
        }
        val frameLength = dataLength + 8
        if (pending.size < frameLength) return false
        val frame = ByteArray(frameLength) { pending[it] }
        if (!isValid(frame)) {
            pending.removeAt(0)
            return true
        }
        variant = Variant.A8
        observeInitializationFrame(frame)
        results += ControllerFrameResult(frame, parseA8(frame))
        repeat(frameLength) { pending.removeAt(0) }
        return true
    }

    private fun consumeLegacyFrame(results: MutableList<ControllerFrameResult>): Boolean {
        if (pending.size < LEGACY_FRAME_LENGTH) return false
        val frame = ByteArray(LEGACY_FRAME_LENGTH) { pending[it] }
        variant = Variant.LEGACY
        activeLegacyCommand = lastLegacyCommand
        results += ControllerFrameResult(frame, parseLegacy(frame))
        repeat(LEGACY_FRAME_LENGTH) { pending.removeAt(0) }
        return true
    }

    private fun nextInitializationCommand(
        now: Long,
        command: Int,
        subcommand: Int,
        expectedLength: Int,
        maxAttempts: Int,
        nextStage: InitializationStage,
    ): ByteArray? {
        if (now < nextInitializationCommandAt) return null
        initializationAttempts += 1
        nextInitializationCommandAt = now + INITIALIZATION_RETRY_INTERVAL_MS
        if (initializationAttempts >= maxAttempts) {
            initializationStage = nextStage
            initializationAttempts = 0
        }
        return buildReadCommand(command, subcommand, expectedLength)
    }

    private fun observeInitializationFrame(frame: ByteArray) {
        if (frame.size < 8) return
        val command = frame[3].toInt() and 0xff
        val subcommand = frame[4].toInt() and 0xff
        when {
            command == 0x22 && subcommand == 0x0a && initializationStage == InitializationStage.CONTROLLER_INFO ->
                advanceInitialization(InitializationStage.CAR_CONFIG)
            command == 0x22 && subcommand == 0x09 && initializationStage != InitializationStage.REALTIME ->
                advanceInitialization(InitializationStage.REALTIME)
            command == 0x24 && subcommand == 0x01 ->
                advanceInitialization(InitializationStage.REALTIME)
        }
    }

    private fun advanceInitialization(stage: InitializationStage) {
        initializationStage = stage
        initializationAttempts = 0
        nextInitializationCommandAt = 0L
    }

    private fun parseA8(bytes: ByteArray): ControllerMetrics? {
        val dataLength = bytes[5].toInt() and 0xff
        if (!isValid(bytes) || bytes[3].toInt() and 0xff != 0x24 ||
            bytes[4].toInt() and 0xff != 0x01 || dataLength < 19
        ) return null
        val offset = 6
        val statusByte = bytes[offset + 12].toInt() and 0xff
        val runtimeCode = statusByte ushr 4 and 0x0f
        val gear = statusByte and 0x0f
        val statusWord = bytes.u16le(offset + 13)
        val currentFault = bytes.u16le(offset + 15)
        val historicalFault = if (dataLength >= 29) bytes.u16le(offset + 27) else 0
        val voltage = bytes.u16le(offset) / 10.0
        val current = bytes.i16le(offset + 2) / 10.0
        val faultText = decodeFaults(currentFault).joinToString("；")
        return ControllerMetrics(
            busVoltageV = voltage,
            busCurrentA = current,
            powerW = voltage * current,
            motorRpm = bytes.i16le(offset + 4).toDouble(),
            phaseCurrentPeakA = bytes.u16le(offset + 8) / 10.0,
            controllerTemperatureC = (bytes[offset + 6].toInt() and 0xff) - 55.0,
            motorTemperatureC = (bytes[offset + 7].toInt() and 0xff) - 55.0,
            throttleVoltageV = bytes.u16le(offset + 10) / 100.0,
            gearText = if (statusWord and 0x0001 != 0) "P" else gear.toString(),
            directionText = when {
                statusWord and (1 shl 1) != 0 -> "前进"
                statusWord and (1 shl 2) != 0 -> "倒车"
                else -> "停止"
            },
            runtimeStateText = RUNTIME_LABELS[runtimeCode] ?: "状态 $runtimeCode",
            selfLearning = statusWord and (1 shl 8) != 0,
            braking = statusWord and (1 shl 4) != 0,
            tcsEnabled = statusWord and (1 shl 10) != 0,
            theftProtectionEnabled = statusWord and (1 shl 3) != 0,
            sideStandActive = statusWord and (1 shl 5) != 0,
            cruiseEnabled = statusWord and (1 shl 6) != 0,
            chargeProtectionActive = statusWord and (1 shl 7) != 0,
            parked = statusWord and (1 shl 9) != 0,
            speedLimited = statusWord and (1 shl 11) != 0,
            weakeningCurrentA = if (dataLength >= 27) bytes.i16le(offset + 25) / 10.0 else null,
            rawFaultCode = buildList {
                if (currentFault != 0) add("当前 0x${currentFault.toString(16).uppercase().padStart(4, '0')}")
                if (historicalFault != 0) add("历史 0x${historicalFault.toString(16).uppercase().padStart(4, '0')}")
            }.joinToString(" / "),
            faultText = faultText,
            lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun parseLegacy(bytes: ByteArray): ControllerMetrics? {
        if (bytes.size != LEGACY_FRAME_LENGTH || bytes[0].toInt() and 0xff != LEGACY_REALTIME_HEADER) return null

        val voltage = bytes.u16le(2) / 100.0
        val current = bytes.signMagnitude16le(4) / 10.0
        val rpm = bytes.signMagnitude16le(6).toDouble()
        val controlStatus = bytes[9].toInt() and 0xff
        val historicalFault = bytes.u16le(10)
        val ioStatus = bytes[17].toInt() and 0xff
        val motorControlStatus = bytes[18].toInt() and 0xff
        val currentFault = bytes.u16le(19)
        val iqActual = bytes.signMagnitude16le(21)
        val throttleVoltage = (bytes.u16le(15) / 10000.0).takeIf { it in 0.0..6.5 }
        val gear = decodeLegacyGear(bytes[30].toInt() and 0xff)
        val forward = controlStatus and 0x80 != 0 || ioStatus and 0x40 != 0
        val backward = controlStatus and 0x40 != 0 || ioStatus and 0x20 != 0
        val faultText = decodeLegacyFaults(currentFault).joinToString("、")
        return ControllerMetrics(
            busVoltageV = voltage,
            busCurrentA = current,
            powerW = voltage * current,
            motorRpm = rpm,
            phaseCurrentPeakA = kotlin.math.abs(iqActual.toDouble()),
            controllerTemperatureC = (bytes[8].toInt() and 0xff) - 10.0,
            motorTemperatureC = (bytes[12].toInt() and 0xff) * 2.0,
            throttleVoltageV = throttleVoltage,
            gearText = gear?.toString().orEmpty(),
            directionText = when {
                backward -> "倒车"
                forward || gear != null && gear > 0 -> "前进"
                else -> "停止"
            },
            runtimeStateText = decodeLegacyRuntime(motorControlStatus, currentFault, rpm, current),
            motorEnabled = motorControlStatus and (0x40 or 0x10) != 0,
            selfLearning = controlStatus and 0x20 != 0,
            braking = controlStatus and 0x08 != 0 || ioStatus and 0x04 != 0,
            rawFaultCode = formatLegacyFaultCode(currentFault, historicalFault),
            faultText = faultText,
            lastUpdatedAt = System.currentTimeMillis(),
        )
    }

    private fun ByteArray.signMagnitude16le(offset: Int): Int {
        val raw = u16le(offset)
        return if (raw and 0x8000 != 0) -(raw and 0x7fff) else raw
    }

    private fun decodeLegacyGear(raw: Int): Int? {
        when (raw) {
            in 1..2 -> legacyGearEncoding = LegacyGearEncoding.DIRECT
            in 4..5 -> legacyGearEncoding = LegacyGearEncoding.OFFSET_BY_TWO
        }
        return when (legacyGearEncoding) {
            LegacyGearEncoding.OFFSET_BY_TWO -> (raw - 2).takeIf { it in 1..3 }
            LegacyGearEncoding.DIRECT -> raw.takeIf { it in 1..3 }
            LegacyGearEncoding.UNKNOWN -> raw.takeIf { it in 1..3 }
        }
    }

    private fun decodeLegacyRuntime(value: Int, currentFault: Int, rpm: Double, current: Double): String = when {
        currentFault != 0 -> "故障"
        value and 0x02 != 0 -> "故障"
        value and 0x10 != 0 -> "运行"
        value and 0x40 != 0 -> "启动"
        value and 0x20 != 0 -> "参数设置"
        value and 0x08 != 0 -> "停止"
        value and 0x04 != 0 -> "等待"
        value and 0x80 != 0 -> "空闲"
        kotlin.math.abs(rpm) > 0.0 || kotlin.math.abs(current) > 0.1 -> "运行"
        else -> "待机"
    }

    private fun decodeLegacyFaults(value: Int): List<String> = buildList {
        if (value and ((1 shl 14) or (1 shl 5)) != 0) add("霍尔故障")
        if (value and (1 shl 13) != 0) add("过压")
        if (value and (1 shl 12) != 0) add("欠压")
        if (value and (1 shl 11) != 0) add("MOS 过温")
        if (value and (1 shl 10) != 0) add("MOS 过流")
        if (value and (1 shl 9) != 0) add("过载")
        if (value and (1 shl 8) != 0) add("堵转保护")
        if (value and (1 shl 4) != 0) add("电机过温")
        if (value and (1 shl 3) != 0) add("油门故障")
    }

    private fun formatLegacyFaultCode(current: Int, historical: Int): String = buildList {
        if (current != 0) add("当前 0x${current.toString(16).uppercase().padStart(4, '0')}")
        if (historical != 0) add("历史 0x${historical.toString(16).uppercase().padStart(4, '0')}")
    }.joinToString(" / ")

    private fun buildReadCommand(command: Int, subcommand: Int, expectedLength: Int): ByteArray {
        val frame = byteArrayOf(0xa8.toByte(), 0x02, 0x01, command.toByte(), subcommand.toByte(), expectedLength.toByte(), 0, 0)
        val checksum = checksum(frame, 1, 6)
        frame[6] = checksum.first
        frame[7] = checksum.second
        return frame
    }

    private fun isValid(bytes: ByteArray): Boolean {
        if (bytes.size < 8 || bytes[0].toInt() and 0xff != 0xa8) return false
        val length = bytes[5].toInt() and 0xff
        if (length > 128 || bytes.size != length + 8) return false
        val expected = checksum(bytes, 1, bytes.size - 2)
        return bytes[bytes.lastIndex - 1] == expected.first && bytes.last() == expected.second
    }

    private fun checksum(bytes: ByteArray, start: Int, end: Int): Pair<Byte, Byte> {
        var sum = 0
        for (index in start until min(end, bytes.size)) sum = (sum + (bytes[index].toInt() and 0xff)) and 0xff
        return CHECKSUM_T[sum] to CHECKSUM_R[0xff - sum]
    }

    private fun decodeFaults(value: Int): List<String> = FAULT_LABELS.filterIndexed { bit, _ -> value and (1 shl bit) != 0 }

    companion object {
        private const val A8_HEADER = 0xa8
        private const val LEGACY_REALTIME_HEADER = 0xdf
        private const val LEGACY_FRAME_LENGTH = 32
        private const val MAX_A8_DATA_LENGTH = 128
        private const val PROBE_CYCLE_LENGTH = 37
        private const val INITIALIZATION_RETRY_INTERVAL_MS = 500L
        private val LEGACY_PRIMARY_COMMAND = hexBytes("FD4855")
        private val LEGACY_ALTERNATE_COMMAND = hexBytes("FD4860")
        private val LEGACY_AUSI_COMMAND = hexBytes("FD4856")
        private val CHECKSUM_T = hexBytes("B3A5C4336C620F0A057F45028DD99D0C7F13FD00A2E805922EBF4F833080F5142FA754C01097102A37305955EFA36C130C855CC0CF23122F091692E5831781859E14E48C37832B3ECDF66EE1E6EFF628AEF6FFF2E2EABC35EC959C345082CCF94613FDFFA8CE672F0FF80E0D3A654434AF8E6F00A4E40C8A1F64F4D95D6CDE5671CD26812D21CDE3455FC043B2AC5D1D55743350DDBA0917EAAC223A727BC0866569E77A8C246343B7520DEB176D49CDE9D1D34C5413BCC49595AFC15957796F6A10C8528E7E3337ADFA7B6B314F112AB2CCD85AD3982B7A674622D5D9A911FBCAEA5271FBD745A86E7E942CC8FBBC1EFA8EC9E420F1601FA9E803DDB9199111")
        private val CHECKSUM_R = hexBytes("27CB0599076D96BC578C4AADA09E8FAF6820BC4F562D5199974F808B7F95EDCA74E6B3940894A7F66534E03FEEAE77B423908B85C5A888003BD1A905350DBCBA8FD4267F78AC2625D3FA5E5ADD188F6811A7A4204927F21025C5BEFDB073FF8D413E6643A0DC9CB06A85CBE8B7055F34F90E0E0628D215321CD1C55A3AF03FAA52CC7CC6C84D9001F27E2FD0C29C707EA56DD121AAD27BCCE7A0C80619AC037B8A256FF238278A7F338C92FA470649AFDB6BF657194FAC484FD8CEE895CED367B1F247AE37911292F558FD4E8D6A723064B08392BB702F0C1C22E0E8F87F37D68EDA0CE10EB3B1A2FF8A77B4DEF1746808E583B9DA5E8B82162505EE88E6B830")
        private val RUNTIME_LABELS = mapOf(0 to "空闲", 1 to "启动", 2 to "参数设置", 3 to "运行", 4 to "停止", 5 to "等待", 6 to "故障")
        private val FAULT_LABELS = listOf(
            "霍尔故障", "硬件过流", "相过流", "过压", "欠压", "转把故障", "控制器过温", "电机过温",
            "堵转保护", "缺相保护", "MOSFET 故障", "相传感器偏置故障", "母线传感器偏置故障",
            "控制器温度传感器故障", "电机温度传感器故障",
        )
    }

    private enum class InitializationStage {
        CONTROLLER_INFO,
        CAR_CONFIG,
        REALTIME,
    }

    private enum class Variant {
        UNKNOWN,
        A8,
        LEGACY,
    }

    private enum class LegacyGearEncoding {
        UNKNOWN,
        DIRECT,
        OFFSET_BY_TWO,
    }
}
