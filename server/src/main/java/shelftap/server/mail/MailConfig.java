package shelftap.server.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import shelftap.server.config.ShelfTapProperties;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class MailConfig {
    private static final Logger log = LoggerFactory.getLogger(MailConfig.class);
    static final String GMAIL_SMTP_HOST = "smtp.gmail.com";
    static final int GMAIL_SMTP_PORT = 587;

    @Bean
    Mailer mailer(ShelfTapProperties props, JsonMapper mapper, Environment env) {
        ShelfTapProperties.Mail mail = props.mail();
        boolean hasUser = !mail.smtpUser().isBlank();
        boolean hasPassword = !mail.smtpPassword().isBlank();
        if (hasUser && hasPassword) {
            return new SmtpMailer(GMAIL_SMTP_HOST, GMAIL_SMTP_PORT, mail.smtpUser(), mail.smtpPassword());
        }
        if (hasUser || hasPassword) {
            log.warn("SMTP mail is only partly configured: set both SHELFTAP_SMTP_USER and SHELFTAP_SMTP_PASSWORD; falling back");
        }
        if (!mail.resendApiKey().isBlank()) {
            return new ResendMailer("https://api.resend.com/emails", mail.resendApiKey(), mail.from(), mapper);
        }
        return new LogMailer(env.acceptsProfiles(Profiles.of("dev")));
    }
}
