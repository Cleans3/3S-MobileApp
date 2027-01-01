package shelftap.desktop.card;

/** A card command failed. {@link #sw()} is the ISO 7816 status word, or {@link #NO_SW} for reader/transport errors. */
public class CardException extends RuntimeException {
    public static final int NO_SW = -1;

    public static final String NO_CARD_MESSAGE = "Chưa có thẻ";

    private final int sw;

    public CardException(int sw) {
        super(messageFor(sw));
        this.sw = sw;
    }

    public CardException(int sw, String message) {
        super(message);
        this.sw = sw;
    }

    public CardException(String message, Throwable cause) {
        super(message, cause);
        this.sw = NO_SW;
    }

    /** What every card command throws while no card is in the reader. */
    public static CardException noCard() {
        return new CardException(NO_SW, NO_CARD_MESSAGE);
    }

    public int sw() {
        return sw;
    }

    /** Vietnamese message per status word of card-spec §7. */
    public static String messageFor(int sw) {
        if ((sw & 0xFFF0) == 0x63C0) {
            int x = sw & 0x0F;
            return x == 0 ? "Sai PIN, thẻ đã bị khóa" : "Sai PIN, còn " + x + " lần";
        }
        return switch (sw) {
            case 0x9000 -> "Thành công";
            case 0x6700 -> "Sai độ dài dữ liệu";
            case 0x6982 -> "Chưa xác thực PIN hoặc quyền quản trị, hoặc phản hồi quản trị sai";
            case 0x6983 -> "Thẻ bị khóa, vui lòng gặp thủ thư";
            case 0x6984 -> "Thẻ đang dùng PIN mặc định: phải đổi PIN trước khi sử dụng";
            case 0x6985 -> "Trạng thái thẻ không cho phép thao tác này (thẻ đã phát hành, chưa có thử thách, "
                    + "ảnh chưa ghi xong...)";
            case 0x6986 -> "Lệnh không được phép qua giao tiếp không tiếp xúc";
            case 0x6A80 -> "Dữ liệu sai: PIN phải gồm đúng 6 chữ số, độ dài phải là bội số của 16";
            case 0x6A84 -> "Dữ liệu quá lớn: hồ sơ tối đa 192 byte, ảnh tối đa 8192 byte";
            case 0x6A88 -> "Thẻ chưa có hồ sơ";
            case 0x6B00 -> "Vị trí (offset) không hợp lệ";
            case 0x6D00 -> "Lệnh không được hỗ trợ";
            case 0x6E00 -> "Lớp lệnh không được hỗ trợ";
            default -> String.format("Lỗi thẻ không xác định (SW %04X)", sw);
        };
    }
}
