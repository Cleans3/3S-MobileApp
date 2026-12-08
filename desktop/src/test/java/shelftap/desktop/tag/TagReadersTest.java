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
    void tagValidationRequiresSixteenUppercaseHexChars() {
        assertTrue(SimulatedTagReader.isValidTagId("00000000000104E0"));
        assertTrue(SimulatedTagReader.isValidTagId("ABCDEF0123456789"));
        assertFalse(SimulatedTagReader.isValidTagId("00000000000104e0"));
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
        assertThrows(IllegalStateException.class, () -> PcscTagReader.formatUid(new byte[4]));
    }

    @Test
    void factorySelectsSimByDefaultAndSupportsPcsc() {
        assertTrue(TagReaders.create() instanceof SimulatedTagReader);
        assertTrue(TagReaders.create("sim", null) instanceof SimulatedTagReader);
        assertTrue(TagReaders.create("pcsc", null) instanceof PcscTagReader);
        assertThrows(IllegalArgumentException.class, () -> TagReaders.create("invalid", null));
    }
}
