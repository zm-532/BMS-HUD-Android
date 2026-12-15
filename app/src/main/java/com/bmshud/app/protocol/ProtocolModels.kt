package com.bmshud.app.protocol

import com.bmshud.app.model.BmsMetrics

data class ParsedProtocolFrame(
    val metrics: BmsMetrics = BmsMetrics(),
    val message: String = "",
    val controlFrame: ProtocolControlFrame? = null,
)

sealed interface ProtocolControlFrame {
    data class Daly(
        val slaveAddress: Int,
        val functionCode: Int,
        val address: Int,
        val valueOrCount: Int,
    ) : ProtocolControlFrame

    data class JbdModule(
        val command: Int,
        val response: Int?,
        val dataLength: Int,
        val moduleInfo: JbdModuleInfo? = null,
    ) : ProtocolControlFrame
}

data class JbdModuleInfo(
    val moduleType: String = "",
    val productType: String = "",
    val protocolVersion: String = "",
    val appKeyStatus: Int? = null,
    val rawAppKeyStatus: Int? = null,
    val supportsTimestamp: Boolean = false,
    val isNewAppKey: Boolean? = null,
    val macAddress: String = "",
    val advertisementHex: String = "",
)

