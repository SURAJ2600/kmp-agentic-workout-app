// The /v1/me* input checks on their own (no HTTP, no DB): each bad value is a 400 `validation_failed`.
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class IdentityValidationTest {

    private fun assertBadRequest(block: () -> Unit) {
        val error = assertFailsWith<ApiException> { block() }
        assertEquals(HttpStatusCode.BadRequest, error.status)
        assertEquals("validation_failed", error.code)
    }

    @Test
    fun given_ianaZones_when_validated_then_regionsPass_andOffsetsOrJunkFail() {
        assertEquals("Europe/Berlin", IdentityValidation.timezone("Europe/Berlin"))
        assertEquals("UTC", IdentityValidation.timezone("UTC"))
        assertBadRequest { IdentityValidation.timezone("+02:00") }
        assertBadRequest { IdentityValidation.timezone("Mars/Olympus") }
        assertBadRequest { IdentityValidation.timezone("") }
    }

    @Test
    fun given_country_when_validated_then_onlyTwoUpperCaseLetters() {
        assertEquals("DE", IdentityValidation.country("DE"))
        assertNull(IdentityValidation.country(null))
        assertBadRequest { IdentityValidation.country("de") }
        assertBadRequest { IdentityValidation.country("DEU") }
    }

    @Test
    fun given_units_when_validatedOrDefaulted_then_kgOrLb_byCountry() {
        assertEquals("lb", IdentityValidation.units("lb"))
        assertNull(IdentityValidation.units(null))
        assertBadRequest { IdentityValidation.units("stone") }
        assertEquals("lb", IdentityValidation.defaultUnits("US"))
        assertEquals("kg", IdentityValidation.defaultUnits("DE"))
        assertEquals("kg", IdentityValidation.defaultUnits(null))
    }

    @Test
    fun given_displayName_when_validated_then_trimmed_blankClears_andOver60Fails() {
        assertEquals("Sam", IdentityValidation.displayName("  Sam "))
        assertNull(IdentityValidation.displayName("   "))
        assertEquals(60, IdentityValidation.displayName("x".repeat(60))!!.length)
        assertEquals(60, IdentityValidation.displayName(" " + "x".repeat(60) + " ")!!.length)
        assertBadRequest { IdentityValidation.displayName("x".repeat(61)) }
    }

    @Test
    fun given_installId_when_hashed_then_sha256Hex_neverTheRawValue() {
        val hash = IdentityValidation.installIdHash("install-1")

        assertEquals(64, hash.length)
        assertEquals(hash, IdentityValidation.installIdHash("install-1"))
        assertNotEquals(hash, IdentityValidation.installIdHash("install-2"))
        assertBadRequest { IdentityValidation.installIdHash(" ") }
        assertBadRequest { IdentityValidation.installIdHash("x".repeat(201)) }
    }

    @Test
    fun given_platformAndShortText_when_validated_then_knownPlatforms_andCappedText() {
        assertEquals("ios", IdentityValidation.platform("ios"))
        assertBadRequest { IdentityValidation.platform("windows") }
        assertNull(IdentityValidation.shortText("model", " "))
        assertEquals("Pixel 8", IdentityValidation.shortText("model", "Pixel 8"))
        assertBadRequest { IdentityValidation.shortText("model", "x".repeat(201)) }
    }

    @Test
    fun given_xPlatformHeader_when_consentSource_then_iosAndroidOrWeb() {
        assertEquals("android", IdentityValidation.consentSource("Android"))
        assertEquals("web", IdentityValidation.consentSource("web"))
        assertBadRequest { IdentityValidation.consentSource(null) }
        assertBadRequest { IdentityValidation.consentSource("desktop") }
    }

    @Test
    fun given_consentItems_when_validated_then_knownKinds_onceEach_withVersions() {
        val ok = IdentityValidation.consentChoices(
            listOf(
                ConsentUpdateItem(ConsentKinds.TERMS, true, " terms-2026-11 "),
                ConsentUpdateItem(ConsentKinds.HEALTH_AI, false, "health-2026-11"),
            ),
        )
        assertEquals(
            listOf(
                ConsentChoice(ConsentKinds.TERMS, true, "terms-2026-11"),
                ConsentChoice(ConsentKinds.HEALTH_AI, false, "health-2026-11"),
            ),
            ok,
        )

        assertBadRequest { IdentityValidation.consentChoices(emptyList()) }
        assertBadRequest { IdentityValidation.consentChoices(listOf(ConsentUpdateItem("selling_data", true, "v1"))) }
        assertBadRequest { IdentityValidation.consentChoices(listOf(ConsentUpdateItem(ConsentKinds.TERMS, true, " "))) }
        assertBadRequest {
            IdentityValidation.consentChoices(
                listOf(
                    ConsentUpdateItem(ConsentKinds.TERMS, true, "v1"),
                    ConsentUpdateItem(ConsentKinds.TERMS, false, "v1"),
                ),
            )
        }
    }

    @Test
    fun given_validProfile_when_validated_then_cleanedCopy_sortedDays_trimmedNotes() {
        val clean = validProfile(
            UpdateProfileRequest(
                daysPerWeek = 2,
                trainingDays = listOf(5, 1),
                injuries = listOf(InjuryDto("knee", "left", note = " sore\tknee \n")),
            ),
            currentYear = 2026,
        )

        assertEquals(listOf(1, 5), clean.trainingDays)
        assertEquals("sore knee", clean.injuries?.single()?.note)
    }

    @Test
    fun given_invalidProfile_when_validated_then_400_namingTheField_neverTheValue() {
        val error = assertFailsWith<ApiException> {
            validProfile(UpdateProfileRequest(weightKg = 401.25), currentYear = 2026)
        }

        assertEquals(HttpStatusCode.BadRequest, error.status)
        assertEquals("validation_failed", error.code)
        assertEquals("weightKg must be 20-400", error.message)
        assertFalse("401.25" in error.message)
        assertBadRequest { validProfile(UpdateProfileRequest(birthYear = 2011), currentYear = 2026) }
        assertEquals(2010, validProfile(UpdateProfileRequest(birthYear = 2010), 2026).birthYear)
    }
}
