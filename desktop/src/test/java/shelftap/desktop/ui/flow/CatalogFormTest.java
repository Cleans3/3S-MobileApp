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
    void coverUrlMustBeHttpsLikeTheServerNow() {
        assertEquals(1, CatalogForm.titleProblems(title("9786040000011", "Tên", List.of("A"), "http://x.test/c.jpg")).size());
        assertTrue(CatalogForm.titleProblems(title("9786040000011", "Tên", List.of("A"), "HTTPS://x.test/c.jpg")).isEmpty());
    }

    @Test
    void initialMemberPasswordNeedsEightCharactersLikeTheServer() {
        java.util.function.Function<String, List<String>> check = pw -> MemberForm.problems(new shelftap.desktop.api.NewMember(
                "Hoàng Mai", "mai@x.test", LocalDate.of(2001, 2, 3), "079201009999", "0912009999", java.util.List.of(), pw),
                LocalDate.of(2026, 12, 15));
        assertEquals(1, check.apply("only-7c").size());
        assertEquals(1, check.apply(null).size());
        assertTrue(check.apply("exactly8").isEmpty());
        assertTrue(check.apply("only-7c").get(0).contains("8"));
    }

    @Test
    void splitKeepsNonBlankStrippedParts() {
        assertEquals(List.of("Nam Cao", "Tô Hoài"), CatalogForm.split(" Nam Cao ;; Tô Hoài; "));
        assertEquals(List.of(), CatalogForm.split(null));
        assertEquals(List.of(), CatalogForm.split(" ; "));
    }

    @Test
    void titleNeedsIsbnNameAuthorAndAWebCover() {
        assertTrue(CatalogForm.titleProblems(title("978-604-0000-01-1", "Tên", List.of("A"), null)).isEmpty());
        assertTrue(CatalogForm.titleProblems(title("080442957x", "Tên", List.of("A"), "https://x.test/c.jpg")).isEmpty());
        assertEquals(1, CatalogForm.titleProblems(title("978", "Tên", List.of("A"), null)).size(), "ISBN too short");
        assertEquals(1, CatalogForm.titleProblems(title("97860400000AB", "Tên", List.of("A"), null)).size());
        assertEquals(1, CatalogForm.titleProblems(new TitleInput("9786040000011", "Tên",
                java.util.Collections.nCopies(21, "A"), List.of(), null)).size(), "at most 20 authors");
        assertEquals(1, CatalogForm.titleProblems(new TitleInput("9786040000011", "Tên", List.of("A"),
                java.util.Collections.nCopies(21, "S"), null)).size(), "at most 20 subjects");
        assertEquals(3, CatalogForm.titleProblems(title(" ", "", List.of(), null)).size());
        assertEquals(1, CatalogForm.titleProblems(title("9786040000011", "Tên", List.of("A"), "ftp://x")).size());
        assertEquals(1, CatalogForm.titleProblems(title("1".repeat(18), "Tên", List.of("A"), null)).size());
    }

    @Test
    void copyNeedsBarcodeAndAnOptionalWellFormedTag() {
        assertTrue(CatalogForm.copyProblems(new CopyInput("B-1", null, null, null), false).isEmpty());
        assertTrue(CatalogForm.copyProblems(new CopyInput("B-1", "00000000000104E0", "K1", "LOST"), true).isEmpty());
        assertTrue(CatalogForm.copyProblems(new CopyInput("B-1", "1D0401501A2B3C", "K1", null), false).isEmpty());
        assertEquals(1, CatalogForm.copyProblems(new CopyInput("", null, null, null), false).size());
        assertEquals(1, CatalogForm.copyProblems(new CopyInput("B-1", "00000000000104e0", null, null), false).size());
        assertEquals(1, CatalogForm.copyProblems(new CopyInput("B-1", "1D0401501A2B3CD", null, null), false).size());
        assertEquals(1, CatalogForm.copyProblems(new CopyInput("B-1", null, null, "BROKEN"), true).size());
        assertEquals("00000000000104E0", CatalogForm.tagOrNull(" 00000000000104e0 "));
        assertEquals("1D0401501A2B3C", CatalogForm.tagOrNull(" 1d0401501a2b3c "));
        assertNull(CatalogForm.tagOrNull("  "));
    }

    @Test
    void memberEditUsesTheRegistrationRulesWithoutThePassword() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        MemberEdit ok = new MemberEdit("Nguyễn Văn An", "an@x.test", LocalDate.of(2004, 5, 17), "079204000101",
                "0912000101", java.util.List.of("STUDENT"));
        assertTrue(MemberForm.problems(ok, today).isEmpty());
        MemberEdit bad = new MemberEdit("", "nope", today, "123", "x", java.util.List.of("ALIEN"));
        assertEquals(6, MemberForm.problems(bad, today).size());
    }

    @Test
    void staffFormChecksNameRoleAndPasswordLength() {
        assertTrue(StaffForm.createProblems("newlib", "newlib@x.test", "a".repeat(8), "LIBRARIAN").isEmpty());
        assertEquals(4, StaffForm.createProblems("ab", "", "short", "ROOT").size());
        assertEquals(List.of("Email không hợp lệ."),
                StaffForm.createProblems("newlib", "not-an-email", "a".repeat(8), "LIBRARIAN"));
        assertEquals("Đã gửi mật khẩu tới a@x.test", StaffForm.emailResult("a@x.test", true));
        assertEquals("Không gửi được email — hãy đưa mật khẩu cho người dùng", StaffForm.emailResult("a@x.test", false));
        assertEquals(1, StaffForm.createProblems("lib rarian", "l@x.test", "a".repeat(8), "LIBRARIAN").size(), "space in username");
        assertTrue(StaffForm.createProblems("lib.rar_ian-2", "l@x.test", "a".repeat(8), "ADMIN").isEmpty());
        assertTrue(StaffForm.passwordProblem("a".repeat(7)) != null);
        assertEquals(null, StaffForm.passwordProblem("a".repeat(128)));
        assertTrue(StaffForm.passwordProblem("a".repeat(129)) != null);
        assertEquals("Quản trị viên", StaffForm.roleLabel("ADMIN"));
    }
}
