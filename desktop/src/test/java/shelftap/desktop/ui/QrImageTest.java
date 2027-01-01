package shelftap.desktop.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QrImageTest {
    private static final String PAYLOAD = "SHELFTAP-TOPUP|5f0c8a2e-1b7d-4c55-9a3e-0d6f2b1c7e90|100000";

    @Test
    void encodesTheTopupPayloadAsASquareQrWithFinderPatterns() {
        boolean[][] m = QrImage.modules(PAYLOAD);
        int n = m.length;
        assertTrue(n >= 21, "smallest QR is 21 modules");
        assertEquals((n - 17) % 4, 0, "QR sizes are 17 + 4 * version");
        for (boolean[] row : m) {
            assertEquals(n, row.length);
        }
        // Finder pattern: a dark 7x7 ring at three corners with a dark 3x3 centre.
        for (int[] corner : new int[][]{{0, 0}, {0, n - 7}, {n - 7, 0}}) {
            for (int i = 0; i < 7; i++) {
                assertTrue(m[corner[0]][corner[1] + i] && m[corner[0] + 6][corner[1] + i], "top/bottom ring");
                assertTrue(m[corner[0] + i][corner[1]] && m[corner[0] + i][corner[1] + 6], "left/right ring");
            }
            assertTrue(m[corner[0] + 3][corner[1] + 3], "centre");
            assertTrue(!m[corner[0] + 1][corner[1] + 1], "inner light ring");
        }
    }

    @Test
    void sameTextGivesSameCodeAndDifferentTextDoesNot() {
        assertTrue(java.util.Arrays.deepEquals(QrImage.modules(PAYLOAD), QrImage.modules(PAYLOAD)));
        assertTrue(!java.util.Arrays.deepEquals(QrImage.modules(PAYLOAD), QrImage.modules(PAYLOAD + "1")));
    }

    @Test
    void emptyTextIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> QrImage.modules(""));
        assertThrows(IllegalArgumentException.class, () -> QrImage.modules(null));
    }
}
