package shelftap.desktop.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FakeManagementTest {
    private final FakeLibraryApi api = new FakeLibraryApi();

    @Test
    void staffAddABookThatTheScannerThenOffers() {
        api.login(FakeLibraryApi.LIBRARIAN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        var draft = new ManagementApi.TitleDraft("978-1234567890", "Sách mới", List.of("A"), List.of(), 70_000, 200_000);
        var title = api.addTitle(draft);
        assertEquals("CONFLICT", assertThrows(ApiException.class, () -> api.addTitle(draft)).code());
        var copy = api.addCopy(title.titleId(), "new-0001", "K2");
        assertTrue(api.shelfBooks().stream().anyMatch(b -> b.tagId().equals(copy.tagId()) && b.barcode().equals("NEW-0001")));
        assertEquals("WITHDRAWN", api.editCopy(copy.copyId(), "K2", "WITHDRAWN").status());
        assertEquals(0, api.catalogTitles("Sách mới").get(0).copiesAvailable());
        assertEquals("FORBIDDEN", assertThrows(ApiException.class, api::loanTerms).code());
    }

    @Test
    void theAdminChangesThePolicyAndReadsTheAuditLog() {
        api.login(FakeLibraryApi.ADMIN_USERNAME, FakeLibraryApi.LIBRARIAN_PASSWORD);
        var terms = new ManagementApi.LoanTerms(21, 3, 2, 2000);
        assertEquals(terms, api.saveLoanTerms(terms));
        assertEquals("POLICY_UPDATE", api.recentAudit(1).get(0).action());
        assertThrows(ApiException.class, () -> api.saveLoanTerms(new ManagementApi.LoanTerms(0, 3, 2, 2000)));
    }
}
