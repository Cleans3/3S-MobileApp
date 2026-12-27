package shelftap.server.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Used while both SMTP settings and RESEND_API_KEY are blank. Logs recipient and subject; the body (codes, initial passwords) only when profile dev is
 * active, so a demo can read a code from the server log. That is a demo-only weakness (security/README.md): never run it in production.
 */
public class LogMailer implements Mailer {
    private static final Logger log = LoggerFactory.getLogger(LogMailer.class);
    private final boolean logBody;

    public LogMailer(boolean logBody) {
        this.logBody = logBody;
    }

    @Override
    public boolean send(String to, String subject, String text, String html) {
        log.info("mail not sent (no SMTP settings and no RESEND_API_KEY): to={} subject={}", to, subject);
        if (logBody) {
            log.info("mail body (dev profile only):\n{}", text);
        }
        return true;
    }
}
