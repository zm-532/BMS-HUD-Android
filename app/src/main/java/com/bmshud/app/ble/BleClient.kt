package com.bmshud.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.bmshud.app.model.AntBleChannel
import com.bmshud.app.model.BmsProfile
import com.bmshud.app.model.ControllerProfile
import com.bmshud.app.model.ScannedDevice
import java.util.ArrayDeque
import java.util.UUID

class BleClient(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onDeviceFound(device: ScannedDevice)
        fun onConnectionState(message: String, connected: Boolean)
        fun onChannelReady(channel: GattChannel)
        fun onNotification(value: ByteArray)
        fun onWrite(success: Boolean, value: ByteArray, message: String = "")
        fun onGattState(status: Int, newState: Int)
        fun onDisconnected(status: Int)
        fun onError(message: String)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter
    private var scannerCallback: ScanCallback? = null
    private var rssiProbeCallback: ScanCallback? = null
    private var rssiProbeTimeout: Runnable? = null
    private var rssiProbeResult: ((rssi: Int?, scanErrorCode: Int?) -> Unit)? = null
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var channel: GattChannel? = null
    @Volatile var connectionGeneration: Long = 0
        private set
    private var activeBmsProfile: BmsProfile? = BmsProfile.ANT
    private var activeAntChannel = AntBleChannel.DEFAULT
    private var activeControllerProfile: ControllerProfile? = null
    private val writeQueue = ArrayDeque<WriteRequest>()
    private var writeInFlight: WriteRequest? = null
    private var writeTimeout: Runnable? = null
    private var mtuFallback: Runnable? = null
    private var subscriptionStarted = false
    private val pendingSubscriptions = ArrayDeque<BluetoothGattCharacteristic>()

    val isConnected: Boolean
        get() = gatt != null && channel != null

    fun hasPermissions(): Boolean = requiredPermissions().all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun isBluetoothEnabled(): Boolean = adapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun startScan(namePrefix: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { startScan(namePrefix) }
            return
        }
        cancelRssiProbe()
        if (!hasPermissions()) {
            listener.onError("请先允许附近设备和定位权限")
            return
        }
        stopScan()
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            listener.onError("系统蓝牙不可用")
            return
        }
        val normalizedPrefix = namePrefix.trim().lowercase()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                emitScanResult(result, normalizedPrefix)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { emitScanResult(it, normalizedPrefix) }
            }

            override fun onScanFailed(errorCode: Int) {
                listener.onError("蓝牙扫描失败（$errorCode）")
            }
        }
        scannerCallback = callback
        scanner.startScan(
            null,
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            callback,
        )
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::stopScan)
            return
        }
        val callback = scannerCallback ?: return
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        scannerCallback = null
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String, profile: BmsProfile, antChannel: AntBleChannel = AntBleChannel.DEFAULT) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { connect(address, profile, antChannel) }
            return
        }
        cancelRssiProbe()
        if (!hasPermissions()) {
            listener.onError("请先允许附近设备和定位权限")
            return
        }
        stopScan()
        closeGatt()
        activeBmsProfile = profile
        activeAntChannel = antChannel
        activeControllerProfile = null
        channel = null
        subscriptionStarted = false
        pendingSubscriptions.clear()
        writeQueue.clear()
        val device = runCatching { adapter?.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            listener.onError("没有找到该蓝牙设备")
            return
        }
        listener.onConnectionState("正在连接", false)
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        if (gatt == null) listener.onError("无法建立蓝牙连接")
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String, profile: ControllerProfile) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { connect(address, profile) }
            return
        }
        cancelRssiProbe()
        if (!hasPermissions()) {
            listener.onError("请先允许附近设备和定位权限")
            return
        }
        stopScan()
        closeGatt()
        activeBmsProfile = null
        activeControllerProfile = profile
        channel = null
        subscriptionStarted = false
        pendingSubscriptions.clear()
        writeQueue.clear()
        val device = runCatching { adapter?.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            listener.onError("没有找到该蓝牙设备")
            return
        }
        listener.onConnectionState("正在连接", false)
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        if (gatt == null) listener.onError("无法建立蓝牙连接")
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::disconnect)
            return
        }
        stopScan()
        cancelRssiProbe()
        val target = gatt
        runCatching { target?.disconnect() }
        mainHandler.postDelayed({
            if (this.gatt === target) closeGatt() else runCatching { target?.close() }
        }, 400)
    }

    fun write(value: ByteArray) {
        if (value.isEmpty()) return
        val copy = value.copyOf()
        val generation = connectionGeneration
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { if (generation == connectionGeneration) enqueueWrite(copy) }
            return
        }
        enqueueWrite(copy)
    }

    fun writeBootstrap(value: ByteArray) {
        if (value.isEmpty()) return
        val copy = value.copyOf()
        val generation = connectionGeneration
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { if (generation == connectionGeneration) enqueueBootstrapWrite(copy) }
            return
        }
        enqueueBootstrapWrite(copy)
    }

    @Synchronized
    fun switchWriteType(): Boolean {
        val current = channel ?: return false
        val properties = current.writeCharacteristic.properties
        val supportsDefault = properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val supportsNoResponse = properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val next = when (current.writeType) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE ->
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT.takeIf { supportsDefault }
            else -> BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE.takeIf { supportsNoResponse }
        } ?: return false
        channel = current.copy(writeType = next)
        return true
    }

    private fun enqueueWrite(value: ByteArray) {
        val current = channel ?: return
        enqueueWriteRequest(WriteRequest(value, current.writeCharacteristic, current.writeType))
    }

    private fun enqueueBootstrapWrite(value: ByteArray) {
        val current = channel ?: return
        val characteristic = current.bootstrapCharacteristic ?: return
        val writeType = current.bootstrapWriteType ?: characteristicWriteType(characteristic)
        enqueueWriteRequest(WriteRequest(value, characteristic, writeType))
    }

    private fun characteristicWriteType(characteristic: BluetoothGattCharacteristic): Int =
        if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }

    private fun enqueueWriteRequest(request: WriteRequest) {
        if (writeQueue.size >= MAX_WRITE_QUEUE) writeQueue.removeFirst()
        writeQueue.addLast(request)
        drainWrites()
    }

    @SuppressLint("MissingPermission")
    fun refreshConnectionPriority() {
        runCatching { gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
    }

    /**
     * 重连前短暂扫描目标设备，只用于记录设备是否仍可见及 RSSI，不参与重连决策。
     */
    @SuppressLint("MissingPermission")
    fun probeRssi(
        address: String,
        timeoutMs: Long,
        onResult: (rssi: Int?, scanErrorCode: Int?) -> Unit,
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { probeRssi(address, timeoutMs, onResult) }
            return
        }
        cancelRssiProbe()
        if (!hasPermissions() || !isBluetoothEnabled() || address.isBlank()) {
            onResult(null, ScanCallback.SCAN_FAILED_INTERNAL_ERROR)
            return
        }
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            onResult(null, ScanCallback.SCAN_FAILED_INTERNAL_ERROR)
            return
        }
        val targetAddress = address.trim()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (result.device.address.equals(targetAddress, ignoreCase = true)) {
                    finishRssiProbe(result.rssi, null)
                }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.firstOrNull { it.device.address.equals(targetAddress, ignoreCase = true) }
                    ?.let { finishRssiProbe(it.rssi, null) }
            }

            override fun onScanFailed(errorCode: Int) {
                finishRssiProbe(null, errorCode)
            }
        }
        val timeout = Runnable { finishRssiProbe(null, null) }
        rssiProbeCallback = callback
        rssiProbeTimeout = timeout
        rssiProbeResult = onResult
        val started = runCatching {
            scanner.startScan(
                null,
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
        }.isSuccess
        if (!started) {
            finishRssiProbe(null, ScanCallback.SCAN_FAILED_INTERNAL_ERROR)
            return
        }
        // 某些系统会同步回调扫描失败，避免遗留一个已失效的超时任务。
        if (rssiProbeCallback !== callback) return
        mainHandler.postDelayed(timeout, timeoutMs.coerceAtLeast(MIN_RSSI_PROBE_MS))
    }

    @SuppressLint("MissingPermission")
    fun close() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::close)
            return
        }
        stopScan()
        cancelRssiProbe()
        runCatching { gatt?.disconnect() }
        closeGatt()
    }

    fun closeForReconnect(onClosed: () -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { closeForReconnect(onClosed) }
            return
        }
        close()
        onClosed()
    }

    @SuppressLint("MissingPermission")
    private fun emitScanResult(result: ScanResult, prefix: String) {
        val device = result.device ?: return
        val record = result.scanRecord
        val name = runCatching { record?.deviceName ?: device.name }.getOrNull().orEmpty()
        if (prefix.isNotEmpty() && !name.lowercase().startsWith(prefix)) return
        val manufacturerData = record?.manufacturerSpecificData?.let { values ->
            if (values.size() > 0) values.valueAt(0)?.copyOf() else null
        }
        val serviceData = record?.serviceData?.values?.firstOrNull()?.copyOf()
        listener.onDeviceFound(
            ScannedDevice(
                address = device.address,
                name = name.ifBlank { "未命名设备" },
                rssi = result.rssi,
                advertisement = manufacturerData ?: serviceData ?: record?.bytes?.copyOf() ?: byteArrayOf(),
            ),
        )
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (this@BleClient.gatt !== gatt) {
                if (newState == BluetoothProfile.STATE_DISCONNECTED) runCatching { gatt.close() }
                return
            }
            listener.onGattState(status, newState)
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                listener.onConnectionState("已连接，正在读取服务", true)
                runCatching { gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
                if (!gatt.discoverServices()) listener.onError("无法读取蓝牙服务")
                return
            }
            if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                channel = null
                clearWrites("蓝牙已断开")
                runCatching { gatt.close() }
                if (this@BleClient.gatt === gatt) this@BleClient.gatt = null
                listener.onDisconnected(status)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (this@BleClient.gatt !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                listener.onError("读取蓝牙服务失败（$status）")
                return
            }
            listener.onConnectionState("正在查找数据通道", true)
            val resolved = activeControllerProfile?.let { GattChannelResolver.resolve(gatt, it) }
                ?: activeBmsProfile?.let { GattChannelResolver.resolve(gatt, it, activeAntChannel) }
            if (resolved == null) {
                val message = if (activeBmsProfile == BmsProfile.ANT && activeAntChannel != AntBleChannel.DEFAULT) {
                    "未找到蚂蚁${activeAntChannel.displayName}（${activeAntChannel.writeUuid.uppercase()} 写 / ${activeAntChannel.notifyUuid.uppercase()} 通知），请确认保护板支持该通道或切回默认通道"
                } else {
                    "未找到当前协议的数据通道"
                }
                listener.onError(message)
                return
            }
            channel = resolved
            val requestedMtu = resolved.requestedMtu
            if (requestedMtu > 0 && gatt.requestMtu(requestedMtu)) {
                val fallback = Runnable { subscribe(gatt, resolved) }
                mtuFallback = fallback
                mainHandler.postDelayed(fallback, MTU_FALLBACK_MS)
            } else {
                subscribe(gatt, resolved)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (this@BleClient.gatt !== gatt) return
            mtuFallback?.let(mainHandler::removeCallbacks)
            mtuFallback = null
            channel?.let { subscribe(gatt, it) }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (this@BleClient.gatt !== gatt) return
            if (descriptor.uuid != CCCD_UUID) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                channel?.let { subscribeNext(gatt, it) }
            } else {
                listener.onError("开启设备数据通知失败（$status）")
            }
        }

        @Deprecated("Android 13 以前的回调")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (!acceptsNotification(gatt, characteristic)) return
            listener.onNotification(characteristic.value?.copyOf() ?: byteArrayOf())
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (!acceptsNotification(gatt, characteristic)) return
            listener.onNotification(value.copyOf())
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (this@BleClient.gatt !== gatt) return
            if (writeInFlight?.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) return
            completeWrite(status == BluetoothGatt.GATT_SUCCESS, "写入状态 $status")
        }
    }

    fun isCurrentChannel(candidate: GattChannel): Boolean =
        channel?.let { current ->
            current.notifyCharacteristic === candidate.notifyCharacteristic &&
                current.writeCharacteristic === candidate.writeCharacteristic
        } == true

    private fun acceptsNotification(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic): Boolean {
        if (this.gatt !== gatt) return false
        return channel?.notifyCharacteristics?.any {
            it.uuid == characteristic.uuid && it.instanceId == characteristic.instanceId &&
                it.service?.uuid == characteristic.service?.uuid &&
                it.service?.instanceId == characteristic.service?.instanceId
        } == true
    }

    @SuppressLint("MissingPermission")
    private fun subscribe(gatt: BluetoothGatt, channel: GattChannel) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { subscribe(gatt, channel) }
            return
        }
        if (subscriptionStarted) return
        if (this.gatt !== gatt) return
        subscriptionStarted = true
        mtuFallback?.let(mainHandler::removeCallbacks)
        mtuFallback = null
        pendingSubscriptions.clear()
        pendingSubscriptions.addAll(channel.notifyCharacteristics.distinctBy { Triple(it.service?.uuid, it.uuid, it.instanceId) })
        subscribeNext(gatt, channel)
    }

    @SuppressLint("MissingPermission")
    private fun subscribeNext(gatt: BluetoothGatt, channel: GattChannel) {
        if (this.gatt !== gatt) return
        val characteristic = pendingSubscriptions.pollFirst()
        if (characteristic == null) {
            listener.onChannelReady(channel)
            return
        }
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            subscriptionStarted = false
            pendingSubscriptions.clear()
            listener.onError("设备不支持当前通知通道")
            return
        }
        val descriptor = characteristic.getDescriptor(CCCD_UUID)
        if (descriptor == null) {
            subscriptionStarted = false
            pendingSubscriptions.clear()
            listener.onError("通知通道缺少 CCCD 描述符")
            return
        }
        val indicate = characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 &&
            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
        val value = if (indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val accepted = if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
        if (!accepted) {
            subscriptionStarted = false
            pendingSubscriptions.clear()
            listener.onError("无法订阅设备数据通知")
        }
    }

    @SuppressLint("MissingPermission")
    private fun drainWrites() {
        if (writeInFlight != null) return
        val currentGatt = gatt ?: return
        val currentChannel = channel ?: return
        if (writeQueue.isEmpty()) return
        val request = writeQueue.removeFirst()
        writeInFlight = request
        val failureMessage = if (Build.VERSION.SDK_INT >= 33) {
            val result = runCatching {
                currentGatt.writeCharacteristic(request.characteristic, request.value, request.writeType)
            }.getOrElse { error ->
                completeWrite(false, "写入 API 异常（${error.javaClass.simpleName}）")
                return
            }
            if (result == BluetoothStatusCodes.SUCCESS) null else "系统拒绝写入（返回码 $result）"
        } else {
            val accepted = runCatching {
                @Suppress("DEPRECATION")
                request.characteristic.writeType = request.writeType
                @Suppress("DEPRECATION")
                request.characteristic.value = request.value
                @Suppress("DEPRECATION")
                currentGatt.writeCharacteristic(request.characteristic)
            }.getOrElse { error ->
                completeWrite(false, "写入 API 异常（${error.javaClass.simpleName}）")
                return
            }
            if (accepted) null else "系统拒绝写入（旧版 API 返回 false）"
        }
        if (failureMessage != null) {
            completeWrite(false, failureMessage)
            return
        }
        val timeout = Runnable {
            if (request.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                completeWrite(true)
            } else {
                completeWrite(false, "蓝牙写入超时")
            }
        }
        writeTimeout = timeout
        mainHandler.postDelayed(
            timeout,
            if (request.writeType == BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) 80 else WRITE_TIMEOUT_MS,
        )
    }

    private fun completeWrite(success: Boolean, message: String = "") {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { completeWrite(success, message) }
            return
        }
        writeTimeout?.let(mainHandler::removeCallbacks)
        writeTimeout = null
        val request = writeInFlight ?: return
        writeInFlight = null
        listener.onWrite(success, request.value, message)
        mainHandler.postDelayed(::drainWrites, WRITE_GAP_MS)
    }

    private fun clearWrites(message: String) {
        writeTimeout?.let(mainHandler::removeCallbacks)
        writeTimeout = null
        writeInFlight?.let { listener.onWrite(false, it.value, message) }
        writeInFlight = null
        writeQueue.clear()
    }

    @SuppressLint("MissingPermission")
    private fun finishRssiProbe(rssi: Int?, scanErrorCode: Int?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { finishRssiProbe(rssi, scanErrorCode) }
            return
        }
        val callback = rssiProbeCallback ?: return
        val result = rssiProbeResult
        rssiProbeTimeout?.let(mainHandler::removeCallbacks)
        rssiProbeCallback = null
        rssiProbeTimeout = null
        rssiProbeResult = null
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
        result?.invoke(rssi, scanErrorCode)
    }

    @SuppressLint("MissingPermission")
    private fun cancelRssiProbe() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(::cancelRssiProbe)
            return
        }
        val callback = rssiProbeCallback
        rssiProbeTimeout?.let(mainHandler::removeCallbacks)
        rssiProbeCallback = null
        rssiProbeTimeout = null
        rssiProbeResult = null
        if (callback != null) runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        connectionGeneration += 1
        clearWrites("连接已关闭")
        mtuFallback?.let(mainHandler::removeCallbacks)
        mtuFallback = null
        subscriptionStarted = false
        pendingSubscriptions.clear()
        channel = null
        gatt?.let { current -> runCatching { current.close() } }
        gatt = null
    }

    companion object {
        private val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val MAX_WRITE_QUEUE = 24
        private const val WRITE_GAP_MS = 35L
        private const val WRITE_TIMEOUT_MS = 3_000L
        private const val MTU_FALLBACK_MS = 500L
        private const val MIN_RSSI_PROBE_MS = 100L
        fun requiredPermissions(): Array<String> = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }.toTypedArray()
    }

    private data class WriteRequest(
        val value: ByteArray,
        val characteristic: BluetoothGattCharacteristic,
        val writeType: Int,
    )
}
