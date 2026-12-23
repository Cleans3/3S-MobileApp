package shelftap.server.catalog;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import shelftap.server.web.ApiException;
import shelftap.server.web.ErrorCode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;

/**
 * The whole catalog in chunks, for the copy the app searches offline (API.md "Catalog snapshot"). Public like the search: it is the
 * same data, without availability. The ETag is the catalog version, so an app that is up to date gets a 304 and no body.
 */
@RestController
class CatalogSnapshotController {
    private static final int MAX_SIZE = 5000;
    private static final int MAX_CODE = 40;

    record Found(UUID titleId) {
    }

    private final Catalog catalog;
    private final JsonMapper mapper;

    CatalogSnapshotController(Catalog catalog, JsonMapper mapper) {
        this.catalog = catalog;
        this.mapper = mapper;
    }

    /** A scanned barcode or ISBN (API.md "Catalog"). It only finds the title: borrowing needs the NFC tag. */
    @GetMapping("/api/catalog/lookup")
    Found lookup(@RequestParam(defaultValue = "") String code) {
        String scanned = code.strip();
        if (scanned.isEmpty() || scanned.length() > MAX_CODE) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "code must be 1 to " + MAX_CODE + " characters");
        }
        return catalog.lookup(scanned).map(Found::new)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "no book has this code"));
    }

    @GetMapping("/api/catalog")
    ResponseEntity<byte[]> chunk(@RequestParam(required = false) UUID after,
                                 @RequestParam(defaultValue = "2000") int size,
                                 @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
                                 @RequestHeader(value = HttpHeaders.ACCEPT_ENCODING, defaultValue = "") String acceptEncoding) throws IOException {
        if (size < 1) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "size out of range");
        }
        String etag = "\"" + catalog.version() + "\"";
        if (etag.equals(ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(etag).build();
        }
        int limit = Math.min(size, MAX_SIZE);
        List<Catalog.Entry> items = catalog.entries(after, limit);
        UUID next = items.size() == limit ? items.getLast().titleId() : null;
        byte[] json = mapper.writeValueAsBytes(new Catalog.Chunk(etag.substring(1, etag.length() - 1), items, next));
        ResponseEntity.BodyBuilder ok = ResponseEntity.ok().eTag(etag).contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.VARY, HttpHeaders.ACCEPT_ENCODING);
        // Compressed here rather than server-wide: this is the one large body, and it holds nothing secret (no BREACH concern).
        if (!acceptEncoding.contains("gzip")) {
            return ok.body(json);
        }
        ByteArrayOutputStream zipped = new ByteArrayOutputStream(json.length / 4);
        try (GZIPOutputStream out = new GZIPOutputStream(zipped)) {
            out.write(json);
        }
        return ok.header(HttpHeaders.CONTENT_ENCODING, "gzip").body(zipped.toByteArray());
    }
}
