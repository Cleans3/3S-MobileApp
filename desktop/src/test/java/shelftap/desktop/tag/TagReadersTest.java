package shelftap.desktop.tag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TagReadersTest {
    @Test
    void sampleTagsResourceLoadsAll24DevCatalogCopies() {
        List<SimulatedTagReader.SampleTag> tags = SimulatedTagReader.loadSampleTags();
        assertEquals(24, tags.size());
        assertEquals("00000000000104E0", tags.get(0).tagId());
        assertEquals("SHELF-0001", tags.get(0).barcode());
        assertEquals("Truyện Kiều", tags.get(0).title());
        assertEquals("00000000000B04E0", tags.get(10).tagId());
        assertEquals("WITHDRAWN", tags.get(10).status());
        assertEquals("00000000001804E0", tags.get(23).tagId());
        for (SimulatedTagReader.SampleTag tag : tags) {
            assertTrue(SimulatedTagReader.isValidTagId(tag.tagId()), tag.tagId());
        }
    }

    @Test
    void tagValidationRequiresFourteenOrSixteenUppercaseHexChars() {
        assertTrue(SimulatedTagReader.isValidTagId("00000000000104E0"));
        assertTrue(SimulatedTagReader.isValidTagId("ABCDEF0123456789"));
        assertTrue(SimulatedTagReader.isValidTagId("04A1B2C3D4E5F6"));
        assertTrue(SimulatedTagReader.isValidTagId("1D0401501A2B3C"));
        assertFalse(SimulatedTagReader.isValidTagId("00000000000104e0"));
        assertFalse(SimulatedTagReader.isValidTagId("1d0401501a2b3c"));
        assertFalse(SimulatedTagReader.isValidTagId("1D0401501A2B3"));
        assertFalse(SimulatedTagReader.isValidTagId("00000000000104E"));
        assertFalse(SimulatedTagReader.isValidTagId("00000000000104E00"));
        assertFalse(SimulatedTagReader.isValidTagId("00000000000104G0"));
        assertFalse(SimulatedTagReader.isValidTagId(null));
    }

    @Test
    void pcscFormatsUidWithoutReversingBytes() {
        assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xCA, 0x00, 0x00, 0x00}, PcscTagReader.GET_UID_APDU);
        byte[] uid = {0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x04, (byte) 0xE0};
        assertEquals("00000000000104E0", PcscTagReader.formatUid(uid));
        byte[] nxp7 = {0x04, (byte) 0xA1, (byte) 0xB2, (byte) 0xC3, (byte) 0xD4, (byte) 0xE5, (byte) 0xF6};
        assertEquals("04A1B2C3D4E5F6", PcscTagReader.formatUid(nxp7));
        byte[] fudan7 = {0x1D, 0x04, 0x01, 0x50, 0x1A, 0x2B, 0x3C};
        assertEquals("1D0401501A2B3C", PcscTagReader.formatUid(fudan7));
        assertThrows(IllegalStateException.class, () -> PcscTagReader.formatUid(new byte[4]));
        assertThrows(IllegalStateException.class, () -> PcscTagReader.formatUid(new byte[6]));
        assertThrows(IllegalStateException.class, () -> PcscTagReader.formatUid(new byte[9]));
    }

    @Test
    void factorySelectsSimByDefaultAndSupportsPcsc() {
        assertTrue(TagReaders.create() instanceof SimulatedTagReader);
        assertTrue(TagReaders.create("sim", null) instanceof SimulatedTagReader);
        assertTrue(TagReaders.create("pcsc", null) instanceof PcscTagReader);
        assertThrows(IllegalArgumentException.class, () -> TagReaders.create("invalid", null));
    }
}
