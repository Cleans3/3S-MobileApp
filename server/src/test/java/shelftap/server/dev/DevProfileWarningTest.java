package shelftap.server.dev;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DevProfileWarningTest {
    @Test
    void startingInProfileDevLogsAWarn() {
        Logger logger = (Logger) LoggerFactory.getLogger(DevProfileWarning.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new DevProfileWarning().warn();
        } finally {
            logger.detachAppender(appender);
        }
        assertEquals(1, appender.list.size());
        assertEquals(Level.WARN, appender.list.get(0).getLevel());
        assertTrue(appender.list.get(0).getFormattedMessage().contains("PROFILE dev IS ACTIVE"));
    }

    @Test
    void theWarningBeanIsOnlyRegisteredInProfileDev() {
        org.springframework.context.annotation.Profile profile = DevProfileWarning.class.getAnnotation(org.springframework.context.annotation.Profile.class);
        assertEquals("dev", profile.value()[0]);
    }
}
