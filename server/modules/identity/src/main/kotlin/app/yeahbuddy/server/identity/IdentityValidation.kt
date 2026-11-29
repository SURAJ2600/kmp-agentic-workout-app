// Input checks for the /v1/me* bodies. Pure functions (no DB), so they are unit-tested directly. Each one either
// returns the clean value or throws ApiException 400 `validation_failed` with a message naming the field.
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.Platform
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.profile.ProfileValidation
import app.yeahbuddy.server.core.http.ApiException
import java.security.MessageDigest
import java.time.ZoneId

internal object IdentityValidation {
    const val MAX_DISPLAY_NAME = 60
    private const val MAX_TEXT = 200 // model, OS version, app version, install ID, push token
    private const val MAX_POLICY_VERSION = 64

    private val countryPattern = Regex("^[A-Z]{2}$")
    private val units = setOf(Units.KG, Units.LB)
    private val platforms = setOf(Platform.IOS, Platform.ANDROID)
    private val consentSources = setOf(Platform.IOS, Platform.ANDROID, "web")
    private val consentKinds = setOf(
        ConsentKinds.HEALTH_AI,
        ConsentKinds.ANALYTICS,
        ConsentKinds.AD_TRACKING,
        ConsentKinds.PUSH,
        ConsentKinds.TERMS,
        ConsentKinds.PRIVACY,
        ConsentKinds.MARKETING_EMAIL,
        ConsentKinds.AGE_CONFIRMED,
    )

    // Countries that weigh in pounds (US, Liberia, Myanmar); everyone else starts on kg.
    private val poundCountries = setOf("US", "LR", "MM")

    /** An IANA region name like "Europe/Berlin" (or "UTC"); offsets like "+02:00" are not time zones. */
    fun timezone(value: String): String {
        if (value !in ZoneId.getAvailableZoneIds()) throw ApiException.badRequest("timezone must be an IANA time zone")
        return value
    }

    fun country(value: String?): String? {
        if (value != null && !countryPattern.matches(value)) {
            throw ApiException.badRequest("country must be an ISO 3166-1 alpha-2 code like \"DE\"")
        }
        return value
    }

    fun units(value: String?): String? {
        if (value != null && value !in units) throw ApiException.badRequest("units must be kg or lb")
        return value
    }

    fun defaultUnits(country: String?): String = if (country in poundCountries) Units.LB else Units.KG

    /** Trimmed; null when blank (clears the name); at most [MAX_DISPLAY_NAME] characters. */
    fun displayName(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.length > MAX_DISPLAY_NAME) {
            throw ApiException.badRequest("displayName must be at most $MAX_DISPLAY_NAME characters")
        }
        return trimmed.ifEmpty { null }
    }

    fun platform(value: String): String {
        if (value !in platforms) throw ApiException.badRequest("platform must be ios or android")
        return value
    }

    /** Short free text (device model, versions, ...): blank becomes null. */
    fun shortText(field: String, value: String?): String? {
        if (value != null && value.length > MAX_TEXT) {
            throw ApiException.badRequest("$field must be at most $MAX_TEXT characters")
        }
        return value?.takeIf { it.isNotBlank() }
    }

    /** The install ID is stored only as its SHA-256 (hex), never as sent. */
    fun installIdHash(installId: String): String {
        if (installId.isBlank() || installId.length > MAX_TEXT) {
            throw ApiException.badRequest("installId must be 1-$MAX_TEXT characters")
        }
        return MessageDigest.getInstance("SHA-256").digest(installId.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    /** The `X-Platform` header names where a consent was given (stored as `source`). */
    fun consentSource(header: String?): String {
        val source = header?.lowercase()
        if (source == null || source !in consentSources) {
            throw ApiException.badRequest("X-Platform header must be ios, android or web")
        }
        return source
    }

    /** At least one item, each kind known and at most once, every policy version set. */
    fun consentChoices(items: List<ConsentUpdateItem>): List<ConsentChoice> {
        requireValid(items.isNotEmpty()) { "items must not be empty" }
        requireValid(items.distinctBy { it.kind }.size == items.size) { "items must name each kind at most once" }
        return items.map { item ->
            requireValid(item.kind in consentKinds) { "unknown consent kind" }
            val version = item.policyVersion.trim()
            requireValid(version.length in 1..MAX_POLICY_VERSION) {
                "policyVersion must be 1-$MAX_POLICY_VERSION characters"
            }
            ConsentChoice(item.kind, item.granted, version)
        }
    }

    private inline fun requireValid(condition: Boolean, message: () -> String) {
        if (!condition) throw ApiException.badRequest(message())
    }
}

/**
 * PATCH /v1/me/profile: the shared ProfileRules (the phone runs the same ones), returning the cleaned request, or
 * 400 `validation_failed` whose message names the field and the rule, never the value (it may be health data).
 */
internal fun validProfile(request: UpdateProfileRequest, currentYear: Int): UpdateProfileRequest =
    when (val result = ProfileRules.validate(request, currentYear)) {
        is ProfileValidation.Valid -> result.request
        is ProfileValidation.Invalid -> throw ApiException.badRequest(result.message)
    }
