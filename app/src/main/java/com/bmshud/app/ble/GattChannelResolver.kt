package com.bmshud.app.ble

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import com.bmshud.app.model.AntBleChannel
import com.bmshud.app.model.BmsProfile
import com.bmshud.app.model.ControllerProfile

data class GattChannel(
    val service: BluetoothGattService,
    val notifyCharacteristic: BluetoothGattCharacteristic,
    val writeCharacteristic: BluetoothGattCharacteristic,
    val writeType: Int,
    val notifyCharacteristics: List<BluetoothGattCharacteristic> = listOf(notifyCharacteristic),
    val bootstrapCharacteristic: BluetoothGattCharacteristic? = null,
    val bootstrapWriteType: Int? = null,
    val requestedMtu: Int = 0,
) {
    val notifyService: BluetoothGattService get() = notifyCharacteristic.service ?: service
    val writeService: BluetoothGattService get() = writeCharacteristic.service ?: service
}

internal object GattChannelResolver {
    private const val FF00 = "0000ff00-0000-1000-8000-00805f9b34fb"
    private const val FF01 = "0000ff01-0000-1000-8000-00805f9b34fb"
    private const val FF02 = "0000ff02-0000-1000-8000-00805f9b34fb"
    private const val FFF0 = "0000fff0-0000-1000-8000-00805f9b34fb"
    private const val FFF1 = "0000fff1-0000-1000-8000-00805f9b34fb"
    private const val FFF2 = "0000fff2-0000-1000-8000-00805f9b34fb"
    private const val FFE0 = "0000ffe0-0000-1000-8000-00805f9b34fb"
    private const val FFE1 = "0000ffe1-0000-1000-8000-00805f9b34fb"
    private const val FFE2 = "0000ffe2-0000-1000-8000-00805f9b34fb"
    private const val LONG_FFE0 = "00010203-0405-0607-0809-0a0b0c0dffe0"
    private const val LONG_FFE1 = "00010203-0405-0607-0809-0a0b0c0dffe1"
    private const val LONG_FFE2 = "00010203-0405-0607-0809-0a0b0c0dffe2"
    private const val FEE7 = "0000fee7-0000-1000-8000-00805f9b34fb"
    private const val BLA_WRITE = "000036f5-0000-1000-8000-00805f9b34fb"
    private const val BLA_NOTIFY = "000036f6-0000-1000-8000-00805f9b34fb"
    private const val AE30 = "0000ae30-0000-1000-8000-00805f9b34fb"
    private const val AE01 = "0000ae01-0000-1000-8000-00805f9b34fb"
    private const val AE02 = "0000ae02-0000-1000-8000-00805f9b34fb"
    private const val LANSHI_SERVICE_A = "00002760-08c2-11e1-9073-0e8ac72e1001"
    private const val LANSHI_SERVICE_B = "01ff0100-ba5e-f4ee-5ca1-eb1e5e4b1ce1"
    private const val LANSHI_WRITE = "00002760-08c2-11e1-9073-0e8ac72e0001"
    private const val LANSHI_NOTIFY = "00002760-08c2-11e1-9073-0e8ac72e0002"

    fun resolve(
        gatt: BluetoothGatt,
        profile: BmsProfile,
        antChannel: AntBleChannel = AntBleChannel.DEFAULT,
    ): GattChannel? {
        val services = usableServices(gatt).sortedBy { servicePriority(it, profile) }

        if (profile == BmsProfile.ANT && antChannel != AntBleChannel.DEFAULT) {
            return resolveAntChannel(services, antChannel)
        }

        if (profile == BmsProfile.HUAJIYUAN) resolveHuajiyuan(services)?.let { return it }
        if (profile == BmsProfile.BAOLIAN) resolveBaolian(services)?.let { return it }

        preferred(profile)?.let { preferred ->
            services.firstOrNull { normalizeUuid(it.uuid.toString()) == preferred.service }?.let { service ->
                val notify = service.characteristics.firstOrNull {
                    normalizeUuid(it.uuid.toString()) == preferred.notify && it.supportsNotify()
                }
                val write = service.characteristics.firstOrNull {
                    normalizeUuid(it.uuid.toString()) == preferred.write && it.supportsWrite()
                }
                if (notify != null && write != null) return bmsChannel(service, notify, write, profile)
            }
        }

        if (profile == BmsProfile.YYBMS) {
            services.forEach { service ->
                val notify = service.characteristics.firstOrNull {
                    normalizeUuid(it.uuid.toString()) == FFE1 && it.supportsNotify()
                }
                val write = service.characteristics.firstOrNull {
                    normalizeUuid(it.uuid.toString()) == FFE2 && it.supportsWrite()
                } ?: service.characteristics.firstOrNull {
                    normalizeUuid(it.uuid.toString()) == FFE1 && it.supportsWrite()
                }
                if (notify != null && write != null) return bmsChannel(service, notify, write, profile)
            }
        }

        if (profile == BmsProfile.MTXNY) {
            services.filter(::isMtxnyService).forEach { service ->
                var lastWrite: BluetoothGattCharacteristic? = null
                service.characteristics.forEach { characteristic ->
                    if (characteristic.supportsWrite()) lastWrite = characteristic
                    if (characteristic.supportsNotify() && lastWrite != null) {
                        return bmsChannel(service, characteristic, lastWrite!!, profile)
                    }
                }
            }
        }
        if (profile == BmsProfile.FENGRUI) {
            services.firstOrNull { normalizeUuid(it.uuid.toString()) == AE30 }?.let { service ->
                val notify = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == AE02 && it.supportsNotify() }
                val write = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == AE01 && it.supportsWrite() }
                if (notify != null && write != null) return bmsChannel(service, notify, write, profile)
            }
        }

        var fallback: GattChannel? = null
        services.forEach { service ->
            val notify = service.characteristics.firstOrNull { it.supportsNotify() }
            val write = service.characteristics.firstOrNull { it.supportsWrite() }
            if (notify != null && write != null) {
                val candidate = bmsChannel(service, notify, write, profile)
                if (servicePriority(service, profile) == 0) return candidate
                if (fallback == null) fallback = candidate
            }
        }
        return fallback
    }

    private fun resolveAntChannel(
        services: List<BluetoothGattService>,
        channel: AntBleChannel,
    ): GattChannel? {
        val writeCandidates = services.flatMap { service ->
            service.characteristics.filter {
                isSigUuid(it.uuid.toString(), channel.writeUuid) && it.supportsWrite()
            }.map { service to it }
        }
        val notifyCandidates = services.flatMap { service ->
            service.characteristics.filter {
                isSigUuid(it.uuid.toString(), channel.notifyUuid) && it.supportsNotify()
            }
        }
        val (writeService, write) = writeCandidates.firstOrNull() ?: return null
        val notify = notifyCandidates.firstOrNull { it.service === writeService }
            ?: notifyCandidates.firstOrNull()
            ?: return null
        return bmsChannel(writeService, notify, write, BmsProfile.ANT)
    }

    fun resolve(gatt: BluetoothGatt, profile: ControllerProfile): GattChannel? {
        if (profile == ControllerProfile.NONE) return null
        val services = usableServices(gatt)
        if (profile == ControllerProfile.XIAOHAO) {
            return xiaohaoChannel(services, profile)
        }
        if (profile == ControllerProfile.DUNEN) {
            val service = services.firstOrNull { it.type == BluetoothGattService.SERVICE_TYPE_PRIMARY }
                ?: services.firstOrNull()
            return service?.let { dunenChannel(it, profile) }
        }
        if (profile == ControllerProfile.YANXIN) {
            val service = services.firstOrNull { isFfe0Service(it) }
                ?: services.firstOrNull { it.type == BluetoothGattService.SERVICE_TYPE_PRIMARY }
                ?: return null
            return lastChannel(service, profile, allowFirstFallback = true)
        }

        val ordered = services.sortedBy { controllerServicePriority(it, profile) }
        ordered.forEach { service ->
            val channel = when (profile) {
                ControllerProfile.METIS -> firstChannel(service, profile, requireDefaultWrite = true)
                ControllerProfile.SUNIU -> if (uuidPrefixMatches(service.uuid.toString(), "ff00")) {
                    fixedChannel(service, "ff01", "ff02", profile, requireDefaultWrite = true)
                } else null
                ControllerProfile.ZHIKE -> zhikeChannel(service, profile)
                ControllerProfile.LANDE -> if (isSigUuid(service.uuid.toString(), "ffe0")) {
                    firstChannel(service, profile, forceNoResponse = true)
                } else null
                ControllerProfile.DATAI -> if (isSigUuid(service.uuid.toString(), "fff0")) {
                    fixedChannel(service, "fff1", "fff2", profile, forceNoResponse = true)
                } else null
                ControllerProfile.GERUITE -> if (isSigUuid(service.uuid.toString(), "fff0")) {
                    fixedChannel(service, "fff1", "fff2", profile, forceNoResponse = true)
                } else null
                ControllerProfile.JINGHUI -> if (isFfe0Service(service)) {
                    sharedChannel(service, profile, requireDefaultWrite = false)
                } else null
                ControllerProfile.LANSHI -> lanshiChannel(service, profile)
                ControllerProfile.XIAOHAO -> null
                ControllerProfile.AUSI -> if (isFfe0Service(service)) lastChannel(service, profile, forceNoResponse = true) else null
                ControllerProfile.APT -> sharedChannel(service, profile)
                ControllerProfile.YUANQU -> if (isFfe0Service(service)) firstChannel(service, profile) else null
                ControllerProfile.LINGBO -> if (isSigUuid(service.uuid.toString(), "fff0")) {
                    fixedChannel(service, "fff1", "fff2", profile)
                        ?: firstChannel(service, profile)
                } else null
                else -> firstChannel(service, profile)
            }
            if (channel != null) return channel
        }
        return null
    }

    private fun usableServices(gatt: BluetoothGatt): List<BluetoothGattService> = gatt.services.filter { service ->
        !isDfuUuid(service.uuid.toString()) && service.characteristics.none { isDfuUuid(it.uuid.toString()) }
    }

    private fun bmsChannel(
        service: BluetoothGattService,
        notify: BluetoothGattCharacteristic,
        write: BluetoothGattCharacteristic,
        profile: BmsProfile,
    ) = GattChannel(
        service = service,
        notifyCharacteristic = notify,
        writeCharacteristic = write,
        writeType = resolveWriteType(write, preferNoResponse = profile == BmsProfile.JK || profile == BmsProfile.JBD || profile == BmsProfile.TIANNENG),
        requestedMtu = when (profile) {
            BmsProfile.JK -> 512
            BmsProfile.DALY, BmsProfile.BAOLIAN, BmsProfile.HUAJIYUAN, BmsProfile.TIANNENG -> 247
            BmsProfile.MTXNY -> 200
            else -> 0
        },
    )

    private fun resolveBaolian(services: List<BluetoothGattService>): GattChannel? {
        services.firstOrNull { normalizeUuid(it.uuid.toString()) == LONG_FFE0 }?.let { service ->
            val notify = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == LONG_FFE1 && it.supportsNotify() }
            val write = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == LONG_FFE2 && it.supportsWrite() }
            if (notify != null && write != null) return bmsChannel(service, notify, write, BmsProfile.BAOLIAN)
        }
        services.firstOrNull { normalizeUuid(it.uuid.toString()) == FEE7 }?.let { service ->
            val notify = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == BLA_NOTIFY && it.supportsNotify() }
            val write = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == BLA_WRITE && it.supportsWrite() }
            if (notify != null && write != null) return bmsChannel(service, notify, write, BmsProfile.BAOLIAN)
        }
        return null
    }

    private fun resolveHuajiyuan(services: List<BluetoothGattService>): GattChannel? {
        services.firstOrNull { normalizeUuid(it.uuid.toString()) == LONG_FFE0 }?.let { service ->
            val notify = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == LONG_FFE2 && it.supportsNotify() }
            val write = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == LONG_FFE1 && it.supportsWrite() }
            if (notify != null && write != null) return bmsChannel(service, notify, write, BmsProfile.HUAJIYUAN)
        }
        services.firstOrNull { normalizeUuid(it.uuid.toString()) == FF00 }?.let { service ->
            val notifyFf01 = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == FF01 && it.supportsNotify() }
            val authFf01 = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == FF01 && it.supportsWrite() }
            val notifyFf03 = service.characteristics.firstOrNull { isSigUuid(it.uuid.toString(), "ff03") && it.supportsNotify() }
            val writeFf02 = service.characteristics.firstOrNull { normalizeUuid(it.uuid.toString()) == FF02 && it.supportsWrite() }
            if (notifyFf01 != null && notifyFf03 != null && authFf01 != null && writeFf02 != null) {
                return bmsChannel(service, notifyFf01, writeFf02, BmsProfile.HUAJIYUAN).copy(
                    notifyCharacteristics = listOf(notifyFf01, notifyFf03),
                    bootstrapCharacteristic = authFf01,
                    bootstrapWriteType = resolveWriteType(authFf01),
                )
            }
            if (notifyFf01 != null && writeFf02 != null) {
                return bmsChannel(service, notifyFf01, writeFf02, BmsProfile.HUAJIYUAN)
            }
        }
        return null
    }

    private fun firstChannel(
        service: BluetoothGattService,
        profile: ControllerProfile,
        forceNoResponse: Boolean = false,
        requireDefaultWrite: Boolean = false,
    ): GattChannel? {
        val notify = service.characteristics.firstOrNull { it.supportsNotify() } ?: return null
        val write = service.characteristics.firstOrNull {
            if (requireDefaultWrite) it.supportsDefaultWrite() else it.supportsWrite()
        } ?: return null
        return controllerChannel(service, listOf(notify), write, profile, forceNoResponse)
    }

    private fun lastChannel(
        service: BluetoothGattService,
        profile: ControllerProfile,
        forceNoResponse: Boolean = false,
        allowFirstFallback: Boolean = false,
    ): GattChannel? {
        val notify = service.characteristics.lastOrNull { it.supportsNotify() }
            ?: service.characteristics.firstOrNull().takeIf { allowFirstFallback }
            ?: return null
        val write = service.characteristics.lastOrNull { it.supportsWrite() }
            ?: service.characteristics.firstOrNull().takeIf { allowFirstFallback }
            ?: return null
        return controllerChannel(service, listOf(notify), write, profile, forceNoResponse)
    }

    private fun sharedChannel(
        service: BluetoothGattService,
        profile: ControllerProfile,
        requireDefaultWrite: Boolean = true,
    ): GattChannel? {
        val shared = service.characteristics.firstOrNull {
            it.supportsNotify() && if (requireDefaultWrite) it.supportsDefaultWrite() else it.supportsWrite()
        } ?: return null
        return controllerChannel(service, listOf(shared), shared, profile)
    }

    private fun fixedChannel(
        service: BluetoothGattService,
        notifyShortUuid: String,
        writeShortUuid: String,
        profile: ControllerProfile,
        forceNoResponse: Boolean = false,
        requireDefaultWrite: Boolean = false,
    ): GattChannel? {
        val notify = service.characteristics.firstOrNull {
            uuidPrefixMatches(it.uuid.toString(), notifyShortUuid) && it.supportsNotify()
        } ?: return null
        val write = service.characteristics.firstOrNull {
            uuidPrefixMatches(it.uuid.toString(), writeShortUuid) &&
                if (requireDefaultWrite) it.supportsDefaultWrite() else it.supportsWrite()
        } ?: return null
        return controllerChannel(service, listOf(notify), write, profile, forceNoResponse)
    }

    private fun dunenChannel(service: BluetoothGattService, profile: ControllerProfile): GattChannel? {
        val notify = service.characteristics.filter { it.supportsNotify() }
        val write = service.characteristics.lastOrNull { it.supportsDefaultWrite() } ?: return null
        if (notify.isEmpty()) return null
        return controllerChannel(service, notify, write, profile)
    }

    private fun zhikeChannel(service: BluetoothGattService, profile: ControllerProfile): GattChannel? {
        if (!isSigUuid(service.uuid.toString(), "ffe0")) return null
        val notify = service.characteristics.firstOrNull { it.supportsNotify() } ?: return null
        val write = service.characteristics.firstOrNull { isSigUuid(it.uuid.toString(), "ffe1") && it.supportsWrite() }
            ?: return null
        val bootstrap = service.characteristics.firstOrNull { isSigUuid(it.uuid.toString(), "ffe2") && it.supportsWrite() }
            ?: return null
        return controllerChannel(service, listOf(notify), write, profile).copy(
            bootstrapCharacteristic = bootstrap,
            bootstrapWriteType = resolveWriteType(bootstrap),
        )
    }

    private fun lanshiChannel(service: BluetoothGattService, profile: ControllerProfile): GattChannel? {
        if (normalizeUuid(service.uuid.toString()) !in setOf(LANSHI_SERVICE_A, LANSHI_SERVICE_B)) return null
        val notify = service.characteristics.firstOrNull {
            normalizeUuid(it.uuid.toString()) == LANSHI_NOTIFY && it.supportsNotify()
        } ?: return null
        val write = service.characteristics.firstOrNull {
            normalizeUuid(it.uuid.toString()) == LANSHI_WRITE && it.supportsWrite()
        } ?: return null
        return controllerChannel(service, listOf(notify), write, profile)
    }

    private fun xiaohaoChannel(
        services: List<BluetoothGattService>,
        profile: ControllerProfile,
    ): GattChannel? {
        val modes = listOf(
            XiaohaoGattMode(service = "fff0", write = "fff1", notify = "fff2"),
            XiaohaoGattMode(service = "fe400001", write = "fe400002", notify = "fe400003"),
            XiaohaoGattMode(service = "6e400001", write = "6e400002", notify = "6e400003"),
        )
        modes.forEach { mode ->
            val service = services.firstOrNull { uuidTokenMatches(it.uuid.toString(), mode.service) }
            if (service != null) {
                val notify = service.characteristics.firstOrNull {
                    uuidTokenMatches(it.uuid.toString(), mode.notify) && it.supportsNotify()
                }
                val write = service.characteristics.firstOrNull {
                    uuidTokenMatches(it.uuid.toString(), mode.write) && it.supportsWrite()
                }
                if (notify != null && write != null) {
                    return controllerChannel(service, listOf(notify), write, profile)
                }
            }

            var writeService: BluetoothGattService? = null
            var write: BluetoothGattCharacteristic? = null
            var notify: BluetoothGattCharacteristic? = null
            services.forEach { candidate ->
                if (write == null) {
                    candidate.characteristics.firstOrNull {
                        uuidTokenMatches(it.uuid.toString(), mode.write) && it.supportsWrite()
                    }?.let {
                        writeService = candidate
                        write = it
                    }
                }
                if (notify == null) {
                    notify = candidate.characteristics.firstOrNull {
                        uuidTokenMatches(it.uuid.toString(), mode.notify) && it.supportsNotify()
                    }
                }
            }
            if (writeService != null && write != null && notify != null) {
                return controllerChannel(writeService!!, listOf(notify!!), write!!, profile)
            }
        }
        return null
    }

    private fun controllerChannel(
        service: BluetoothGattService,
        notify: List<BluetoothGattCharacteristic>,
        write: BluetoothGattCharacteristic,
        profile: ControllerProfile,
        forceNoResponse: Boolean = false,
    ) = GattChannel(
        service = service,
        notifyCharacteristic = notify.first(),
        notifyCharacteristics = notify,
        writeCharacteristic = write,
        writeType = if (forceNoResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else resolveWriteType(write),
        requestedMtu = when (profile) {
            ControllerProfile.METIS -> 200
            ControllerProfile.DUNEN, ControllerProfile.DATAI -> 247
            ControllerProfile.APT, ControllerProfile.SUNIU -> 512
            ControllerProfile.LANDE -> 28
            ControllerProfile.LANSHI -> 256
            ControllerProfile.LINGBO -> 365
            ControllerProfile.ZHIKE -> 203
            ControllerProfile.YANXIN -> 247
            ControllerProfile.GERUITE -> 512
            ControllerProfile.JINGHUI -> 128
            else -> 0
        },
    )

    private fun resolveWriteType(
        characteristic: BluetoothGattCharacteristic,
        preferNoResponse: Boolean = false,
    ): Int {
        val noResponse = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val withResponse = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        if (preferNoResponse && noResponse) return BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        return if (withResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
    }

    private fun servicePriority(service: BluetoothGattService, profile: BmsProfile): Int {
        val uuid = normalizeUuid(service.uuid.toString())
        return when {
            profile == BmsProfile.MTXNY && isMtxnyService(service) -> 0
            profile == BmsProfile.JBD && uuid == FF00 -> 0
            profile in listOf(BmsProfile.ANT, BmsProfile.JK, BmsProfile.YYBMS) && uuid == FFE0 -> 0
            profile == BmsProfile.DALY && uuid == FFF0 -> 0
            profile in listOf(BmsProfile.LANBAO, BmsProfile.LUXING, BmsProfile.TIANNENG) && uuid == FFE0 -> 0
            profile in listOf(BmsProfile.BAOLIAN, BmsProfile.HUAJIYUAN) && uuid in setOf(LONG_FFE0, FEE7, FF00) -> 0
            profile == BmsProfile.FENGRUI && uuid == AE30 -> 0
            else -> 2
        }
    }

    private fun controllerServicePriority(service: BluetoothGattService, profile: ControllerProfile): Int = when (profile) {
        ControllerProfile.YUANQU, ControllerProfile.AUSI, ControllerProfile.ZHIKE, ControllerProfile.LANDE ->
            if (isFfe0Service(service)) 0 else 2
        ControllerProfile.APT -> when (normalizeUuid(service.uuid.toString())) { FFE0 -> 0; FF00 -> 1; else -> 2 }
        ControllerProfile.LINGBO, ControllerProfile.DATAI, ControllerProfile.XIAOHAO, ControllerProfile.GERUITE ->
            if (isSigUuid(service.uuid.toString(), "fff0")) 0 else 2
        ControllerProfile.JINGHUI -> if (isFfe0Service(service)) 0 else 2
        ControllerProfile.SUNIU -> if (uuidPrefixMatches(service.uuid.toString(), "ff00")) 0 else 2
        ControllerProfile.LANSHI -> if (normalizeUuid(service.uuid.toString()) in setOf(LANSHI_SERVICE_A, LANSHI_SERVICE_B)) 0 else 2
        else -> 1
    }

    private fun preferred(profile: BmsProfile): Preferred? = when (profile) {
        BmsProfile.JBD -> Preferred(FF00, FF01, FF02)
        BmsProfile.DALY -> Preferred(FFF0, FFF1, FFF2)
        BmsProfile.ANT, BmsProfile.JK -> Preferred(FFE0, FFE1, FFE1)
        BmsProfile.LANBAO, BmsProfile.LUXING -> Preferred(FFE0, FFE1, FFE2)
        BmsProfile.TIANNENG -> Preferred(FFE0, FFE2, FFE1)
        BmsProfile.FENGRUI -> Preferred(AE30, AE02, AE01)
        else -> null
    }

    private fun isMtxnyService(service: BluetoothGattService): Boolean = normalizeUuid(service.uuid.toString()) in setOf(
        "0000fa00-0000-1000-8000-00805f9b34fb",
        "0000180f-0000-1000-8000-00805f9b34fb",
    )

    private fun BluetoothGattCharacteristic.supportsNotify(): Boolean =
        properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

    private fun BluetoothGattCharacteristic.supportsWrite(): Boolean =
        properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0

    private fun BluetoothGattCharacteristic.supportsDefaultWrite(): Boolean =
        properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0

    private fun isFfe0Service(service: BluetoothGattService): Boolean =
        normalizeUuid(service.uuid.toString()).replace("-", "").contains("ffe0")

    private fun isSigUuid(value: String, short: String): Boolean = normalizeUuid(value) == normalizeUuid(short)

    private fun uuidPrefixMatches(value: String, short: String): Boolean {
        val compact = value.lowercase().replace("-", "")
        val normalizedShort = short.lowercase().filter(Char::isLetterOrDigit)
        return compact == normalizedShort || compact.startsWith("0000$normalizedShort")
    }

    private fun uuidTokenMatches(value: String, token: String): Boolean {
        val compact = value.lowercase().filter(Char::isLetterOrDigit)
        val normalizedToken = token.lowercase().filter(Char::isLetterOrDigit)
        if (compact == normalizedToken || compact.contains(normalizedToken)) return true
        return normalizedToken.length == 4 &&
            compact == "0000${normalizedToken}00001000800000805f9b34fb"
    }

    private fun isDfuUuid(value: String): Boolean = normalizeUuid(value) in setOf(
        "0000fe59-0000-1000-8000-00805f9b34fb",
        "8ec90001-f315-4f60-9fb8-838830daea50",
        "8ec90002-f315-4f60-9fb8-838830daea50",
    )

    private fun normalizeUuid(value: String): String {
        val lower = value.lowercase()
        return if (lower.length == 4) "0000$lower-0000-1000-8000-00805f9b34fb" else lower
    }

    private data class Preferred(val service: String, val notify: String, val write: String)
    private data class XiaohaoGattMode(val service: String, val write: String, val notify: String)
}
