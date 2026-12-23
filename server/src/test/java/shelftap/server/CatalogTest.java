package shelftap.server;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogTest extends IntegrationTest {

    @Test
    void searchMatchesTitleAuthorIsbnAndSubjectCaseInsensitively() throws Exception {
        String word = "Zephyr" + randomHex(3);
        TitleFixture book = newTitle("The " + word + " Atlas", 2);
        jdbc.sql("update title set authors = array['Ada " + word + "son'], subjects = array['Cartography " + word + "'] where id = :id")
                .param("id", book.titleId()).update();
        String isbn = jdbc.sql("select isbn from title where id = :id").param("id", book.titleId()).query(String.class).single();

        for (String q : new String[]{word.toLowerCase(), word.toUpperCase(), "ada " + word.toLowerCase() + "son", "cartography", isbn}) {
            JsonNode page = get("/api/titles?q=" + q, null).body();
            assertTrue(page.get("total").asLong() >= 1, q);
            assertTrue(contains(page, book.titleId()), q);
        }
        JsonNode hit = get("/api/titles?q=" + word, null).body().get("items").get(0);
        assertEquals(book.titleId().toString(), hit.get("titleId").asString());
        assertEquals(2, hit.get("copiesAvailable").asInt());
        assertTrue(hit.get("coverUrl").isNull());
        assertEquals(1, hit.get("authors").size());
    }

    @Test
    void pagingAndTheSizeCap() throws Exception {
        String word = "Pager" + randomHex(3);
        for (int i = 0; i < 5; i++) {
            newTitle(word + " " + i, 1);
        }
        JsonNode first = get("/api/titles?q=" + word + "&page=0&size=2", null).body();
        assertEquals(5, first.get("total").asLong());
        assertEquals(2, first.get("items").size());
        assertEquals(0, first.get("page").asInt());
        assertEquals(2, first.get("size").asInt());
        assertEquals(1, get("/api/titles?q=" + word + "&page=2&size=2", null).body().get("items").size());
        assertEquals(50, get("/api/titles?size=500", null).body().get("size").asInt());
        assertEquals("VALIDATION_FAILED", get("/api/titles?size=0", null).code());
        assertEquals("VALIDATION_FAILED", get("/api/titles?page=-1", null).code());
        assertEquals("VALIDATION_FAILED", get("/api/titles?q=" + "x".repeat(101), null).code());
        assertEquals("VALIDATION_FAILED", get("/api/titles?page=abc", null).code());
    }

    @Test
    void likeWildcardsAndSqlInjectionAreInert() throws Exception {
        String word = "Wild" + randomHex(3);
        TitleFixture percent = newTitle(word + " 100% done", 1);
        TitleFixture plain = newTitle(word + " plain", 1);

        // MockMvc percent-encodes the template, so a raw % reaches the server as the literal character.
        JsonNode withPercent = get("/api/titles?q=" + word + " 100%", null).body();
        assertTrue(contains(withPercent, percent.titleId()));
        assertTrue(!contains(withPercent, plain.titleId()), "% is a literal here, not a wildcard");
        JsonNode underscore = get("/api/titles?q=" + word + "_", null).body();
        assertEquals(0, underscore.get("items").size(), "_ is a literal here, not a wildcard");

        Res injected = get("/api/titles?q='; drop table title; --", null);
        assertEquals(200, injected.status());
        assertEquals(0, injected.body().get("total").asLong());
        assertEquals(200, get("/api/titles/" + plain.titleId(), null).status(), "table still there");
    }

    /** Under 3 characters the search reads the table instead of the trigram indexes (Catalog.MATCH_SCAN): same matching, same escaping. */
    @Test
    void aShortSearchMatchesLikeALongOneAndKeepsWildcardsLiteral() throws Exception {
        String word = "Qx" + randomHex(3);
        TitleFixture marked = newTitle(word + " %_ mark", 1);
        TitleFixture plain = newTitle(word + " ab mark", 1);

        JsonNode literal = get("/api/titles?q=%_", null).body();
        assertTrue(contains(literal, marked.titleId()), "the two characters % and _ are found as written");
        assertTrue(!contains(literal, plain.titleId()), "% and _ are not wildcards on the short path either");
        assertEquals(jdbc.sql("select count(*) from title where title like '%!%!_%' escape '!'").query(Long.class).single(),
                literal.get("total").asLong());

        JsonNode twoLetters = get("/api/titles?q=" + word.substring(0, 2).toUpperCase(), null).body();
        assertEquals(jdbc.sql("select count(*) from title where shelftap_fold(title) like :p or shelftap_fold(isbn) like :p"
                        + " or shelftap_fold(array_to_string(authors, ' ')) like :p or shelftap_fold(array_to_string(subjects, ' ')) like :p")
                        .param("p", "%" + word.substring(0, 2).toLowerCase() + "%").query(Long.class).single(),
                twoLetters.get("total").asLong(), "a two-letter search counts every field, folded, as a long one does");
    }

    @Test
    void detailShowsCopyCounts() throws Exception {
        TitleFixture book = newTitle(3);
        Session member = login(newMember());
        post("/api/loans", java.util.Map.of("tagId", book.tagIds().get(0)), member.access());

        JsonNode detail = get("/api/titles/" + book.titleId(), null).body();
        assertEquals(3, detail.get("copiesTotal").asInt());
        assertEquals(2, detail.get("copiesAvailable").asInt());
        assertEquals(book.title(), detail.get("title").asString());

        assertEquals("NOT_FOUND", get("/api/titles/" + UUID.randomUUID(), null).code());
        assertEquals("VALIDATION_FAILED", get("/api/titles/not-a-uuid", null).code());
    }

    @Test
    void searchFoldsVietnameseDiacriticsAndDd() throws Exception {
        String tag = randomHex(3);
        TitleFixture kieu = newTitle("Truyện Kiều " + tag, 1);
        jdbc.sql("update title set authors = array['Nguyễn Du'], subjects = array['Văn học Việt Nam'] where id = :id")
                .param("id", kieu.titleId()).update();
        TitleFixture duong = newTitle("Đường Kách Mệnh " + tag, 1);
        jdbc.sql("update title set authors = array['Đoàn Trần Nghiệp'], subjects = array['Lịch sử Đảng'] where id = :id")
                .param("id", duong.titleId()).update();

        for (String q : new String[]{
                "truyen kieu " + tag, "TRUYEN KIEU " + tag, "Truyện Kiều " + tag,
                "nguyen du", "van hoc viet nam"
        }) {
            JsonNode page = get("/api/titles?q=" + q, null).body();
            assertTrue(contains(page, kieu.titleId()), q);
        }
        for (String q : new String[]{
                "duong kach menh " + tag, "Đường Kách Mệnh " + tag,
                "doan tran nghiep", "lich su dang"
        }) {
            JsonNode page = get("/api/titles?q=" + q, null).body();
            assertTrue(contains(page, duong.titleId()), q);
        }
    }

    @Test
    void aScannedBarcodeOrIsbnFindsTheTitle() throws Exception {
        TitleFixture book = newTitle(1);
        String isbn = jdbc.sql("select isbn from title where id = :id").param("id", book.titleId()).query(String.class).single();
        String barcode = jdbc.sql("select barcode from copy where id = :id").param("id", book.copyIds().get(0)).query(String.class).single();
        for (String code : new String[]{barcode, isbn}) {
            Res found = get("/api/catalog/lookup?code=" + code, null);
            assertEquals(200, found.status(), code);
            assertEquals(book.titleId().toString(), found.body().get("titleId").asString());
        }

        jdbc.sql("update title set isbn = '978-604-' || substr(isbn, 7) where id = :id").param("id", book.titleId()).update();
        String hyphenated = jdbc.sql("select replace(isbn, '-', '') from title where id = :id").param("id", book.titleId()).query(String.class).single();
        assertEquals(200, get("/api/catalog/lookup?code=" + hyphenated, null).status(), "stored with hyphens, scanned without");

        assertEquals("NOT_FOUND", get("/api/catalog/lookup?code=NO-SUCH-CODE", null).code());
        for (String bad : new String[]{"/api/catalog/lookup", "/api/catalog/lookup?code= ", "/api/catalog/lookup?code=" + "9".repeat(41)}) {
            Res res = get(bad, null);
            assertEquals(400, res.status(), bad);
            assertEquals("VALIDATION_FAILED", res.code());
        }
    }

    private static boolean contains(JsonNode page, UUID titleId) {
        for (JsonNode item : page.get("items")) {
            if (item.get("titleId").asString().equals(titleId.toString())) {
                return true;
            }
        }
        return false;
    }
}
