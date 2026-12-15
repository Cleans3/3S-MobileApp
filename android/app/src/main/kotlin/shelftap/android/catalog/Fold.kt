package shelftap.android.catalog

import java.text.Normalizer
import java.util.Locale

/**
 * The one rule that turns text into search words, used for the books on the phone and for what the member types: lower case, tone and
 * vowel marks dropped, đ as d, anything but a-z and 0-9 splits words. "Đường Kách Mệnh" and "duong kach menh" are the same words.
 */
object Fold {
    private val marks = Regex("\\p{Mn}+")
    private val nonWord = Regex("[^a-z0-9]+")
    private val isbnLike = Regex("[0-9][0-9 -]*[0-9xX]?")

    fun text(s: String): String =
        marks.replace(Normalizer.normalize(s.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    fun terms(s: String): List<String> = text(s).split(nonWord).filter { it.isNotEmpty() }

    fun words(s: String): String = terms(s).joinToString(" ")

    /** The words of a search; an ISBN typed with dashes or spaces is one word (books index the ISBN's digits). At most [MAX_TERMS]. */
    fun query(input: String): List<String> {
        val s = input.trim()
        if (isbnLike.matches(s)) return listOf(s.filter { it.isDigit() || it == 'x' || it == 'X' }.lowercase(Locale.ROOT))
        return terms(s).take(MAX_TERMS)
    }

    private const val MAX_TERMS = 8
}
