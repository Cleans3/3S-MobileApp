package shelftap.desktop.ui;

import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.image.Image;
import shelftap.desktop.api.ApiException;
import shelftap.desktop.card.CardException;
import shelftap.desktop.card.CardStatus;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import shelftap.desktop.api.Fine;

/** Small JavaFX helpers shared by the controllers. */
public final class Ui {
    public static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    public static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter INSTANT_DATE = DATE.withZone(ZoneId.systemDefault());
    private static final Locale VI = Locale.forLanguageTag("vi-VN");
    private static final System.Logger LOG = System.getLogger(Ui.class.getName());

    private Ui() {
    }

    /**
     * Loads {@code /shelftap/desktop/ui/<name>} with controllers built by {@link #controllerFactory}, so every
     * controller (also those of {@code fx:include}d files) gets the {@link AppContext}.
     */
    public static Parent load(String name, AppContext ctx) {
        URL url = Ui.class.getResource(name);
        if (url == null) {
            throw new IllegalStateException("Missing FXML " + name);
        }
        FXMLLoader loader = new FXMLLoader(url);
        loader.setControllerFactory(type -> controllerFactory(type, ctx));
        try {
            return loader.load();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot load " + name, e);
        }
    }

    private static Object controllerFactory(Class<?> type, AppContext ctx) {
        try {
            try {
                return type.getConstructor(AppContext.class).newInstance(ctx);
            } catch (NoSuchMethodException e) {
                return type.getConstructor().newInstance();
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot create controller " + type.getName(), e);
        }
    }

    /** The Vietnamese message to show for a failure; unexpected exceptions get a generic text (and are logged). */
    public static String message(Throwable t) {
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        if (t instanceof CardException || t instanceof ApiException || t instanceof IllegalArgumentException
                || t instanceof IllegalStateException || t instanceof IOException) {
            if (t.getMessage() != null && !t.getMessage().isBlank()) {
                return t.getMessage();
            }
        }
        // Exception messages of this app never carry a PIN or key, but log only the type and stack, to be safe.
        LOG.log(System.Logger.Level.WARNING, "Unexpected error: " + t.getClass().getName());
        return "Đã có lỗi xảy ra (" + t.getClass().getSimpleName() + "). Vui lòng thử lại.";
    }

    /** The buttons of every Alert and Dialog, in Vietnamese (JavaFX's own are English): one place, not one copy per dialog. */
    public static final ButtonType OK = new ButtonType("Đồng ý", ButtonBar.ButtonData.OK_DONE);
    public static final ButtonType CANCEL = new ButtonType("Hủy", ButtonBar.ButtonData.CANCEL_CLOSE);
    public static final ButtonType CLOSE = new ButtonType("Đóng", ButtonBar.ButtonData.CANCEL_CLOSE);

    public static void showError(Throwable t) {
        showError(message(t));
    }

    public static void showError(String text) {
        Alert a = new Alert(Alert.AlertType.ERROR, text, CLOSE);
        a.setTitle("Lỗi");
        a.setHeaderText(null);
        a.showAndWait();
    }

    public static void showInfo(String text) {
        Alert a = new Alert(Alert.AlertType.INFORMATION, text, CLOSE);
        a.setTitle("Thông báo");
        a.setHeaderText(null);
        a.showAndWait();
    }

    /** The dialog the staff API asks the password again with (403 STEP_UP_REQUIRED); see {@link FxPrompts}. */
    public static shelftap.desktop.api.StepUpPrompt stepUpPrompt() {
        return FxPrompts.stepUp();
    }

    public static boolean confirm(String text) {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, text, OK, CANCEL);
        a.setTitle("Xác nhận");
        a.setHeaderText(null);
        return a.showAndWait().filter(b -> b == OK).isPresent();
    }

    /** Shows {@code text} in {@code label} styled as an error ({@code ok=false}) or a success. */
    public static void status(Label label, String text, boolean ok) {
        label.setText(text == null ? "" : text);
        label.getStyleClass().removeAll("msg-ok", "msg-error");
        label.getStyleClass().add(ok ? "msg-ok" : "msg-error");
    }

    /** Lets a text/password field take only ASCII digits, at most {@code max}. */
    public static void digitsOnly(TextField field, int max) {
        field.setTextFormatter(new TextFormatter<String>(change -> {
            String next = change.getControlNewText();
            return next.length() <= max && next.chars().allMatch(c -> c >= '0' && c <= '9') ? change : null;
        }));
    }

    /** Table cell text from a row: {@code col(nameCol, Person::name)}. */
    public static <S> void col(javafx.scene.control.TableColumn<S, String> c, java.util.function.Function<S, String> f) {
        c.setCellValueFactory(cd -> new javafx.beans.property.ReadOnlyStringWrapper(
                cd.getValue() == null ? "" : f.apply(cd.getValue())));
    }

    /** dd/MM/yyyy text <-> date for a {@link javafx.scene.control.DatePicker}; unreadable text gives null. */
    public static javafx.util.StringConverter<LocalDate> dateConverter() {
        return new javafx.util.StringConverter<>() {
            @Override
            public String toString(LocalDate d) {
                return date(d);
            }

            @Override
            public LocalDate fromString(String s) {
                try {
                    return s == null || s.isBlank() ? null : LocalDate.parse(s.strip(), DATE);
                } catch (RuntimeException e) {
                    return null;
                }
            }
        };
    }

    /** Text of an optional field: "—" when the server has no value (a member not yet identified at the desk). */
    public static String orDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    public static String date(LocalDate d) {
        return d == null ? "" : DATE.format(d);
    }

    public static String date(Instant instant) {
        return instant == null ? "" : INSTANT_DATE.format(instant);
    }

    public static String dateTime(Instant instant) {
        return instant == null ? "" : DATE_TIME.format(instant);
    }

    /** A loan's due date, and for an open overdue loan its days late and the fine so far (recorded only at the return). */
    public static String due(shelftap.desktop.api.Loan loan) {
        String day = date(loan.dueAt());
        return loan.overdueDays() > 0
                ? day + " · quá hạn " + loan.overdueDays() + " ngày, phạt tạm tính " + vnd(loan.fineDueVnd())
                : day;
    }

    /** Formats an integer amount in VND, e.g. {@code 5.000 đ}. */
    public static String vnd(int amountVnd) {
        return NumberFormat.getIntegerInstance(VI).format(amountVnd) + " đ";
    }

    /** Formats an amount in VND, e.g. {@code 100.000 đ} (also negative: {@code -50.000 đ}). */
    public static String vnd(long amountVnd) {
        return NumberFormat.getIntegerInstance(VI).format(amountVnd) + " đ";
    }

    /**
     * True while {@code node} is on the scene a showing stage currently displays. Screens that run a timer use it to
     * stop themselves once the stage switched to another scene (the old scene object stays reachable from the node).
     */
    public static boolean isActive(javafx.scene.Node node) {
        javafx.scene.Scene scene = node == null ? null : node.getScene();
        return scene != null && scene.getWindow() instanceof javafx.stage.Stage st && st.isShowing() && st.getScene() == scene;
    }

    /** Parses an amount typed as {@code 100000}, {@code 100.000} or {@code 100 000}; null when it is not a whole number. */
    public static Long parseVnd(String text) {
        if (text == null) {
            return null;
        }
        String digits = text.replaceAll("[\\s.,đ]", "");
        if (digits.isEmpty() || digits.length() > 12 || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        return Long.parseLong(digits);
    }

    /** Vietnamese label of a {@code WalletTx.kind}. */
    public static String walletKindLabel(String kind) {
        if (kind == null) {
            return "";
        }
        return switch (kind) {
            case "TOPUP_QR" -> "Nạp tiền bằng QR";
            case "TOPUP_CASH" -> "Nạp tiền mặt";
            case "ANNUAL_FEE" -> "Phí thường niên";
            case "FINE_PAYMENT" -> "Trả tiền phạt";
            case "REFUND_CASH" -> "Hoàn tiền mặt";
            case "CHARGE_REFUND" -> "Hoàn tiền đền sách";
            default -> kind;
        };
    }

    /** Vietnamese name of a fine's kind; empty from a server that does not send one. */
    public static String fineKindLabel(String kind) {
        if (kind == null) {
            return "";
        }
        return switch (kind) {
            case "OVERDUE" -> "Quá hạn";
            case "LOST" -> "Mất sách";
            case "DAMAGED" -> "Hỏng sách";
            default -> kind;
        };
    }

    /** "150.000 đ · Mất sách": the amount and what it is for. */
    public static String fineAmount(long amountVnd, String kind) {
        String label = fineKindLabel(kind);
        return label.isEmpty() ? vnd(amountVnd) : vnd(amountVnd) + " · " + label;
    }

    /** "Phí thường niên: đã đóng đến dd/MM/yyyy (Y đ/năm)", or the overdue wording; used by kiosk and desk. */
    public static String feeText(shelftap.desktop.api.Wallet w, java.time.LocalDate today) {
        if (w.feeDue(today)) {
            return "Phí thường niên: Chưa đóng, cần " + vnd(w.annualFeeVnd());
        }
        return "Phí thường niên: đã đóng đến " + date(w.feePaidUntil()) + " (" + vnd(w.annualFeeVnd()) + "/năm)";
    }

    /** Total unpaid fine amount in VND (SPEC.md §8: never a balance). */
    public static int unpaidFineTotal(List<Fine> fines) {
        if (fines == null) {
            return 0;
        }
        int total = 0;
        for (Fine f : fines) {
            if (f != null && f.isUnpaid()) {
                total += f.amountVnd();
            }
        }
        return total;
    }

    public static Image image(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) {
            return null;
        }
        Image img = new Image(new ByteArrayInputStream(jpeg));
        return img.isError() ? null : img;
    }

    /** One-line description of a card status for the status bar and the screens. */
    public static String describe(CardStatus s) {
        if (s == null) {
            return "Không đọc được thẻ";
        }
        return switch (s.state()) {
            case BLANK -> "Thẻ trắng (chưa phát hành)";
            case ACTIVE -> "Số thẻ " + s.cardIdHex().toUpperCase() + " · Đang dùng · còn " + s.triesLeft() + " lần thử";
            case BLOCKED -> "Số thẻ " + s.cardIdHex().toUpperCase() + " · BỊ KHÓA (hết lần thử)";
        };
    }
}
