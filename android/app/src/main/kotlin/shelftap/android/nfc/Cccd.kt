package shelftap.android.nfc

import android.nfc.tech.IsoDep
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.security.PublicKey
import net.sf.scuba.smartcards.CardServiceException
import net.sf.scuba.smartcards.IsoDepCardService
import org.jmrtd.PACEKeySpec
import org.jmrtd.PassportService
import org.jmrtd.lds.CardAccessFile
import org.jmrtd.lds.PACEInfo
import org.jmrtd.lds.icao.DG15File

/** The three files of a chip CCCD (ICAO 9303) that the login sends, exactly as read, outer tag included. */
class CccdFiles(val sod: ByteArray, val dg1: ByteArray, val dg15: ByteArray)

/** A chip CCCD as the login needs it: read its files, then have it sign the server's nonce. IsoDep in the app, a fake in tests. */
interface CccdLink {
    fun readFiles(): CccdFiles

    /** Active Authentication (INTERNAL AUTHENTICATE): the chip's signature over [nonce] with its DG15 key. */
    fun sign(nonce: ByteArray): ByteArray
}

/** CCCD errors, apart from [shelftap.android.api.ApiException] so the UI can tell "the card" from "the server". */
sealed class CccdException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The chip lists no PACE in EF.CardAccess, so a CAN cannot open it (not a chip CCCD, or an older card). */
    class NoPace : CccdException("no PACE")

    /** PACE with the CAN failed: almost always a wrong CAN. */
    class WrongCan(cause: Throwable) : CccdException("PACE refused", cause)

    /** The chip has no DG15, so it cannot sign a challenge (no Active Authentication). */
    class NoActiveAuth(cause: Throwable) : CccdException("no DG15", cause)

    /** The card left the field or the radio failed mid-exchange. */
    class Lost(cause: Throwable) : CccdException("card lost", cause)
}

/**
 * A chip CCCD over IsoDep, opened with PACE and the CAN (the last 6 digits of the CCCD number). Reads only EF.SOD, DG1 and DG15:
 * never DG2 (photo) or DG13 (personal data). The [can] of a
 * login comes from the trusted-account store. Close it when done.
 */
class IsoDepCccd(private val isoDep: IsoDep, private val can: String) : CccdLink, Closeable {
    private val service = PassportService(
        IsoDepCardService(isoDep), PassportService.NORMAL_MAX_TRANCEIVE_LENGTH, PassportService.DEFAULT_MAX_BLOCKSIZE, false, false,
    )
    private var aaKey: PublicKey? = null

    override fun readFiles(): CccdFiles = lost {
        isoDep.timeout = TIMEOUT_MS
        service.open()
        val pace = runCatching {
            CardAccessFile(service.getInputStream(PassportService.EF_CARD_ACCESS)).securityInfos.filterIsInstance<PACEInfo>().firstOrNull()
        }.getOrNull() ?: throw CccdException.NoPace()
        try {
            service.doPACE(PACEKeySpec.createCANKey(can), pace.objectIdentifier, PACEInfo.toParameterSpec(pace.parameterId), pace.parameterId)
        } catch (e: CardServiceException) {
            throw CccdException.WrongCan(e)
        }
        service.sendSelectApplet(true)
        val sod = read(PassportService.EF_SOD)
        val dg1 = read(PassportService.EF_DG1)
        val dg15 = try { read(PassportService.EF_DG15) } catch (e: CardServiceException) { throw CccdException.NoActiveAuth(e) }
        aaKey = DG15File(ByteArrayInputStream(dg15)).publicKey
        CccdFiles(sod, dg1, dg15)
    }

    // ponytail: RSA AA only (the Vietnamese chip is RSA-2048, ISO 9796-2, SHA-1); the server refuses EC keys too.
    override fun sign(nonce: ByteArray): ByteArray = lost {
        val key = checkNotNull(aaKey) { "readFiles first" }
        service.doAA(key, "SHA-1", "SHA1WithRSA/ISO9796-2", nonce).response
    }

    override fun close() = service.close()

    private fun read(fid: Short): ByteArray = service.getInputStream(fid).readBytes()

    private inline fun <T> lost(block: () -> T): T =
        try {
            block()
        } catch (e: CccdException) {
            throw e
        } catch (e: CardServiceException) {
            throw CccdException.Lost(e)
        } catch (e: java.io.IOException) {
            throw CccdException.Lost(e)
        }

    private companion object {
        const val TIMEOUT_MS = 10_000
    }
}
