package shelftap.server;

import shelftap.server.mail.Mailer;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Test double for the mail provider: keeps every mail so a test can read the code or the link it carries, and can refuse mails. */
public class CapturingMailer implements Mailer {
    public record Sent(String to, String subject, String text, String html) {
    }

    private static final Pattern CODE = Pattern.compile("(?m)^ {4}(\\d{6})$");
    private static final Pattern LINK = Pattern.compile("https?://\\S+/account/recover\\?token=([A-Za-z0-9_-]+)");

    public final List<Sent> sent = new CopyOnWriteArrayList<>();
    public volatile boolean fail;

    @Override
    public boolean send(String to, String subject, String text, String html) {
        if (fail) {
            return false;
        }
        sent.add(new Sent(to.toLowerCase(Locale.ROOT), subject, text, html));
        return true;
    }

    public List<Sent> to(String email) {
        return sent.stream().filter(s -> s.to().equals(email.toLowerCase(Locale.ROOT))).toList();
    }

    public Sent last(String email) {
        List<Sent> all = to(email);
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    /** The 6-digit code of the newest code mail to this address, or null when none was sent. */
    public String lastCode(String email) {
        List<Sent> all = to(email);
        for (int i = all.size() - 1; i >= 0; i--) {
            Matcher m = CODE.matcher(all.get(i).text());
            if (m.find() && all.get(i).subject().contains("mã")) {
                return m.group(1);
            }
        }
        return null;
    }

    /** The recovery token of the newest mail to this address that carries the "Not you?" link, or null. */
    public String lastRecoveryToken(String email) {
        List<Sent> all = to(email);
        for (int i = all.size() - 1; i >= 0; i--) {
            Matcher m = LINK.matcher(all.get(i).text());
            if (m.find()) {
                return m.group(1);
            }
        }
        return null;
    }
}
