package com.bmshud.app.controller

import com.bmshud.app.model.ControllerMetrics
import com.bmshud.app.model.ControllerProfile

data class ControllerFrameResult(
    val bytes: ByteArray,
    val metrics: ControllerMetrics?,
)

interface ControllerProtocol {
    val profile: ControllerProfile
    val startDelayMs: Long get() = 0
    val initialCommandGapMs: Long get() = 100
    val pollIntervalMs: Long

    fun reset()
    fun initialCommands(): List<ByteArray> = emptyList()
    fun nextCommand(): ByteArray?
    fun pushNotification(chunk: ByteArray): List<ControllerFrameResult>
    fun updatePassword(password: String) = Unit
    fun consumeNotice(): String? = null
}

object ControllerProtocolFactory {
    fun create(
        profile: ControllerProfile,
        yanxinPassword: String = "",
        xiaohaoPassword: String = "",
        geruitePassword: String = "",
    ): ControllerProtocol? = when (profile) {
        ControllerProfile.APT -> AptControllerProtocol()
        ControllerProfile.AUSI -> AusiControllerProtocol()
        ControllerProfile.YUANQU -> YuanquControllerProtocol()
        ControllerProfile.ZHIKE -> ZhikeControllerProtocol()
        ControllerProfile.LINGBO -> LingboControllerProtocol()
        ControllerProfile.LANDE -> LandeControllerProtocol()
        ControllerProfile.LANSHI -> LanshiControllerProtocol()
        ControllerProfile.DATAI -> DataiControllerProtocol()
        ControllerProfile.DUNEN -> DunenControllerProtocol()
        ControllerProfile.SUNIU -> SuniuControllerProtocol()
        ControllerProfile.YANXIN -> YanxinControllerProtocol(yanxinPassword)
        ControllerProfile.XIAOHAO -> XiaohaoControllerProtocol(xiaohaoPassword)
        ControllerProfile.METIS -> MetisControllerProtocol()
        ControllerProfile.GERUITE -> GeruiteControllerProtocol(geruitePassword)
        ControllerProfile.JINGHUI -> JinghuiControllerProtocol()
        else -> null
    }
}
