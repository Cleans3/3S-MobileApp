package shelftap.android.api

import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

// The staff (role LIBRARIAN or ADMIN) calls of server/API.md. No shape here carries a member's name: the classes leave it out, so
// it is never read off the wire.

/** A `code` is a book tag's id or a copy barcode (lookup also takes an ISBN). */
@Serializable
data class CodeRequest(val code: String)

@Serializable
enum class CopyStatus { LENDABLE, WITHDRAWN, LOST }

/** Where a copy should be: with its reader, on the holds shelf, on the open shelf, or nowhere (not lendable). */
@Serializable
enum class Belongs { READER, HOLDS_SHELF, OPEN_SHELF, OFF_SHELF }

@Serializable
data class CopyHold(val reservationId: String, val ticketCode: String? = null, val holdUntil: String? = null, val fromShelf: Boolean = false)

@Serializable
data class DeskCopy(
    val copyId: String,
    val barcode: String,
    val tagId: String? = null,
    val shelf: String? = null,
    val status: CopyStatus = CopyStatus.LENDABLE,
    val onLoan: Boolean = false,
    val dueAt: String? = null,
    val onHoldsShelf: Boolean = false,
    val hold: CopyHold? = null,
    val belongs: Belongs,
)

/** `copy` is null when the code was an ISBN. */
@Serializable
data class DeskLookup(
    val copy: DeskCopy? = null,
    val titleId: String,
    val title: String,
    val authors: List<String> = emptyList(),
    val isbn: String,
    val coverUrl: String? = null,
)

@Serializable
data class ExitCheck(val copyId: String, val title: String, val coverUrl: String? = null, val barcode: String, val onLoan: Boolean)

@Serializable
data class HoldRow(
    val reservationId: String,
    val titleId: String,
    val title: String,
    val copyId: String,
    val barcode: String,
    val shelf: String? = null,
    val holdUntil: String? = null,
    val fromShelf: Boolean = false,
    val ticketCode: String? = null,
    val onHoldsShelf: Boolean = false,
    val tagId: String? = null,
    val coverUrl: String? = null,
)

/** A copy still on the holds shelf that no one is waiting for. */
@Serializable
data class ClearRow(
    val copyId: String,
    val titleId: String,
    val title: String,
    val coverUrl: String? = null,
    val barcode: String,
    val tagId: String? = null,
    val shelf: String? = null,
)

/** Exactly one of the two. */
@Serializable
data class DeskReturnRequest(val tagId: String? = null, val barcode: String? = null)

@Serializable
data class ReturnResult(val loan: Loan, val fine: Fine? = null, val held: Boolean = false)

@Serializable
data class CopyItem(
    val copyId: String,
    val titleId: String,
    val barcode: String,
    val tagId: String? = null,
    val shelf: String? = null,
    val status: CopyStatus = CopyStatus.LENDABLE,
    val onLoan: Boolean = false,
    val held: Boolean = false,
)

/** No barcode: the server makes one. */
@Serializable
data class NewCopyRequest(val tagId: String, val shelf: String? = null)

@Serializable
data class CopyTagRequest(val tagId: String, val replace: Boolean = false)

@Serializable
data class NewTitleRequest(val isbn: String, val title: String, val authors: List<String>, val subjects: List<String> = emptyList())

@Serializable
data class StaffPasswordRequest(val currentPassword: String, val newPassword: String) {
    override fun toString() = "StaffPasswordRequest(***)"
}

interface StaffApi {
    @GET("api/desk/lookup")
    suspend fun lookup(@Query("code") code: String): DeskLookup

    @POST("api/desk/exit-check")
    suspend fun exitCheck(@Body body: CodeRequest): ExitCheck

    @POST("api/desk/holds-shelf")
    suspend fun toHoldsShelf(@Body body: CodeRequest): HoldRow

    @POST("api/desk/open-shelf")
    suspend fun toOpenShelf(@Body body: CodeRequest): DeskCopy

    @GET("api/desk/holds")
    suspend fun holds(): List<HoldRow>

    @GET("api/desk/holds/to-clear")
    suspend fun toClear(): List<ClearRow>

    @POST("api/desk/returns")
    suspend fun takeReturn(@Body body: DeskReturnRequest): ReturnResult

    @POST("api/titles")
    suspend fun createTitle(@Body body: NewTitleRequest): TitleDetail

    @GET("api/titles/{titleId}/copies")
    suspend fun copies(@Path("titleId") titleId: String): List<CopyItem>

    @POST("api/titles/{titleId}/copies")
    suspend fun createCopy(@Path("titleId") titleId: String, @Body body: NewCopyRequest): CopyItem

    @PUT("api/copies/{copyId}/tag")
    suspend fun tagCopy(@Path("copyId") copyId: String, @Body body: CopyTagRequest): CopyItem

    @POST("api/staff/me/password")
    suspend fun changePassword(@Body body: StaffPasswordRequest)
}
