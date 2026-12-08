package shelftap.desktop.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class UiTest {
    @Test
    void parsesAmountsTypedWithSeparators() {
        assertEquals(100_000L, Ui.parseVnd("100000"));
        assertEquals(100_000L, Ui.parseVnd("100.000"));
        assertEquals(1_500_000L, Ui.parseVnd(" 1 500 000 đ "));
        assertNull(Ui.parseVnd(""));
        assertNull(Ui.parseVnd("abc"));
        assertNull(Ui.parseVnd("-5"));
        assertNull(Ui.parseVnd(null));
    }
}
