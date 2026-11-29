// The TOTP maths on its own (no database): RFC 6238's published test vectors, the +-1 step window, replay of an
// already-used step, Base32 (RFC 4648 vectors) and the AES-GCM storage of secrets.
// Lockout and replay across sessions run against Postgres in MfaFlowIT.
package app.yeahbuddy.server.admin

import java.time.Instant
import java.util.UUID
import javax.crypto.AEADBadTagException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TotpTest {

    private val rfcSecret = "12345678901234567890".toByteArray() // RFC 6238 appendix B, SHA-1

    @Test
    fun codes_matchRfc6238Vectors_lastSixDigits() {
        mapOf(
            59L to "287082", // 94287082
            1_111_111_109L to "081804", // 07081804
            1_111_111_111L to "050471", // 14050471
            1_234_567_890L to "005924", // 89005924
            2_000_000_000L to "279037", // 69279037
            20_000_000_000L to "353130", // 65353130
        ).forEach { (seconds, expected) ->
            assertEquals(expected, Totp.code(rfcSecret, Totp.step(Instant.ofEpochSecond(seconds))), "t=$seconds")
        }
    }

    @Test
    fun match_acceptsOneStepEitherSide_andNothingFurther() {
        val now = Instant.ofEpochSecond(1_234_567_890)
        val step = Totp.step(now)
        listOf(-1L, 0L, 1L).forEach { offset ->
            assertEquals(
                step + offset,
                Totp.match(rfcSecret, Totp.code(rfcSecret, step + offset), now, null),
                "$offset",
            )
        }
        listOf(-2L, 2L).forEach { offset ->
            assertNull(Totp.match(rfcSecret, Totp.code(rfcSecret, step + offset), now, null), "$offset")
        }
    }

    @Test
    fun match_rejectsTheLastUsedStepAndOlder_acceptsANewerOne() {
        val now = Instant.ofEpochSecond(1_234_567_890)
        val step = Totp.step(now)
        val current = Totp.code(rfcSecret, step)

        assertNull(Totp.match(rfcSecret, current, now, lastUsedStep = step), "same code twice")
        assertNull(Totp.match(rfcSecret, Totp.code(rfcSecret, step - 1), now, lastUsedStep = step), "older code")
        assertEquals(step + 1, Totp.match(rfcSecret, Totp.code(rfcSecret, step + 1), now, lastUsedStep = step))
    }

    @Test
    fun match_rejectsMalformedCodes_butIgnoresSpaces() {
        val now = Instant.ofEpochSecond(59)
        listOf("", "28708", "2870822", "28708a", "abcdef").forEach {
            assertNull(Totp.match(rfcSecret, it, now, null), it)
        }
        assertEquals(Totp.step(now), Totp.match(rfcSecret, "287 082", now, null))
    }

    @Test
    fun base32_matchesRfc4648Vectors_withoutPadding() {
        mapOf("" to "", "f" to "MY", "fo" to "MZXQ", "foo" to "MZXW6", "foob" to "MZXW6YQ", "fooba" to "MZXW6YTB")
            .plus("foobar" to "MZXW6YTBOI")
            .forEach { (plain, encoded) -> assertEquals(encoded, Base32.encode(plain.toByteArray()), plain) }
    }

    @Test
    fun provisioningUri_hasTheBase32SecretAndIssuer() {
        val uri = Totp.provisioningUri("foobar".toByteArray(), "lena@example.test", "YeahBuddy Admin")
        assertEquals(
            "otpauth://totp/YeahBuddy%20Admin:lena%40example.test?secret=MZXW6YTBOI&issuer=YeahBuddy%20Admin" +
                "&algorithm=SHA1&digits=6&period=30",
            uri,
        )
    }

    @Test
    fun cipher_roundTrips_isRandomised_andIsBoundToTheAdmin() {
        val cipher = TotpCipher(ByteArray(TotpCipher.KEY_BYTES) { 7 })
        val admin = UUID.randomUUID()
        val secret = Totp.newSecret()
        val first = cipher.encrypt(secret, admin)
        val second = cipher.encrypt(secret, admin)

        assertTrue(secret.contentEquals(cipher.decrypt(first, admin)))
        assertFalse(first.contentEquals(second), "a fresh IV every time")
        assertFailsWith<AEADBadTagException>("another admin's row") { cipher.decrypt(first, UUID.randomUUID()) }
        val tampered = first.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }
        assertFailsWith<AEADBadTagException>("changed bytes") { cipher.decrypt(tampered, admin) }
        val otherKey = TotpCipher(ByteArray(TotpCipher.KEY_BYTES) { 8 })
        assertFailsWith<AEADBadTagException>("wrong key") { otherKey.decrypt(first, admin) }
    }

    @Test
    fun cipher_refusesAKeyThatIsNot32Bytes() {
        assertFailsWith<IllegalArgumentException> { TotpCipher(ByteArray(16)) }
    }
}
