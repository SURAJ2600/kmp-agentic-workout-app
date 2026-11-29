// Small typed key-value store for app settings, backed by SharedPreferences (Android) or NSUserDefaults (iOS)
// through multiplatform-settings. Each value gets a named function here, so keys never leak into callers.
package app.yeahbuddy.settings

import app.yeahbuddy.model.account.ConsentUpdateItem
import com.russhwolf.settings.Settings
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Typed access to **non-secret** app values.
 *
 * Never store tokens, passwords, keys or personal data here: these files are plain text, copied into backups
 * and readable on rooted/jailbroken devices. Secrets belong in [app.yeahbuddy.security.SecureStore].
 */
@Suppress("TooManyFunctions") // one named accessor per stored value, by design (keys never leak to callers)
class AppSettings(private val settings: Settings) {

    /** Last API base URL that worked for this [environment] (keys are per environment so they never mix). */
    fun cachedApiBaseUrl(environment: String): String? = settings.getStringOrNull(apiBaseUrlKey(environment))

    fun saveApiBaseUrl(environment: String, url: String) = settings.putString(apiBaseUrlKey(environment), url)

    /** The user tapped "Get started" on the welcome screens. Cleared on sign-out, so welcome shows again. */
    var welcomeSeen: Boolean
        get() = settings.getBoolean(WELCOME_SEEN, false)
        set(value) = settings.putBoolean(WELCOME_SEEN, value)

    /**
     * Set once after the first start of this install. NSUserDefaults is wiped on uninstall but the iOS Keychain
     * isn't, so a missing flag tells the app to wipe leftovers from a previous install. Survives sign-out.
     */
    var firstRunDone: Boolean
        get() = settings.getBoolean(FIRST_RUN_DONE, false)
        set(value) = settings.putBoolean(FIRST_RUN_DONE, value)

    /**
     * A link or sign-in happened but the forced token refresh after it failed (offline). The SDK's cached token
     * still names the old provider ("anonymous"), so the next POST /v1/me must force a fresh one first.
     * Kept across app starts; cleared once a POST with a fresh token went through, and on sign-out.
     */
    var needsFreshToken: Boolean
        get() = settings.getBoolean(NEEDS_FRESH_TOKEN, false)
        set(value) = settings.putBoolean(NEEDS_FRESH_TOKEN, value)

    /** Server id of this phone's device record for [uid] (POST /v1/me/devices), needed to remove it on sign-out. */
    fun deviceId(uid: String): String? = settings.getStringOrNull(deviceIdKey(uid))

    fun saveDeviceId(uid: String, deviceId: String) = settings.putString(deviceIdKey(uid), deviceId)

    /**
     * Consent choices of [uid] the server hasn't confirmed yet (AccountRepository.queueConsents). Kinds, yes/no and
     * policy versions only: no names or health data. An unreadable value (older app) counts as empty.
     */
    fun pendingConsents(uid: String): List<ConsentUpdateItem> {
        val stored = settings.getStringOrNull(pendingConsentsKey(uid)) ?: return emptyList()
        return try {
            json.decodeFromString(stored)
        } catch (ignored: SerializationException) {
            emptyList()
        }
    }

    fun savePendingConsents(uid: String, items: List<ConsentUpdateItem>) = if (items.isEmpty()) {
        settings.remove(pendingConsentsKey(uid))
    } else {
        settings.putString(pendingConsentsKey(uid), json.encodeToString(items))
    }

    /**
     * The required consent versions (SignUpConsents.versionKey) [uid] is known to have given, from the server or
     * from the consent step on this phone. Lets the app open without asking the server on every start.
     */
    fun consentedVersions(uid: String): String? = settings.getStringOrNull(CONSENTED_VERSIONS_PREFIX + uid)

    fun saveConsentedVersions(uid: String, versionKey: String) =
        settings.putString(CONSENTED_VERSIONS_PREFIX + uid, versionKey)

    // ---- M04: display preferences and the onboarding flag (never answers or body stats: those are personal) ----

    /**
     * "Get started" was tapped and the onboarding questions aren't finished on this phone yet. Only decides while
     * the server's answer is unknown (offline new guest); cleared on Finish and on sign-out.
     */
    var onboardingPending: Boolean
        get() = settings.getBoolean(ONBOARDING_PENDING, false)
        set(value) = settings.putBoolean(ONBOARDING_PENDING, value)

    /** Profile › Appearance (`dark` or `light`); null = follow the system. Install-level: kept on sign-out. */
    var appearance: String?
        get() = settings.getStringOrNull(APPEARANCE)
        set(value) = if (value == null) settings.remove(APPEARANCE) else settings.putString(APPEARANCE, value)

    /** How heights are shown (`cm` or `ft_in`); null = from the weight unit. Install-level display choice. */
    var heightUnit: String?
        get() = settings.getStringOrNull(HEIGHT_UNIT)
        set(value) = if (value == null) settings.remove(HEIGHT_UNIT) else settings.putString(HEIGHT_UNIT, value)

    /**
     * M17: when [uid]'s deletion completes (the 202's `dueAt`, epoch ms), so signing in to it again during the 30 days
     * says "It'll be gone by …". Survives sign-out on purpose: the deletion signs the user out first. Read after that
     * date ([now]), the account is gone: the value is removed and null returned.
     */
    fun deletionDueAt(uid: String, now: Instant = Clock.System.now()): Long? {
        val key = DELETION_DUE_PREFIX + uid
        val stored = settings.getLongOrNull(key)
        val dueAt = stored?.takeIf { it > now.toEpochMilliseconds() }
        if (stored != dueAt) settings.remove(key)
        return dueAt
    }

    fun saveDeletionDueAt(uid: String, epochMs: Long) = settings.putLong(DELETION_DUE_PREFIX + uid, epochMs)

    /** Forgets everything that belongs to the signed-in user (sign-out). Install-level values stay. */
    fun clearUserScoped() {
        settings.remove(WELCOME_SEEN)
        settings.remove(NEEDS_FRESH_TOKEN)
        settings.remove(ONBOARDING_PENDING)
        settings.keys.filter { key -> USER_PREFIXES.any { key.startsWith(it) } }.forEach(settings::remove)
    }

    private fun apiBaseUrlKey(environment: String) = "api_base_url.$environment"

    private fun deviceIdKey(uid: String) = DEVICE_ID_PREFIX + uid

    private fun pendingConsentsKey(uid: String) = PENDING_CONSENTS_PREFIX + uid

    private companion object {
        const val WELCOME_SEEN = "welcome_seen"
        const val FIRST_RUN_DONE = "first_run_done"
        const val NEEDS_FRESH_TOKEN = "needs_fresh_token"
        const val ONBOARDING_PENDING = "onboarding_pending"
        const val APPEARANCE = "appearance"
        const val HEIGHT_UNIT = "height_unit"
        const val DEVICE_ID_PREFIX = "device_id."
        const val PENDING_CONSENTS_PREFIX = "pending_consents."
        const val CONSENTED_VERSIONS_PREFIX = "consented_versions."
        const val DELETION_DUE_PREFIX = "deletion_due_at."
        val USER_PREFIXES = listOf(DEVICE_ID_PREFIX, PENDING_CONSENTS_PREFIX, CONSENTED_VERSIONS_PREFIX)
        val json = Json { ignoreUnknownKeys = true }
    }
}
