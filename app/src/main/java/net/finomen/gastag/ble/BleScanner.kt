package net.finomen.gastag.ble

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class FoundDevice(val name: String, val address: String, val rssi: Int, val device: BluetoothDevice)

object BleScanner {
    /**
     * Emits every advertisement that carries a device name. Scanning stops when collection stops.
     * Fails with [SecurityException] if BLUETOOTH_SCAN has not been granted.
     */
    fun scan(context: Context): Flow<FoundDevice> = callbackFlow {
        if (!context.checkBluetoothPermission(Manifest.permission.BLUETOOTH_SCAN)) {
            close(SecurityException("Bluetooth scan permission not granted"))
            return@callbackFlow
        }
        val manager = context.getSystemService(BluetoothManager::class.java)
        val scanner = manager?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException("Bluetooth is off or unavailable"))
            return@callbackFlow
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val canReadDevice = context.checkBluetoothPermission(Manifest.permission.BLUETOOTH_CONNECT)
                val cachedName = if (canReadDevice) {
                    result.device.name
                } else {
                    null
                }
                val name = result.scanRecord?.deviceName ?: cachedName ?: return
                trySend(FoundDevice(name, result.device.address, result.rssi, result.device))
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("Scan failed ($errorCode)"))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, cb)
        awaitClose {
            if (context.checkBluetoothPermission(Manifest.permission.BLUETOOTH_SCAN)) {
                runCatching {
                    scanner.stopScan(cb)
                }
            }
        }
    }
}
