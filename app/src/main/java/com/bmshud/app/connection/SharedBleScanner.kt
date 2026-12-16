package com.bmshud.app.connection

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.delay

/** The service owns one filtered window. Results are checked again on the service thread. */
class SharedBleScanner(context: Context) {
    private val manager = context.getSystemService(BluetoothManager::class.java)

    @SuppressLint("MissingPermission")
    suspend fun scan(addresses: Set<String>, onFound: (String, Int) -> Unit, onError: (String) -> Unit) {
        val scanner = runCatching { manager.adapter?.bluetoothLeScanner }.getOrNull() ?: return
        val filters = addresses.map { ScanFilter.Builder().setDeviceAddress(it.uppercase()).build() }
        if (filters.isEmpty()) return
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = onFound(result.device.address, result.rssi)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { onFound(it.device.address, it.rssi) }
            override fun onScanFailed(errorCode: Int) = onError("蓝牙扫描失败（$errorCode）")
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            runCatching { scanner.startScan(filters, settings, callback) }.onFailure {
                onError("蓝牙扫描不可用，请检查蓝牙权限")
                return
            }
            delay(3_000L)
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
    }
}
