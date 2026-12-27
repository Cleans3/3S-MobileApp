package shelftap.android.ui.staff

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import shelftap.android.R
import shelftap.android.api.ApiException
import shelftap.android.api.CopyItem
import shelftap.android.api.CopyStatus
import shelftap.android.api.CopyTagRequest
import shelftap.android.api.DeskLookup
import shelftap.android.api.ErrorCode
import shelftap.android.api.NewCopyRequest
import shelftap.android.api.NewTitleRequest
import shelftap.android.data.StaffRepository
import shelftap.android.ui.UiText
import shelftap.android.ui.uiText
import shelftap.android.ui.userMessage

data class EnrolTitle(val titleId: String, val title: String, val authors: List<String>, val isbn: String, val coverUrl: String?)

/** What the next sticker goes to. */
sealed interface EnrolTarget {
    data object NewCopy : EnrolTarget

    /** [scanned]: the librarian read this copy's own barcode, so the next book is read the same way. */
    data class Existing(val copy: CopyItem, val scanned: Boolean = false) : EnrolTarget
}

/** A sticker whose save got no answer: it may or may not be on the server. */
data class Unconfirmed(val tagId: String, val target: EnrolTarget)

sealed interface EnrolProblem {
    /** A blank sticker before any book was chosen. */
    data object ScanBookFirst : EnrolProblem
    data object ChooseCopy : EnrolProblem

    /** The sticker is already on a book. */
    data class TagInUse(val at: DeskLookup) : EnrolProblem

    /** The chosen copy wears another sticker: [tagId] replaces it only when the librarian says so. */
    data class CopyHasTag(val copy: CopyItem, val tagId: String) : EnrolProblem
    data class CopyOnLoan(val barcode: String) : EnrolProblem
    data class UnknownCode(val code: String) : EnrolProblem

    /** Another sticker or book while one save is unconfirmed. */
    data object ConfirmFirst : EnrolProblem
    data class Failed(val message: UiText) : EnrolProblem
}

data class EnrolState(
    val title: EnrolTitle? = null,
    val copies: List<CopyItem> = emptyList(),
    val target: EnrolTarget? = null,
    /** For new copies; kept from title to title. */
    val shelf: String = "",
    /** An ISBN the library does not know yet: the short form is open. */
    val newIsbn: String? = null,
    val busy: Boolean = false,
    /** The last sticker that was saved, and how many were; the count drives the buzz. */
    val saved: CopyItem? = null,
    val savedTitle: String = "",
    val savedCount: Int = 0,
    val unconfirmed: Unconfirmed? = null,
    val problem: EnrolProblem? = null,
)

/** A copy that can take its first sticker. */
internal fun CopyItem.needsTag() = tagId == null && status == CopyStatus.LENDABLE && !onLoan

private val ISBN = Regex("97[89]\\d{10}|\\d{9}[\\dX]")

/** The ISBN in a scanned code, or null: an ISBN the library does not have opens the new-title form, any other code does not. */
internal fun isbnOf(code: String): String? = code.filterNot { it == '-' || it == ' ' }.uppercase().takeIf { ISBN.matches(it) }

/**
 * The tagging loop (Thêm sách, gắn thẻ). Scan a book once, then tap sticker after sticker: each good tap is saved and the screen
 * stays on the same title and shelf.
 *
 * A save may lose its answer. A tag is on one copy only (the server refuses a second), so tapping the same sticker again is safe:
 * the refusal is looked up, and a copy of this title that was not there before is the first try's. Until that is settled, nothing
 * else is saved, so one book cannot end up as two copies.
 */
class EnrolViewModel(private val desk: StaffRepository) : ViewModel() {
    private val _state = MutableStateFlow(EnrolState())
    val state: StateFlow<EnrolState> = _state.asStateFlow()

    fun scanned(code: BookCode) = if (code.isTag) tapped(code.value) else open(code.value)

    fun notABook() = _state.update { it.copy(problem = EnrolProblem.Failed(uiText(R.string.err_not_book_tag))) }

    fun setShelf(shelf: String) = _state.update { it.copy(shelf = shelf.take(SHELF_MAX)) }

    fun choose(target: EnrolTarget) = _state.update {
        if (it.busy || it.unconfirmed != null) it else it.copy(target = target, problem = null)
    }

    /** Leaves the title (or the form); the shelf stays for the next one. */
    fun otherBook() = _state.update {
        if (it.busy || it.unconfirmed != null) it else EnrolState(shelf = it.shelf, savedCount = it.savedCount)
    }

    /** A copy barcode or an ISBN. */
    fun open(code: String) {
        if (refuseWhileUnsettled()) return
        work {
            val found = try {
                desk.call { lookup(code) }
            } catch (e: ApiException.Http) {
                if (e.status != 404) throw e
                val isbn = isbnOf(code)
                _state.update {
                    // Any other unknown code changes nothing: a mis-read must not close the book being tagged.
                    if (isbn == null) it.copy(problem = EnrolProblem.UnknownCode(code))
                    else EnrolState(shelf = it.shelf, savedCount = it.savedCount, newIsbn = isbn)
                }
                return@work
            }
            show(found)
        }
    }

    fun createTitle(title: String, authors: String, subjects: String) {
        val isbn = _state.value.newIsbn ?: return
        work {
            val request = NewTitleRequest(isbn, title.trim(), list(authors), list(subjects))
            try {
                val made = desk.call { createTitle(request) }
                _state.update {
                    EnrolState(
                        title = EnrolTitle(made.titleId, made.title, made.authors, made.isbn, made.coverUrl),
                        target = EnrolTarget.NewCopy, shelf = it.shelf, savedCount = it.savedCount,
                    )
                }
            } catch (e: ApiException.Http) {
                if (e.code != ErrorCode.CONFLICT) throw e
                show(desk.call { lookup(isbn) }) // it is there already, perhaps from a try whose answer was lost
            }
        }
    }

    fun tapped(tagId: String) {
        val s = _state.value
        if (s.busy) return
        val pending = s.unconfirmed
        when {
            pending != null && pending.tagId != tagId -> _state.update { it.copy(problem = EnrolProblem.ConfirmFirst) }
            pending != null -> save(tagId, pending.target)
            s.saved?.tagId == tagId -> _state.update { it.copy(problem = null) } // the sticker just done is still in the field
            s.title == null || s.target == null -> work {
                val used = whoHas(tagId)
                val missing = if (s.title == null) EnrolProblem.ScanBookFirst else EnrolProblem.ChooseCopy
                _state.update { it.copy(problem = used?.let { u -> EnrolProblem.TagInUse(u) } ?: missing) }
            }
            else -> save(tagId, s.target)
        }
    }

    /** The librarian agreed: the chosen copy's old sticker is replaced. */
    fun replaceTag() {
        val problem = _state.value.problem as? EnrolProblem.CopyHasTag ?: return
        save(problem.tagId, EnrolTarget.Existing(problem.copy), replace = true)
    }

    /** Gives up on the unconfirmed sticker; the copies are read again, so that one that was saved after all shows. */
    fun skipUnconfirmed() {
        val title = _state.value.title ?: return
        if (_state.value.busy) return
        _state.update { it.copy(unconfirmed = null, problem = null) }
        work {
            val copies = desk.call { copies(title.titleId) }
            _state.update { it.copy(copies = copies, target = defaultTarget(copies)) }
        }
    }

    private fun refuseWhileUnsettled(): Boolean {
        if (_state.value.unconfirmed == null) return false
        _state.update { it.copy(problem = EnrolProblem.ConfirmFirst) }
        return true
    }

    private suspend fun show(found: DeskLookup) {
        val copies = desk.call { copies(found.titleId) }
        val scanned = found.copy?.let { c -> copies.firstOrNull { it.copyId == c.copyId } }
        _state.update {
            EnrolState(
                title = EnrolTitle(found.titleId, found.title, found.authors, found.isbn, found.coverUrl),
                copies = copies,
                target = scanned?.let { c -> EnrolTarget.Existing(c, scanned = true) } ?: defaultTarget(copies),
                shelf = it.shelf, savedCount = it.savedCount,
            )
        }
    }

    private fun defaultTarget(copies: List<CopyItem>): EnrolTarget =
        copies.firstOrNull { it.needsTag() }?.let { EnrolTarget.Existing(it) } ?: EnrolTarget.NewCopy

    /** The book that wears [tagId], or null. */
    private suspend fun whoHas(tagId: String): DeskLookup? =
        try {
            desk.call { lookup(tagId) }.takeIf { it.copy?.tagId == tagId }
        } catch (e: ApiException.Http) {
            if (e.status != 404) throw e
            null
        }

    private fun save(tagId: String, target: EnrolTarget, replace: Boolean = false) {
        val title = _state.value.title ?: return
        work {
            try {
                val copy = when (target) {
                    EnrolTarget.NewCopy -> {
                        val shelf = _state.value.shelf.trim().ifEmpty { null }
                        desk.call { createCopy(title.titleId, NewCopyRequest(tagId, shelf)) }
                    }
                    is EnrolTarget.Existing -> desk.call { tagCopy(target.copy.copyId, CopyTagRequest(tagId, replace)) }
                }
                saved(copy, target)
            } catch (e: ApiException) {
                if (e is ApiException.Http && e.code == ErrorCode.CONFLICT) return@work refused(tagId, target, title)
                // No answer, or a server error: the save may have happened.
                if (e is ApiException.Network || (e is ApiException.Http && e.status >= 500)) {
                    _state.update { it.copy(unconfirmed = Unconfirmed(tagId, target)) }
                }
                throw e
            }
        }
    }

    /** 409: the sticker is taken, or the copy cannot take it. */
    private suspend fun refused(tagId: String, target: EnrolTarget, title: EnrolTitle) {
        val at = whoHas(tagId) // a failure here leaves [EnrolState.unconfirmed] as it was
        val copy = at?.copy
        if (at != null && copy != null) {
            val ours = at.titleId == title.titleId && when (target) {
                is EnrolTarget.Existing -> copy.copyId == target.copy.copyId
                EnrolTarget.NewCopy -> _state.value.copies.none { it.copyId == copy.copyId }
            }
            if (ours) {
                saved(CopyItem(copy.copyId, at.titleId, copy.barcode, copy.tagId, copy.shelf, copy.status, copy.onLoan), target)
            } else {
                _state.update { it.copy(unconfirmed = null, problem = EnrolProblem.TagInUse(at)) }
            }
            return
        }
        val copies = desk.call { copies(title.titleId) }
        val now = (target as? EnrolTarget.Existing)?.let { t -> copies.firstOrNull { it.copyId == t.copy.copyId } }
        val problem = when {
            now?.onLoan == true -> EnrolProblem.CopyOnLoan(now.barcode)
            now?.tagId != null -> EnrolProblem.CopyHasTag(now, tagId)
            else -> EnrolProblem.Failed(uiText(R.string.err_conflict))
        }
        _state.update { it.copy(copies = copies, unconfirmed = null, problem = problem) }
    }

    private fun saved(copy: CopyItem, target: EnrolTarget) = _state.update { s ->
        val copies = s.copies.filterNot { it.copyId == copy.copyId } + copy
        val next = when (target) {
            EnrolTarget.NewCopy -> EnrolTarget.NewCopy
            // Read by barcode: the next book has its own, and guessing a copy would put its sticker on the wrong record.
            is EnrolTarget.Existing -> if (target.scanned) null else defaultTarget(copies)
        }
        s.copy(
            copies = copies.sortedBy { it.barcode }, target = next, saved = copy, savedTitle = s.title?.title.orEmpty(),
            savedCount = s.savedCount + 1, unconfirmed = null, problem = null,
        )
    }

    /** One request at a time; a failure that nothing else explains is shown. */
    private fun work(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: ApiException) {
                _state.update { it.copy(problem = EnrolProblem.Failed(e.userMessage())) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun list(text: String) = text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    private companion object {
        const val SHELF_MAX = 30
    }
}
