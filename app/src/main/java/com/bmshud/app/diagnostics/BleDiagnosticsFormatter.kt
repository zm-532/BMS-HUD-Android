package com.bmshud.app.diagnostics

import com.bmshud.app.model.AppRuntimeState
import com.bmshud.app.model.BleDiagnosticsState
import com.bmshud.app.model.ConnectionPhase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun diagnosticPhaseText(phase: ConnectionPhase): String = when (phase) {
    ConnectionPhase.IDLE -> "未连接"
    ConnectionPhase.SCANNING -> "扫描设备"
    ConnectionPhase.CONNECTING -> "建立连接"
    ConnectionPhase.DISCOVERING -> "发现服务"
    ConnectionPhase.SUBSCRIBING -> "开启通知"
    ConnectionPhase.WAITING_DATA -> "等待数据"
    ConnectionPhase.CONNECTED -> "数据正常"
    ConnectionPhase.RECONNECTING -> "重新连接"
    ConnectionPhase.ERROR -> "发生错误"
    ConnectionPhase.BLOCKED -> "请检查蓝牙与授权"
    ConnectionPhase.PAUSED -> "已暂停"
    ConnectionPhase.WAITING_DEVICE -> "等待设备上线"
    ConnectionPhase.SLEEPING -> "已休眠"
}

/** 与小程序保持相同判断顺序，诊断结果仅用于提示，不驱动 BLE 恢复。 */
fun buildDiagnosisText(state: AppRuntimeState, now: Long = System.currentTimeMillis()): String {
    val diagnostics = state.diagnostics
    return when {
        state.connection.phase == ConnectionPhase.IDLE -> "当前未连接，暂时无法判断协议数据"
        state.connection.phase == ConnectionPhase.SCANNING -> "正在扫描设备，尚未建立数据通道"
        state.connection.phase in listOf(
            ConnectionPhase.CONNECTING,
            ConnectionPhase.DISCOVERING,
            ConnectionPhase.SUBSCRIBING,
        ) -> "连接流程正在进行，请等待数据通道就绪"
        state.connection.phase == ConnectionPhase.ERROR && diagnostics.reconnectProbeErrorCode == null &&
            diagnostics.reconnectProbeSeen == true && (diagnostics.reconnectProbeRssi ?: 0) <= -88 ->
            "重连扫描仍能发现设备，但信号很弱，请靠近 BMS 并检查安装位置的金属屏蔽"
        state.connection.phase == ConnectionPhase.ERROR && diagnostics.reconnectProbeErrorCode == null &&
            diagnostics.reconnectProbeSeen == true ->
            "重连扫描仍能发现设备但连接失败，偏向 Android GATT 会话卡住或设备连接被占用"
        state.connection.phase == ConnectionPhase.ERROR && diagnostics.reconnectProbeErrorCode == null &&
            diagnostics.reconnectProbeSeen == false ->
            "重连扫描未发现目标设备，请检查距离、BMS 蓝牙模块及其他 App 是否占用连接"
        state.connection.phase == ConnectionPhase.ERROR -> "连接流程发生错误，请先查看最近错误"
        diagnostics.lastError.isNotBlank() && state.connection.phase == ConnectionPhase.WAITING_DATA ->
            diagnostics.lastError
        diagnostics.parsedFrames > 0 && diagnostics.lastParsedAt > 0 && now - diagnostics.lastParsedAt > 30_000 ->
            "此前数据正常，当前已静默超过 30 秒，恢复流程正在处理"
        diagnostics.parsedFrames > 0 -> "协议数据解析正常"
        diagnostics.writeCount > 0 && diagnostics.writeErrors >= diagnostics.writeCount ->
            "读取命令写入失败，请检查写入特征或写入方式"
        diagnostics.controlFrames > 0 ->
            "蓝牙模块已响应但尚无 BMS 遥测，可能仍需 AppKey 或一级密码验证"
        diagnostics.rxNotifications == 0L ->
            "Notify 已开启但未收到数据，可能是设备未响应、写法不兼容或需要认证"
        diagnostics.assembledFrames == 0L ->
            "已经收到通知，但尚未组成完整帧，可能是协议选择或分片格式不匹配"
        diagnostics.parsedFrames == 0L ->
            "已经收到完整帧但无法解析，可能是协议、校验或数据布局不匹配"
        else -> "已经收到数据，正在等待可用遥测字段"
    }
}

fun buildControllerDiagnosisText(state: AppRuntimeState, now: Long = System.currentTimeMillis()): String {
    val diagnostics = state.controllerDiagnostics
    return when {
        state.settings.controllerProfile.key.isBlank() -> "尚未选择控制器协议"
        state.controllerConnection.phase == ConnectionPhase.IDLE -> "当前未连接，暂时无法判断协议数据"
        state.controllerConnection.phase == ConnectionPhase.SCANNING -> "正在扫描控制器，尚未建立数据通道"
        state.controllerConnection.phase in listOf(
            ConnectionPhase.CONNECTING,
            ConnectionPhase.DISCOVERING,
            ConnectionPhase.SUBSCRIBING,
        ) -> "连接流程正在进行，请等待数据通道就绪"
        state.controllerConnection.phase == ConnectionPhase.ERROR -> "连接流程发生错误，请先查看最近错误"
        diagnostics.parsedFrames > 0 && diagnostics.lastParsedAt > 0 && now - diagnostics.lastParsedAt > 30_000 ->
            "此前数据正常，当前已静默超过 30 秒，恢复流程正在处理"
        diagnostics.parsedFrames > 0 -> "控制器协议数据解析正常"
        diagnostics.writeCount > 0 && diagnostics.writeErrors >= diagnostics.writeCount ->
            "控制器读取命令全部写入失败，请检查写入特征或写入方式"
        diagnostics.lastError.isNotBlank() -> diagnostics.lastError
        diagnostics.rxNotifications == 0L -> "Notify 已开启但未收到控制器数据"
        diagnostics.assembledFrames == 0L -> "已收到通知但尚未组成完整帧，可能是协议或分片格式不匹配"
        diagnostics.parsedFrames == 0L -> "已经收到完整帧但无法解析，可能是协议、校验或数据布局不匹配"
        else -> "已经收到数据，正在等待可用控制器遥测字段"
    }
}

fun formatDiagnosticCount(value: Long): String = when {
    value < 1_000 -> value.toString()
    value < 1_000_000 -> String.format(Locale.US, "%.1fK", value / 1_000.0)
    else -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
}

fun buildBleDiagnosticsReport(
    state: AppRuntimeState,
    version: String,
    platform: String,
    windowSize: String,
    lastCrash: AppCrashRecord? = null,
): String {
    val diagnostics = state.diagnostics
    val sensitiveValues = listOf(state.connection.deviceAddress, state.connection.deviceName).filter(String::isNotBlank)
    val lines = mutableListOf(
        "BMS-HUD 匿名诊断报告",
        "版本: $version",
        "生成时间: ${formatReportTime(System.currentTimeMillis())}",
        "协议: ${diagnostics.profile.key}",
        "连接阶段: ${diagnosticPhaseText(state.connection.phase)}",
        "平台: $platform",
        "窗口: $windowSize",
        "通知: ${diagnostics.rxNotifications}",
        "接收字节: ${diagnostics.rxBytes}",
        "等待组帧通知: ${diagnostics.partialNotifications}",
        "完整帧: ${diagnostics.assembledFrames}",
        "模块响应: ${diagnostics.controlFrames}",
        "有效帧: ${diagnostics.parsedFrames}",
        "拒绝帧: ${diagnostics.rejectedFrames}",
        "写入/失败: ${diagnostics.writeCount}/${diagnostics.writeErrors}",
        "通道恢复: ${diagnostics.recoveryCount}",
        "最后写入异常: ${formatLastWriteFailure(diagnostics)}",
        "最后 GATT 回调: ${formatLastGattEvent(diagnostics)}",
        "最近重连扫描: ${formatReconnectProbe(diagnostics)}",
        "最后通知: ${formatReportTime(diagnostics.lastNotifyAt)}",
        "最后完整帧: ${formatReportTime(diagnostics.lastFrameAt)}",
        "最后有效帧: ${formatReportTime(diagnostics.lastParsedAt)}",
        "最后错误: ${sanitizeText(diagnostics.lastError.ifBlank { "无" }, sensitiveValues)}",
        "上次闪退: ${lastCrash?.let { "${formatReportTime(it.timestamp)} / ${it.exceptionType}" } ?: "无"}",
        "诊断判断: ${buildDiagnosisText(state)}",
    )

    if (diagnostics.serviceUuid.isNotBlank() || diagnostics.notifyUuid.isNotBlank() || diagnostics.writeUuid.isNotBlank()) {
        lines += "GATT: ${diagnostics.serviceUuid.ifBlank { "--" }} / " +
            "${diagnostics.notifyUuid.ifBlank { "--" }} / ${diagnostics.writeUuid.ifBlank { "--" }} / " +
            diagnostics.writeType.ifBlank { "--" }
    }
    diagnostics.antChannel?.let { lines += "蚂蚁通讯通道: ${it.displayName}（${it.key}）" }
    if (diagnostics.notifyServiceUuid.isNotBlank() && diagnostics.notifyServiceUuid != diagnostics.serviceUuid) {
        lines += "通知所属服务: ${diagnostics.notifyServiceUuid}"
    }

    if (lastCrash != null) {
        lines += ""
        lines += "上次闪退记录（仅保留异常调用栈）:"
        lines += "线程: ${sanitizeText(lastCrash.threadName, sensitiveValues)}"
        lines += "异常: ${lastCrash.exceptionType}"
        lines += "信息: ${sanitizeText(lastCrash.message.ifBlank { "--" }, sensitiveValues)}"
        if (lastCrash.appStack.isEmpty()) {
            lines += "无可用调用栈"
        } else {
            lastCrash.appStack.forEach { lines += sanitizeText(it, sensitiveValues) }
        }
    }

    lines += ""
    lines += "连接阶段记录:"
    if (diagnostics.stageHistory.isEmpty()) {
        lines += "无"
    } else {
        diagnostics.stageHistory.forEach { event ->
            val message = sanitizeText(event.message, sensitiveValues).takeIf(String::isNotBlank)?.let { " - $it" }.orEmpty()
            lines += "[${formatClock(event.timestamp)}] ${diagnosticPhaseText(event.phase)}$message"
        }
    }

    lines += ""
    lines += "最近数据帧（已脱敏）:"
    if (diagnostics.frameSamples.isEmpty()) {
        lines += "无"
    } else {
        diagnostics.frameSamples.forEach { sample ->
            val result = if (sample.accepted == true) "有效" else "拒绝"
            lines += "[${formatClock(sample.timestamp)}] $result ${sample.length}B ${sample.preview}"
        }
    }

    lines += ""
    lines += "最近通知摘要（仅保留帧头）:"
    if (diagnostics.notificationSamples.isEmpty()) {
        lines += "无"
    } else {
        diagnostics.notificationSamples.forEach { sample ->
            lines += "[${formatClock(sample.timestamp)}] ${sample.length}B ${sample.preview}"
        }
    }

    lines += ""
    lines += "最近运行日志（已脱敏）:"
    if (state.logs.isEmpty()) {
        lines += "无"
    } else {
        state.logs.take(20).forEach { log ->
            lines += "[${formatClock(log.timestamp)}] ${sanitizeText(log.message, sensitiveValues)}"
        }
    }
    return lines.joinToString("\n")
}

fun buildControllerBleDiagnosticsReport(
    state: AppRuntimeState,
    version: String,
    buildId: String = "",
    platform: String,
    windowSize: String,
): String {
    val diagnostics = state.controllerDiagnostics
    val sensitiveValues = listOf(
        state.controllerConnection.deviceAddress,
        state.controllerConnection.deviceName,
    ).filter(String::isNotBlank)
    val lines = mutableListOf(
        "BMS-HUD 匿名诊断报告",
        "版本: $version",
        "生成时间: ${formatReportTime(System.currentTimeMillis())}",
        "诊断对象: 控制器",
        "协议: ${diagnostics.profile.key}",
        "连接阶段: ${diagnosticPhaseText(state.controllerConnection.phase)}",
        "平台: $platform",
        "窗口: $windowSize",
        "通知: ${diagnostics.rxNotifications}",
        "接收字节: ${diagnostics.rxBytes}",
        "完整帧: ${diagnostics.assembledFrames}",
        "有效帧: ${diagnostics.parsedFrames}",
        "拒绝帧: ${diagnostics.rejectedFrames}",
        "写入/失败: ${diagnostics.writeCount}/${diagnostics.writeErrors}",
        "最后通知: ${formatReportTime(diagnostics.lastNotifyAt)}",
        "最后完整帧: ${formatReportTime(diagnostics.lastFrameAt)}",
        "最后有效帧: ${formatReportTime(diagnostics.lastParsedAt)}",
        "最后错误: ${sanitizeText(diagnostics.lastError.ifBlank { "无" }, sensitiveValues)}",
        "诊断判断: ${buildControllerDiagnosisText(state)}",
    )
    if (buildId.isNotBlank()) lines.add(2, "构建: $buildId")
    if (diagnostics.serviceUuid.isNotBlank() || diagnostics.notifyUuid.isNotBlank() || diagnostics.writeUuid.isNotBlank()) {
        lines += "GATT: ${diagnostics.serviceUuid.ifBlank { "--" }} / " +
            "${diagnostics.notifyUuid.ifBlank { "--" }} / ${diagnostics.writeUuid.ifBlank { "--" }} / " +
            diagnostics.writeType.ifBlank { "--" }
    }
    lines += ""
    lines += "连接阶段记录:"
    if (diagnostics.stageHistory.isEmpty()) lines += "无" else diagnostics.stageHistory.forEach { event ->
        val message = sanitizeText(event.message, sensitiveValues).takeIf(String::isNotBlank)?.let { " - $it" }.orEmpty()
        lines += "[${formatClock(event.timestamp)}] ${diagnosticPhaseText(event.phase)}$message"
    }
    lines += ""
    lines += "最近数据帧（已脱敏）:"
    if (diagnostics.frameSamples.isEmpty()) lines += "无" else diagnostics.frameSamples.forEach { sample ->
        lines += "[${formatClock(sample.timestamp)}] ${if (sample.accepted == true) "有效" else "拒绝"} " +
            "${sample.length}B ${sample.preview}"
    }
    lines += ""
    lines += "最近通知摘要（仅保留帧头）:"
    if (diagnostics.notificationSamples.isEmpty()) lines += "无" else diagnostics.notificationSamples.forEach { sample ->
        lines += "[${formatClock(sample.timestamp)}] ${sample.length}B ${sample.preview}"
    }
    lines += ""
    lines += "最近运行日志（已脱敏）:"
    if (state.logs.isEmpty()) lines += "无" else state.logs.take(20).forEach { log ->
        lines += "[${formatClock(log.timestamp)}] ${sanitizeText(log.message, sensitiveValues)}"
    }
    return lines.joinToString("\n")
}

fun formatDiagnosticClock(timestamp: Long): String = if (timestamp > 0) formatClock(timestamp) else "--"

private fun formatClock(timestamp: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp))

private fun formatReportTime(timestamp: Long): String = if (timestamp <= 0) "--" else
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))

private fun formatLastWriteFailure(diagnostics: BleDiagnosticsState): String {
    if (diagnostics.lastWriteFailure.isBlank()) return "--"
    return "${diagnostics.lastWriteFailure} @ ${formatReportTime(diagnostics.lastWriteFailureAt)}"
}

private fun formatLastGattEvent(diagnostics: BleDiagnosticsState): String {
    val status = diagnostics.lastGattStatus ?: return "--"
    val state = when (diagnostics.lastGattNewState) {
        0 -> "disconnected"
        1 -> "connecting"
        2 -> "connected"
        3 -> "disconnecting"
        null -> "--"
        else -> diagnostics.lastGattNewState.toString()
    }
    return "status=$status, state=$state @ ${formatReportTime(diagnostics.lastGattEventAt)}"
}

private fun formatReconnectProbe(diagnostics: BleDiagnosticsState): String {
    if (diagnostics.reconnectProbeAt <= 0) return "--"
    val result = when {
        diagnostics.reconnectProbeErrorCode != null ->
            "扫描失败（错误码 ${diagnostics.reconnectProbeErrorCode}）"
        diagnostics.reconnectProbeSeen == true && diagnostics.reconnectProbeRssi != null ->
            "目标可见，RSSI ${diagnostics.reconnectProbeRssi} dBm"
        diagnostics.reconnectProbeSeen == true -> "目标可见"
        diagnostics.reconnectProbeSeen == false -> "未发现目标设备"
        else -> "--"
    }
    return "$result @ ${formatReportTime(diagnostics.reconnectProbeAt)}"
}

private fun sanitizeText(value: String, sensitiveValues: List<String>): String {
    var result = value.replace(Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}", RegexOption.IGNORE_CASE), "[设备地址]")
    sensitiveValues.forEach { sensitive -> result = result.replace(sensitive, "[设备名称]") }
    return result
}
