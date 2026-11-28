package net.finomen.gastag.ble

import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import platform.CoreBluetooth.CBAdvertisementDataLocalNameKey
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerDelegateProtocol
import platform.CoreBluetooth.CBManagerState
import platform.CoreBluetooth.CBManagerStatePoweredOn
import platform.CoreBluetooth.CBManagerStateResetting
import platform.CoreBluetooth.CBManagerStateUnauthorized
import platform.CoreBluetooth.CBManagerStateUnknown
import platform.CoreBluetooth.CBPeripheral
import platform.Foundation.NSError
import platform.Foundation.NSNumber
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue

class IosBlePlatform : BlePlatform {

    private class Discovery(val peripheral: CBPeripheral, val name: String?, val rssi: Int)

    private val state = MutableStateFlow(CBManagerStateUnknown)
    private val discoveries = MutableSharedFlow<Discovery>(extraBufferCapacity = 256)
    private val connections = mutableMapOf<String, IosBleGatt>()

    private val delegate = object : NSObject(), CBCentralManagerDelegateProtocol {
        override fun centralManagerDidUpdateState(central: CBCentralManager) {
            state.value = central.state
        }

        override fun centralManager(
            central: CBCentralManager,
            didDiscoverPeripheral: CBPeripheral,
            advertisementData: Map<Any?, *>,
            RSSI: NSNumber
        ) {
            val name = advertisementData[CBAdvertisementDataLocalNameKey] as? String ?: didDiscoverPeripheral.name
            discoveries.tryEmit(Discovery(didDiscoverPeripheral, name, RSSI.intValue))
        }

        @ObjCSignatureOverride
        override fun centralManager(central: CBCentralManager, didConnectPeripheral: CBPeripheral) {
            connections[didConnectPeripheral.identifier.UUIDString]?.onConnected()
        }

        @ObjCSignatureOverride
        override fun centralManager(
            central: CBCentralManager,
            didFailToConnectPeripheral: CBPeripheral,
            error: NSError?
        ) {
            connections[didFailToConnectPeripheral.identifier.UUIDString]
                ?.onDisconnected("Connection failed${error.describe()}")
        }

        @ObjCSignatureOverride
        override fun centralManager(central: CBCentralManager, didDisconnectPeripheral: CBPeripheral, error: NSError?) {
            connections[didDisconnectPeripheral.identifier.UUIDString]?.onDisconnected(
                "Disconnected${error.describe()}"
            )
        }
    }

    private val central = CBCentralManager(delegate = delegate, queue = dispatch_get_main_queue())

    override fun scan(): Flow<FoundDevice> = callbackFlow {
        val current = state.first { it != CBManagerStateUnknown && it != CBManagerStateResetting }
        if (current != CBManagerStatePoweredOn) {
            close(stateError(current))
            return@callbackFlow
        }
        val job = launch {
            discoveries.collect { d ->
                val name = d.name ?: return@collect
                send(FoundDevice(name, d.peripheral.identifier.UUIDString, d.rssi, d.peripheral))
            }
        }
        central.scanForPeripheralsWithServices(null, options = null)
        awaitClose {
            job.cancel()
            central.stopScan()
        }
    }

    override fun gatt(device: FoundDevice): BleGatt = IosBleGatt(this, device.handle as CBPeripheral)

    internal fun connect(gatt: IosBleGatt) {
        connections[gatt.peripheral.identifier.UUIDString] = gatt
        central.connectPeripheral(gatt.peripheral, options = null)
    }

    internal fun disconnect(gatt: IosBleGatt) {
        val id = gatt.peripheral.identifier.UUIDString
        if (connections[id] === gatt) {
            connections.remove(id)
        }
        central.cancelPeripheralConnection(gatt.peripheral)
    }

    private fun stateError(state: CBManagerState): Exception = if (state == CBManagerStateUnauthorized) {
        SecurityException("Bluetooth permission not granted")
    } else {
        IllegalStateException("Bluetooth is off or unavailable")
    }
}

class SecurityException(message: String) : Exception(message)

internal fun NSError?.describe(): String = this?.localizedDescription?.let { " ($it)" }.orEmpty()
