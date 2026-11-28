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
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid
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

private class AndroidCharacteristic(val native: BluetoothGattCharacteristic) : GattCharacteristic {
    override val uuid: Uuid = native.uuid.toKotlinUuid()
}

private val GattCharacteristic.native get() = (this as AndroidCharacteristic).native

internal class AndroidBleGatt(private val context: Context, val device: BluetoothDevice) : BleGatt {

    private var gatt: BluetoothGatt? = null
    private val opMutex = Mutex()

    @Volatile private var pending: CompletableDeferred<Any?>? = null

    @Volatile private var connectWaiter: CompletableDeferred<Unit>? = null

    private val _notifications = MutableSharedFlow<Notification>(extraBufferCapacity = 512)
    override val notifications: SharedFlow<Notification> = _notifications.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile private var mtu: Int = 23

    override val maxWriteLength: Int get() = mtu - 3

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.d(TAG, "${device.address} state=$newState status=$status")
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                _connected.value = true
                connectWaiter?.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                _connected.value = false
                val err = BleException("Disconnected (status $status)")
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
            _notifications.tryEmit(Notification(c.uuid.toKotlinUuid(), value.copyOf()))
        }
    }

    private fun finish(status: Int, result: Any?) {
        val p = pending ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) {
            p.complete(result)
        } else {
            p.completeExceptionally(BleException("GATT error $status"))
        }
    }

    private fun checkConnectPermission() {
        if (!context.checkBluetoothPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            throw SecurityException("Bluetooth connect permission not granted")
        }
    }

    private suspend fun <T> op(timeoutMs: Long = 5000, start: (BluetoothGatt) -> Boolean): T = opMutex.withLock {
        val g = gatt ?: throw BleException("Not connected")
        val d = CompletableDeferred<Any?>()
        pending = d
        try {
            if (!start(g)) {
                throw BleException("GATT operation could not be started")
            }
            @Suppress("UNCHECKED_CAST")
            withTimeout(timeoutMs.milliseconds) { d.await() } as T
        } finally {
            pending = null
        }
    }

    override suspend fun connect() {
        checkConnectPermission()
        val waiter = CompletableDeferred<Unit>()
        connectWaiter = waiter
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            val settings = BluetoothGattConnectionSettings.Builder()
                .setAutoConnectEnabled(false)
                .setTransport(BluetoothDevice.TRANSPORT_LE)
                .build()
            device.connectGatt(settings, { it.run() }, callback)
        } else {
            @Suppress("DEPRECATION")
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        }
        try {
            withTimeout(CONNECT_TIMEOUT_MS.milliseconds) { waiter.await() }
        } catch (e: Exception) {
            close()
            throw e
        } finally {
            connectWaiter = null
        }
    }

    override suspend fun discoverServices() {
        checkConnectPermission()
        op<Unit>(timeoutMs = 15000) { it.discoverServices() }
    }

    override suspend fun requestMtu(size: Int) {
        checkConnectPermission()
        try {
            op { it.requestMtu(size) }
        } catch (e: BleException) {
            Log.w(TAG, "MTU request failed", e)
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "MTU request timed out", e)
        }
    }

    override fun requestHighPriority() {
        checkConnectPermission()
        gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
    }

    override fun findCharacteristic(uuid: Uuid): GattCharacteristic? {
        val id = uuid.toJavaUuid()
        return gatt?.services?.flatMap {
            it.characteristics
        }?.firstOrNull { it.uuid == id }?.let(::AndroidCharacteristic)
    }

    override fun hasService(uuid: Uuid): Boolean = gatt?.getService(uuid.toJavaUuid()) != null

    override fun characteristic(service: Uuid, uuid: Uuid): GattCharacteristic? =
        gatt?.getService(service.toJavaUuid())?.getCharacteristic(uuid.toJavaUuid())?.let(::AndroidCharacteristic)

    override suspend fun read(c: GattCharacteristic): ByteArray {
        checkConnectPermission()
        return op { it.readCharacteristic(c.native) }
    }

    override suspend fun write(c: GattCharacteristic, value: ByteArray, withResponse: Boolean) {
        checkConnectPermission()
        val ch = c.native
        val type = if (withResponse || ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE == 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        op<Unit> { g -> g.writeCharacteristic(ch, value, type) == BluetoothStatusCodes.SUCCESS }
    }

    override suspend fun enableNotifications(c: GattCharacteristic) {
        checkConnectPermission()
        val ch = c.native
        val g = gatt ?: throw BleException("Not connected")
        if (!g.setCharacteristicNotification(ch, true)) {
            throw BleException("setCharacteristicNotification failed")
        }
        val cccd = ch.getDescriptor(CCCD) ?: return
        val value = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        op<Unit> { gg -> gg.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS }
    }

    override fun close() {
        _connected.value = false
        pending?.completeExceptionally(BleException("Closed"))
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
        private const val CONNECT_TIMEOUT_MS = 15000L
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
