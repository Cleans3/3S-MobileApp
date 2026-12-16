package shelftap.server.mail;

/** Sends one mail. Never throws: a provider failure is {@code false}, so a caller decides what a lost mail means for it. */
public interface Mailer {
    /** @return true when the provider accepted the mail (or, for the log mailer, when it was logged) */
    boolean send(String to, String subject, String text, String html);
}
