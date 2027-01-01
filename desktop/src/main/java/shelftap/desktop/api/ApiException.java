package shelftap.desktop.api;

import java.util.Map;

/**
 * A failed {@link LibraryApi} call. {@link #code()} is the {@code code} of the server's problem JSON (API.md "Error
 * codes"), or one of the client-side codes below; {@link #status()} is the HTTP status, 0 when no response arrived.
 * {@link #getMessage()} is a Vietnamese message for the user, chosen by {@code code} only: the server's {@code detail}
 * is never shown (API.md: clients branch on {@code code}, never on {@code detail}).
 */
public class ApiException extends RuntimeException {
    // Client-side codes (not in API.md).
    /** No connection, connection reset, or an unreadable answer from the network layer. */
    public static final String NETWORK_ERROR = "NETWORK_ERROR";
    /** The server's certificate is not trusted, or does not match the host name. */
    public static final String TLS_ERROR = "TLS_ERROR";
    /** The server did not answer in time. */
    public static final String TIMEOUT = "TIMEOUT";
    /** A staff call before {@link LibraryApi#login}, or after the session ended. */
    public static final String NOT_LOGGED_IN = "NOT_LOGGED_IN";
    /** A 5xx answer. */
    public static final String SERVER_ERROR = "SERVER_ERROR";
    /** An answer the client cannot read (wrong shape, unexpected status). */
    public static final String UNEXPECTED_RESPONSE = "UNEXPECTED_RESPONSE";

    private static final String GENERIC = "Đã có lỗi xảy ra. Vui lòng thử lại.";

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry("VALIDATION_FAILED", "Dữ liệu không hợp lệ hoặc đã được đăng ký. Vui lòng kiểm tra lại."),
            // Generic on purpose: never says whether the username or the password was wrong.
            Map.entry("INVALID_CREDENTIALS", "Tên đăng nhập hoặc mật khẩu không đúng."),
            Map.entry("ACCOUNT_LOCKED", "Đăng nhập sai quá nhiều lần. Vui lòng thử lại sau ít phút."),
            Map.entry("TOKEN_INVALID", "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại."),
            Map.entry("TOKEN_REUSED", "Phiên đăng nhập đã bị thu hồi vì lý do an toàn. Vui lòng đăng nhập lại."),
            Map.entry("PASSWORD_CHANGE_REQUIRED", "Tài khoản phải đổi mật khẩu trước khi tiếp tục."),
            Map.entry("STEP_UP_REQUIRED", "Thao tác này cần đăng nhập bằng mật khẩu."),
            Map.entry("KEY_ALREADY_REGISTERED", "Thẻ này đã được đăng ký một khóa công khai khác."),
            Map.entry("FORBIDDEN", "Bạn không có quyền thực hiện thao tác này."),
            Map.entry("NOT_FOUND", "Không tìm thấy dữ liệu yêu cầu."),
            Map.entry("CARD_NOT_ACTIVE", "Thẻ không còn hiệu lực (đã khóa, báo mất hoặc thu hồi)."),
            Map.entry("CARD_AUTH_FAILED", "Xác thực thẻ thất bại."),
            Map.entry("CHALLENGE_EXPIRED", "Phiên xác thực thẻ đã hết hạn. Vui lòng thử lại."),
            Map.entry("CARD_SIGNATURE_REQUIRED", "Giao dịch cần thẻ ký xác nhận. Vui lòng để thẻ trong đầu đọc."),
            Map.entry("GATE_KEY_MISSING", "Chưa cấu hình khóa thiết bị cổng (SHELFTAP_GATE_KEY)."),
            Map.entry("COPY_NOT_AVAILABLE", "Bản sách này không sẵn sàng để mượn."),
            Map.entry("LOAN_LIMIT_REACHED", "Thành viên đã mượn đủ số sách tối đa."),
            Map.entry("UNPAID_FINE", "Bạn còn tiền phạt chưa trả, vui lòng thanh toán tại quầy."),
            Map.entry("RENEWAL_NOT_ALLOWED", "Không thể gia hạn lượt mượn này."),
            Map.entry("RESERVED_BY_OTHER", "Bản sách đang được giữ cho người đặt trước khác."),
            Map.entry("ALREADY_RESERVED", "Thành viên đã đặt trước hoặc đang mượn đầu sách này."),
            Map.entry("MEMBERSHIP_FEE_DUE",
                    "Phí thường niên đã đến hạn, vui lòng nạp tiền để tiếp tục mượn sách"),
            Map.entry("INSUFFICIENT_BALANCE", "Số dư không đủ"),
            Map.entry("TICKET_EXPIRED", "Phiếu chờ nhận đã quá 30 phút, tiền cọc đã được hoàn."),
            Map.entry("CONFLICT", "Khoản này đã được xử lý trước đó."),
            Map.entry("RATE_LIMITED", "Quá nhiều yêu cầu. Vui lòng đợi một lát rồi thử lại."),
            Map.entry(NETWORK_ERROR, "Không kết nối được tới máy chủ. Vui lòng kiểm tra mạng và thử lại."),
            Map.entry(TLS_ERROR, "Không thiết lập được kết nối an toàn: chứng chỉ của máy chủ không được tin cậy."),
            Map.entry(TIMEOUT, "Máy chủ không phản hồi kịp. Vui lòng thử lại."),
            Map.entry(NOT_LOGGED_IN, "Bạn chưa đăng nhập. Vui lòng đăng nhập."),
            Map.entry(SERVER_ERROR, "Máy chủ đang gặp sự cố. Vui lòng thử lại sau."),
            Map.entry(UNEXPECTED_RESPONSE, "Máy chủ trả về dữ liệu không hợp lệ."));

    private final int status;
    private final String code;

    public ApiException(int status, String code) {
        this(status, code, null);
    }

    public ApiException(int status, String code, Throwable cause) {
        super(messageFor(code), cause);
        this.status = status;
        this.code = code;
    }

    /** HTTP status, or 0 when the request never got an answer. */
    public int status() {
        return status;
    }

    /** API.md error code or one of this class's client-side codes. */
    public String code() {
        return code;
    }

    /** The Vietnamese user message for a code; a generic one for codes this client does not know. */
    public static String messageFor(String code) {
        return code == null ? GENERIC : MESSAGES.getOrDefault(code, GENERIC);
    }
}
