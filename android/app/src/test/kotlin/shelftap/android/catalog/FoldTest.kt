package shelftap.android.catalog

import kotlin.test.assertEquals
import org.junit.Test

/** The folding rule shared by the books on the phone and the member's search. */
class FoldTest {
    @Test
    fun vietnameseFoldsToPlainLowerCaseWords() {
        assertEquals("duong kach menh", Fold.text("Đường Kách Mệnh"))
        assertEquals("tieng viet uu o d", Fold.words("Tiếng Việt: ưu, ơ — đ!"))
        assertEquals("e", Fold.text("e" + Char(0x301)), "a combining mark typed on its own")
        assertEquals("de men phieu luu ky", Fold.words("Dế Mèn phiêu lưu ký"))
    }

    @Test
    fun queryWordsAndIsbn() {
        assertEquals(listOf("de", "men"), Fold.query("  Dế   Mèn "))
        assertEquals(listOf("9780990000013"), Fold.query("978-0-99000001-3"))
        assertEquals(listOf("978099"), Fold.query("978 099"))
        assertEquals(emptyList(), Fold.query("  ?! -- "))
        // Only a-z and 0-9 reach the FTS MATCH expression: no quotes, operators or column names from the member.
        assertEquals(listOf("drop", "table", "title", "near"), Fold.query("'; DROP TABLE title: NEAR \"*"))
        assertEquals(8, Fold.query("a b c d e f g h i j").size)
    }
}
