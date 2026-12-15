package shelftap.desktop.api;

import java.util.List;

/** {@code TitleSummary} of {@code server/API.md}: one row of a title search. */
public record TitleSummary(String titleId, String isbn, String title, List<String> authors, List<String> subjects,
                           String coverUrl, int copiesAvailable) {
    public TitleSummary {
        authors = authors == null ? List.of() : List.copyOf(authors);
        subjects = subjects == null ? List.of() : List.copyOf(subjects);
    }
}
