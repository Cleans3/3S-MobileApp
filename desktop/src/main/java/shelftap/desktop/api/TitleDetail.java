package shelftap.desktop.api;

import java.util.List;

/** {@code TitleDetail} of {@code server/API.md}: {@link TitleSummary} plus the number of copies. */
public record TitleDetail(String titleId, String isbn, String title, List<String> authors, List<String> subjects,
                          String coverUrl, int copiesAvailable, int copiesTotal) {
    public TitleDetail {
        authors = authors == null ? List.of() : List.copyOf(authors);
        subjects = subjects == null ? List.of() : List.copyOf(subjects);
    }
}
