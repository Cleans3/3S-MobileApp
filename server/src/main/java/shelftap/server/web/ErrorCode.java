package shelftap.server.web;

/** The `code` values of server/API.md. Clients branch on these, never on `detail`. */
public enum ErrorCode {
    VALIDATION_FAILED(400, "Validation failed"),
    PASSWORD_TOO_WEAK(400, "Password too weak"),
    INVALID_CREDENTIALS(401, "Invalid credentials"),
    ACCOUNT_LOCKED(423, "Account temporarily locked"),
    TOKEN_INVALID(401, "Token invalid"),
    TOKEN_REUSED(401, "Refresh token reused"),
    PASSWORD_CHANGE_REQUIRED(403, "Password change required"),
    STEP_UP_REQUIRED(403, "Password login required"),
    FORBIDDEN(403, "Forbidden"),
    NOT_FOUND(404, "Not found"),
    CARD_NOT_ACTIVE(403, "Card not active"),
    CARD_AUTH_FAILED(401, "Card authentication failed"),
    CCCD_AUTH_FAILED(401, "ID card authentication failed"),
    CCCD_NOT_REGISTERED(403, "ID card not registered"),
    DEVICE_NOT_TRUSTED(403, "Card tap needs a phone signed in with the password"),
    CHALLENGE_EXPIRED(401, "Challenge expired"),
    COPY_NOT_AVAILABLE(409, "Copy not available"),
    ALREADY_BORROWED_BY_YOU(409, "Already borrowed by you"),
    LOAN_LIMIT_REACHED(409, "Loan limit reached"),
    UNPAID_FINE(409, "Unpaid fine"),
    RENEWAL_NOT_ALLOWED(409, "Renewal not allowed"),
    RESERVED_BY_OTHER(409, "Reserved by another member"),
    OVERDUE_LOAN(409, "Return your overdue book first"),
    ALREADY_RESERVED(409, "Already reserved"),
    COPY_AVAILABLE(409, "The last copy on the shelf stays for whoever comes in"),
    HOLD_LIMIT_REACHED(409, "Shelf hold limit reached"),
    ACCOUNT_HAS_OPEN_ITEMS(409, "Account has open items"),
    KEY_ALREADY_REGISTERED(409, "Card key already registered"),
    MEMBERSHIP_FEE_DUE(409, "Membership fee due"),
    INSUFFICIENT_BALANCE(409, "Insufficient balance"),
    CONFLICT(409, "Conflict"),
    CODE_INVALID(400, "Email code invalid"),
    CODE_EXPIRED(400, "Email code expired"),
    REGISTRATION_EXPIRED(400, "Registration expired"),
    RECOVERY_INVALID(400, "Recovery link invalid"),
    PASSWORD_CHANGE_TOO_SOON(409, "Password changed too recently"),
    IDENTITY_NOT_VERIFIED(403, "Identity not verified"),
    MAIL_UNAVAILABLE(503, "Mail unavailable"),
    RATE_LIMITED(429, "Too many requests"),
    INTERNAL_ERROR(500, "Internal error");

    public final int status;
    public final String title;

    ErrorCode(int status, String title) {
        this.status = status;
        this.title = title;
    }
}
