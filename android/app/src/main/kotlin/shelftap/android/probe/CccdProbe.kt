package shelftap.android.probe

import android.nfc.tech.IsoDep
import net.sf.scuba.smartcards.IsoDepCardService
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.engines.RSAEngine
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.signers.ISO9796d2Signer
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.util.Selector
import org.jmrtd.BACKey
import org.jmrtd.PACEKeySpec
import org.jmrtd.PassportService
import org.jmrtd.lds.ActiveAuthenticationInfo
import org.jmrtd.lds.CardAccessFile
import org.jmrtd.lds.PACEInfo
import org.jmrtd.lds.SODFile
import org.jmrtd.lds.icao.DG14File
import org.jmrtd.lds.icao.DG15File
import org.jmrtd.lds.icao.DG1File
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey

/** One line of the probe report. ok = null means "information", not a check. */
data class ProbeLine(val label: String, val value: String, val ok: Boolean? = null)

/** How to open the chip: PACE with the CAN (last 6 digits of the CCCD number), or BAC with the MRZ fields (YYMMDD dates). */
sealed interface ChipAccess {
    data class Can(val can: String) : ChipAccess
    data class Mrz(val documentNumber: String, val dateOfBirth: String, val dateOfExpiry: String) : ChipAccess
}

/**
 * CCCD (ICAO 9303) probe: opens the chip, reads only EF.SOD, DG1, DG14 and DG15, and reports what a CCCD
 * login could rely on: passive authentication (SOD signature + data group hashes) and active authentication (DG15).
 * DG2 (photo) and DG13 (VN personal data) are never read; their presence is taken from the SOD hash list.
 * ponytail: the SOD is checked against the Document Signer certificate inside it only; no CSCA root, so "signature OK"
 * here does not yet mean "issued by Vietnam". The server-side login adds the CSCA chain.
 */
object CccdProbe {
    private val bc = BouncyCastleProvider()

    fun run(isoDep: IsoDep, access: ChipAccess): List<ProbeLine> {
        val out = mutableListOf<ProbeLine>()
        isoDep.timeout = 10_000
        val service = PassportService(
            IsoDepCardService(isoDep),
            PassportService.NORMAL_MAX_TRANCEIVE_LENGTH,
            PassportService.DEFAULT_MAX_BLOCKSIZE,
            false,
            false,
        )
        try {
            service.open()
            out += ProbeLine("Extended length APDUs", isoDep.isExtendedLengthApduSupported.toString())
            openChip(service, access, out)

            val sodBytes = service.getInputStream(PassportService.EF_SOD).readBytes()
            val sod = SODFile(ByteArrayInputStream(sodBytes))
            val hashes = sod.dataGroupHashes
            out += ProbeLine("Data groups on the chip (from SOD)", hashes.keys.sorted().joinToString { "DG$it" })
            out += ProbeLine("SOD digest algorithm", sod.digestAlgorithm)

            val read = mutableMapOf<Int, ByteArray>()
            for ((dg, fid) in listOf(1 to PassportService.EF_DG1, 14 to PassportService.EF_DG14, 15 to PassportService.EF_DG15)) {
                if (dg in hashes) read[dg] = service.getInputStream(fid).readBytes()
            }
            val md = MessageDigest.getInstance(sod.digestAlgorithm, bc)
            for ((dg, bytes) in read) {
                out += ProbeLine("DG$dg hash matches SOD", "${bytes.size} bytes", md.digest(bytes).contentEquals(hashes[dg]))
            }

            passiveSignature(sodBytes, sod, out)
            read[1]?.let { dg1(it, out) }
            val dg14 = read[14]?.let { DG14File(ByteArrayInputStream(it)) }
            dg14?.let { out += ProbeLine("Chip Authentication (DG14)", if (it.chipAuthenticationInfos.isEmpty()) "no CA info" else "${it.chipAuthenticationInfos.size} CA info") }
            val dg15 = read[15]
            if (dg15 == null) {
                out += ProbeLine("Active Authentication (DG15)", "no DG15: AA not supported", false)
            } else {
                activeAuth(service, DG15File(ByteArrayInputStream(dg15)), dg14, out)
            }
        } catch (e: Exception) {
            out += ProbeLine("Stopped", "${e.javaClass.simpleName}: ${e.message}", false)
        } finally {
            service.close()
        }
        return out
    }

    private fun openChip(service: PassportService, access: ChipAccess, out: MutableList<ProbeLine>) {
        val cardAccess = runCatching {
            CardAccessFile(service.getInputStream(PassportService.EF_CARD_ACCESS)).securityInfos.filterIsInstance<PACEInfo>().firstOrNull()
        }
        val paceInfo = cardAccess.getOrNull()
        out += ProbeLine("EF.CardAccess PACE", paceInfo?.let { "${it.protocolOIDString}, params ${PACEInfo.toStandardizedParamIdString(it.parameterId)}" }
            ?: cardAccess.exceptionOrNull()?.let { "not read: ${it.javaClass.simpleName}: ${it.message}" } ?: "none")
        when (access) {
            is ChipAccess.Can -> {
                val info = paceInfo ?: error("CAN needs PACE, but the chip lists no PACEInfo; use the MRZ fields (BAC)")
                service.doPACE(PACEKeySpec.createCANKey(access.can), info.objectIdentifier, PACEInfo.toParameterSpec(info.parameterId), info.parameterId)
                service.sendSelectApplet(true)
                out += ProbeLine("PACE with CAN", "opened", true)
            }
            is ChipAccess.Mrz -> {
                service.sendSelectApplet(false)
                service.doBAC(BACKey(access.documentNumber, access.dateOfBirth, access.dateOfExpiry))
                out += ProbeLine("BAC with MRZ", "opened", true)
            }
        }
    }

    private fun passiveSignature(sodBytes: ByteArray, sod: SODFile, out: MutableList<ProbeLine>) {
        val cert = sod.docSigningCertificate
        out += ProbeLine("Document Signer", cert?.subjectX500Principal?.name ?: "none in SOD")
        cert?.let {
            out += ProbeLine("DS issuer (CSCA)", it.issuerX500Principal.name)
            out += ProbeLine("DS valid", "${it.notBefore} .. ${it.notAfter}")
            out += ProbeLine("DS signature algorithm", it.sigAlgName)
        }
        val ok = runCatching {
            val signed = CMSSignedData(unwrapTag77(sodBytes))
            val signer: SignerInformation = signed.signerInfos.signers.single()
            val holder = cert?.let { X509CertificateHolder(it.encoded) }
                ?: @Suppress("UNCHECKED_CAST") signed.certificates.getMatches(signer.sid as Selector<X509CertificateHolder>).single()
            signer.verify(JcaSimpleSignerInfoVerifierBuilder().setProvider(bc).build(holder))
        }
        out += ProbeLine("SOD signature by Document Signer", ok.exceptionOrNull()?.message ?: "checked", ok.getOrDefault(false))
    }

    /** EF.SOD is the CMS ContentInfo inside an ICAO tag 0x77 TLV. */
    internal fun unwrapTag77(b: ByteArray): ByteArray {
        require(b[0] == 0x77.toByte()) { "EF.SOD does not start with tag 77" }
        val first = b[1].toInt() and 0xFF
        val (len, header) = if (first < 0x80) first to 2 else {
            val n = first and 0x7F
            var l = 0
            for (i in 0 until n) l = (l shl 8) or (b[2 + i].toInt() and 0xFF)
            l to 2 + n
        }
        return b.copyOfRange(header, header + len)
    }

    private fun dg1(bytes: ByteArray, out: MutableList<ProbeLine>) {
        val mrz = DG1File(ByteArrayInputStream(bytes)).mrzInfo
        out += ProbeLine("DG1 document code / state", "${mrz.documentCode} / ${mrz.issuingState}")
        out += ProbeLine("DG1 document number", mrz.documentNumber)
        out += ProbeLine("DG1 optional data 1", mrz.optionalData1 ?: "")
        out += ProbeLine("DG1 optional data 2", mrz.optionalData2 ?: "")
        out += ProbeLine("DG1 personal number", mrz.personalNumber ?: "")
        val twelve = Regex("\\d{12}").find(listOfNotNull(mrz.optionalData1, mrz.optionalData2, mrz.personalNumber).joinToString(" "))
        out += ProbeLine("Full 12-digit CCCD number in DG1", twelve?.value ?: "not found", twelve != null)
    }

    private fun activeAuth(service: PassportService, dg15: DG15File, dg14: DG14File?, out: MutableList<ProbeLine>) {
        val key = dg15.publicKey
        out += ProbeLine("AA public key", when (key) {
            is RSAPublicKey -> "RSA ${key.modulus.bitLength()}"
            is ECPublicKey -> "EC ${key.params.curve.field.fieldSize}"
            else -> key.algorithm
        })
        val aaOid = dg14?.securityInfos?.filterIsInstance<ActiveAuthenticationInfo>()?.firstOrNull()?.signatureAlgorithmOID
        val challenge = ByteArray(8).also { SecureRandom().nextBytes(it) }
        val ok = runCatching {
            when (key) {
                is RSAPublicKey -> verifyRsaAA(key, challenge, service.doAA(key, "SHA-1", "SHA1WithRSA/ISO9796-2", challenge).response)
                is ECPublicKey -> {
                    val (digest, algorithm) = ecAlgorithm(aaOid)
                    val response = service.doAA(key, digest, algorithm, challenge).response
                    Signature.getInstance(algorithm, bc).run { initVerify(key); update(challenge); verify(response) }
                }
                else -> error("unknown AA key type ${key.algorithm}")
            }
        }
        out += ProbeLine("AA: chip signed a fresh challenge", ok.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" } ?: "verified with DG15 key", ok.getOrDefault(false))
    }

    /**
     * ICAO 9303 RSA active authentication: ISO/IEC 9796-2 scheme 1 with SHA-1, message recovery of M1, M2 = our challenge.
     * implicit = true sizes the recovered-message buffer for the one-byte BC trailer the chip uses; BouncyCastle's two-argument
     * constructor assumes a two-byte trailer and overflows by one byte (ArrayIndexOutOfBoundsException on a real CCCD).
     */
    internal fun verifyRsaAA(key: RSAPublicKey, challenge: ByteArray, response: ByteArray): Boolean {
        val signer = ISO9796d2Signer(RSAEngine(), SHA1Digest(), true)
        signer.init(false, RSAKeyParameters(false, key.modulus, key.publicExponent))
        signer.updateWithRecoveredMessage(response)
        signer.update(challenge, 0, challenge.size)
        return signer.verifySignature(response)
    }

    private fun ecAlgorithm(oid: String?): Pair<String, String> = when (oid) {
        ActiveAuthenticationInfo.ECDSA_PLAIN_SHA1_OID -> "SHA-1" to "SHA1withPLAIN-ECDSA"
        ActiveAuthenticationInfo.ECDSA_PLAIN_SHA224_OID -> "SHA-224" to "SHA224withPLAIN-ECDSA"
        ActiveAuthenticationInfo.ECDSA_PLAIN_SHA384_OID -> "SHA-384" to "SHA384withPLAIN-ECDSA"
        ActiveAuthenticationInfo.ECDSA_PLAIN_SHA512_OID -> "SHA-512" to "SHA512withPLAIN-ECDSA"
        else -> "SHA-256" to "SHA256withPLAIN-ECDSA"
    }
}
