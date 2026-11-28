package net.finomen.gastag.ble

import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class BleException(message: String) : Exception(message)

class Notification(val uuid: Uuid, val value: ByteArray)

interface GattCharacteristic {
    val uuid: Uuid
}

class FoundDevice(val name: String, val address: String, val rssi: Int, internal val handle: Any)

interface BlePlatform {
    /** Emits every advertisement that carries a device name. Scanning stops when collection stops. */
    fun scan(): Flow<FoundDevice>

    /** Creates a (not yet connected) GATT client for [device]. */
    fun gatt(device: FoundDevice): BleGatt
}

interface BleGatt {
    val connected: StateFlow<Boolean>
    val notifications: SharedFlow<Notification>

    val maxWriteLength: Int

    suspend fun connect()

    suspend fun discoverServices()

    /** Asks for a larger ATT MTU where the platform lets the app choose it. */
    suspend fun requestMtu(size: Int)

    fun requestHighPriority()

    fun hasService(uuid: Uuid): Boolean

    fun characteristic(service: Uuid, uuid: Uuid): GattCharacteristic?

    fun findCharacteristic(uuid: Uuid): GattCharacteristic?

    suspend fun read(c: GattCharacteristic): ByteArray

    suspend fun write(c: GattCharacteristic, value: ByteArray, withResponse: Boolean = false)

    suspend fun enableNotifications(c: GattCharacteristic)

    fun close()
}
