package shelftap.server.mail;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import shelftap.server.config.ShelfTapProperties;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class MailConfig {
    @Bean
    Mailer mailer(ShelfTapProperties props, JsonMapper mapper, Environment env) {
        ShelfTapProperties.Mail mail = props.mail();
        if (mail.resendApiKey().isBlank()) {
            return new LogMailer(env.acceptsProfiles(Profiles.of("dev")));
        }
        return new ResendMailer("https://api.resend.com/emails", mail.resendApiKey(), mail.from(), mapper);
    }
}
