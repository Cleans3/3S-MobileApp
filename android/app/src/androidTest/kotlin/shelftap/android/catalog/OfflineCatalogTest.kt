package shelftap.android.catalog

import androidx.test.platform.app.InstrumentationRegistry
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import shelftap.android.api.CatalogEntry
import shelftap.android.api.TitleSummary

/** The catalog saved on the phone: folded word-start search over title, author, subject and ISBN, and the staged swap of a sync. */
class OfflineCatalogTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "catalog-test.db"
    private lateinit var db: OfflineCatalog

    private val kieu = CatalogEntry("kieu", "9780990000013", "Truyện Kiều", listOf("Nguyễn Du"), listOf("Thơ", "Văn học Việt Nam"))
    private val deMen = CatalogEntry("demen", "9780990000020", "Dế Mèn phiêu lưu ký", listOf("Tô Hoài"), listOf("Thiếu nhi", "Văn học Việt Nam"))
    private val other = CatalogEntry("other", "9780990000037", "Clean Code", listOf("Robert C. Martin"), listOf("Software"))

    @Before
    fun open() {
        context.deleteDatabase(name)
        db = OfflineCatalog(context, name)
    }

    @After
    fun close() {
        db.close()
        context.deleteDatabase(name)
    }

    private fun load(version: String, vararg books: CatalogEntry) {
        db.beginStaging()
        db.stage(books.toList())
        db.commit(version)
    }

    private fun ids(found: List<TitleSummary>) = found.map { it.titleId }

    @Test
    fun emptyBeforeTheFirstSync() {
        assertNull(db.version())
        assertEquals(emptyList(), db.search(""))
        assertEquals(emptyList(), db.search("kieu"))
    }

    @Test
    fun findsByFoldedWordStartsInTitleAuthorSubjectAndIsbn() {
        load("v1", kieu, deMen, other)
        assertEquals(listOf("kieu"), ids(db.search("truyen kieu")))
        assertEquals(listOf("kieu"), ids(db.search("Truyện Kiều")))
        assertEquals(listOf("kieu"), ids(db.search("TRUY")), "a word being typed")
        assertEquals(listOf("demen"), ids(db.search("to hoa")), "author")
        assertEquals(listOf("demen"), ids(db.search("đế mèn")), "đ typed for d still finds it")
        assertEquals(setOf("kieu", "demen"), ids(db.search("van hoc viet")).toSet(), "subject")
        assertEquals(listOf("demen"), ids(db.search("978-0-99000002")), "ISBN with dashes")
        assertEquals(listOf("other"), ids(db.search("clean martin")), "title and author words together")
        assertEquals(emptyList(), ids(db.search("kieu hoai")), "every word must match")
        val hit = db.search("kieu").single()
        assertEquals(listOf("Nguyễn Du"), hit.authors)
        assertEquals(listOf("Thơ", "Văn học Việt Nam"), hit.subjects)
        assertEquals("9780990000013", hit.isbn)
        assertEquals(OfflineCatalog.COPIES_UNKNOWN, hit.copiesAvailable)
    }

    @Test
    fun booksWithTheWordsInTheirTitleComeFirst() {
        load("v1", CatalogEntry("a", "1", "Lịch sử Hà Nội", listOf("Kiều Văn")), CatalogEntry("b", "2", "Kiều và thơ"))
        assertEquals(listOf("b", "a"), ids(db.search("kieu")))
    }

    @Test
    fun aStagedCatalogIsInvisibleUntilCommittedThenReplacesTheOldOne() {
        load("v1", kieu)
        db.beginStaging()
        db.stage(listOf(deMen))
        assertEquals(listOf("kieu"), ids(db.search("")))
        assertEquals("v1", db.version())
        db.commit("v2")
        assertEquals(listOf("demen"), ids(db.search("")))
        assertEquals(emptyList(), db.search("kieu"))
        assertEquals("v2", db.version())
    }

    @Test
    fun searchSyntaxTypedByTheMemberIsInert() {
        load("v1", kieu)
        assertEquals(emptyList(), db.search("\" OR * NEAR title: -kieu"))
        assertEquals(listOf("kieu"), ids(db.search("kieu*")))
    }
}
