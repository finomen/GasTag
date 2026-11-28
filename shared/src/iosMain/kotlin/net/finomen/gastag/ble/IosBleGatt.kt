package net.finomen.gastag.ble

import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import platform.CoreBluetooth.CBCharacteristic
import platform.CoreBluetooth.CBCharacteristicPropertyWriteWithoutResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithResponse
import platform.CoreBluetooth.CBCharacteristicWriteWithoutResponse
import platform.CoreBluetooth.CBPeripheral
import platform.CoreBluetooth.CBPeripheralDelegateProtocol
import platform.CoreBluetooth.CBService
import platform.CoreBluetooth.CBUUID
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.create
import platform.darwin.NSObject
import platform.posix.memcpy

private class IosCharacteristic(val native: CBCharacteristic) : GattCharacteristic {
    override val uuid: Uuid = native.UUID.toUuid()
}

private val GattCharacteristic.native get() = (this as IosCharacteristic).native

private fun CBUUID.toUuid(): Uuid {
    val s = UUIDString.lowercase()
    val full = when (s.length) {
        4 -> "0000$s$BASE_UUID_SUFFIX"
        8 -> "$s$BASE_UUID_SUFFIX"
        else -> s
    }
    return Uuid.parse(full)
}

private const val BASE_UUID_SUFFIX = "-0000-1000-8000-00805f9b34fb"

private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) {
        out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    }
    return out
}

private fun ByteArray.toNSData(): NSData {
    if (isEmpty()) {
        return NSData()
    }
    return usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }
}

internal class IosBleGatt(private val platform: IosBlePlatform, val peripheral: CBPeripheral) : BleGatt {

    private val opMutex = Mutex()
    private var pending: CompletableDeferred<Any?>? = null
    private var pendingRead: CBCharacteristic? = null
    private var connectWaiter: CompletableDeferred<Unit>? = null
    private var writeReady: CompletableDeferred<Unit>? = null
    private var servicesLeft = 0

    private val _notifications = MutableSharedFlow<Notification>(extraBufferCapacity = 512)
    override val notifications: SharedFlow<Notification> = _notifications.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    override val maxWriteLength: Int
        get() = peripheral.maximumWriteValueLengthForType(CBCharacteristicWriteWithoutResponse).toInt()

    private val delegate = object : NSObject(), CBPeripheralDelegateProtocol {
        @ObjCSignatureOverride
        override fun peripheral(peripheral: CBPeripheral, didDiscoverServices: NSError?) {
            if (didDiscoverServices != null) {
                fail(didDiscoverServices)
                return
            }
            val services = peripheral.services.orEmpty().filterIsInstance<CBService>()
            servicesLeft = services.size
            if (services.isEmpty()) {
                pending?.complete(Unit)
            }
            services.forEach { peripheral.discoverCharacteristics(null, forService = it) }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didDiscoverCharacteristicsForService: CBService,
            error: NSError?
        ) {
            if (error != null) {
                fail(error)
                return
            }
            servicesLeft--
            if (servicesLeft <= 0) {
                pending?.complete(Unit)
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateValueForCharacteristic: CBCharacteristic,
            error: NSError?
        ) {
            val c = didUpdateValueForCharacteristic
            if (pendingRead === c) {
                pendingRead = null
                if (error != null) {
                    fail(error)
                } else {
                    pending?.complete(c.value?.toByteArray() ?: ByteArray(0))
                }
                return
            }
            val value = c.value ?: return
            if (error == null) {
                _notifications.tryEmit(Notification(c.UUID.toUuid(), value.toByteArray()))
            }
        }

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didWriteValueForCharacteristic: CBCharacteristic,
            error: NSError?
        ) = finish(error)

        @ObjCSignatureOverride
        override fun peripheral(
            peripheral: CBPeripheral,
            didUpdateNotificationStateForCharacteristic: CBCharacteristic,
            error: NSError?
        ) = finish(error)

        override fun peripheralIsReadyToSendWriteWithoutResponse(peripheral: CBPeripheral) {
            writeReady?.complete(Unit)
        }
    }

    init {
        peripheral.delegate = delegate
    }

    private fun finish(error: NSError?) {
        if (error != null) {
            fail(error)
        } else {
            pending?.complete(Unit)
        }
    }

    private fun fail(error: NSError) {
        pending?.completeExceptionally(BleException("GATT error${error.describe()}"))
    }

    internal fun onConnected() {
        _connected.value = true
        connectWaiter?.complete(Unit)
    }

    internal fun onDisconnected(reason: String) {
        _connected.value = false
        val err = BleException(reason)
        connectWaiter?.completeExceptionally(err)
        pending?.completeExceptionally(err)
        writeReady?.completeExceptionally(err)
    }

    private suspend fun <T> op(timeoutMs: Long = 5000, start: () -> Unit): T = opMutex.withLock {
        if (!_connected.value) {
            throw BleException("Not connected")
        }
        val d = CompletableDeferred<Any?>()
        pending = d
        try {
            start()
            @Suppress("UNCHECKED_CAST")
            withTimeout(timeoutMs.milliseconds) { d.await() } as T
        } finally {
            pending = null
            pendingRead = null
        }
    }

    override suspend fun connect() {
        val waiter = CompletableDeferred<Unit>()
        connectWaiter = waiter
        platform.connect(this)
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
        op<Unit>(timeoutMs = 15000) { peripheral.discoverServices(null) }
    }

    override suspend fun requestMtu(size: Int) = Unit

    override fun requestHighPriority() = Unit

    private fun services() = peripheral.services.orEmpty().filterIsInstance<CBService>()

    private fun CBService.characteristicList() = characteristics.orEmpty().filterIsInstance<CBCharacteristic>()

    override fun hasService(uuid: Uuid): Boolean = services().any { it.UUID.toUuid() == uuid }

    override fun characteristic(service: Uuid, uuid: Uuid): GattCharacteristic? = services()
        .firstOrNull { it.UUID.toUuid() == service }
        ?.characteristicList()
        ?.firstOrNull { it.UUID.toUuid() == uuid }
        ?.let(::IosCharacteristic)

    override fun findCharacteristic(uuid: Uuid): GattCharacteristic? = services()
        .flatMap { it.characteristicList() }
        .firstOrNull { it.UUID.toUuid() == uuid }
        ?.let(::IosCharacteristic)

    override suspend fun read(c: GattCharacteristic): ByteArray = op {
        pendingRead = c.native
        peripheral.readValueForCharacteristic(c.native)
    }

    override suspend fun write(c: GattCharacteristic, value: ByteArray, withResponse: Boolean) {
        val ch = c.native
        val data = value.toNSData()
        val noResponse = !withResponse && ch.properties and CBCharacteristicPropertyWriteWithoutResponse != 0uL
        if (!noResponse) {
            op<Unit> { peripheral.writeValue(data, forCharacteristic = ch, type = CBCharacteristicWriteWithResponse) }
            return
        }
        opMutex.withLock {
            if (!_connected.value) {
                throw BleException("Not connected")
            }
            if (!peripheral.canSendWriteWithoutResponse) {
                val ready = CompletableDeferred<Unit>()
                writeReady = ready
                try {
                    withTimeout(WRITE_READY_TIMEOUT_MS.milliseconds) { ready.await() }
                } finally {
                    writeReady = null
                }
            }
            peripheral.writeValue(data, forCharacteristic = ch, type = CBCharacteristicWriteWithoutResponse)
        }
    }

    override suspend fun enableNotifications(c: GattCharacteristic) {
        op<Unit> { peripheral.setNotifyValue(true, forCharacteristic = c.native) }
    }

    override fun close() {
        _connected.value = false
        pending?.completeExceptionally(BleException("Closed"))
        writeReady?.completeExceptionally(BleException("Closed"))
        platform.disconnect(this)
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15000L
        private const val WRITE_READY_TIMEOUT_MS = 5000L
    }
}
