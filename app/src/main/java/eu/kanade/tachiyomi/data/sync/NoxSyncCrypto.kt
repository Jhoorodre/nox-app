package eu.kanade.tachiyomi.data.sync

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.jce.ECNamedCurveTable
import org.bouncycastle.math.ec.ECPoint
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Exact wire-compatible RFC 9382 SPAKE2-P256 + Ed25519 + HKDF-SHA256 + ChaCha20-Poly1305
 * cryptography matching `desktop/crates/core-sync/src/{crypto,spake2_p256}.rs` byte-for-byte.
 */
object NoxSyncCrypto {

    const val RFC9382_P256_M_HEX = "02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f"
    const val RFC9382_P256_N_HEX = "03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49"

    private val CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    private val rng = SecureRandom()
    private val curveSpec = ECNamedCurveTable.getParameterSpec("secp256r1")
    private val curve = curveSpec.curve
    private val baseG: ECPoint = curveSpec.g
    private val orderN: BigInteger = curveSpec.n
    private val pointM: ECPoint = curve.decodePoint(hexToBytes(RFC9382_P256_M_HEX)).normalize()
    private val pointN: ECPoint = curve.decodePoint(hexToBytes(RFC9382_P256_N_HEX)).normalize()

    fun generatePairingCode(length: Int = 6, nowMs: Long = System.currentTimeMillis()): PairingCode {
        val len = length.coerceIn(6, 8)
        val raw = ByteArray(len)
        rng.nextBytes(raw)
        val code = buildString(len) {
            for (b in raw) {
                append(CODE_ALPHABET[(b.toInt() and 0xFF) % CODE_ALPHABET.length])
            }
        }
        return PairingCode(code = code, createdAtMs = nowMs, expiresAtMs = nowMs + 120_000L)
    }

    fun normalizeCode(code: String): String =
        code.trim().replace("-", "").replace(" ", "").uppercase()

    fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    fun hkdfSha256(salt: ByteArray, ikm: ByteArray, info: ByteArray, outLen: Int = 32): ByteArray {
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(ikm, salt, info))
        val out = ByteArray(outLen)
        hkdf.generateBytes(out, 0, outLen)
        return out
    }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "Odd hex length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun b64Encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    fun b64Decode(b64: String): ByteArray = Base64.getDecoder().decode(b64)

    private fun bigIntToFixed32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        if (raw.size == 32) {
            System.arraycopy(raw, 0, out, 0, 32)
        } else if (raw.size > 32) {
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        } else {
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        }
        return out
    }

    private fun passwordToScalar(normalizedCode: String): Pair<BigInteger, ByteArray> {
        val digest = sha256(normalizedCode.toByteArray(StandardCharsets.UTF_8))
        val u = BigInteger(1, digest)
        val scalar = u.mod(orderN)
        return scalar to bigIntToFixed32(scalar)
    }

    private fun randomNonZeroScalar(): BigInteger {
        while (true) {
            val bytes = ByteArray(32)
            rng.nextBytes(bytes)
            val s = BigInteger(1, bytes).mod(orderN)
            if (s != BigInteger.ZERO) return s
        }
    }

    private fun appendLenPrefixed(out: java.io.ByteArrayOutputStream, data: ByteArray) {
        val lenBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(data.size.toLong()).array()
        out.write(lenBuf)
        out.write(data)
    }

    class Spake2P256Side private constructor(
        private val isInitiator: Boolean,
        private val idA: ByteArray,
        private val idB: ByteArray,
        private val privScalar: BigInteger,
        private val wScalar: BigInteger,
        private val wBytes: ByteArray,
        val outboundMsg: ByteArray,
    ) {
        fun finish(peerMsg: ByteArray): ByteArray {
            val peerPt = curve.decodePoint(peerMsg).normalize()
            require(!peerPt.isInfinity) { "Peer P-256 point is infinity" }
            val blind = if (isInitiator) pointN.multiply(wScalar) else pointM.multiply(wScalar)
            val unblinded = peerPt.add(blind.negate()).normalize()
            require(!unblinded.isInfinity) { "Unblinded peer point is infinity" }
            val kPt = unblinded.multiply(privScalar).normalize()
            val kBytes = kPt.getEncoded(true)
            val pA = if (isInitiator) outboundMsg else peerMsg
            val pB = if (isInitiator) peerMsg else outboundMsg

            val tt = java.io.ByteArrayOutputStream(256)
            appendLenPrefixed(tt, idA)
            appendLenPrefixed(tt, idB)
            appendLenPrefixed(tt, pA)
            appendLenPrefixed(tt, pB)
            appendLenPrefixed(tt, kBytes)
            appendLenPrefixed(tt, wBytes)
            val ttHash = sha256(tt.toByteArray())
            return hkdfSha256(
                salt = "project-nox-sync-p256-v1".toByteArray(StandardCharsets.UTF_8),
                ikm = ttHash,
                info = "session-root-key".toByteArray(StandardCharsets.UTF_8),
                outLen = 32,
            )
        }

        companion object {
            fun startInitiator(code: String, initiatorId: String, responderId: String): Spake2P256Side {
                val (w, wBytes) = passwordToScalar(normalizeCode(code))
                val x = randomNonZeroScalar()
                val pA = baseG.multiply(x).add(pointM.multiply(w)).normalize()
                return Spake2P256Side(
                    isInitiator = true,
                    idA = initiatorId.toByteArray(StandardCharsets.UTF_8),
                    idB = responderId.toByteArray(StandardCharsets.UTF_8),
                    privScalar = x,
                    wScalar = w,
                    wBytes = wBytes,
                    outboundMsg = pA.getEncoded(true),
                )
            }

            fun startResponder(code: String, initiatorId: String, responderId: String): Spake2P256Side {
                val (w, wBytes) = passwordToScalar(normalizeCode(code))
                val y = randomNonZeroScalar()
                val pB = baseG.multiply(y).add(pointN.multiply(w)).normalize()
                return Spake2P256Side(
                    isInitiator = false,
                    idA = initiatorId.toByteArray(StandardCharsets.UTF_8),
                    idB = responderId.toByteArray(StandardCharsets.UTF_8),
                    privScalar = y,
                    wScalar = w,
                    wBytes = wBytes,
                    outboundMsg = pB.getEncoded(true),
                )
            }
        }
    }

    class DeviceIdentity(val deviceId: String, private val privateKey: Ed25519PrivateKeyParameters) {
        val publicKeyBytes: ByteArray = privateKey.generatePublicKey().encoded
        val publicKeyB64: String = b64Encode(publicKeyBytes)
        val secretBytes: ByteArray get() = privateKey.encoded

        fun fingerprintShort(): String = bytesToHex(sha256(publicKeyBytes).copyOf(4)).uppercase()

        fun signBytes(message: ByteArray): String {
            val signer = Ed25519Signer()
            signer.init(true, privateKey)
            signer.update(message, 0, message.size)
            return b64Encode(signer.generateSignature())
        }

        companion object {
            fun generate(deviceId: String): DeviceIdentity =
                DeviceIdentity(deviceId, Ed25519PrivateKeyParameters(rng))

            fun fromSecretBytes(deviceId: String, secret: ByteArray): DeviceIdentity =
                DeviceIdentity(deviceId, Ed25519PrivateKeyParameters(secret, 0))

            fun verifyBytes(pubkeyB64: String, message: ByteArray, signatureB64: String): Boolean {
                val pkBytes = b64Decode(pubkeyB64)
                val sigBytes = b64Decode(signatureB64)
                if (pkBytes.size != 32 || sigBytes.size != 64) return false
                val verifier = Ed25519Signer()
                verifier.init(false, Ed25519PublicKeyParameters(pkBytes, 0))
                verifier.update(message, 0, message.size)
                return verifier.verifySignature(sigBytes)
            }
        }
    }

    class CipherChannel(
        private val sendKey: ByteArray,
        private val recvKey: ByteArray,
        val transcriptHash: ByteArray,
    ) {
        private var sendSeq: Long = 0L
        private var lastRecvSeq: Long = 0L

        fun encrypt(plaintext: ByteArray): EncryptedEnvelope {
            sendSeq += 1L
            val nonce = ByteArray(12)
            ByteBuffer.wrap(nonce, 4, 8).order(ByteOrder.BIG_ENDIAN).putLong(sendSeq)
            val cipher = ChaCha20Poly1305()
            cipher.init(true, AEADParameters(KeyParameter(sendKey), 128, nonce, null))
            val out = ByteArray(cipher.getOutputSize(plaintext.size))
            val len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
            cipher.doFinal(out, len)
            return EncryptedEnvelope(
                seq = sendSeq,
                nonce_b64 = b64Encode(nonce),
                ciphertext_b64 = b64Encode(out),
            )
        }

        fun decrypt(env: EncryptedEnvelope): ByteArray {
            if (env.seq <= lastRecvSeq) {
                throw SecurityException("Replay attack detected (seq=${env.seq})")
            }
            val nonce = b64Decode(env.nonce_b64)
            require(nonce.size == 12) { "Invalid nonce length" }
            val ct = b64Decode(env.ciphertext_b64)
            val cipher = ChaCha20Poly1305()
            cipher.init(false, AEADParameters(KeyParameter(recvKey), 128, nonce, null))
            val out = ByteArray(cipher.getOutputSize(ct.size))
            val len = cipher.processBytes(ct, 0, ct.size, out, 0)
            val finalLen = cipher.doFinal(out, len)
            lastRecvSeq = env.seq
            return out.copyOf(len + finalLen)
        }

        companion object {
            fun fromRootKey(rootKey: ByteArray, isInitiator: Boolean, transcriptMaterial: ByteArray): CipherChannel {
                val salt = "nox-sync-directional-v1".toByteArray(StandardCharsets.UTF_8)
                val aToB = hkdfSha256(salt, rootKey, "a-to-b".toByteArray(StandardCharsets.UTF_8), 32)
                val bToA = hkdfSha256(salt, rootKey, "b-to-a".toByteArray(StandardCharsets.UTF_8), 32)
                val txHash = sha256(transcriptMaterial)
                return if (isInitiator) {
                    CipherChannel(aToB, bToA, txHash)
                } else {
                    CipherChannel(bToA, aToB, txHash)
                }
            }
        }
    }
}
