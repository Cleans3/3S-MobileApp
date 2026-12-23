package shelftap.desktop.ui.flow;

import shelftap.desktop.api.CopyInput;
import shelftap.desktop.api.LibraryApi;
import shelftap.desktop.api.TitleInput;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Client-side checks of the catalog forms, mirroring the contract of {@code POST /api/titles} and the copy endpoints. */
public final class CatalogForm {
    private static final Pattern TAG = Pattern.compile("[0-9A-F]{14}|[0-9A-F]{16}");
    /** The server's ISBN rule (10 to 17 of digits, X and -); it stays the authority. */
    public static final Pattern ISBN = Pattern.compile("[0-9Xx-]{10,17}");
    public static final int MAX_AUTHORS = 20;
    public static final int MAX_SUBJECTS = 20;

    private CatalogForm() {
    }

    /** Splits a "a; b; c" field into its non-blank, stripped parts. */
    public static List<String> split(String text) {
        if (text == null) {
            return List.of();
        }
        return Arrays.stream(text.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /** Vietnamese problems with a title form, empty if it can be sent. */
    public static List<String> titleProblems(TitleInput t) {
        List<String> out = new ArrayList<>();
        if (t.isbn() == null || t.isbn().isBlank()) {
            out.add("Chưa nhập ISBN.");
        } else if (!ISBN.matcher(t.isbn().strip()).matches()) {
            out.add("ISBN gồm 10 đến 17 ký tự: chữ số, X hoặc dấu gạch ngang.");
        }
        if (t.title() == null || t.title().isBlank()) {
            out.add("Chưa nhập tên sách.");
        } else if (t.title().strip().length() > 300) {
            out.add("Tên sách tối đa 300 ký tự.");
        }
        if (t.authors().isEmpty() || t.authors().size() > MAX_AUTHORS) {
            out.add("Cần từ 1 đến " + MAX_AUTHORS + " tác giả (cách nhau bằng dấu ;).");
        } else if (t.authors().stream().anyMatch(a -> a.length() > 200)) {
            out.add("Tên mỗi tác giả tối đa 200 ký tự.");
        }
        if (t.subjects().size() > MAX_SUBJECTS || t.subjects().stream().anyMatch(s -> s.length() > 100)) {
            out.add("Tối đa " + MAX_SUBJECTS + " chủ đề, mỗi chủ đề tối đa 100 ký tự.");
        }
        if (t.coverUrl() != null && !t.coverUrl().matches("(?i)https://\\S+")) {
            out.add("Ảnh bìa phải là địa chỉ https hoặc để trống.");
        } else if (t.coverUrl() != null && t.coverUrl().length() > 500) {
            out.add("Địa chỉ ảnh bìa tối đa 500 ký tự.");
        }
        return out;
    }

    /** Problems with a copy form; a tag ID is optional but, when given, 14 or 16 uppercase hex digits. */
    public static List<String> copyProblems(CopyInput c, boolean editing) {
        List<String> out = new ArrayList<>();
        if (c.barcode() == null || c.barcode().isBlank()) {
            out.add("Chưa nhập mã vạch.");
        }
        if (c.tagId() != null && !TAG.matcher(c.tagId()).matches()) {
            out.add("Tag NFC phải gồm đúng 14 hoặc 16 ký tự hex (0-9, A-F) hoặc để trống.");
        }
        if (editing && !LibraryApi.COPY_STATUSES.contains(c.status())) {
            out.add("Chưa chọn trạng thái.");
        }
        return out;
    }

    /** Normalises a typed tag ID: stripped, uppercase, null when empty. */
    public static String tagOrNull(String text) {
        String s = text == null ? "" : text.strip().toUpperCase(Locale.ROOT);
        return s.isEmpty() ? null : s;
    }

    /** Vietnamese label of a {@code CopyItem.status}. */
    public static String copyStatusLabel(String status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case "LENDABLE" -> "Cho mượn";
            case "WITHDRAWN" -> "Đã rút khỏi kho";
            case "LOST" -> "Mất";
            default -> status;
        };
    }
}
