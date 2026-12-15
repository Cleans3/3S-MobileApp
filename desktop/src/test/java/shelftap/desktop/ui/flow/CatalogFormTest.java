package shelftap.desktop.ui.flow;

import org.junit.jupiter.api.Test;
import shelftap.desktop.api.CopyInput;
import shelftap.desktop.api.MemberEdit;
import shelftap.desktop.api.TitleInput;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogFormTest {
    private static TitleInput title(String isbn, String name, List<String> authors, String cover) {
        return new TitleInput(isbn, name, authors, List.of(), cover);
    }

    @Test
    void splitKeepsNonBlankStrippedParts() {
        assertEquals(List.of("Nam Cao", "Tô Hoài"), CatalogForm.split(" Nam Cao ;; Tô Hoài; "));
        assertEquals(List.of(), CatalogForm.split(null));
        assertEquals(List.of(), CatalogForm.split(" ; "));
    }

    @Test
    void titleNeedsIsbnNameAuthorAndAWebCover() {
        assertTrue(CatalogForm.titleProblems(title("978", "Tên", List.of("A"), null)).isEmpty());
        assertTrue(CatalogForm.titleProblems(title("978", "Tên", List.of("A"), "https://x.test/c.jpg")).isEmpty());
        assertEquals(3, CatalogForm.titleProblems(title(" ", "", List.of(), null)).size());
        assertEquals(1, CatalogForm.titleProblems(title("978", "Tên", List.of("A"), "ftp://x")).size());
        assertEquals(1, CatalogForm.titleProblems(title("1".repeat(21), "Tên", List.of("A"), null)).size());
    }

    @Test
    void copyNeedsBarcodeAndAnOptionalWellFormedTag() {
        assertTrue(CatalogForm.copyProblems(new CopyInput("B-1", null, null, null), false).isEmpty());
        assertTrue(CatalogForm.copyProblems(new CopyInput("B-1", "00000000000104E0", "K1", "LOST"), true).isEmpty());
        assertEquals(1, CatalogForm.copyProblems(new CopyInput("", null, null, null), false).size());
        assertEquals(1, CatalogForm.copyProblems(new CopyInput("B-1", "00000000000104e0", null, null), false).size());
        assertEquals(1, CatalogForm.copyProblems(new CopyInput("B-1", null, null, "BROKEN"), true).size());
        assertEquals("00000000000104E0", CatalogForm.tagOrNull(" 00000000000104e0 "));
        assertNull(CatalogForm.tagOrNull("  "));
    }

    @Test
    void memberEditUsesTheRegistrationRulesWithoutThePassword() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        MemberEdit ok = new MemberEdit("Nguyễn Văn An", "an@x.test", LocalDate.of(2004, 5, 17), "079204000101",
                "0912000101", "STUDENT");
        assertTrue(MemberForm.problems(ok, today).isEmpty());
        MemberEdit bad = new MemberEdit("", "nope", today, "123", "x", "ALIEN");
        assertEquals(6, MemberForm.problems(bad, today).size());
    }

    @Test
    void staffFormChecksNameRoleAndPasswordLength() {
        assertTrue(StaffForm.createProblems("newlib", "a".repeat(15), "LIBRARIAN").isEmpty());
        assertEquals(3, StaffForm.createProblems("ab", "short", "ROOT").size());
        assertEquals(null, StaffForm.passwordProblem("a".repeat(128)));
        assertTrue(StaffForm.passwordProblem("a".repeat(129)) != null);
        assertEquals("Quản trị viên", StaffForm.roleLabel("ADMIN"));
    }
}
