package shelftap.android.nfc

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

class TagIdTest {
    @Test
    fun formatsEightBytesAsSixteenUpperHexWithoutReversingThem() {
        val id = byteArrayOf(0xE0.toByte(), 0x04, 0x01, 0x50, 0x1A, 0x2B, 0x3C, 0x4D)
        assertEquals("E004015" + "01A2B3C4D", TagId.format(id))
        assertEquals(16, TagId.format(id)!!.length)
    }

    @Test
    fun keepsLeadingZerosAndUppercasesLetters() {
        assertEquals("000000000000ABCD", TagId.format(byteArrayOf(0, 0, 0, 0, 0, 0, 0xAB.toByte(), 0xCD.toByte())))
    }

    @Test
    fun formatsSevenByteNtagForAnyManufacturerWithoutReversingThem() {
        val nxp = byteArrayOf(0x04, 0x1A, 0x2B, 0x3C, 0x4D, 0x5E, 0x6F)
        assertEquals("041A2B3C4D5E6F", TagId.format(nxp))
        assertEquals(14, TagId.format(nxp)!!.length)

        val fudan = byteArrayOf(0x1D, 0x04, 0x01, 0x50, 0x1A, 0x2B, 0x3C)
        assertEquals("1D0401501A2B3C", TagId.format(fudan))
        assertEquals(14, TagId.format(fudan)!!.length)
    }

    @Test
    fun rejectsAnythingThatIsNotASevenOrEightByteUid() {
        assertNull(TagId.format(ByteArray(0)))
        assertNull(TagId.format(ByteArray(4)))
        assertNull(TagId.format(ByteArray(6)))
        assertNull(TagId.format(ByteArray(9)))
    }

    @Test
    fun bookTagIdAcceptsNfcV8AndPlainNfcA7AndRejectsIsoDep() {
        val uid8 = byteArrayOf(0xE0.toByte(), 0x04, 0x01, 0x50, 0x1A, 0x2B, 0x3C, 0x4D)
        val uid7Fudan = byteArrayOf(0x1D, 0x04, 0x01, 0x50, 0x1A, 0x2B, 0x3C)
        val uid7Nxp = byteArrayOf(0x04, 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())

        assertEquals("E00401501A2B3C4D", TagReader.bookTagId(hasNfcV = true, hasNfcA = false, hasIsoDep = false, id = uid8))
        assertEquals("1D0401501A2B3C", TagReader.bookTagId(hasNfcV = false, hasNfcA = true, hasIsoDep = false, id = uid7Fudan))
        assertEquals("04AABBCCDDEEFF", TagReader.bookTagId(hasNfcV = false, hasNfcA = true, hasIsoDep = false, id = uid7Nxp))

        // Member library card (IsoDep over NFC-A) must be rejected on the book screen.
        assertNull(TagReader.bookTagId(hasNfcV = false, hasNfcA = true, hasIsoDep = true, id = uid7Nxp))
        assertNull(TagReader.bookTagId(hasNfcV = false, hasNfcA = true, hasIsoDep = false, id = uid8))
        assertNull(TagReader.bookTagId(hasNfcV = false, hasNfcA = true, hasIsoDep = false, id = ByteArray(4)))
        assertNull(TagReader.bookTagId(hasNfcV = true, hasNfcA = false, hasIsoDep = false, id = uid7Fudan))
        assertNull(TagReader.bookTagId(hasNfcV = false, hasNfcA = false, hasIsoDep = false, id = uid7Fudan))
    }
}
