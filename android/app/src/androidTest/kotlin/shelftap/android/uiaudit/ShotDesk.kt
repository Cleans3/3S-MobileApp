package shelftap.android.uiaudit

import java.io.IOException
import shelftap.android.api.ApiException
import shelftap.android.api.Belongs
import shelftap.android.api.ClearRow
import shelftap.android.api.CodeRequest
import shelftap.android.api.CopyHold
import shelftap.android.api.CopyItem
import shelftap.android.api.CopyTagRequest
import shelftap.android.api.DeskCopy
import shelftap.android.api.DeskLookup
import shelftap.android.api.DeskReturnRequest
import shelftap.android.api.ErrorCode
import shelftap.android.api.ExitCheck
import shelftap.android.api.Fine
import shelftap.android.api.HoldRow
import shelftap.android.api.Loan
import shelftap.android.api.NewCopyRequest
import shelftap.android.api.NewTitleRequest
import shelftap.android.api.ReturnResult
import shelftap.android.api.StaffApi
import shelftap.android.api.StaffPasswordRequest
import shelftap.android.api.TitleDetail

/** Fixed desk answers for the staff screenshots. A code picks the case. */
class ShotDesk : StaffApi {
    var loseNextAnswer = false
    private val long = "Nhập môn cơ sở dữ liệu quan hệ và thiết kế hệ thống thông tin thư viện"
    private val copies = mutableListOf(
        CopyItem("c-1", "t-1", "ST-000101", null, "A-02"),
        CopyItem("c-2", "t-1", "ST-000102", null, "A-02"),
        CopyItem("c-3", "t-1", "ST-000103", "E004015012345678", "A-02"),
    )

    private fun notFound() = ApiException.Http(404, ErrorCode.NOT_FOUND, null)
    private fun conflict() = ApiException.Http(409, ErrorCode.CONFLICT, null)

    private fun look(copy: DeskCopy?, title: String = long) =
        DeskLookup(copy, "t-1", title, listOf("Nguyễn Thị Minh Khai", "Trần Văn Bình"), ISBN)

    override suspend fun lookup(code: String): DeskLookup = when (code) {
        ISBN -> look(null)
        "BC-SHELF" -> look(DeskCopy("c-3", "ST-000103", "E004015012345678", "A-02", belongs = Belongs.OPEN_SHELF))
        "BC-LOAN" -> look(DeskCopy("c-4", "ST-000104", "E004015012345679", "B-11", onLoan = true, dueAt = "2026-12-30T10:00:00Z", belongs = Belongs.READER))
        "BC-HOLD" -> look(
            DeskCopy("c-5", "ST-000105", "E004015012345680", "C-07", hold = CopyHold("r-1", "PM-000123", "2026-12-31T10:00:00Z"), belongs = Belongs.HOLDS_SHELF),
            "Số đỏ",
        )
        "BC-HELD-RETURN", "BC-PLAIN-RETURN" -> look(
            DeskCopy("c-6", code, "E004015012345681", "D-01", belongs = if (code == "BC-HELD-RETURN") Belongs.HOLDS_SHELF else Belongs.OPEN_SHELF),
            if (code == "BC-HELD-RETURN") "Nhà giả kim" else "Dế Mèn phiêu lưu ký",
        )
        else -> copies.firstOrNull { it.tagId == code || it.barcode == code }
            ?.let { look(DeskCopy(it.copyId, it.barcode, it.tagId, it.shelf, belongs = Belongs.OPEN_SHELF)) }
            ?: throw notFound()
    }

    override suspend fun exitCheck(body: CodeRequest): ExitCheck = when (body.code) {
        "BC-LOAN" -> ExitCheck("c-4", long, null, "ST-000104", onLoan = true)
        "BC-SHELF" -> ExitCheck("c-3", "Số đỏ", null, "ST-000103", onLoan = false)
        "BC-OFFLINE" -> throw ApiException.Network(IOException("offline"))
        else -> throw notFound()
    }

    private fun loan(barcode: String, title: String) =
        Loan("l-1", "c-6", "t-1", title, barcode, "2026-12-01T02:00:00Z", "2026-12-15T02:00:00Z", "2026-12-28T02:00:00Z", 0, false)

    override suspend fun takeReturn(body: DeskReturnRequest): ReturnResult = when (body.barcode) {
        "BC-HELD-RETURN" -> ReturnResult(loan(body.barcode!!, "Nhà giả kim"), Fine("f-1", "l-1", 26_000), held = true)
        "BC-PLAIN-RETURN" -> ReturnResult(loan(body.barcode!!, "Dế Mèn phiêu lưu ký"))
        "BC-OFFLINE" -> throw ApiException.Network(IOException("offline"))
        else -> throw notFound()
    }

    private fun row(n: Int, title: String, staged: Boolean) = HoldRow(
        "r-$n", "t-$n", title, "c-$n", "ST-00020$n", "C-0$n", "2026-12-31T10:00:00Z", ticketCode = "PM-00012$n", onHoldsShelf = staged, tagId = null,
    )

    override suspend fun holds() = listOf(row(1, long, staged = false), row(2, "Số đỏ", staged = true))
    override suspend fun toClear() = listOf(ClearRow("c-9", "t-9", "Tắt đèn", null, "ST-000209", null, "E-03"))
    override suspend fun toHoldsShelf(body: CodeRequest) = row(1, "Nhà giả kim", staged = true)
    override suspend fun toOpenShelf(body: CodeRequest) = DeskCopy("c-9", "ST-000209", shelf = "E-03", belongs = Belongs.OPEN_SHELF)

    override suspend fun copies(titleId: String): List<CopyItem> = copies.toList()

    override suspend fun createCopy(titleId: String, body: NewCopyRequest): CopyItem {
        if (copies.any { it.tagId == body.tagId }) throw conflict()
        val copy = CopyItem("c-${copies.size + 20}", titleId, "ST-000${copies.size + 120}", body.tagId, body.shelf)
        copies += copy
        lose()
        return copy
    }

    override suspend fun tagCopy(copyId: String, body: CopyTagRequest): CopyItem {
        val i = copies.indexOfFirst { it.copyId == copyId }
        if (copies.any { it.tagId == body.tagId && it.copyId != copyId } || (copies[i].tagId != null && !body.replace)) throw conflict()
        copies[i] = copies[i].copy(tagId = body.tagId)
        lose()
        return copies[i]
    }

    private fun lose() {
        if (loseNextAnswer) {
            loseNextAnswer = false
            throw ApiException.Network(IOException("answer lost"))
        }
    }

    override suspend fun createTitle(body: NewTitleRequest) = TitleDetail("t-2", body.isbn, body.title, body.authors, body.subjects, null, 0, 0)
    override suspend fun changePassword(body: StaffPasswordRequest) = Unit

    companion object {
        const val ISBN = "9786041234567"
        const val NEW_ISBN = "9781402894626"
    }
}
