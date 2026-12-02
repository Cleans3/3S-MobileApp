package shelftap.desktop.card;

/**
 * Outcome of a PIN check (C2 VERIFY, C3 CHANGE). The card answers 63C0 to the third wrong PIN; that is reported
 * as BLOCKED, the same as 6983 for any later attempt.
 */
public record PinResult(Outcome outcome, int triesLeft) {

    public enum Outcome { OK, WRONG, BLOCKED }

    private static final PinResult OK = new PinResult(Outcome.OK, 3);
    private static final PinResult BLOCKED = new PinResult(Outcome.BLOCKED, 0);

    public static PinResult ok() {
        return OK;
    }

    public static PinResult wrong(int triesLeft) {
        return new PinResult(Outcome.WRONG, triesLeft);
    }

    public static PinResult blocked() {
        return BLOCKED;
    }

    public boolean isOk() {
        return outcome == Outcome.OK;
    }

    /** Vietnamese text for the kiosk. */
    public String message() {
        return switch (outcome) {
            case OK -> "PIN đúng";
            case WRONG -> "Sai PIN, còn " + triesLeft + " lần";
            case BLOCKED -> "Thẻ bị khóa, vui lòng gặp thủ thư";
        };
    }
}
