package shelftap.server.mail;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * SMTP mailer (Gmail on smtp.gmail.com:587) with an internal {@link JavaMailSenderImpl}: not a Spring bean, so Actuator's
 * mail health indicator does not tie {@code /actuator/health} to Gmail. Required STARTTLS, identity check, 5 s timeouts,
 * no retry, never throws.
 */
public class SmtpMailer implements Mailer {
    private static final Logger log = LoggerFactory.getLogger(SmtpMailer.class);
    private static final String FROM_NAME = "ShelfTap";
    private static final String TIMEOUT_MS = "5000";

    final JavaMailSenderImpl sender;
    private final String fromAddress;

    public SmtpMailer(String host, int port, String user, String password) {
        this.fromAddress = user.strip();
        String cleanPassword = password.replaceAll("\\s+", "");
        this.sender = new JavaMailSenderImpl();
        this.sender.setHost(host);
        this.sender.setPort(port);
        this.sender.setUsername(this.fromAddress);
        this.sender.setPassword(cleanPassword);
        this.sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

        Properties props = this.sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.starttls.required", "true");
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtp.connectiontimeout", TIMEOUT_MS);
        props.put("mail.smtp.timeout", TIMEOUT_MS);
        props.put("mail.smtp.writetimeout", TIMEOUT_MS);
    }

    MimeMessage buildMessage(String to, String subject, String text, String html)
            throws MessagingException, UnsupportedEncodingException {
        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
        helper.setFrom(new InternetAddress(fromAddress, FROM_NAME, StandardCharsets.UTF_8.name()));
        helper.setTo(to);
        helper.setSubject(subject);
        helper.setText(text, html);
        message.saveChanges();
        return message;
    }

    @Override
    public boolean send(String to, String subject, String text, String html) {
        try {
            sender.send(buildMessage(to, subject, text, html));
            return true;
        } catch (MailException | MessagingException | UnsupportedEncodingException e) {
            log.warn("mail send failed: {}", e.getClass().getSimpleName()); // never address, body, or password
            return false;
        } catch (RuntimeException e) {
            log.warn("mail send failed: {}", e.getClass().getSimpleName()); // never address, body, or password
            return false;
        }
    }
}
