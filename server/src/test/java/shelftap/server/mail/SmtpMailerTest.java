package shelftap.server.mail;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.mail.BodyPart;
import jakarta.mail.Multipart;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmtpMailerTest {
    @Test
    void configuresStartTlsIdentityCheckTimeoutsAndStripsPasswordWhitespace() {
        SmtpMailer mailer = new SmtpMailer("smtp.example.test", 587, " library@gmail.com ", " abcd efgh\tijkl\nmnop ");
        assertEquals("smtp.example.test", mailer.sender.getHost());
        assertEquals(587, mailer.sender.getPort());
        assertEquals("library@gmail.com", mailer.sender.getUsername());
        assertEquals("abcdefghijklmnop", mailer.sender.getPassword());
        assertEquals("UTF-8", mailer.sender.getDefaultEncoding());

        Properties props = mailer.sender.getJavaMailProperties();
        assertEquals("smtp", props.getProperty("mail.transport.protocol"));
        assertEquals("true", props.getProperty("mail.smtp.auth"));
        assertEquals("true", props.getProperty("mail.smtp.starttls.enable"));
        assertEquals("true", props.getProperty("mail.smtp.starttls.required"));
        assertEquals("true", props.getProperty("mail.smtp.ssl.checkserveridentity"));
        assertEquals("5000", props.getProperty("mail.smtp.connectiontimeout"));
        assertEquals("5000", props.getProperty("mail.smtp.timeout"));
        assertEquals("5000", props.getProperty("mail.smtp.writetimeout"));
    }

    @Test
    void buildsUtf8MultipartMessageWithShelfTapFromAddress() throws Exception {
        SmtpMailer mailer = new SmtpMailer("smtp.example.test", 587, "library@gmail.com", "abcd efgh ijkl mnop");
        String subject = "Mã xác nhận ShelfTap";
        String text = "Xin chào độc giả, mã xác nhận: 123456";
        String html = "<p>Xin chào độc giả, mã xác nhận: <b>123456</b></p>";

        MimeMessage message = mailer.buildMessage("reader@example.test", subject, text, html);
        assertEquals(1, message.getFrom().length);
        InternetAddress from = (InternetAddress) message.getFrom()[0];
        assertEquals("library@gmail.com", from.getAddress());
        assertEquals("ShelfTap", from.getPersonal());
        assertEquals("reader@example.test", ((InternetAddress) message.getAllRecipients()[0]).getAddress());
        assertEquals(subject, message.getSubject());

        List<String> contents = new ArrayList<>();
        List<String> contentTypes = new ArrayList<>();
        collectLeafParts(message.getContent(), contentTypes, contents);
        assertTrue(contentTypes.stream().anyMatch(ct -> ct.toLowerCase().startsWith("text/plain") && ct.toLowerCase().contains("utf-8")),
                "expected UTF-8 text/plain part, got " + contentTypes);
        assertTrue(contentTypes.stream().anyMatch(ct -> ct.toLowerCase().startsWith("text/html") && ct.toLowerCase().contains("utf-8")),
                "expected UTF-8 text/html part, got " + contentTypes);
        assertTrue(contents.contains(text), "expected plain Vietnamese text part");
        assertTrue(contents.contains(html), "expected HTML Vietnamese part");
    }

    @Test
    void refusedPortReturnsFalseAndLogsOnlyExceptionClassName() throws Exception {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        Logger logger = (Logger) LoggerFactory.getLogger(SmtpMailer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            SmtpMailer mailer = new SmtpMailer("127.0.0.1", port, "sender@gmail.com", "secret app pass word");
            boolean sent = mailer.send("secret-reader@example.test", "secret-subject", "secret-body-999", "<p>secret-body-999</p>");
            assertFalse(sent);
            assertFalse(appender.list.isEmpty(), "expected failure warning log");
            for (ILoggingEvent event : appender.list) {
                String msg = event.getFormattedMessage();
                assertTrue(msg.contains("MailSendException"), "expected exception class name in log: " + msg);
                assertFalse(msg.contains("secret-reader@example.test"), "log leaked recipient: " + msg);
                assertFalse(msg.contains("secret-subject"), "log leaked subject: " + msg);
                assertFalse(msg.contains("secret-body-999"), "log leaked body: " + msg);
                assertFalse(msg.contains("sender@gmail.com"), "log leaked SMTP user: " + msg);
                assertFalse(msg.contains("secretapppassword"), "log leaked password: " + msg);
            }
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static void collectLeafParts(Object content, List<String> contentTypes, List<String> contents) throws Exception {
        if (content instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart part = multipart.getBodyPart(i);
                Object partContent = part.getContent();
                if (partContent instanceof Multipart) {
                    collectLeafParts(partContent, contentTypes, contents);
                } else {
                    contentTypes.add(part.getContentType());
                    contents.add(String.valueOf(partContent));
                }
            }
        }
    }
}
