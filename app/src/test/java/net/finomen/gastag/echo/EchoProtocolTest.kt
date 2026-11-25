package net.finomen.gastag.echo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoProtocolTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun parsesDocExample() {
        val m = EchoProtocol.parseMeasure(bytes(0x01, 0x03, 0x00, 0x00, 0x41, 0x2C, 0x08, 0x42, 0xB8, 0x0B))
        assertEquals(0, m.flags)
        assertEquals(20.92, m.o2!!, 1e-9)
        assertEquals(30.00, m.he!!, 1e-9)
    }

    @Test
    fun parsesSignedTemperatureCoAndSkipsUnknown() {
        // tag 4 int16 = -25 (-2.5 °C), tag 12 u16 = 123 (12.3 ppm), unknown tag 63 len 3
        val m = EchoProtocol.parseMeasure(bytes(1, 3, 0x44, 0xE7, 0xFF, 0x4C, 0x7B, 0x00, 0xBF, 1, 2, 3))
        assertEquals(-2.5, m.gasTemperature!!, 1e-9)
        assertEquals(12.3, m.co!!, 1e-9)
    }

    @Test
    fun framesWithCrcAndEscaping() {
        val f = EchoProtocol.frame(0x02, byteArrayOf(1, 0) + "Divesoft Application".toByteArray())
        assertEquals(0x7E.toByte(), f.first())
        assertEquals(0x7E.toByte(), f.last())
        assertTrue(f.drop(1).dropLast(1).none { it == 0x7E.toByte() })
        // CRC-16/X-25 check value for "123456789" is 0x906E
        assertEquals(0x906E, EchoProtocol.crcX25("123456789".toByteArray()))
    }
}
