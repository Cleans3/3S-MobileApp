package shelftap.server.mail;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;
import shelftap.server.config.ShelfTapProperties;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailConfigTest {
    private static final String KEY_32 = Base64.getEncoder().encodeToString(new byte[32]);
    private final MailConfig config = new MailConfig();
    private final JsonMapper mapper = JsonMapper.builder().build();

    private ShelfTapProperties props(ShelfTapProperties.Mail mail) {
        return new ShelfTapProperties(
                new ShelfTapProperties.Jwt(KEY_32, Duration.ofMinutes(15), Duration.ofDays(30), Duration.ofDays(90), "shelftap", "shelftap-api"),
                new ShelfTapProperties.Master(KEY_32),
                new ShelfTapProperties.Gate(KEY_32),
                new ShelfTapProperties.Pii(KEY_32),
                new ShelfTapProperties.Loan(14, 5, 1, 1000, Duration.ofDays(3), Duration.ofDays(2), 5, 150000, 30, Duration.ofDays(30)),
                new ShelfTapProperties.Auth(5, Duration.ofMinutes(15), 5, Duration.ofMinutes(15), Duration.ofHours(12), Duration.ofHours(24), Duration.ofMinutes(5), 50, Duration.ofDays(90), Duration.ofDays(10)),
                new ShelfTapProperties.RateLimit(20, Duration.ofMinutes(1), 120, 300, 120),
                new ShelfTapProperties.Privacy(Duration.ofDays(365), Duration.ofDays(365)),
                new ShelfTapProperties.RequestLog(Duration.ofDays(30)),
                new ShelfTapProperties.Cccd("classpath:cccd/csca/*.pem"),
                new ShelfTapProperties.Fees(100000, Map.of()),
                new ShelfTapProperties.Wallet(5000000),
                mail,
                "",
                "",
                ZoneId.of("Asia/Ho_Chi_Minh"),
                org.springframework.util.unit.DataSize.ofKilobytes(16));
    }

    @Test
    void bothSmtpValuesSelectSmtpMailerOverResend() {
        ShelfTapProperties.Mail mail = new ShelfTapProperties.Mail("re_key", "ShelfTap <onboarding@resend.dev>", "lib@gmail.com", "abcd efgh ijkl mnop");
        Mailer mailer = config.mailer(props(mail), mapper, new MockEnvironment());
        SmtpMailer smtp = assertInstanceOf(SmtpMailer.class, mailer);
        assertEquals("smtp.gmail.com", smtp.sender.getHost());
        assertEquals(587, smtp.sender.getPort());
        assertEquals("lib@gmail.com", smtp.sender.getUsername());
        assertEquals("abcdefghijklmnop", smtp.sender.getPassword());
    }

    @Test
    void onlyOneSmtpValueWarnsWithoutLeakingAndFallsThrough() {
        Logger logger = (Logger) LoggerFactory.getLogger(MailConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            Mailer onlyUserWithResend = config.mailer(props(new ShelfTapProperties.Mail("re_key", "", "secret-user@gmail.com", "")), mapper, new MockEnvironment());
            assertInstanceOf(ResendMailer.class, onlyUserWithResend);

            Mailer onlyPasswordNoResend = config.mailer(props(new ShelfTapProperties.Mail("", "", "", "secret pw value")), mapper, new MockEnvironment());
            assertInstanceOf(LogMailer.class, onlyPasswordNoResend);

            assertEquals(2, appender.list.size());
            for (ILoggingEvent event : appender.list) {
                String msg = event.getFormattedMessage();
                assertFalse(msg.contains("secret-user@gmail.com"), "warning leaked smtp user: " + msg);
                assertFalse(msg.contains("secretpwvalue"), "warning leaked smtp password: " + msg);
                assertFalse(msg.contains("secret pw value"), "warning leaked raw smtp password: " + msg);
                assertFalse(msg.contains("re_key"), "warning leaked resend key: " + msg);
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void resendKeyWithoutSmtpSelectsResendAndEmptySelectsLogMailer() {
        assertInstanceOf(ResendMailer.class, config.mailer(props(new ShelfTapProperties.Mail("re_key", "", "", "")), mapper, new MockEnvironment()));
        assertInstanceOf(LogMailer.class, config.mailer(props(new ShelfTapProperties.Mail("", "", "", "")), mapper, new MockEnvironment()));
    }

    @Test
    void mailRecordStripsPasswordWhitespaceAndRedactsSecretsInToString() {
        ShelfTapProperties.Mail mail = new ShelfTapProperties.Mail("re_super_secret", "", " lib@gmail.com ", " abcd efgh\tijkl\nmnop ");
        assertEquals("lib@gmail.com", mail.smtpUser());
        assertEquals("abcdefghijklmnop", mail.smtpPassword());
        String s = mail.toString();
        assertFalse(s.contains("abcdefghijklmnop"), "toString leaked stripped password: " + s);
        assertFalse(s.contains("abcd"), "toString leaked password fragment: " + s);
        assertFalse(s.contains("re_super_secret"), "toString leaked resend key: " + s);
        assertFalse(s.contains("lib@gmail.com"), "toString leaked smtp user: " + s);
        assertTrue(s.contains("ShelfTap <onboarding@resend.dev>"), "expected default from in toString: " + s);
    }
}
