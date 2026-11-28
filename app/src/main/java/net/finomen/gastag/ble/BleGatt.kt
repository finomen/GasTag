package net.finomen.gastag.ble

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattConnectionSettings
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

class Notification(val uuid: UUID, val value: ByteArray)

/**
 * Every call that talks to the Bluetooth stack first verifies BLUETOOTH_CONNECT and throws
 * [SecurityException] if it is missing (callers treat that like any other connection error).
 */
class BleGatt(private val context: Context, val device: BluetoothDevice) {

    private var gatt: BluetoothGatt? = null
    private val opMutex = Mutex()

    @Volatile private var pending: CompletableDeferred<Any?>? = null

    @Volatile private var connectWaiter: CompletableDeferred<Unit>? = null

    private val _notifications = MutableSharedFlow<Notification>(extraBufferCapacity = 512)
    val notifications: SharedFlow<Notification> = _notifications.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile var mtu: Int = 23
        private set

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.d(TAG, "${device.address} state=$newState status=$status")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                _connected.value = true
                connectWaiter?.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                _connected.value = false
                val err = IOException("Disconnected (status $status)")
                connectWaiter?.completeExceptionally(err)
                pending?.completeExceptionally(err)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(status, Unit)

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                mtu = newMtu
            }
            finish(BluetoothGatt.GATT_SUCCESS, mtu)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            finish(status, Unit)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = finish(status, Unit)

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            c: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) = finish(status, value)

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            _notifications.tryEmit(Notification(c.uuid, value.copyOf()))
        }
    }

    private fun finish(status: Int, result: Any?) {
        val p = pending ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) {
            p.complete(result)
        } else {
            p.completeExceptionally(IOException("GATT error $status"))
        }
    }

    private fun checkConnectPermission() {
        if (!context.checkBluetoothPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            throw SecurityException("Bluetooth connect permission not granted")
        }
    }

    private suspend fun <T> op(timeoutMs: Long = 5000, start: (BluetoothGatt) -> Boolean): T = opMutex.withLock {
        val g = gatt ?: throw IOException("Not connected")
        val d = CompletableDeferred<Any?>()
        pending = d
        try {
            if (!start(g)) {
                throw IOException("GATT operation could not be started")
            }
            @Suppress("UNCHECKED_CAST")
            withTimeout(timeoutMs.milliseconds) { d.await() } as T
        } finally {
            pending = null
        }
    }

    suspend fun connect(timeoutMs: Long = 15000) {
        checkConnectPermission()
        val waiter = CompletableDeferred<Unit>()
        connectWaiter = waiter
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            val settings = BluetoothGattConnectionSettings.Builder()
                .setAutoConnectEnabled(false)
                .setTransport(BluetoothDevice.TRANSPORT_LE)
                .build()
            device.connectGatt(settings, Executor { it.run() }, callback)
        } else {
            @Suppress("DEPRECATION") // replacement above only exists from API 37
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        }
        try {
            withTimeout(timeoutMs.milliseconds) { waiter.await() }
        } catch (e: Exception) {
            close()
            throw e
        } finally {
            connectWaiter = null
        }
    }

    suspend fun discoverServices() {
        checkConnectPermission()
        op<Unit>(timeoutMs = 15000) { it.discoverServices() }
    }

    suspend fun requestMtu(size: Int): Int {
        checkConnectPermission()
        return try {
            op { it.requestMtu(size) }
        } catch (e: IOException) {
            Log.w(TAG, "MTU request failed", e)
            mtu
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "MTU request timed out", e)
            mtu
        }
    }

    fun requestHighPriority() {
        checkConnectPermission()
        gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
    }

    fun findCharacteristic(uuid: UUID): BluetoothGattCharacteristic? =
        gatt?.services?.flatMap { it.characteristics }?.firstOrNull { it.uuid == uuid }

    fun hasService(uuid: UUID): Boolean = gatt?.getService(uuid) != null

    fun characteristic(service: UUID, uuid: UUID): BluetoothGattCharacteristic? =
        gatt?.getService(service)?.getCharacteristic(uuid)

    suspend fun read(c: BluetoothGattCharacteristic): ByteArray {
        checkConnectPermission()
        return op { it.readCharacteristic(c) }
    }

    suspend fun write(c: BluetoothGattCharacteristic, value: ByteArray, withResponse: Boolean = false) {
        checkConnectPermission()
        val type = if (withResponse || c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE == 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        op<Unit> { g -> g.writeCharacteristic(c, value, type) == BluetoothStatusCodes.SUCCESS }
    }

    suspend fun enableNotifications(c: BluetoothGattCharacteristic) {
        checkConnectPermission()
        val g = gatt ?: throw IOException("Not connected")
        if (!g.setCharacteristicNotification(c, true)) {
            throw IOException("setCharacteristicNotification failed")
        }
        val cccd = c.getDescriptor(CCCD) ?: return
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        op<Unit> { gg -> gg.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS }
    }

    fun close() {
        _connected.value = false
        pending?.completeExceptionally(IOException("Closed"))
        if (context.checkBluetoothPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            gatt?.let {
                try {
                    it.disconnect()
                } catch (_: Exception) {}
                try {
                    it.close()
                } catch (_: Exception) {}
            }
        }
        gatt = null
    }

    companion object {
        private const val TAG = "BleGatt"
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
