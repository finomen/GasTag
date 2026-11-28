package net.finomen.gastag.niimbot

import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import net.finomen.gastag.ble.BleException
import net.finomen.gastag.ble.BleGatt
import net.finomen.gastag.ble.GattCharacteristic
import net.finomen.gastag.logWarning
import net.sergeych.sprintf.sprintf

class NiimbotClient(val gatt: BleGatt, private val scope: CoroutineScope) {

    val connected: StateFlow<Boolean> get() = gatt.connected

    private var char: GattCharacteristic? = null

    private var rxBuffer = ByteArray(0)
    private val packets = Channel<Packet>(Channel.UNLIMITED)
    private val cmdMutex = Mutex()
    private var listenJob: Job? = null

    class Packet(val cmd: Int, val data: ByteArray)

    suspend fun connect() {
        gatt.connect()
        try {
            gatt.discoverServices()
            gatt.requestMtu(256)
            val c = gatt.characteristic(SERVICE, CHARACTERISTIC)
                ?: gatt.findCharacteristic(CHARACTERISTIC)
                ?: throw BleException("Not a NIIMBOT printer (characteristic missing)")
            char = c
            listenJob = scope.launch {
                gatt.notifications.filter { it.uuid == CHARACTERISTIC }.collect { onBytes(it.value) }
            }
            gatt.enableNotifications(c)
            runCatching { transceive(CMD_CONNECT, byteArrayOf(1), CMD_CONNECT + 1, timeoutMs = 1500) }
                .onFailure { logWarning(TAG, "Connect handshake not answered", it) }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    fun close() {
        listenJob?.cancel()
        gatt.close()
    }

    private fun onBytes(bytes: ByteArray) {
        var buf = rxBuffer + bytes
        while (true) {
            var start = -1
            for (i in 0 until buf.size - 1) {
                if (buf[i] == 0x55.toByte() && buf[i + 1] == 0x55.toByte()) {
                    start = i
                    break
                }
            }
            if (start < 0) {
                buf = ByteArray(0)
                break
            }
            if (buf.size < start + 4) {
                buf = buf.copyOfRange(start, buf.size)
                break
            }
            val len = buf[start + 3].toInt() and 0xFF
            val total = 4 + len + 3
            if (buf.size < start + total) {
                buf = buf.copyOfRange(start, buf.size)
                break
            }
            val cmd = buf[start + 2].toInt() and 0xFF
            val data = buf.copyOfRange(start + 4, start + 4 + len)
            packets.trySend(Packet(cmd, data))
            buf = buf.copyOfRange(start + total, buf.size)
        }
        rxBuffer = buf
    }

    private fun encode(cmd: Int, data: ByteArray): ByteArray {
        var checksum = cmd xor data.size
        data.forEach { checksum = checksum xor (it.toInt() and 0xFF) }
        return byteArrayOf(0x55, 0x55, cmd.toByte(), data.size.toByte()) + data +
            byteArrayOf(checksum.toByte(), 0xAA.toByte(), 0xAA.toByte())
    }

    private suspend fun send(cmd: Int, data: ByteArray) {
        val c = char ?: throw BleException("Printer not connected")
        val packet = encode(cmd, data)
        val chunk = gatt.maxWriteLength.coerceAtLeast(20)
        var off = 0
        while (off < packet.size) {
            gatt.write(c, packet.copyOfRange(off, minOf(off + chunk, packet.size)))
            off += chunk
        }
    }

    private suspend fun transceive(cmd: Int, data: ByteArray, responseCmd: Int, timeoutMs: Long = 3000): ByteArray =
        cmdMutex.withLock {
            do {
                val stale = packets.tryReceive()
            } while (stale.isSuccess)
            send(cmd, data)
            withTimeout(timeoutMs.milliseconds) {
                var result: ByteArray? = null
                while (result == null) {
                    val p = packets.receive()
                    when (p.cmd) {
                        responseCmd -> result = p.data

                        0xDB -> throw BleException(
                            "Printer error for command 0x${"%02X".sprintf(cmd)}: ${p.data.hex()}"
                        )

                        0x00 -> throw BleException("Printer does not support command 0x${"%02X".sprintf(cmd)}")
                    }
                }
                result
            }
        }

    private suspend fun boolCommand(cmd: Int, data: ByteArray, responseCmd: Int): Boolean {
        val r = transceive(cmd, data, responseCmd)
        return r.isNotEmpty() && r[0].toInt() != 0
    }

    suspend fun print(image: LabelImage, density: Int = 3, labelType: Int = 1, copies: Int = 1) {
        require(image.width % 8 == 0 && image.width <= MAX_IMAGE_PX) { "Bad image width ${image.width}" }
        val rows = image.height
        val cols = image.width

        boolCommand(CMD_SET_DENSITY, byteArrayOf(density.coerceIn(1, 5).toByte()), CMD_SET_DENSITY + 0x10)
        boolCommand(CMD_SET_LABEL_TYPE, byteArrayOf(labelType.toByte()), CMD_SET_LABEL_TYPE + 0x10)
        val started = boolCommand(CMD_PRINT_START, byteArrayOf(0, copies.toByte(), 0, 0, 0, 0, 0), CMD_PRINT_START + 1)
        if (!started) {
            throw BleException("Printer refused to start (lid open / no labels?)")
        }
        try {
            boolCommand(CMD_PAGE_START, byteArrayOf(1), CMD_PAGE_START + 1)
            boolCommand(
                CMD_SET_PAGE_SIZE,
                byteArrayOf(
                    (rows shr 8).toByte(),
                    rows.toByte(),
                    (cols shr 8).toByte(),
                    cols.toByte(),
                    (copies shr 8).toByte(),
                    copies.toByte()
                ),
                CMD_SET_PAGE_SIZE + 1
            )

            sendImage(image)

            withTimeout(10_000.milliseconds) {
                while (!boolCommand(CMD_PAGE_END, byteArrayOf(1), CMD_PAGE_END + 1)) delay(50.milliseconds)
            }
            withTimeout(30_000.milliseconds) {
                while (true) {
                    val s = transceive(CMD_PRINT_STATUS, byteArrayOf(1), CMD_PRINT_STATUS + 0x10)
                    val page = if (s.size >= 2) {
                        ((s[0].toInt() and 0xFF) shl 8) or (s[1].toInt() and 0xFF)
                    } else {
                        0
                    }
                    if (page >= copies) {
                        break
                    }
                    delay(200.milliseconds)
                }
            }
        } finally {
            runCatching { boolCommand(CMD_PRINT_END, byteArrayOf(1), CMD_PRINT_END + 1) }
        }
    }

    private suspend fun sendImage(image: LabelImage) {
        val w = image.width
        val bytesPerRow = w / 8
        val rows = Array(image.height) { y ->
            val row = ByteArray(bytesPerRow)
            for (x in 0 until w) {
                val c = image.argb[y * w + x]
                val alpha = (c ushr 24) and 0xFF
                val red = (c shr 16) and 0xFF
                val green = (c shr 8) and 0xFF
                val blue = c and 0xFF
                val lum = (red * 299 + green * 587 + blue * 114) / 1000
                if (alpha > 127 && lum < 128) {
                    row[x / 8] = (row[x / 8].toInt() or (0x80 ushr (x % 8))).toByte()
                }
            }
            row
        }

        var y = 0
        while (y < rows.size) {
            var repeat = 1
            while (y + repeat < rows.size && repeat < 255 && rows[y + repeat].contentEquals(rows[y])) repeat++
            val data = ByteArray(6 + bytesPerRow)
            data[0] = (y shr 8).toByte()
            data[1] = y.toByte()
            data[5] = repeat.toByte()
            rows[y].copyInto(data, 6)
            send(CMD_BITMAP_ROW, data)
            delay(PACKET_INTERVAL_MS.milliseconds)
            y += repeat
        }
    }

    companion object {
        private const val TAG = "Niimbot"
        val SERVICE: Uuid = Uuid.parse("e7810a71-73ae-499d-8c15-faa9aef0c3f2")
        val CHARACTERISTIC: Uuid = Uuid.parse("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f")

        const val MAX_IMAGE_PX = 576
        private const val PACKET_INTERVAL_MS = 10L

        private const val CMD_PRINT_START = 0x01
        private const val CMD_PAGE_START = 0x03
        private const val CMD_SET_PAGE_SIZE = 0x13
        private const val CMD_SET_DENSITY = 0x21
        private const val CMD_SET_LABEL_TYPE = 0x23
        private const val CMD_BITMAP_ROW = 0x85
        private const val CMD_PRINT_STATUS = 0xA3
        private const val CMD_CONNECT = 0xC1
        private const val CMD_PAGE_END = 0xE3
        private const val CMD_PRINT_END = 0xF3

        fun isPrinterName(name: String) = name.startsWith("B1", ignoreCase = true)
    }
}

private fun ByteArray.hex() = joinToString(" ") { "%02X".sprintf(it) }
