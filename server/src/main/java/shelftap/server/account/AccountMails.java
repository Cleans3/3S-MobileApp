package shelftap.server.account;

import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;
import shelftap.server.config.ShelfTapProperties;
import shelftap.server.mail.Mailer;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Every mail the server sends: Vietnamese with a short English line, plain text and simple HTML. Each method returns whether the provider took it. */
@Component
public class AccountMails {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy");

    /** A mail in the making: paragraphs, an optional big code line and an optional link. */
    private static final class Body {
        final List<String> paragraphs = new ArrayList<>();
        String code;
        String linkUrl;
        String linkLabel;

        Body p(String text) {
            paragraphs.add(text);
            return this;
        }

        Body code(String value) {
            code = value;
            return this;
        }

        Body link(String url, String label) {
            linkUrl = url;
            linkLabel = label;
            return this;
        }

        String text() {
            StringBuilder sb = new StringBuilder();
            paragraphs.forEach(p -> sb.append(p).append("\n\n"));
            if (code != null) {
                sb.append("    ").append(code).append("\n\n");
            }
            if (linkUrl != null) {
                sb.append(linkLabel).append(":\n").append(linkUrl).append("\n\n");
            }
            return sb.append("ShelfTap").toString();
        }

        String html() {
            StringBuilder sb = new StringBuilder("<div style=\"font-family:Arial,Helvetica,sans-serif;font-size:15px;color:#1b2430;max-width:520px\">");
            paragraphs.forEach(p -> sb.append("<p>").append(HtmlUtils.htmlEscape(p)).append("</p>"));
            if (code != null) {
                sb.append("<p style=\"font-size:28px;letter-spacing:6px;font-weight:bold;font-family:monospace\">")
                        .append(HtmlUtils.htmlEscape(code)).append("</p>");
            }
            if (linkUrl != null) {
                sb.append("<p><a href=\"").append(HtmlUtils.htmlEscape(linkUrl)).append("\">").append(HtmlUtils.htmlEscape(linkLabel)).append("</a></p>");
            }
            return sb.append("<p style=\"color:#6b7685\">ShelfTap</p></div>").toString();
        }
    }

    private final Mailer mailer;
    private final ZoneId zone;
    private final String publicUrl;

    AccountMails(Mailer mailer, ShelfTapProperties props) {
        this.mailer = mailer;
        this.zone = props.libraryZone();
        this.publicUrl = props.publicBaseUrl();
    }

    public String recoveryLink(String token) {
        return publicUrl + "/account/recover?token=" + token;
    }

    public boolean registrationCode(String email, String code) {
        return send(email, "ShelfTap: mã xác minh email / email verification code", new Body()
                .p("Mã xác minh email ShelfTap của bạn (hiệu lực 10 phút). Không chia sẻ mã này với ai.")
                .p("Your ShelfTap email verification code (valid for 10 minutes). Do not share it.")
                .code(code));
    }

    public boolean alreadyRegistered(String email) {
        return send(email, "ShelfTap: email này đã có tài khoản / this email already has an account", new Body()
                .p("Có người vừa dùng email này để đăng ký ShelfTap, nhưng email đã có tài khoản. Hãy đăng nhập, hoặc dùng \"Quên mật khẩu\" nếu bạn không nhớ mật khẩu. Nếu không phải bạn, hãy bỏ qua thư này.")
                .p("Someone tried to register ShelfTap with this email, but it already has an account. Log in, or use password recovery. If this was not you, ignore this mail."));
    }

    public boolean passwordChangeCode(String email, String name, String code) {
        return send(email, "ShelfTap: mã đổi mật khẩu / password change code", new Body()
                .p("Chào " + name + ", mã xác nhận đổi mật khẩu của bạn (hiệu lực 10 phút). Không chia sẻ mã này với ai.")
                .p("Your password change code (valid for 10 minutes). Do not share it.")
                .code(code));
    }

    public boolean recoveryCode(String email, String code) {
        return send(email, "ShelfTap: mã đặt lại mật khẩu / password reset code", new Body()
                .p("Mã xác nhận để đặt lại mật khẩu ShelfTap (hiệu lực 10 phút). Không chia sẻ mã này với ai.")
                .p("Your ShelfTap password reset code (valid for 10 minutes). Do not share it.")
                .code(code));
    }

    public boolean passwordChanged(String email, String name, Instant when, String deviceName, String recoveryToken) {
        String device = deviceName == null ? "không rõ / unknown" : deviceName;
        return send(email, "ShelfTap: mật khẩu đã được đổi / your password was changed", new Body()
                .p("Chào " + name + ", mật khẩu ShelfTap của bạn đã được đổi lúc " + WHEN.format(when.atZone(zone)) + " trên thiết bị: " + device + ".")
                .p("Your ShelfTap password was changed at " + WHEN.format(when.atZone(zone)) + " on device: " + device + ".")
                .p("Nếu không phải bạn, hãy đổi mật khẩu ngay (liên kết dùng một lần, hiệu lực 7 ngày). / If this was not you, change your password now (single-use link, valid for 7 days).")
                .link(recoveryLink(recoveryToken), "Không phải bạn? Đổi mật khẩu ngay / Not you? Change password now"));
    }

    public boolean passwordRecovered(String email, String name, Instant when) {
        return send(email, "ShelfTap: mật khẩu đã được đặt lại / your password was reset", new Body()
                .p("Chào " + name + ", mật khẩu ShelfTap của bạn đã được đặt lại lúc " + WHEN.format(when.atZone(zone)) + ". Mọi phiên đăng nhập đã bị đăng xuất.")
                .p("Your ShelfTap password was reset at " + WHEN.format(when.atZone(zone)) + ". All sessions were signed out. If this was not you, contact the library."));
    }

    public boolean memberCreated(String email, String name, String initialPassword) {
        return send(email, "ShelfTap: tài khoản thư viện của bạn / your library account", new Body()
                .p("Chào " + name + ", thư viện đã tạo tài khoản ShelfTap cho bạn. Đăng nhập bằng email này và mật khẩu tạm thời bên dưới; bạn phải đổi mật khẩu ở lần đăng nhập đầu tiên.")
                .p("Hello " + name + ", the library created your ShelfTap account. Log in with this email and the temporary password below; you must change it at first login.")
                .code(initialPassword));
    }

    public boolean staffCreated(String email, String username, String password) {
        return send(email, "ShelfTap: tài khoản nhân viên / staff account", new Body()
                .p("Tài khoản nhân viên ShelfTap của bạn đã được tạo. Tên đăng nhập: " + username + ". Mật khẩu tạm thời ở bên dưới; bạn phải đổi mật khẩu ở lần đăng nhập đầu tiên.")
                .p("Your ShelfTap staff account was created. Username: " + username + ". The temporary password is below; you must change it at first login.")
                .code(password));
    }

    /** The desk's decision on a lost or damaged book. No book title: that is reading data, and a mailbox is not the app. */
    public boolean lossDecision(String email, String name, String outcome, long chargeVnd, long overdueVnd) {
        String vi = switch (outcome) {
            case "LOST" -> "sách bạn mượn được ghi nhận là mất.";
            case "DAMAGED_MAJOR" -> "sách bạn mượn được ghi nhận là hỏng nặng.";
            case "DAMAGED_MINOR" -> "sách bạn mượn được ghi nhận là hỏng nhẹ và đã nhận lại.";
            default -> "báo mất hoặc hỏng sách đã được đóng, lượt mượn vẫn tiếp tục.";
        };
        String en = switch (outcome) {
            case "LOST" -> "the book you borrowed is recorded as lost.";
            case "DAMAGED_MAJOR" -> "the book you borrowed is recorded as badly damaged.";
            case "DAMAGED_MINOR" -> "the book you borrowed is recorded as slightly damaged and has been taken back.";
            default -> "the lost or damaged report on your book is closed; the loan goes on.";
        };
        Body body = new Body()
                .p("Chào " + name + ", thủ thư đã xử lý: " + vi)
                .p("Hello " + name + ", the librarian has decided: " + en);
        long total = chargeVnd + overdueVnd;
        if (total > 0) {
            body.p("Số tiền phải trả: " + total + " đ (phí sách " + chargeVnd + " đ, phạt quá hạn " + overdueVnd
                            + " đ). Trả trong ứng dụng hoặc tại quầy thư viện.")
                    .p("Amount to pay: " + total + " VND (book charge " + chargeVnd + ", overdue fine " + overdueVnd
                            + "). Pay it in the app or at the library desk.");
        } else {
            body.p("Bạn không phải trả thêm khoản nào. / There is nothing to pay.");
        }
        return send(email, "ShelfTap: kết quả xử lý sách mất, hỏng / lost or damaged book", body);
    }

    private boolean send(String to, String subject, Body body) {
        return mailer.send(to, subject, body.text(), body.html());
    }
}
