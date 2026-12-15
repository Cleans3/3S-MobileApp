package shelftap.server.dev;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Profile dev opens simulated money and seeds accounts: say so in the log of every start, so nobody runs it by accident. */
@Component
@Profile("dev")
class DevProfileWarning {
    static final String MESSAGE = "PROFILE dev IS ACTIVE: simulated top-ups can be confirmed by their owner (POST /api/dev/topups/{id}/confirm), "
            + "and dev accounts and a demo catalog are seeded. Fine for a demo; set SHELFTAP_PROFILE=prod for real use.";

    private static final Logger log = LoggerFactory.getLogger(DevProfileWarning.class);

    @PostConstruct
    void warn() {
        log.warn(MESSAGE);
    }
}
