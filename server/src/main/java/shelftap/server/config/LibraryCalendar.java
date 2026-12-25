package shelftap.server.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/** The library's calendar date (membership fees, due dates). The global clock stays UTC; only "today" uses the library zone. */
@Component
public class LibraryCalendar {
    private final Clock clock;
    private final ZoneId zone;

    @Autowired
    LibraryCalendar(Clock clock, ShelfTapProperties props) {
        this(clock, props.libraryZone());
    }

    public LibraryCalendar(Clock clock, ZoneId zone) {
        this.clock = clock;
        this.zone = zone;
    }

    public LocalDate today() {
        return LocalDate.now(clock.withZone(zone));
    }

    public LocalDate dateOf(java.time.Instant instant) {
        return LocalDate.ofInstant(instant, zone);
    }
}
