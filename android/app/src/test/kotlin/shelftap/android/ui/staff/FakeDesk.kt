package shelftap.android.ui.staff

import shelftap.android.api.ApiException
import shelftap.android.api.Belongs
import shelftap.android.api.ClearRow
import shelftap.android.api.CodeRequest
import shelftap.android.api.CopyItem
import shelftap.android.api.CopyTagRequest
import shelftap.android.api.DeskCopy
import shelftap.android.api.DeskLookup
import shelftap.android.api.DeskReturnRequest
import shelftap.android.api.ErrorCode
import shelftap.android.api.ExitCheck
import shelftap.android.api.HoldRow
import shelftap.android.api.NewCopyRequest
import shelftap.android.api.NewTitleRequest
import shelftap.android.api.ReturnResult
import shelftap.android.api.StaffApi
import shelftap.android.api.StaffPasswordRequest
import shelftap.android.api.TitleDetail

/**
 * The server's tagging rules in memory (a tag is on one copy only), plus one-line stubs for the other calls. [loseNextAnswer]
 * makes the next save happen and then fail as a dropped connection.
 */
internal open class FakeDesk : StaffApi {
    val copies = mutableListOf<CopyItem>()
    val calls = mutableListOf<String>()
    var loseNextAnswer = false
    var failNextSave = false

    fun add(id: String, tagId: String? = null, onLoan: Boolean = false) =
        CopyItem(id, "t1", "BC-$id", tagId, null, onLoan = onLoan).also { copies += it }

    override suspend fun lookup(code: String): DeskLookup {
        if (code == ISBN) return found(null)
        val copy = copies.firstOrNull { it.tagId == code || it.barcode == code } ?: throw notFound()
        return found(DeskCopy(copy.copyId, copy.barcode, copy.tagId, copy.shelf, copy.status, copy.onLoan, belongs = Belongs.OPEN_SHELF))
    }

    override suspend fun copies(titleId: String): List<CopyItem> = copies.sortedBy { it.barcode }

    override suspend fun createCopy(titleId: String, body: NewCopyRequest): CopyItem {
        calls += "create ${body.tagId} ${body.shelf}"
        beforeSave()
        if (copies.any { it.tagId == body.tagId }) throw conflict()
        val copy = CopyItem("c${copies.size + 1}", titleId, "ST-${copies.size + 1}", body.tagId, body.shelf)
        copies += copy
        afterSave()
        return copy
    }

    override suspend fun tagCopy(copyId: String, body: CopyTagRequest): CopyItem {
        calls += "tag $copyId ${body.tagId} ${body.replace}"
        beforeSave()
        val i = copies.indexOfFirst { it.copyId == copyId }
        val copy = copies[i]
        val taken = copies.any { it.tagId == body.tagId && it.copyId != copyId }
        if (taken || copy.onLoan || (copy.tagId != null && copy.tagId != body.tagId && !body.replace)) throw conflict()
        copies[i] = copy.copy(tagId = body.tagId)
        afterSave()
        return copies[i]
    }

    private fun beforeSave() {
        if (failNextSave) {
            failNextSave = false
            throw ApiException.Network(java.io.IOException("not sent"))
        }
    }

    private fun afterSave() {
        if (loseNextAnswer) {
            loseNextAnswer = false
            throw ApiException.Network(java.io.IOException("answer lost"))
        }
    }

    fun found(copy: DeskCopy?, titleId: String = "t1", title: String = "Dune") = DeskLookup(copy, titleId, title, listOf("Herbert"), ISBN)

    override suspend fun exitCheck(body: CodeRequest): ExitCheck = throw notFound()
    override suspend fun toHoldsShelf(body: CodeRequest): HoldRow = throw conflict()
    override suspend fun toOpenShelf(body: CodeRequest): DeskCopy = throw conflict()
    override suspend fun holds(): List<HoldRow> = emptyList()
    override suspend fun toClear(): List<ClearRow> = emptyList()
    override suspend fun takeReturn(body: DeskReturnRequest): ReturnResult = throw notFound()
    override suspend fun createTitle(body: NewTitleRequest): TitleDetail =
        TitleDetail("t2", body.isbn, body.title, body.authors, body.subjects, null, 0, 0).also { calls += "title ${body.isbn} ${body.authors}" }
    override suspend fun changePassword(body: StaffPasswordRequest) = Unit

    companion object {
        const val ISBN = "9780441172719"
        fun notFound() = ApiException.Http(404, ErrorCode.NOT_FOUND, null)
        fun conflict() = ApiException.Http(409, ErrorCode.CONFLICT, null)
    }
}
