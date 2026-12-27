package shelftap.server.catalog;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** Staff-only (role check is in SecurityConfig). The public reads stay in {@link CatalogController}. */
@RestController
@RequestMapping("/api")
class CatalogAdminController {
    record TitleInput(@NotBlank @Pattern(regexp = "[0-9Xx-]{10,17}") String isbn,
                      @NotBlank @Size(max = 300) String title,
                      @NotEmpty @Size(max = 20) List<@NotBlank @Size(max = 200) String> authors,
                      @NotNull @Size(max = 20) List<@NotBlank @Size(max = 100) String> subjects,
                      @Size(max = 500) @Pattern(regexp = "https://\\S+") String coverUrl,
                      // a node, because an edit tells apart absent (keep the price) from JSON null (back to the default)
                      JsonNode replacementPriceVnd) {
        /** Null = absent, empty = JSON null. */
        Optional<Integer> price() {
            if (replacementPriceVnd == null) {
                return null;
            }
            if (replacementPriceVnd.isNull()) {
                return Optional.empty();
            }
            long vnd = replacementPriceVnd.isIntegralNumber() && replacementPriceVnd.canConvertToLong() ? replacementPriceVnd.asLong() : 0;
            if (vnd < 1000 || vnd > 10_000_000) {
                throw new ApiException(ErrorCode.VALIDATION_FAILED, "replacementPriceVnd: 1000 to 10000000");
            }
            return Optional.of((int) vnd);
        }
        String normalisedIsbn() {
            return isbn.strip().toUpperCase(Locale.ROOT);
        }

        List<String> cleanAuthors() {
            return authors.stream().map(String::strip).toList();
        }

        List<String> cleanSubjects() {
            return subjects.stream().map(String::strip).toList();
        }
    }

    record NewCopy(@Size(max = 40) String barcode,
                   @Pattern(regexp = "[0-9A-F]{14}|[0-9A-F]{16}") String tagId,
                   @Size(max = 30) String shelf) {
    }

    record TagEnrol(@NotBlank @Pattern(regexp = "[0-9A-F]{14}|[0-9A-F]{16}") String tagId, Boolean replace) {
    }

    record CopyEdit(@NotBlank @Size(max = 40) String barcode,
                    @Pattern(regexp = "[0-9A-F]{14}|[0-9A-F]{16}") String tagId,
                    @Size(max = 30) String shelf,
                    @NotNull Copy.Status status) {
    }

    private final CatalogAdmin admin;

    CatalogAdminController(CatalogAdmin admin) {
        this.admin = admin;
    }

    @PostMapping("/titles")
    @ResponseStatus(HttpStatus.CREATED)
    Catalog.TitleDetail create(@Valid @RequestBody TitleInput t) {
        return admin.createTitle(t.normalisedIsbn(), t.title().strip(), t.cleanAuthors(), t.cleanSubjects(), t.coverUrl(),
                t.price() == null ? null : t.price().orElse(null));
    }

    @PutMapping("/titles/{titleId}")
    Catalog.TitleDetail edit(@PathVariable UUID titleId, @Valid @RequestBody TitleInput t) {
        return admin.editTitle(titleId, t.normalisedIsbn(), t.title().strip(), t.cleanAuthors(), t.cleanSubjects(), t.coverUrl(),
                t.price());
    }

    @DeleteMapping("/titles/{titleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID titleId) {
        admin.deleteTitle(titleId);
    }

    @GetMapping("/titles/{titleId}/copies")
    List<CatalogAdmin.CopyItem> copies(@PathVariable UUID titleId) {
        return admin.copies(titleId);
    }

    @PostMapping("/titles/{titleId}/copies")
    @ResponseStatus(HttpStatus.CREATED)
    CatalogAdmin.CopyItem addCopy(@PathVariable UUID titleId, @Valid @RequestBody NewCopy c) {
        return admin.createCopy(titleId, blankToNull(c.barcode()), c.tagId(), blankToNull(c.shelf()));
    }

    @PutMapping("/copies/{copyId}/tag")
    CatalogAdmin.CopyItem enrolTag(@PathVariable UUID copyId, @Valid @RequestBody TagEnrol t) {
        return admin.enrolTag(copyId, t.tagId(), Boolean.TRUE.equals(t.replace()));
    }

    @PostMapping("/desk/copies/{copyId}/found")
    CatalogAdmin.Found found(@PathVariable UUID copyId) {
        return admin.found(copyId);
    }

    @PutMapping("/copies/{copyId}")
    CatalogAdmin.CopyItem editCopy(@PathVariable UUID copyId, @Valid @RequestBody CopyEdit c) {
        return admin.editCopy(copyId, c.barcode().strip(), c.tagId(), blankToNull(c.shelf()), c.status());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
