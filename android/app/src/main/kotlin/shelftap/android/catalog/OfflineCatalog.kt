package shelftap.android.catalog

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import shelftap.android.api.CatalogEntry
import shelftap.android.api.TitleSummary

/**
 * The catalog on the phone, for searching without a connection: a table of the books and a contentless FTS4 index over their folded
 * words ([Fold]; Android's SQLite has FTS4 but not FTS5). Public catalog data only, nothing about the member. A sync writes into
 * staging tables and swaps them in with one transaction, so a search always sees one whole catalog, the old one until the new is in.
 */
class OfflineCatalog(context: Context, name: String = "catalog.db") : SQLiteOpenHelper(context, name, null, 1), CatalogStore {
    init {
        setWriteAheadLoggingEnabled(true) // searches read while a sync writes
    }

    override fun onCreate(db: SQLiteDatabase) {
        createTables(db, "")
        db.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    override fun version(): String? =
        readableDatabase.rawQuery("SELECT v FROM meta WHERE k = 'version'", null).use { if (it.moveToFirst()) it.getString(0) else null }

    override fun beginStaging() {
        writableDatabase.run {
            execSQL("DROP TABLE IF EXISTS book_new")
            execSQL("DROP TABLE IF EXISTS book_fts_new")
            createTables(this, "_new")
        }
    }

    override fun stage(items: List<CatalogEntry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val book = db.compileStatement("INSERT INTO book_new (title_id, isbn, title, authors, subjects, cover_url) VALUES (?, ?, ?, ?, ?, ?)")
            val fts = db.compileStatement("INSERT INTO book_fts_new (docid, title, rest) VALUES (?, ?, ?)")
            for (e in items) {
                book.clearBindings()
                book.bindString(1, e.titleId)
                book.bindString(2, e.isbn)
                book.bindString(3, e.title)
                book.bindString(4, e.authors.joinToString(SEP))
                book.bindString(5, e.subjects.joinToString(SEP))
                e.coverUrl?.let { book.bindString(6, it) }
                fts.bindLong(1, book.executeInsert())
                fts.bindString(2, Fold.words(e.title))
                fts.bindString(3, Fold.words((e.authors + e.subjects).joinToString(" ")) + " " + e.isbn.filter { it.isDigit() || it == 'X' }.lowercase())
                fts.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun commit(version: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("DROP TABLE book")
            db.execSQL("DROP TABLE book_fts")
            db.execSQL("ALTER TABLE book_new RENAME TO book")
            db.execSQL("ALTER TABLE book_fts_new RENAME TO book_fts")
            db.execSQL("INSERT OR REPLACE INTO meta (k, v) VALUES ('version', ?)", arrayOf(version))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Up to [limit] books for [query], each word matched as the start of a word: books with every word in the title first, then the
     * rest; a blank query lists the first books. Availability is unknown here ([COPIES_UNKNOWN]). Blocking: call off the main thread.
     */
    fun search(query: String, limit: Int = LIMIT): List<TitleSummary> {
        val db = readableDatabase
        val terms = Fold.query(query)
        if (terms.isEmpty()) return db.rawQuery("$SELECT ORDER BY id LIMIT $limit", null).use(::rows)
        // ponytail: each query stops at [limit] matches in index order, then the page is sorted. Fine for a page of results; a relevance
        // order over every match (matchinfo) is the upgrade if broad one-word searches need better ranking.
        val inTitle = db.rawQuery("$SELECT WHERE id IN (SELECT docid FROM book_fts WHERE book_fts MATCH ? LIMIT $limit)",
            arrayOf(terms.joinToString(" ") { "title:$it*" })).use(::rows)
        val rest = if (inTitle.size >= limit) emptyList() else db.rawQuery(
            "$SELECT WHERE id IN (SELECT docid FROM book_fts WHERE book_fts MATCH ? LIMIT ${limit + inTitle.size})",
            arrayOf(terms.joinToString(" ") { "$it*" }),
        ).use(::rows)
        val first = terms.first()
        val titleIds = inTitle.mapTo(HashSet()) { it.titleId }
        return (inTitle + rest.filter { it.titleId !in titleIds }).take(limit)
            .map { it to Fold.text(it.title) }
            .sortedWith(compareByDescending<Pair<TitleSummary, String>> { it.first.titleId in titleIds }
                .thenByDescending { it.second.startsWith(first) }
                .thenBy { it.second })
            .map { it.first }
    }

    /** [search] on the IO dispatcher. */
    suspend fun find(query: String): List<TitleSummary> = withContext(Dispatchers.IO) { search(query) }

    /** Exact ISBN lookup (digits + X, ignoring hyphens/spaces). Blocking: call off the main thread. */
    fun findTitleIdByIsbn(isbn: String): String? {
        val clean = isbn.filter { it.isDigit() || it == 'X' || it == 'x' }.uppercase()
        if (clean.isEmpty()) return null
        return readableDatabase.rawQuery(
            "SELECT title_id FROM book WHERE replace(replace(upper(isbn), '-', ''), ' ', '') = ? LIMIT 1",
            arrayOf(clean),
        ).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    /** [findTitleIdByIsbn] on the IO dispatcher. */
    suspend fun lookupIsbn(isbn: String): String? = withContext(Dispatchers.IO) { findTitleIdByIsbn(isbn) }

    /** Cached cover URLs by titleId for lists (such as reservations) whose API rows omit coverUrl. */
    fun coverUrls(titleIds: Collection<String>): Map<String, String> {
        if (titleIds.isEmpty()) return emptyMap()
        val db = readableDatabase
        val out = HashMap<String, String>()
        for (chunk in titleIds.distinct().chunked(500)) {
            val placeholders = chunk.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT title_id, cover_url FROM book WHERE title_id IN ($placeholders) AND cover_url IS NOT NULL",
                chunk.toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
            }
        }
        return out
    }

    /** [coverUrls] on the IO dispatcher. */
    suspend fun findCoverUrls(titleIds: Collection<String>): Map<String, String> = withContext(Dispatchers.IO) { coverUrls(titleIds) }

    private fun createTables(db: SQLiteDatabase, suffix: String) {
        db.execSQL("CREATE TABLE book$suffix (id INTEGER PRIMARY KEY, title_id TEXT NOT NULL, isbn TEXT NOT NULL, title TEXT NOT NULL, authors TEXT NOT NULL, subjects TEXT NOT NULL, cover_url TEXT)")
        // prefix: index 2- and 3-letter word starts too, so a short word being typed does not merge every term that starts with it.
        db.execSQL("CREATE VIRTUAL TABLE book_fts$suffix USING fts4(content=\"\", prefix=\"2,3\", title, rest)")
    }

    private fun rows(c: Cursor): List<TitleSummary> = buildList {
        while (c.moveToNext()) {
            add(TitleSummary(c.getString(0), c.getString(1), c.getString(2), split(c.getString(3)), split(c.getString(4)),
                if (c.isNull(5)) null else c.getString(5), COPIES_UNKNOWN))
        }
    }

    private fun split(s: String) = if (s.isEmpty()) emptyList() else s.split(SEP)

    companion object {
        /** [TitleSummary.copiesAvailable] of a book found on the phone: the count needs the server. */
        const val COPIES_UNKNOWN = -1
        const val LIMIT = 50
        private val SEP = Char(0x1f).toString() // unit separator: never inside a name
        private const val SELECT = "SELECT title_id, isbn, title, authors, subjects, cover_url FROM book"
    }
}
