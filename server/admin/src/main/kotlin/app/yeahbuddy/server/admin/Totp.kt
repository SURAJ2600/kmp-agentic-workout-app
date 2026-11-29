// Two-step sign-in codes (TOTP, RFC 6238), the same 6-digit codes Google Authenticator / 1Password show.
// Both sides share a random secret; every 30 s "step" the code is HMAC-SHA1(secret, step number), cut to 6 digits.
// We accept the current step and one on either side (clock drift), and only a step NEWER than the last one used,
// so a code (even a shoulder-surfed one) works once. The secret is stored AES-GCM encrypted with ADMIN_TOTP_KEY.
package app.yeahbuddy.server.admin

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Totp {
    const val STEP_SECONDS = 30L
    const val DIGITS = 6
    const val SECRET_BYTES = 20 // 160 bits, what RFC 4226 recommends for HMAC-SHA1
    private const val WINDOW = 1 // steps accepted either side of now
    private const val MODULO = 1_000_000
    private const val OFFSET_MASK = 0x0f
    private const val SIGN_MASK = 0x7fffffff

    fun newSecret(random: SecureRandom = SecureRandom()): ByteArray = ByteArray(SECRET_BYTES).also(random::nextBytes)

    fun step(at: Instant): Long = Math.floorDiv(at.epochSecond, STEP_SECONDS)

    /** The code for [step] (RFC 4226 HOTP with the step as counter). */
    fun code(secret: ByteArray, step: Long): String {
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
        val hash = mac.doFinal(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(step).array())
        val offset = hash.last().toInt() and OFFSET_MASK
        val binary = ByteBuffer.wrap(hash, offset, Int.SIZE_BYTES).int and SIGN_MASK
        return (binary % MODULO).toString().padStart(DIGITS, '0')
    }

    /**
     * The step [code] belongs to, if it is one of now-1, now, now+1 AND newer than [lastUsedStep]; else null.
     * Compared in constant time so response timing can't leak how many digits matched.
     */
    fun match(secret: ByteArray, code: String, at: Instant, lastUsedStep: Long?): Long? {
        val typed = code.filter { !it.isWhitespace() }
        if (typed.length != DIGITS || !typed.all(Char::isDigit)) return null
        val now = step(at)
        return (now - WINDOW..now + WINDOW).firstOrNull { candidate ->
            (lastUsedStep == null || candidate > lastUsedStep) &&
                MessageDigest.isEqual(code(secret, candidate).toByteArray(), typed.toByteArray())
        }
    }

    /** What authenticator apps scan: otpauth://totp/<issuer>:<account>?secret=...&issuer=... */
    fun provisioningUri(secret: ByteArray, account: String, issuer: String): String {
        fun enc(value: String) = java.net.URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
        return "otpauth://totp/${enc(issuer)}:${enc(account)}?secret=${Base32.encode(secret)}&issuer=${enc(issuer)}" +
            "&algorithm=SHA1&digits=$DIGITS&period=$STEP_SECONDS"
    }
}

/** RFC 4648 Base32 without padding: the alphabet authenticator apps expect for TOTP secrets. */
object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val BITS = 5
    private const val MASK = 0x1f
    private const val BYTE_BITS = 8
    private const val BYTE_MASK = 0xff
    private const val GROUP = 4 // characters per group when shown to a person

    fun encode(bytes: ByteArray): String = buildString {
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl BYTE_BITS) or (byte.toInt() and BYTE_MASK)
            bits += BYTE_BITS
            while (bits >= BITS) {
                append(ALPHABET[(buffer shr (bits - BITS)) and MASK])
                bits -= BITS
            }
        }
        if (bits > 0) append(ALPHABET[(buffer shl (BITS - bits)) and MASK])
    }

    /** Groups of four for reading aloud / typing: "ABCD EFGH ...". */
    fun grouped(bytes: ByteArray): String = encode(bytes).chunked(GROUP).joinToString(" ")
}

/**
 * AES-256-GCM for TOTP secrets at rest: a leaked database alone gives no usable second factor. The admin's id is
 * the associated data, so a secret copied onto another admin's row doesn't decrypt. Stored as IV (12 bytes) +
 * ciphertext + tag. [key] = 32 bytes (ADMIN_TOTP_KEY, base64). Never log the key or a decrypted secret.
 */
class TotpCipher(key: ByteArray, private val random: SecureRandom = SecureRandom()) {
    private val key = SecretKeySpec(key.copyOf(), "AES")

    init {
        require(key.size == KEY_BYTES) { "ADMIN_TOTP_KEY must be $KEY_BYTES bytes (base64)" }
    }

    fun encrypt(secret: ByteArray, adminId: UUID): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            updateAAD(adminId.toString().toByteArray())
        }
        return iv + cipher.doFinal(secret)
    }

    /** Throws (AEADBadTagException) if the data was changed, belongs to another admin, or the key is wrong. */
    fun decrypt(stored: ByteArray, adminId: UUID): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES))
            updateAAD(adminId.toString().toByteArray())
        }
        return cipher.doFinal(stored, IV_BYTES, stored.size - IV_BYTES)
    }

    companion object {
        const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
