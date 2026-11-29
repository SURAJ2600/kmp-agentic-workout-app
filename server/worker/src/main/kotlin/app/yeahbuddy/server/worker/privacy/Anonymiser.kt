// Rows we must KEEP after an account is gone (cost records: ai.ai_calls is append-only), with the person's id
// replaced by a one-way code: `deleted:` + HMAC-SHA256(uid, PRIVACY_ANON_KEY) in hex. The same uid always gives the
// same code (one person's rows stay grouped for cost totals) but without the key nobody can link it back.
// The key is required outside local (refuse to start) and is never logged or printed.
// billing.subscription_events and credits.credit_ledger join ANONYMISED_TABLES when M08 adds them.
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.core.auth.DeployEnv
import io.ktor.server.config.ApplicationConfig
import java.sql.Connection
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class Anonymiser(key: ByteArray) {
    private val keySpec = SecretKeySpec(key.copyOf(), HMAC)

    /** `deleted:<64 hex>` for [uid]. */
    fun anonId(uid: String): String {
        val mac = Mac.getInstance(HMAC).apply { init(keySpec) }
        return PREFIX + mac.doFinal(uid.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /**
     * Replaces [uid] with [anonId] in every row of ANONYMISED_TABLES, in the caller's transaction. The ai_calls
     * trigger allows exactly this change, and only after `SET LOCAL app.privacy_job = 'on'` (V011).
     */
    fun anonymise(connection: Connection, uid: String, anonId: String): Int =
        connection.update("UPDATE ai.ai_calls SET user_id = ? WHERE user_id = ?", anonId, uid)

    override fun toString() = "Anonymiser(key=***)" // never print the key

    companion object {
        /** Tables whose rows outlive the account, anonymised (the information_schema guard test reads this). */
        val ANONYMISED_TABLES = setOf("ai.ai_calls")
        const val PREFIX = "deleted:"
        private const val HMAC = "HmacSHA256"

        // Only ever used with APP_ENV=local. Real environments must set PRIVACY_ANON_KEY (Secret Manager, M19).
        private const val LOCAL_KEY = "bG9jYWwtb25seS1wcml2YWN5LWFub24ta2V5LTMyYiE="

        /** From `privacy.anonKey` (PRIVACY_ANON_KEY, base64); without it only [DeployEnv.LOCAL] may start. */
        fun from(config: ApplicationConfig, env: DeployEnv?): Anonymiser {
            val key = config.propertyOrNull("privacy.anonKey")?.getString()?.trim()?.ifEmpty { null }
                ?: LOCAL_KEY.takeIf { env == DeployEnv.LOCAL }
                ?: error("PRIVACY_ANON_KEY is not set (32 random bytes, base64). Only APP_ENV=local has a default.")
            return Anonymiser(Base64.getDecoder().decode(key))
        }
    }
}
