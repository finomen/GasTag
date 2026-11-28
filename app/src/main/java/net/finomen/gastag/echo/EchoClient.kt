package net.finomen.gastag.echo

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import net.finomen.gastag.ble.BleGatt

class EchoClient(context: Context, device: BluetoothDevice, private val scope: CoroutineScope) {

    val gatt = BleGatt(context, device)
    val connected: StateFlow<Boolean> get() = gatt.connected

    private val _measurement = MutableStateFlow<EchoMeasurement?>(null)
    val measurement: StateFlow<EchoMeasurement?> = _measurement.asStateFlow()

    private var listenJob: Job? = null

    suspend fun connect() {
        gatt.connect()
        try {
            gatt.requestHighPriority()
            gatt.discoverServices()
            gatt.requestMtu(247)

            if (!gatt.hasService(EchoProtocol.ECHO_SERVICE)) {
                throw IOException("Not an ECHO analyzer (service missing)")
            }
            val measure = gatt.findCharacteristic(EchoProtocol.MEASURE_DATA)
                ?: throw IOException("ECHO measure characteristic missing")

            listenJob = scope.launch {
                gatt.notifications
                    .filter { it.uuid == EchoProtocol.MEASURE_DATA }
                    .collect { handle(it.value) }
            }

            runCatching { handle(gatt.read(measure)) }
            gatt.enableNotifications(measure)

            runCatching { openSession() }.onFailure { Log.w(TAG, "Session handshake failed", it) }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private suspend fun openSession() {
        val (tx, rx) = if (gatt.hasService(EchoProtocol.FCEF_SERVICE)) {
            gatt.characteristic(EchoProtocol.FCEF_SERVICE, EchoProtocol.FCEF_TX) to
                gatt.characteristic(EchoProtocol.FCEF_SERVICE, EchoProtocol.FCEF_RX)
        } else {
            gatt.characteristic(EchoProtocol.NUS_SERVICE, EchoProtocol.NUS_TX) to
                gatt.characteristic(EchoProtocol.NUS_SERVICE, EchoProtocol.NUS_RX)
        }
        if (tx == null || rx == null) {
            return
        }
        gatt.enableNotifications(rx)
        val msg = EchoProtocol.connectMessage(requestId = 1)
        msg.toList().chunked(20).forEach { gatt.write(tx, it.toByteArray()) }
    }

    private fun handle(bytes: ByteArray) {
        if (bytes.size < 2) {
            return
        }
        val m = EchoProtocol.parseMeasure(bytes)
        _measurement.value = _measurement.value?.merge(m) ?: m
    }

    fun close() {
        listenJob?.cancel()
        gatt.close()
    }

    companion object {
        private const val TAG = "EchoClient"
    }
}
