package net.finomen.gastag.echo

import java.io.ByteArrayOutputStream
import java.util.UUID

data class EchoMeasurement(
    val flags: Int? = null,
    val o2: Double? = null,
    val he: Double? = null,
    val co: Double? = null,
    val gasTemperature: Double? = null,
    val cylinderTemperature: Double? = null,
    val calibrating: Boolean = false
) {
    val inaccurateHelium: Boolean get() = (flags ?: 0) and FLAG_INACCURATE_HE != 0
    val temperature: Double? get() = gasTemperature ?: cylinderTemperature

    fun flagNames(): List<String> {
        val f = flags ?: return emptyList()
        return FLAG_NAMES.filterIndexed { bit, _ -> f and (1 shl bit) != 0 }
    }

    /** Overlays the items present in [next] on top of this record. */
    fun merge(next: EchoMeasurement) = EchoMeasurement(
        flags = next.flags ?: flags,
        o2 = next.o2 ?: o2,
        he = next.he ?: he,
        co = next.co ?: co,
        gasTemperature = next.gasTemperature ?: gasTemperature,
        cylinderTemperature = next.cylinderTemperature ?: cylinderTemperature,
        calibrating = next.calibrating
    )

    companion object {
        const val FLAG_INACCURATE_HE = 1 shl 3
        val FLAG_NAMES = listOf(
            "Low temperature",
            "High temperature",
            "Overrange",
            "Inaccurate He",
            "Sensor 1 alarm",
            "Sensor 2 alarm",
            "Sensor 1 heating",
            "Sensor 2 heating"
        )
    }
}

object EchoProtocol {
    val ECHO_SERVICE: UUID = UUID.fromString("0bcb0004-0be0-4c5a-8f2b-ccb9e8cdbb1f")
    val MEASURE_DATA: UUID = UUID.fromString("0bcb0005-0be0-4c5a-8f2b-ccb9e8cdbb1f")
    val FCEF_SERVICE: UUID = UUID.fromString("0000fcef-0000-1000-8000-00805f9b34fb")
    val FCEF_TX: UUID = UUID.fromString("00000002-0000-1000-8000-00805f9b34fb")
    val FCEF_RX: UUID = UUID.fromString("00000003-0000-1000-8000-00805f9b34fb")
    val NUS_SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    val NUS_TX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
    val NUS_RX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")

    val NAME_REGEX = Regex("^ECHO \\d{6,8}$")

    const val MSG_CONNECT = 0x02

    fun parseMeasure(b: ByteArray): EchoMeasurement {
        if (b.size < 2) {
            return EchoMeasurement()
        }
        val count = b[1].toInt() and 0xFF
        var i = 2
        var flags: Int? = null
        var o2: Double? = null
        var he: Double? = null
        var co: Double? = null
        var gasT: Double? = null
        var cylT: Double? = null
        var calibrating = false
        var gas1Type = 0
        var gas1: Double? = null
        var gas2Type = 0
        var gas2: Double? = null

        repeat(count) {
            if (i >= b.size) {
                return@repeat
            }
            val header = b[i].toInt() and 0xFF
            val tag = header and 0x3F
            val len = (header shr 6) + 1
            if (i + 1 + len > b.size) {
                i = b.size
                return@repeat
            }
            var raw = 0L
            for (k in 0 until len) raw = raw or ((b[i + 1 + k].toLong() and 0xFF) shl (8 * k))
            val signed = signExtend(raw, len)
            i += 1 + len

            when (tag) {
                0 -> flags = raw.toInt()
                1 -> o2 = signed * 0.01
                2 -> he = signed * 0.01
                4 -> gasT = signed * 0.1
                6 -> cylT = signed * 0.1
                10, 11 -> calibrating = true
                12 -> co = raw * 0.1
                13 -> gas1Type = raw.toInt()
                14 -> gas1 = raw * 0.1
                15 -> gas2Type = raw.toInt()
                16 -> gas2 = raw * 0.1
            }
        }
        if (co == null) {
            co = when {
                gas1Type == 1 -> gas1
                gas2Type == 1 -> gas2
                else -> null
            }
        }
        return EchoMeasurement(flags, o2, he, co, gasT, cylT, calibrating)
    }

    private fun signExtend(v: Long, len: Int): Long {
        val bits = len * 8
        val sign = 1L shl (bits - 1)
        return if (v and sign != 0L) {
            v - (1L shl bits)
        } else {
            v
        }
    }

    fun crcX25(data: ByteArray, len: Int = data.size): Int {
        var crc = 0xFFFF
        for (j in 0 until len) {
            crc = crc xor (data[j].toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 1 != 0) {
                    (crc ushr 1) xor 0x8408
                } else {
                    crc ushr 1
                }
            }
        }
        return crc xor 0xFFFF
    }

    fun frame(msgType: Int, payload: ByteArray = ByteArray(0), requestId: Int = 0, seq: Int = 0): ByteArray {
        val p = ByteArray(6 + payload.size + 2)
        p[0] = (((seq and 0xF) shl 4) or (requestId and 0xF)).toByte()
        p[1] = (0x80 or 0x40).toByte()
        p[2] = (msgType and 0xFF).toByte()
        p[3] = ((msgType shr 8) and 0xFF).toByte()
        p[4] = (payload.size and 0xFF).toByte()
        p[5] = ((payload.size shr 8) and 0xFF).toByte()
        payload.copyInto(p, 6)
        val crc = crcX25(p, 6 + payload.size)
        p[6 + payload.size] = (crc and 0xFF).toByte()
        p[7 + payload.size] = ((crc shr 8) and 0xFF).toByte()

        val out = ByteArrayOutputStream()
        out.write(0x7E)
        for (byte in p) {
            val c = byte.toInt() and 0xFF
            if (c == 0x7E || c == 0x7D) {
                out.write(0x7D)
                out.write(c xor 0x20)
            } else {
                out.write(c)
            }
        }
        out.write(0x7E)
        return out.toByteArray()
    }

    fun connectMessage(requestId: Int): ByteArray =
        frame(MSG_CONNECT, byteArrayOf(1, 0) + "Divesoft Application".toByteArray(Charsets.US_ASCII), requestId)
}
