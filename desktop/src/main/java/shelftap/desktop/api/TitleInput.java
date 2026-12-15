package shelftap.desktop.api;

import java.util.List;

/** Body of {@code POST /api/titles} and {@code PUT /api/titles/{titleId}}: at least one author, {@code coverUrl} may be null. */
public record TitleInput(String isbn, String title, List<String> authors, List<String> subjects, String coverUrl) {
    public TitleInput {
        authors = authors == null ? List.of() : List.copyOf(authors);
        subjects = subjects == null ? List.of() : List.copyOf(subjects);
    }
}
