package shelftap.desktop.card;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Encodes and decodes the profile TLV of card-spec v2 §6: tag(1) ‖ length(1) ‖ value, zero-padded (0x00) to a
 * multiple of 16 and at most 192 bytes. Null fields are left out. Decoding stops at tag 0x00 and skips unknown tags.
 */
public final class ProfileTlv {
    public static final int MAX_PADDED = 192;

    static final int TAG_MEMBER_CODE = 0x01;
    static final int TAG_FULL_NAME = 0x02;
    static final int TAG_DOB = 0x03;
    static final int TAG_CCCD = 0x04;
    static final int TAG_PHONE = 0x05;
    static final int TAG_MEMBER_TYPE = 0x06;
    static final int TAG_EXPIRY = 0x07;

    private static final DateTimeFormatter YYYYMMDD = DateTimeFormatter.BASIC_ISO_DATE;

    private ProfileTlv() {
    }

    /** Builds the padded profile ready for C6 UPDATE PROFILE. Throws IllegalArgumentException on a bad field. */
    public static byte[] encode(Profile p) {
        validate(p);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (p.memberCode() != null) {
            put(out, TAG_MEMBER_CODE, ascii(p.memberCode(), 16, "Mã thành viên", false));
        }
        if (p.fullName() != null) {
            byte[] name = p.fullName().getBytes(StandardCharsets.UTF_8);
            if (name.length > 64) {
                throw new IllegalArgumentException("Họ tên quá dài: tối đa 64 byte UTF-8, hiện có " + name.length);
            }
            put(out, TAG_FULL_NAME, name);
        }
        if (p.dateOfBirth() != null) {
            put(out, TAG_DOB, date(p.dateOfBirth()));
        }
        if (p.cccd() != null) {
            put(out, TAG_CCCD, ascii(p.cccd(), 12, "Số CCCD", true));
        }
        if (p.phone() != null) {
            put(out, TAG_PHONE, ascii(p.phone(), 15, "Số điện thoại", false));
        }
        if (p.memberType() != null) {
            put(out, TAG_MEMBER_TYPE, new byte[]{(byte) p.memberType().code});
        }
        if (p.cardExpiry() != null) {
            put(out, TAG_EXPIRY, date(p.cardExpiry()));
        }
        byte[] padded = Padding.pad(out.toByteArray());
        if (padded.length > MAX_PADDED) {
            // Cannot happen with the §6 maxima (worst case 144), kept as a guard if the tag table grows.
            throw new IllegalArgumentException("Hồ sơ quá lớn: " + padded.length + " byte, tối đa " + MAX_PADDED);
        }
        return padded;
    }

    /** Parses the padded profile returned by C5 READ PROFILE. */
    /**
     * Content checks on every field present, before anything is sent to the card (validation, teacher's
     * requirement 1; lengths are checked while encoding): no control characters, name not blank, CCCD exactly 12 digits,
     * phone 8–15 characters of digits with an optional leading +, date of birth after 1900 and not in the future,
     * expiry after the date of birth.
     */
    public static void validate(Profile p) {
        if (p.fullName() != null) {
            if (p.fullName().isBlank()) {
                throw new IllegalArgumentException("Họ tên không được để trống.");
            }
            if (p.fullName().chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Họ tên chứa ký tự điều khiển không hợp lệ.");
            }
        }
        if (p.memberCode() != null && !p.memberCode().matches("[\\x21-\\x7E]{1,16}")) {
            throw new IllegalArgumentException("Mã thành viên chỉ gồm ký tự ASCII in được, tối đa 16.");
        }
        if (p.cccd() != null && !p.cccd().matches("\\d{12}")) {
            throw new IllegalArgumentException("Số CCCD phải gồm đúng 12 chữ số.");
        }
        if (p.phone() != null && !p.phone().matches("\\+?\\d{8,14}")) {
            throw new IllegalArgumentException("Số điện thoại phải gồm 8 đến 15 ký tự số (có thể bắt đầu bằng +).");
        }
        if (p.dateOfBirth() != null && (p.dateOfBirth().getYear() < 1900 || p.dateOfBirth().isAfter(java.time.LocalDate.now()))) {
            throw new IllegalArgumentException("Ngày sinh không hợp lệ: " + p.dateOfBirth());
        }
        if (p.cardExpiry() != null && p.dateOfBirth() != null && !p.cardExpiry().isAfter(p.dateOfBirth())) {
            throw new IllegalArgumentException("Hạn thẻ phải sau ngày sinh.");
        }
    }

    public static Profile decode(byte[] padded) {
        if (padded.length == 0 || padded.length % Padding.BLOCK != 0 || padded.length > MAX_PADDED) {
            throw new CardException(CardException.NO_SW, "Hồ sơ trên thẻ có độ dài không hợp lệ: " + padded.length);
        }
        byte[] tlv = Padding.unpad(padded);
        String memberCode = null, fullName = null, cccd = null, phone = null;
        LocalDate dob = null, expiry = null;
        Profile.MemberType type = null;
        int i = 0;
        while (i < tlv.length) {
            int tag = tlv[i] & 0xFF;
            if (tag == 0) {
                break;
            }
            if (i + 2 > tlv.length) {
                throw malformed();
            }
            int len = tlv[i + 1] & 0xFF;
            if (i + 2 + len > tlv.length) {
                throw malformed();
            }
            byte[] v = java.util.Arrays.copyOfRange(tlv, i + 2, i + 2 + len);
            i += 2 + len;
            try {
                switch (tag) {
                    case TAG_MEMBER_CODE -> memberCode = new String(v, StandardCharsets.US_ASCII);
                    case TAG_FULL_NAME -> fullName = new String(v, StandardCharsets.UTF_8);
                    case TAG_DOB -> dob = LocalDate.parse(new String(v, StandardCharsets.US_ASCII), YYYYMMDD);
                    case TAG_CCCD -> cccd = new String(v, StandardCharsets.US_ASCII);
                    case TAG_PHONE -> phone = new String(v, StandardCharsets.US_ASCII);
                    case TAG_MEMBER_TYPE -> {
                        if (len != 1) {
                            throw malformed();
                        }
                        type = Profile.MemberType.of(v[0] & 0xFF);
                    }
                    case TAG_EXPIRY -> expiry = LocalDate.parse(new String(v, StandardCharsets.US_ASCII), YYYYMMDD);
                    default -> { } // unknown tag: skip, a newer writer may add fields
                }
            } catch (java.time.format.DateTimeParseException | IllegalArgumentException e) {
                throw new CardException("Hồ sơ trên thẻ có trường không hợp lệ (tag " + tag + ")", e);
            }
        }
        return new Profile(memberCode, fullName, dob, cccd, phone, type, expiry);
    }

    private static CardException malformed() {
        return new CardException(CardException.NO_SW, "Hồ sơ trên thẻ không đúng định dạng TLV");
    }

    private static void put(ByteArrayOutputStream out, int tag, byte[] value) {
        out.write(tag);
        out.write(value.length);
        out.writeBytes(value);
    }

    private static byte[] date(LocalDate d) {
        if (d.getYear() < 1000 || d.getYear() > 9999) {
            throw new IllegalArgumentException("Năm không hợp lệ: " + d.getYear());
        }
        return d.format(YYYYMMDD).getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] ascii(String s, int max, String field, boolean digitsOnly) {
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (digitsOnly ? (c < '0' || c > '9') : (c < 0x20 || c > 0x7E)) {
                throw new IllegalArgumentException(field + (digitsOnly ? " chỉ được chứa chữ số" : " chỉ được chứa ký tự ASCII"));
            }
        }
        if (s.length() > max) {
            throw new IllegalArgumentException(field + " quá dài: tối đa " + max + " ký tự");
        }
        return s.getBytes(StandardCharsets.US_ASCII);
    }
}
