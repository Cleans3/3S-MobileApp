package shelftap.android.probe

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class CccdProbeTest {
    @Test
    fun unwrapsShortAndLongFormTag77() {
        val body = ByteArray(300) { it.toByte() }
        assertArrayEquals(body.copyOf(5), CccdProbe.unwrapTag77(byteArrayOf(0x77, 5) + body.copyOf(5)))
        assertArrayEquals(body, CccdProbe.unwrapTag77(byteArrayOf(0x77, 0x82.toByte(), 0x01, 0x2C) + body))
    }
}
