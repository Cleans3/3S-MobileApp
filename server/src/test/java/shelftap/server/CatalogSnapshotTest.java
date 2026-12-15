package shelftap.server;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The catalog copy the app downloads for offline search (API.md "Catalog snapshot"). */
class CatalogSnapshotTest extends IntegrationTest {

    @Test
    void chunksCoverTheWholeCatalogInIdOrderWithOneVersionAndNoAvailability() throws Exception {
        for (int i = 0; i < 3; i++) {
            newTitle(1);
        }
        long total = jdbc.sql("select count(*) from title").query(Long.class).single();
        List<String> ids = new ArrayList<>();
        String version = null;
        String after = null;
        do {
            Res res = get("/api/catalog?size=7" + (after == null ? "" : "&after=" + after), null);
            assertEquals(200, res.status(), "public, no token");
            JsonNode body = res.body();
            if (version == null) {
                version = body.get("version").asString();
            }
            assertEquals(version, body.get("version").asString());
            assertEquals("\"" + version + "\"", res.header("ETag"));
            assertTrue(body.get("items").size() <= 7);
            for (JsonNode item : body.get("items")) {
                ids.add(item.get("titleId").asString());
                assertNull(item.get("copiesAvailable"), "availability changes too often to keep on the phone");
                assertTrue(item.has("isbn") && item.has("title") && item.has("authors") && item.has("subjects") && item.has("coverUrl"));
            }
            after = body.get("next").isNull() ? null : body.get("next").asString();
        } while (after != null);
        assertEquals(total, ids.size());
        List<String> sorted = new ArrayList<>(ids);
        sorted.sort(null); // Postgres orders uuid by bytes, which is the order of the lower-case hex text
        assertEquals(sorted, ids);
    }

    @Test
    void anUnchangedCatalogIs304AndAnyAddEditOrRemoveMovesTheVersion() throws Exception {
        String etag = get("/api/catalog?size=1", null).header("ETag");
        Res same = call(MockMvcRequestBuilders.get("/api/catalog?size=1").header("If-None-Match", etag));
        assertEquals(304, same.status());
        assertEquals(0, same.raw().getContentAsByteArray().length);

        TitleFixture book = newTitle(1);
        String added = get("/api/catalog?size=1", null).header("ETag");
        assertNotEquals(etag, added);

        jdbc.sql("update title set title = title || ' (2nd ed.)' where id = :id").param("id", book.titleId()).update();
        String edited = get("/api/catalog?size=1", null).header("ETag");
        assertNotEquals(added, edited);

        jdbc.sql("delete from copy where title_id = :id").param("id", book.titleId()).update();
        jdbc.sql("delete from title where id = :id").param("id", book.titleId()).update();
        assertNotEquals(edited, get("/api/catalog?size=1", null).header("ETag"));
    }

    @Test
    void gzipWhenTheClientAcceptsItAndTheSizeIsChecked() throws Exception {
        newTitle(1);
        MockHttpServletResponse zipped = mvc.perform(MockMvcRequestBuilders.get("/api/catalog?size=5").header("Accept-Encoding", "gzip"))
                .andReturn().getResponse();
        assertEquals(200, zipped.getStatus());
        assertEquals("gzip", zipped.getHeader("Content-Encoding"));
        byte[] plain = new GZIPInputStream(new ByteArrayInputStream(zipped.getContentAsByteArray())).readAllBytes();
        assertTrue(json.readTree(plain).get("items").size() >= 1);

        assertNull(get("/api/catalog?size=5", null).header("Content-Encoding"), "plain without Accept-Encoding");
        assertTrue(get("/api/catalog?size=999999", null).body().get("items").size() <= 5000, "size is capped");
        assertEquals("VALIDATION_FAILED", get("/api/catalog?size=0", null).code());
        assertEquals("VALIDATION_FAILED", get("/api/catalog?after=not-a-uuid", null).code());
    }
}
