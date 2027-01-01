package shelftap.desktop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AppModeTest {
    @Test
    void kioskIsTheDefaultAndDeskIsAccepted() {
        assertEquals(App.Mode.KIOSK, App.Mode.parse(null));
        assertEquals(App.Mode.KIOSK, App.Mode.parse("  "));
        assertEquals(App.Mode.KIOSK, App.Mode.parse("kiosk"));
        assertEquals(App.Mode.DESK, App.Mode.parse("Desk"));
        assertEquals(App.Mode.GATE, App.Mode.parse("gate"));
        assertThrows(IllegalArgumentException.class, () -> App.Mode.parse("atm"));
    }
}
