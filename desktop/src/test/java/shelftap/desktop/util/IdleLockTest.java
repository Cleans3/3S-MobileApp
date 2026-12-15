package shelftap.desktop.util;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdleLockTest {
    private static final class Ticking extends Clock {
        private Instant now = Instant.parse("2026-12-15T08:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void expiresExactlyAtTheTimeoutAndInputRestartsTheCountdown() {
        Ticking clock = new Ticking();
        IdleLock lock = new IdleLock(Duration.ofMinutes(15), clock);
        assertFalse(lock.expired());

        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        assertFalse(lock.expired());
        lock.touch();
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        assertFalse(lock.expired(), "the touch restarted the 15 minutes");

        clock.advance(Duration.ofSeconds(1));
        assertTrue(lock.expired());
        clock.advance(Duration.ofHours(1));
        assertTrue(lock.expired(), "stays expired until touched");
        lock.touch();
        assertFalse(lock.expired());
    }

    @Test
    void theSettingDefaultsToFifteenMinutesAndRejectsNonsenseInsteadOfSwitchingOff() {
        assertEquals(Duration.ofMinutes(15), IdleLock.parseMinutes(null));
        assertEquals(Duration.ofMinutes(15), IdleLock.parseMinutes("  "));
        assertEquals(Duration.ofMinutes(5), IdleLock.parseMinutes(" 5 "));
        assertEquals(Duration.ofMinutes(240), IdleLock.parseMinutes("240"));
        for (String bad : new String[] {"0", "-3", "241", "abc", "1.5"}) {
            assertThrows(IllegalArgumentException.class, () -> IdleLock.parseMinutes(bad), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> new IdleLock(Duration.ZERO, Clock.systemUTC()));
    }
}
