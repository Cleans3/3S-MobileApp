package shelftap.android.api

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** Sign-in endpoints: no token from the session is attached, never retried through the token authenticator. */
interface AuthApi {
    @POST("api/auth/login")
    suspend fun login(@Body body: LoginRequest, @Header(Net.INTEGRITY_HEADER) integrity: String): TokenPair

    /** Librarians and admins; refresh and logout are then the member's routes. */
    @POST("api/staff/login")
    suspend fun staffLogin(@Body body: StaffLoginRequest, @Header(Net.INTEGRITY_HEADER) integrity: String): TokenPair

    @POST("api/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest, @Header(Net.INTEGRITY_HEADER) integrity: String): TokenPair

    @POST("api/auth/logout")
    suspend fun logout(@Body body: LogoutRequest)

    @POST("api/register/email")
    suspend fun registerEmail(@Body body: RegisterEmailRequest): CodeSent

    @POST("api/register/verify")
    suspend fun registerVerify(@Body body: RegisterVerifyRequest): RegistrationToken

    @POST("api/register/complete")
    suspend fun registerComplete(@Body body: RegisterCompleteRequest, @Header(Net.INTEGRITY_HEADER) integrity: String): TokenPair

    /** Always 202 for a well-formed email: the server does not say whether it is a member. */
    @POST("api/recovery/forgot")
    suspend fun forgotPassword(@Body body: ForgotPasswordRequest): CodeSent

    /** 204. Ends every session of the member, on every device. */
    @POST("api/recovery/forgot/complete")
    suspend fun forgotPasswordComplete(@Body body: ForgotPasswordCompleteRequest)

    @POST("api/cards/{cardId}/challenge")
    suspend fun challenge(@Path("cardId") cardId: String): ChallengeResponse

    @POST("api/cards/{cardId}/auth")
    suspend fun cardAuth(
        @Path("cardId") cardId: String,
        @Body body: CardAuthRequest,
        @Header(Net.INTEGRITY_HEADER) integrity: String,
    ): TokenPair

    @POST("api/auth/cccd/challenge")
    suspend fun cccdChallenge(): ChallengeResponse

    @POST("api/auth/cccd")
    suspend fun cccdAuth(@Body body: CccdAuthRequest, @Header(Net.INTEGRITY_HEADER) integrity: String): TokenPair

    /** Who has just signed in, asked with the new token before the session takes it (the trusted accounts of the CCCD login). */
    @GET("api/me")
    suspend fun me(@Header("Authorization") bearer: String): Me
}

/** The catalog copy for offline search. Public, sent without a token, so the download is not tied to who is signed in. */
interface CatalogApi {
    @GET("api/catalog")
    suspend fun chunk(
        @Query("after") after: String?,
        @Query("size") size: Int,
        @Header("If-None-Match") version: String?,
    ): retrofit2.Response<CatalogChunk>

    @GET("api/catalog/lookup")
    suspend fun lookup(@Query("code") code: String): LookupResponse
}

interface ShelfTapApi {
    @GET("api/titles")
    suspend fun titles(@Query("q") q: String, @Query("page") page: Int, @Query("size") size: Int): Page<TitleSummary>

    @GET("api/titles/{titleId}")
    suspend fun title(@Path("titleId") titleId: String): TitleDetail

    @GET("api/me")
    suspend fun me(): Me

    /** Mails a 6-digit code to the member's email (a password session only). */
    @POST("api/me/password/code")
    suspend fun sendPasswordCode(): CodeSent

    @POST("api/me/password")
    suspend fun changePassword(@Body body: ChangePasswordRequest)

    @PUT("api/me/privacy")
    suspend fun setPrivacy(@Body body: PrivacyRequest): Me

    @GET("api/me/fines")
    suspend fun fines(): List<Fine>

    @GET("api/me/loans")
    suspend fun loans(): List<Loan>

    /** Says the book is lost or damaged; a librarian confirms it. 409 CONFLICT while a report is open. */
    @POST("api/me/loans/{loanId}/report")
    suspend fun report(@Path("loanId") loanId: String, @Body body: ReportRequest): Loan

    /** The book was found: closes the member's own report. */
    @DELETE("api/me/loans/{loanId}/report")
    suspend fun withdrawReport(@Path("loanId") loanId: String)

    @GET("api/me/bills")
    suspend fun bills(): Bills

    /** Pays everything owed from the balance, all or nothing (409 INSUFFICIENT_BALANCE). */
    @POST("api/me/bills/pay")
    suspend fun payBills(): Bills

    @GET("api/me/sessions")
    suspend fun sessions(): List<SessionItem>

    @DELETE("api/me/sessions/{sessionId}")
    suspend fun endSession(@Path("sessionId") sessionId: String)

    @DELETE("api/me/sessions")
    suspend fun endOtherSessions()

    /** Everything the server keeps about the member, as JSON; saved to a file the member chooses. */
    @GET("api/me/export")
    suspend fun export(): okhttp3.ResponseBody

    @POST("api/me/erasure")
    suspend fun erase(@Body body: ErasureRequest)

    @GET("api/me/history")
    suspend fun history(): List<HistoryItem>

    @GET("api/me/reservations")
    suspend fun reservations(): List<Reservation>

    @POST("api/loans")
    suspend fun checkout(@Body body: LoanRequest, @Header("Idempotency-Key") idempotencyKey: String): Loan

    @POST("api/loans/{loanId}/renew")
    suspend fun renew(@Path("loanId") loanId: String): Loan

    @POST("api/reservations")
    suspend fun reserve(@Body body: ReservationRequest): Reservation

    @DELETE("api/reservations/{reservationId}")
    suspend fun cancelReservation(@Path("reservationId") reservationId: String)

    @GET("api/me/wallet")
    suspend fun wallet(): Wallet

    @POST("api/me/topups")
    suspend fun createTopup(@Body body: TopupRequest): Topup

    @GET("api/me/topups/{topupId}")
    suspend fun topup(@Path("topupId") topupId: String): Topup

    @POST("api/me/fines/{fineId}/pay-from-balance")
    suspend fun payFineFromBalance(@Path("fineId") fineId: String): Fine
}
