package shelftap.desktop.api;

import java.util.List;

/** {@code Page<T>} of API.md; {@code page} is 0-based. */
public record Page<T>(List<T> items, int page, int size, long total) {
    public Page {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
