package shelftap.desktop.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The fake server's step-up window: the dangerous staff routes want a password entry from the last 5 minutes. */
class FakeStepUpTest {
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

    private Ticking clock;
    private FakeLibraryApi api;

    @BeforeEach
    void setUp() {
        clock = new Ticking();
        api = new FakeLibraryApi(clock);
        api.login(FakeLibraryApi.ADMIN_USERNAME, FakeLibraryApi.ADMIN_PASSWORD);
    }

    @Test
    void freshLoginNeedsNoPrompt() {
        api.setStepUpPrompt(err -> {
            throw new AssertionError("no prompt expected");
        });
        clock.advance(FakeLibraryApi.STEP_UP_WINDOW.minusSeconds(1));
        assertEquals("a.b.c", api.createStaff("a.b.c", "x@x.test", "a-long-enough-password", "LIBRARIAN").username());
    }

    @Test
    void afterTheWindowItAsksOnceThenTheNextCallsAreFreeAgain() {
        List<String> asked = new ArrayList<>();
        api.setStepUpPrompt(err -> {
            asked.add(String.valueOf(err));
            return Optional.of(FakeLibraryApi.ADMIN_PASSWORD);
        });
        clock.advance(FakeLibraryApi.STEP_UP_WINDOW.plusSeconds(1));

        api.createStaff("a.b.c", "x@x.test", "a-long-enough-password", "LIBRARIAN");
        api.createStaff("d.e.f", "d.e.f@x.test", "a-long-enough-password", "LIBRARIAN");

        assertEquals(List.of("null"), asked, "the second call is inside the fresh window");
    }

    @Test
    void aCancelledPromptOrNoPromptIsStepUpRequired() {
        clock.advance(FakeLibraryApi.STEP_UP_WINDOW.plusSeconds(1));
        assertEquals("STEP_UP_REQUIRED", assertThrows(ApiException.class,
                () -> api.createStaff("a.b.c", "x@x.test", "a-long-enough-password", "LIBRARIAN")).code());

        api.setStepUpPrompt(err -> Optional.empty());
        assertEquals("STEP_UP_REQUIRED", assertThrows(ApiException.class,
                () -> api.cashTopup(api.searchMembers("An").get(0).memberId(), 50_000)).code());
    }

    @Test
    void aWrongPasswordIsAskedAgainWithTheMessage() {
        List<String> errors = new ArrayList<>();
        api.setStepUpPrompt(err -> {
            errors.add(err);
            return Optional.of(errors.size() == 1 ? "wrong-password-value" : FakeLibraryApi.ADMIN_PASSWORD);
        });
        clock.advance(FakeLibraryApi.STEP_UP_WINDOW.plusSeconds(1));

        api.createStaff("a.b.c", "x@x.test", "a-long-enough-password", "LIBRARIAN");

        assertEquals(2, errors.size());
        assertTrue(errors.get(1).equals(ApiException.messageFor("INVALID_CREDENTIALS")));
    }

    @Test
    void reauthRefreshesTheWindowAndChecksThePassword() {
        clock.advance(FakeLibraryApi.STEP_UP_WINDOW.plusSeconds(1));
        assertEquals("INVALID_CREDENTIALS", assertThrows(ApiException.class, () -> api.reauth("nope")).code());

        api.reauth(FakeLibraryApi.ADMIN_PASSWORD);

        assertEquals("a.b.c", api.createStaff("a.b.c", "x@x.test", "a-long-enough-password", "LIBRARIAN").username());
    }
}
