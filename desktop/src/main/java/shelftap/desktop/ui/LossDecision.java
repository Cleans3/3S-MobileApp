package shelftap.desktop.ui;

import java.util.List;
import shelftap.desktop.api.Ticket;

/** The rules of the "Mất / hỏng" dialog (the same choices as the staff web), apart from the widgets. */
final class LossDecision {
    /** What the librarian confirmed; {@code chargeVnd} null takes the suggested amount. */
    record Choice(String outcome, Long chargeVnd) {
    }

    private static final long MAX_CHARGE_VND = 10_000_000;

    private LossDecision() {
    }

    /** "Không có vấn đề" only closes a report, so it is offered only when there is one. */
    static List<String> outcomes(Ticket.Report report) {
        return report == null ? List.of("LOST", "DAMAGED_MAJOR", "DAMAGED_MINOR")
                : List.of("LOST", "DAMAGED_MAJOR", "DAMAGED_MINOR", "DISMISS");
    }

    /** From the report: lost is LOST, damaged is the minor damage; nothing without a report. */
    static String preselected(Ticket.Report report) {
        if (report == null) {
            return null;
        }
        return "LOST".equals(report.kind()) ? "LOST" : "DAMAGED_MINOR";
    }

    static String label(String outcome) {
        return switch (outcome) {
            case "LOST" -> "Mất";
            case "DAMAGED_MAJOR" -> "Hỏng nặng";
            case "DAMAGED_MINOR" -> "Hỏng nhẹ";
            default -> "Không có vấn đề";
        };
    }

    /** What confirming will do, in one line. */
    static String effect(String outcome) {
        if (outcome == null) {
            return "Chọn kết quả kiểm tra.";
        }
        return switch (outcome) {
            case "LOST" -> "Đóng lượt mượn, bản sách chuyển thành Mất.";
            case "DAMAGED_MAJOR" -> "Đóng lượt mượn, bản sách được thanh lý.";
            case "DAMAGED_MINOR" -> "Đóng lượt mượn, bản sách vẫn cho mượn tiếp.";
            default -> "Chỉ đóng báo cáo, thành viên tiếp tục mượn.";
        };
    }

    /** The amount the server would charge, or null when nothing is charged. */
    static Long suggested(Ticket.Charges charges, String outcome) {
        if (charges == null || outcome == null) {
            return null;
        }
        return switch (outcome) {
            case "LOST" -> charges.lostVnd();
            case "DAMAGED_MAJOR" -> charges.majorVnd();
            case "DAMAGED_MINOR" -> charges.minorVnd();
            default -> null;
        };
    }

    static List<String> problems(String outcome, String amount) {
        if (outcome == null) {
            return List.of("Chưa chọn kết quả.");
        }
        Long v = Ui.parseVnd(amount);
        if (!"DISMISS".equals(outcome) && (amount != null && !amount.isBlank()) && (v == null || v > MAX_CHARGE_VND)) {
            return List.of("Số tiền từ 0 đến " + Ui.vnd(MAX_CHARGE_VND) + ".");
        }
        return List.of();
    }

    /** The amount goes to the server only when the librarian changed it (empty = the suggestion, 0 = no charge). */
    static Choice choice(String outcome, String amount, Ticket.Charges charges) {
        Long typed = "DISMISS".equals(outcome) ? null : Ui.parseVnd(amount);
        return new Choice(outcome, typed == null || typed.equals(suggested(charges, outcome)) ? null : typed);
    }
}
