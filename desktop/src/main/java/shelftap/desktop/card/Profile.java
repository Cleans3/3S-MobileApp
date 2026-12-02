package shelftap.desktop.card;

import java.time.LocalDate;

/**
 * The member profile stored on the card, one field per TLV tag of card-spec §6. Any field may be null (tag absent).
 *
 * @param memberCode  tag 01, ASCII, max 16: the first 16 characters of member.id (see {@link #memberCodeOf})
 * @param fullName    tag 02, UTF-8, max 64 bytes
 * @param dateOfBirth tag 03, YYYYMMDD
 * @param cccd        tag 04, ASCII digits, max 12
 * @param phone       tag 05, ASCII, max 15
 * @param memberType  tag 06, 1 byte
 * @param cardExpiry  tag 07, YYYYMMDD
 */
public record Profile(String memberCode, String fullName, LocalDate dateOfBirth, String cccd, String phone,
                      MemberType memberType, LocalDate cardExpiry) {

    public enum MemberType {
        STUDENT(1), STAFF(2), PUBLIC(3);

        public final int code;

        MemberType(int code) {
            this.code = code;
        }

        public static MemberType of(int code) {
            for (MemberType t : values()) {
                if (t.code == code) {
                    return t;
                }
            }
            throw new IllegalArgumentException("Loại thành viên không hợp lệ: " + code);
        }
    }

    /** The member code written on the card: the first 16 characters of the server's member.id. */
    public static String memberCodeOf(String memberId) {
        return memberId.length() <= 16 ? memberId : memberId.substring(0, 16);
    }
}
