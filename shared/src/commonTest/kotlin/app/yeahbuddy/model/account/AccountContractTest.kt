// Contract test: the hand-written account DTOs (used by the server and the apps) must match the OpenAPI schemas
// `Me`, `User`, `Device`, `DataRequest` and `Consent`. Like ConfigContractTest we go through JSON both ways with
// strict settings, so a renamed, missing or extra field fails. Enum-like fields are Strings in our DTOs, so a value
// a newer server adds (e.g. a new auth provider) still decodes in an older app.
// Known additions not in docs/6-openapi.yaml yet (contract deltas, see HANDOVER): `Profile.trainingDays` (M04),
// `Me.created` and `DataRequest.downloadUntil` (M17). They are removed from the JSON before it is decoded strictly
// into a generated model.
package app.yeahbuddy.model.account

import app.yeahbuddy.account.PolicyVersions
import app.yeahbuddy.model.api.Access
import app.yeahbuddy.model.api.AccessPlan
import app.yeahbuddy.model.api.CompanionSettings
import app.yeahbuddy.model.api.Consent
import app.yeahbuddy.model.api.ConsentKind
import app.yeahbuddy.model.api.ConsentUpdateRequestItemsInner
import app.yeahbuddy.model.api.CreditsToday
import app.yeahbuddy.model.api.DataRequest
import app.yeahbuddy.model.api.Device
import app.yeahbuddy.model.api.ListConsents200Response
import app.yeahbuddy.model.api.Me
import app.yeahbuddy.model.api.Profile
import app.yeahbuddy.model.api.ProfileInjuriesInner
import app.yeahbuddy.model.api.User
import app.yeahbuddy.model.companion.ResetCompanionRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import app.yeahbuddy.model.api.AuthProvider as ContractAuthProvider
import app.yeahbuddy.model.api.ConsentUpdateRequest as ContractConsentUpdateRequest
import app.yeahbuddy.model.api.DeviceRegistration as ContractDeviceRegistration
import app.yeahbuddy.model.api.UpdateMeRequest as ContractUpdateMeRequest
import app.yeahbuddy.model.api.UpsertMeRequest as ContractUpsertMeRequest

class AccountContractTest {

    // Strict: unknown keys fail decoding, and default values are still written out.
    private val json = Json { encodeDefaults = true }

    private val created = Instant.parse("2026-11-18T09:30:00Z")
    private val resets = Instant.parse("2026-11-19T00:00:00Z")

    private fun JsonElement.without(key: String) = JsonObject(jsonObject - key)

    /** A `Me` body without the additions `profile.trainingDays` (M04) and `created` (M17), for the generated model. */
    private fun JsonElement.withoutMeAdditions(): JsonElement =
        JsonObject(jsonObject - "created" + ("profile" to jsonObject.getValue("profile").without("trainingDays")))

    @Test
    fun given_contractMe_when_decodedAsMeResponse_then_everyFieldArrives() {
        val decoded = json.decodeFromString<MeResponse>(json.encodeToString(fullContractMe()))

        assertEquals(fullMeResponse(), decoded)
    }

    private fun fullContractMe() = Me(
        user = User(
            id = "uid-1",
            authProvider = ContractAuthProvider.google,
            timezone = "Europe/Berlin",
            units = User.Units.kg,
            status = User.Status.active,
            createdAt = created,
            email = "sam@example.test",
            emailVerified = true,
            displayName = "Sam",
            country = "DE",
        ),
        profile = Profile(
            goal = Profile.Goal.build_muscle,
            experience = Profile.Experience._1_3y,
            daysPerWeek = 4,
            sessionMinutes = 60,
            locationType = Profile.LocationType.full_gym,
            heightCm = 180.5,
            weightKg = 80.0,
            birthYear = 1990,
            sex = Profile.Sex.undisclosed,
            onboardingCompletedAt = created,
            injuries = listOf(ProfileInjuriesInner(ProfileInjuriesInner.BodyArea.knee, side = null, note = "old")),
        ),
        access = Access(
            state = Access.State.trial,
            source = Access.Source.store,
            showPaywall = false,
            consentRequired = true,
            credits = CreditsToday(dailyAllowance = 50, usedToday = 3, remainingToday = 47, resetsAt = resets),
            isGuest = false,
            plan = AccessPlan("yb_monthly", AccessPlan.Period.P1M, AccessPlan.Store.play_store),
            periodEndAt = resets,
            willRenew = true,
            grantEndsAt = null,
            checkedAt = created,
        ),
        `companion` = CompanionSettings(name = "Rex", emoji = "🦖", personaPresetId = "coach", tone = 70),
    )

    private fun fullMeResponse() = MeResponse(
        user = UserDto(
            id = "uid-1",
            authProvider = AuthProvider.GOOGLE,
            timezone = "Europe/Berlin",
            units = Units.KG,
            status = UserStatus.ACTIVE,
            createdAt = created,
            email = "sam@example.test",
            emailVerified = true,
            displayName = "Sam",
            country = "DE",
        ),
        profile = ProfileDto(
            goal = "build_muscle",
            experience = "1_3y",
            daysPerWeek = 4,
            sessionMinutes = 60,
            locationType = "full_gym",
            heightCm = 180.5,
            weightKg = 80.0,
            birthYear = 1990,
            sex = "undisclosed",
            onboardingCompletedAt = created,
            injuries = listOf(InjuryDto(bodyArea = "knee", side = null, note = "old")),
        ),
        access = AccessDto(
            state = AccessState.TRIAL,
            source = AccessSource.STORE,
            showPaywall = false,
            consentRequired = true,
            credits = CreditsDto(dailyAllowance = 50, usedToday = 3, remainingToday = 47, resetsAt = resets),
            isGuest = false,
            plan = AccessPlanDto(productId = "yb_monthly", period = "P1M", store = "play_store"),
            periodEndAt = resets,
            willRenew = true,
            grantEndsAt = null,
            checkedAt = created,
        ),
        companion = CompanionDto(name = "Rex", emoji = "🦖", personaPresetId = "coach", tone = 70),
    )

    @Test
    fun given_aCompanionEncodedByTheServer_when_decodedAsContractCompanion_then_toneIsThere() {
        // The server's Json leaves defaults out; the contract (and M10 builds) still require tone.
        val server = Json { encodeDefaults = false }

        val body = server.encodeToString(CompanionDto("Rex", "🦖", "p1"))

        assertEquals(CompanionSettings("Rex", "🦖", "p1", tone = 50), json.decodeFromString<CompanionSettings>(body))
    }

    @Test
    fun given_guestMeResponse_when_decodedAsContractMe_then_everyFieldArrives() {
        val handWritten = MeResponse(
            user = UserDto(
                id = "uid-2",
                authProvider = AuthProvider.ANONYMOUS,
                timezone = "UTC",
                units = Units.LB,
                status = UserStatus.ACTIVE,
                createdAt = created,
            ),
            profile = ProfileDto(),
            access = AccessDto(
                state = AccessState.NONE,
                source = AccessSource.NONE,
                showPaywall = false,
                consentRequired = true,
                credits = CreditsDto(dailyAllowance = 0, usedToday = 0, remainingToday = 0, resetsAt = resets),
                isGuest = true,
            ),
        )

        val decoded = json.decodeFromJsonElement<Me>(json.encodeToJsonElement(handWritten).withoutMeAdditions())

        assertEquals("uid-2", decoded.user.id)
        assertEquals(ContractAuthProvider.anonymous, decoded.user.authProvider)
        assertEquals(User.Units.lb, decoded.user.units)
        assertEquals(User.Status.active, decoded.user.status)
        assertEquals(created, decoded.user.createdAt)
        assertEquals(null, decoded.user.email)
        assertEquals(Profile(), decoded.profile)
        assertEquals(Access.State.none, decoded.access.state)
        assertEquals(Access.Source.none, decoded.access.source)
        assertEquals(true, decoded.access.isGuest)
        assertEquals(CreditsToday(0, 0, 0, resets), decoded.access.credits)
        assertEquals(null, decoded.`companion`)
    }

    @Test
    fun given_unknownEnumValues_when_decoded_then_theyArriveAsStrings_insteadOfCrashing() {
        // A newer server could add a provider or status this app version has never heard of.
        val body = """
            {"id":"u","authProvider":"github","timezone":"UTC","units":"stone","status":"frozen",
             "createdAt":"2026-11-18T09:30:00Z"}
        """.trimIndent()

        val user = json.decodeFromString<UserDto>(body)

        assertEquals("github", user.authProvider)
        assertEquals("stone", user.units)
        assertEquals("frozen", user.status)
    }

    @Test
    fun given_contractUser_when_decodedAsUserDto_then_everyFieldArrives_andBack() {
        // PATCH /v1/me answers a bare User.
        val contract = User(
            id = "u",
            authProvider = ContractAuthProvider.apple,
            timezone = "Asia/Kolkata",
            units = User.Units.kg,
            status = User.Status.deleting,
            createdAt = created,
            displayName = "S",
        )

        val dto = json.decodeFromString<UserDto>(json.encodeToString(contract))

        assertEquals(AuthProvider.APPLE, dto.authProvider)
        assertEquals(UserStatus.DELETING, dto.status)
        assertEquals("S", dto.displayName)
        assertEquals(contract, json.decodeFromString<User>(json.encodeToString(dto)))
    }

    @Test
    fun given_requests_when_decodedAsContractRequests_then_equal() {
        val upsert = UpsertMeRequest(timezone = "Europe/Berlin", locale = "de-DE", country = "DE", units = Units.KG)
        assertEquals(
            ContractUpsertMeRequest("Europe/Berlin", "de-DE", "DE", ContractUpsertMeRequest.Units.kg),
            json.decodeFromString<ContractUpsertMeRequest>(json.encodeToString(upsert)),
        )
        assertEquals(
            ContractUpsertMeRequest(timezone = "UTC"),
            json.decodeFromString<ContractUpsertMeRequest>(json.encodeToString(UpsertMeRequest(timezone = "UTC"))),
        )

        val update = UpdateMeRequest(displayName = "Sam", timezone = null, units = Units.LB)
        assertEquals(
            ContractUpdateMeRequest(displayName = "Sam", units = ContractUpdateMeRequest.Units.lb),
            json.decodeFromString<ContractUpdateMeRequest>(json.encodeToString(update)),
        )

        val device = DeviceRegistration(
            installId = "install-1",
            platform = Platform.ANDROID,
            model = "Pixel 8",
            osVersion = "14",
            appVersion = "0.1.0",
            pushToken = null,
            pushEnabled = false,
        )
        assertEquals(
            ContractDeviceRegistration(
                installId = "install-1",
                platform = ContractDeviceRegistration.Platform.android,
                model = "Pixel 8",
                osVersion = "14",
                appVersion = "0.1.0",
                pushEnabled = false,
            ),
            json.decodeFromString<ContractDeviceRegistration>(json.encodeToString(device)),
        )

        val consents = ConsentUpdateRequest(
            items = listOf(ConsentUpdateItem(kind = ConsentKinds.TERMS, granted = true, policyVersion = "terms-1")),
        )
        assertEquals(
            ContractConsentUpdateRequest(
                listOf(ConsentUpdateRequestItemsInner(ConsentKind.terms, granted = true, policyVersion = "terms-1")),
            ),
            json.decodeFromString<ContractConsentUpdateRequest>(json.encodeToString(consents)),
        )
    }

    @Test
    fun given_contractRequests_when_decodedAsDtos_then_equal() {
        // The server decodes the apps' bodies with these DTOs too.
        assertEquals(
            UpsertMeRequest(timezone = "UTC", locale = "en-US", country = "US", units = Units.LB),
            json.decodeFromString<UpsertMeRequest>(
                json.encodeToString(ContractUpsertMeRequest("UTC", "en-US", "US", ContractUpsertMeRequest.Units.lb)),
            ),
        )
        assertEquals(
            UpdateMeRequest(timezone = "UTC"),
            json.decodeFromString<UpdateMeRequest>(json.encodeToString(ContractUpdateMeRequest(timezone = "UTC"))),
        )
        assertEquals(
            DeviceRegistration(installId = "i", platform = Platform.IOS),
            json.decodeFromString<DeviceRegistration>(
                json.encodeToString(ContractDeviceRegistration("i", ContractDeviceRegistration.Platform.ios)),
            ),
        )
        assertEquals(
            ConsentUpdateRequest(listOf(ConsentUpdateItem(ConsentKinds.MARKETING_EMAIL, false, "m-1"))),
            json.decodeFromString<ConsentUpdateRequest>(
                json.encodeToString(
                    ContractConsentUpdateRequest(
                        listOf(ConsentUpdateRequestItemsInner(ConsentKind.marketing_email, false, "m-1")),
                    ),
                ),
            ),
        )
    }

    @Test
    fun given_contractDevice_when_decodedAsDeviceDto_then_everyFieldArrives_andBack() {
        val contract = Device(
            id = "0193a4f0-0000-7000-8000-000000000001",
            platform = Device.Platform.ios,
            pushEnabled = false,
            lastSeenAt = created,
            model = "iPhone",
            osVersion = "18.1",
            appVersion = "0.1.0",
        )

        val dto = json.decodeFromString<DeviceDto>(json.encodeToString(contract))

        assertEquals(
            DeviceDto(
                id = "0193a4f0-0000-7000-8000-000000000001",
                platform = Platform.IOS,
                pushEnabled = false,
                lastSeenAt = created,
                model = "iPhone",
                osVersion = "18.1",
                appVersion = "0.1.0",
            ),
            dto,
        )
        assertEquals(contract, json.decodeFromString<Device>(json.encodeToString(dto)))
    }

    @Test
    fun given_contractDataRequest_when_decodedAsDto_then_everyFieldArrives_andBack() {
        val contract = DataRequest(
            id = "r1",
            kind = DataRequest.Kind.deletion,
            status = DataRequest.Status.queued,
            createdAt = created,
            dueAt = resets,
            completedAt = null,
        )

        val dto = json.decodeFromString<DataRequestDto>(json.encodeToString(contract))

        assertEquals(
            DataRequestDto(
                id = "r1",
                kind = DataRequestKind.DELETION,
                status = DataRequestStatus.QUEUED,
                createdAt = created,
                dueAt = resets,
            ),
            dto,
        )
        assertEquals(contract, json.decodeFromJsonElement<DataRequest>(json.encodeToJsonElement(dto).without(UNTIL)))
    }

    @Test
    fun given_doneExport_when_roundTripped_then_downloadUntilArrives_andTheContractPartStillMatches() {
        val done = DataRequestDto(
            id = "r2",
            kind = DataRequestKind.EXPORT,
            status = DataRequestStatus.DONE,
            createdAt = created,
            completedAt = created,
            downloadUntil = resets,
        )

        val encoded = json.encodeToJsonElement(DataRequestListResponse(listOf(done)))

        assertEquals(
            DataRequestListResponse(listOf(done)),
            json.decodeFromJsonElement<DataRequestListResponse>(encoded),
        )
        assertEquals(
            DataRequest("r2", DataRequest.Kind.export, DataRequest.Status.done, created, completedAt = created),
            json.decodeFromJsonElement<DataRequest>(encoded.jsonObject.getValue("items").jsonArray[0].without(UNTIL)),
        )
    }

    @Test
    fun given_preM17Bodies_when_decoded_then_theNewFieldsDefault() {
        // Servers before M17 send neither `created` nor `downloadUntil`.
        val me = json.decodeFromJsonElement<MeResponse>(json.encodeToJsonElement(fullContractMe()))
        val request = json.decodeFromString<DataRequestDto>(
            """{"id":"r","kind":"export","status":"queued","createdAt":"2026-11-18T09:30:00Z"}""",
        )

        assertEquals(false, me.created)
        assertEquals(null, request.downloadUntil)
    }

    @Test
    fun given_createdMe_when_roundTripped_then_createdArrives() {
        val me = fullMeResponse().copy(created = true)

        assertEquals(me, json.decodeFromString<MeResponse>(json.encodeToString(me)))
    }

    @Test
    fun given_resetCompanionRequest_when_encoded_then_matchesTheContractBody() {
        assertEquals(
            """{"deleteMemory":true}""",
            json.encodeToString(ResetCompanionRequest(deleteMemory = true)),
        )
        // An empty body (an app whose Json drops defaults) keeps the memory.
        assertEquals(ResetCompanionRequest(deleteMemory = false), json.decodeFromString<ResetCompanionRequest>("{}"))
    }

    @Test
    fun given_contractConsentList_when_decodedAsDto_then_everyFieldArrives_andBack() {
        val contract = ListConsents200Response(
            listOf(
                Consent(ConsentKind.terms, granted = true, policyVersion = "terms-2026-11", createdAt = created),
                Consent(ConsentKind.health_ai, granted = false, policyVersion = "h-1", createdAt = created),
            ),
        )

        val dto = json.decodeFromString<ConsentListResponse>(json.encodeToString(contract))

        assertEquals(
            ConsentListResponse(
                listOf(
                    ConsentDto(
                        ConsentKinds.TERMS,
                        granted = true,
                        policyVersion = "terms-2026-11",
                        createdAt = created,
                    ),
                    ConsentDto(ConsentKinds.HEALTH_AI, granted = false, policyVersion = "h-1", createdAt = created),
                ),
            ),
            dto,
        )
        assertEquals(contract, json.decodeFromString<ListConsents200Response>(json.encodeToString(dto)))
    }

    @Test
    fun given_trainingDays_when_meDecodedAsDto_then_theyArrive_andTheContractPartStillMatches() {
        val handWritten = fullMeResponse().let { it.copy(profile = it.profile.copy(trainingDays = listOf(1, 3, 5, 6))) }

        val encoded = json.encodeToJsonElement(handWritten)

        assertEquals(handWritten, json.decodeFromJsonElement<MeResponse>(encoded))
        assertEquals(fullContractMe(), json.decodeFromJsonElement<Me>(encoded.withoutMeAdditions()))
    }

    @Test
    fun given_updateProfileRequest_when_decodedAsContractProfile_then_everyFieldArrives_andBack() {
        // PATCH /v1/me/profile takes the `Profile` schema as its body.
        val request = UpdateProfileRequest(
            goal = "lose_fat",
            experience = "under_1y",
            daysPerWeek = 3,
            sessionMinutes = 45,
            locationType = "home_dumbbells",
            trainingDays = listOf(1, 3, 5),
            heightCm = 165.5,
            weightKg = 61.25,
            birthYear = 1995,
            sex = "female",
            injuries = listOf(InjuryDto(bodyArea = "lower_back", side = null, note = "stiff mornings")),
            onboardingCompletedAt = created,
        )
        val contract = Profile(
            goal = Profile.Goal.lose_fat,
            experience = Profile.Experience.under_1y,
            daysPerWeek = 3,
            sessionMinutes = 45,
            locationType = Profile.LocationType.home_dumbbells,
            heightCm = 165.5,
            weightKg = 61.25,
            birthYear = 1995,
            sex = Profile.Sex.female,
            onboardingCompletedAt = created,
            injuries = listOf(ProfileInjuriesInner(ProfileInjuriesInner.BodyArea.lower_back, note = "stiff mornings")),
        )

        val encoded = json.encodeToJsonElement(request)

        assertEquals(contract, json.decodeFromJsonElement<Profile>(encoded.without("trainingDays")))
        assertEquals(
            request.copy(trainingDays = null),
            json.decodeFromJsonElement<UpdateProfileRequest>(json.encodeToJsonElement(contract)),
        )
    }

    @Test
    fun given_emptyUpdateProfileRequest_when_decodedAsContractProfile_then_empty() {
        val encoded = json.encodeToJsonElement(UpdateProfileRequest())

        assertEquals(Profile(), json.decodeFromJsonElement<Profile>(encoded.without("trainingDays")))
    }

    @Test
    fun given_healthPolicy_when_read_then_appsAndServerShareOneVersion() {
        assertEquals("health-ai-2026-11", HealthAiPolicy.VERSION)
        assertEquals(HealthAiPolicy.VERSION, PolicyVersions.HEALTH_AI)
    }

    @Test
    fun given_m17ConsentPolicies_when_read_then_matchTheInterfaces() {
        assertEquals("analytics-2026-11", PolicyVersions.ANALYTICS)
        assertEquals("ad-tracking-2026-11", PolicyVersions.AD_TRACKING)
        assertEquals("marketing-2026-11", PolicyVersions.MARKETING_EMAIL)
    }

    private companion object {
        const val UNTIL = "downloadUntil"
    }
}
