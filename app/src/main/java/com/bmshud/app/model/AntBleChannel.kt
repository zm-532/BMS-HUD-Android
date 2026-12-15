package com.bmshud.app.model

enum class AntBleChannel(
    val key: String,
    val displayName: String,
    val writeUuid: String,
    val notifyUuid: String,
    val description: String,
) {
    DEFAULT("ffe1", "默认通道", "ffe1", "ffe1", "FFE1 收发；保持原有连接方式。"),
    CHANNEL_A(
        "fff3-fff4", "备用通道 A", "fff3", "fff4",
        "FFF3 发 / FFF4 收；使用期间蚂蚁蓝牙屏可能无法与保护板通讯。",
    ),
    CHANNEL_B(
        "fff5-fff6", "备用通道 B", "fff5", "fff6",
        "FFF5 发 / FFF6 收；使用期间蚂蚁充电器可能无法与保护板通讯。",
    );

    companion object {
        fun fromKey(key: String): AntBleChannel = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

fun AppSettings.antChannelForDevice(address: String): AntBleChannel =
    antBleChannelsByDevice[address.uppercase(java.util.Locale.ROOT)]
        ?: antBleChannel.takeIf { lastDeviceAddress.isBlank() || lastDeviceAddress.equals(address, ignoreCase = true) }
        ?: AntBleChannel.DEFAULT

fun AppSettings.withAntBleChannel(channel: AntBleChannel): AppSettings = copy(
    antBleChannel = channel,
    antBleChannelsByDevice = if (lastDeviceAddress.isBlank()) antBleChannelsByDevice else {
        antBleChannelsByDevice + (lastDeviceAddress.uppercase(java.util.Locale.ROOT) to channel)
    },
)
