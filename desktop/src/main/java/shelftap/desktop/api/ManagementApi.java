package shelftap.desktop.api;

import java.time.Instant;
import java.util.List;

/**
 * The management calls of {@code server/API.md}: catalog, reports (staff) and loan policy, cards, audit log (ADMIN).
 * Part of {@link LibraryApi}.
 */
public interface ManagementApi {
    record CatalogTitle(String titleId, String isbn, String title, List<String> authors, List<String> subjects,
                        long depositVnd, long priceVnd, int copiesTotal, int copiesAvailable) {
    }

    record TitleDraft(String isbn, String title, List<String> authors, List<String> subjects, long depositVnd, long priceVnd) {
    }

    record CatalogCopy(String copyId, String barcode, String tagId, String shelf, String status, boolean onLoan) {
    }

    record OverdueRow(String loanId, String memberId, String fullName, String title, String barcode, Instant dueAt,
                      long daysLate, long fineVnd) {
    }

    record FineRow(String fineId, String memberId, String fullName, int amountVnd, Instant assessedAt, Instant paidAt) {
    }

    record TitleCount(String titleId, String title, long loans) {
    }

    record MemberCount(String memberId, String fullName, long loans) {
    }

    record LoanTerms(int days, int maxLoans, int maxRenewals, int finePerDayVnd) {
    }

    record CardRow(String cardId, String memberId, String fullName, String status, boolean keyRegistered, Instant issuedAt) {
    }

    record AuditRow(long id, Instant at, String actorType, String actorId, String action, String target, String outcome) {
    }

    /** A book on the shelf, for the simulated scanner (dev server only). */
    record ShelfBook(String tagId, String barcode, String title, String status) {
    }

    List<CatalogTitle> catalogTitles(String query);

    CatalogTitle addTitle(TitleDraft draft);

    CatalogTitle editTitle(String titleId, TitleDraft draft);

    List<CatalogCopy> copies(String titleId);

    CatalogCopy addCopy(String titleId, String barcode, String shelf);

    CatalogCopy editCopy(String copyId, String shelf, String status);

    List<OverdueRow> overdueReport();

    List<FineRow> fineReport(boolean unpaidOnly);

    List<TitleCount> popularTitles(int days);

    List<MemberCount> activeMembers(int days);

    LoanTerms loanTerms();

    LoanTerms saveLoanTerms(LoanTerms terms);

    List<CardRow> allCards();

    List<AuditRow> recentAudit(int limit);

    /** Empty when the server has no such list (production): the scanner then offers its built-in samples. */
    List<ShelfBook> shelfBooks();
}
