package shelftap.android.catalog

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.random.Random
import kotlin.test.assertTrue
import org.junit.Test
import shelftap.android.api.CatalogEntry

/**
 * The course target "offline search over 100k books under 50 ms": 100,000 generated Vietnamese titles loaded the way a sync loads them
 * (5,000 per chunk), then 300 searches of the kinds members type, timed one by one. Results go to logcat (tag OfflineSearchBench) and
 * are written up in optimization/offline-search.md.
 */
class OfflineSearchBenchmark {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun searchOver100kBooksStaysUnder50ms() {
        val name = "catalog-bench.db"
        context.deleteDatabase(name)
        val db = OfflineCatalog(context, name)
        try {
            val rnd = Random(42)
            val books = List(BOOKS) { i -> book(rnd, i) }
            val loadStart = System.nanoTime()
            db.beginStaging()
            books.chunked(CatalogSync.CHUNK).forEach(db::stage)
            db.commit("bench")
            val loadMs = (System.nanoTime() - loadStart) / 1_000_000
            val sizeKb = context.getDatabasePath(name).length() / 1024

            val queries = List(WARMUP + QUERIES) { query(rnd, books[rnd.nextInt(BOOKS)]) }
            queries.take(WARMUP).forEach { db.search(it) }
            val timed = queries.drop(WARMUP).map { q ->
                val t = System.nanoTime()
                val hits = db.search(q).size
                Triple(q, (System.nanoTime() - t) / 1_000_000.0, hits)
            }
            val ms = timed.map { it.second }.sorted()
            fun pct(p: Double) = ms[((ms.size - 1) * p).toInt()]
            val slowest = timed.sortedByDescending { it.second }.take(5).joinToString { "'${it.first}' ${"%.1f".format(it.second)} ms" }
            val empty = timed.count { it.third == 0 }
            val report = "books=$BOOKS load=${loadMs}ms db=${sizeKb}KB queries=${ms.size} " +
                "p50=${"%.2f".format(pct(0.5))}ms p95=${"%.2f".format(pct(0.95))}ms max=${"%.2f".format(ms.last())}ms " +
                "mean=${"%.2f".format(ms.average())}ms noHits=$empty slowest=[$slowest]"
            Log.i(TAG, report)
            assertTrue(pct(0.95) < TARGET_MS, report)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    /** A title of 2 to 5 syllables, 1 or 2 authors, 1 or 2 subjects, a 13-digit ISBN. */
    private fun book(rnd: Random, i: Int) = CatalogEntry(
        titleId = "b%06d".format(i),
        isbn = "978" + "%010d".format(rnd.nextLong(10_000_000_000L)),
        title = List(2 + rnd.nextInt(4)) { SYLLABLES.random(rnd) }.joinToString(" ").replaceFirstChar { it.uppercase() },
        authors = List(1 + rnd.nextInt(2)) { "${SURNAMES.random(rnd)} ${MIDDLE.random(rnd)} ${GIVEN.random(rnd)}" },
        subjects = List(1 + rnd.nextInt(2)) { SUBJECTS.random(rnd) },
    )

    /** What a member types: part of a title as it is being typed, a whole word, two letters, an author, an ISBN start. */
    private fun query(rnd: Random, b: CatalogEntry): String {
        val words = b.title.split(" ")
        return when (rnd.nextInt(100)) {
            in 0..39 -> words.take(2).let { it.dropLast(1) + it.last().take(2 + rnd.nextInt(3)) }.joinToString(" ")
            in 40..59 -> words.random(rnd)
            in 60..74 -> Fold.text(words.random(rnd)).take(2)
            in 75..89 -> b.authors.first().split(" ").let { "${it.first()} ${it.last()}" }
            else -> b.isbn.take(6 + rnd.nextInt(4))
        }
    }

    private companion object {
        const val TAG = "OfflineSearchBench"
        const val BOOKS = 100_000
        const val WARMUP = 30
        const val QUERIES = 300
        const val TARGET_MS = 50.0
        val SYLLABLES = ("người đời sông núi trăng hoa lửa đất trời biển xanh đỏ vàng tình yêu nhớ thương mẹ cha con em anh chị " +
            "lịch sử văn học thơ truyện ký tiểu thuyết khoa học kinh tế quản trị lập trình máy tính dữ liệu toán lý hóa sinh " +
            "Việt Nam Hà Nội Sài Gòn Huế miền quê phố chợ làng xóm mùa xuân hạ thu đông đường về nhà cũ mới ngày đêm giấc mơ " +
            "chiến tranh hòa bình tuổi trẻ học trò thầy cô bạn bè gió mưa nắng rừng cây lá chim cá hành trình khám phá bí mật").split(" ")
        val SURNAMES = "Nguyễn Trần Lê Phạm Hoàng Huỳnh Phan Vũ Võ Đặng Bùi Đỗ Hồ Ngô Dương Lý".split(" ")
        val MIDDLE = "Văn Thị Hữu Đức Minh Ngọc Thanh Quốc Xuân Thu".split(" ")
        val GIVEN = "An Bình Chi Dũng Giang Hà Hải Hạnh Hùng Khoa Lan Linh Long Mai Nam Phúc Quân Sơn Tâm Trang Tuấn Vy".split(" ")
        val SUBJECTS = listOf("Văn học Việt Nam", "Thơ", "Thiếu nhi", "Lịch sử", "Khoa học", "Kinh tế", "Tin học", "Tâm lý", "Triết học",
            "Nghệ thuật", "Du lịch", "Ngoại ngữ", "Y học", "Giáo dục", "Pháp luật")
    }
}
