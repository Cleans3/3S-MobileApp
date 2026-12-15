package shelftap.desktop.util;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * The timer logic of the desk's idle lock (S13): the window locks after {@link #timeout()} without input and asks for the
 * password again. Pure logic on a {@link Clock}; the UI feeds it with {@link #touch()} on every input event and polls
 * {@link #expired()}. The lock is a screen guard, the server session is not touched.
 */
public final class IdleLock {
    public static final int DEFAULT_MINUTES = 15;
    public static final int MAX_MINUTES = 240;

    private final Duration timeout;
    private final Clock clock;
    private volatile Instant lastInput;

    public IdleLock(Duration timeout, Clock clock) {
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("idle timeout must be positive");
        }
        this.timeout = timeout;
        this.clock = clock;
        this.lastInput = clock.instant();
    }

    public Duration timeout() {
        return timeout;
    }

    /** Input happened now: restarts the countdown. */
    public void touch() {
        lastInput = clock.instant();
    }

    /** True once {@link #timeout()} passed since the last {@link #touch()} (or the construction). */
    public boolean expired() {
        return !clock.instant().isBefore(lastInput.plus(timeout));
    }

    /**
     * The configured timeout: {@code shelftap.desk.idle.minutes} / {@code SHELFTAP_DESK_IDLE_MINUTES}, 1 to
     * {@value #MAX_MINUTES} minutes, default {@value #DEFAULT_MINUTES}. There is no "off": an unreadable value stops the
     * start-up instead of quietly leaving an unlocked desk.
     */
    public static Duration configured() {
        String v = System.getProperty("shelftap.desk.idle.minutes");
        if (v == null || v.isBlank()) {
            v = System.getenv("SHELFTAP_DESK_IDLE_MINUTES");
        }
        return parseMinutes(v);
    }

    public static Duration parseMinutes(String value) {
        if (value == null || value.isBlank()) {
            return Duration.ofMinutes(DEFAULT_MINUTES);
        }
        try {
            int minutes = Integer.parseInt(value.trim());
            if (minutes >= 1 && minutes <= MAX_MINUTES) {
                return Duration.ofMinutes(minutes);
            }
        } catch (NumberFormatException ignored) {
            // falls through to the message below
        }
        throw new IllegalArgumentException("shelftap.desk.idle.minutes phải là số phút từ 1 đến " + MAX_MINUTES
                + ", không phải: " + value);
    }
}
