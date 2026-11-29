// Onboarding answers and body stats (OpenAPI schema `Profile`), returned inside `Me`. Every field is optional:
// a new user has an empty profile until onboarding (M04). Enum-like fields stay Strings (see UserDto); the allowed
// values and ranges live in app.yeahbuddy.profile.ProfileRules. `trainingDays` is an M04 addition (not in
// docs/6-openapi.yaml yet). Height, weight, birth year and sex are health data: the server leaves them out while the
// user's health_ai consent isn't current.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class ProfileDto(
    /** build_muscle | lose_fat | get_stronger | general_fitness */
    val goal: String? = null,
    /** new | under_1y | 1_3y | over_3y */
    val experience: String? = null,
    val daysPerWeek: Int? = null,
    val sessionMinutes: Int? = null,
    /** full_gym | home_dumbbells | bodyweight */
    val locationType: String? = null,
    /** ISO weekdays the user trains on, 1 = Monday … 7 = Sunday, sorted; null = not chosen. */
    val trainingDays: List<Int>? = null,
    val heightCm: Double? = null,
    val weightKg: Double? = null,
    val birthYear: Int? = null,
    /** female | male | other | undisclosed */
    val sex: String? = null,
    val onboardingCompletedAt: Instant? = null,
    /** Write-only in the contract: the server never returns it (injuries are memories, read via /v1/memories). */
    val injuries: List<InjuryDto>? = null,
)

/** One onboarding injury (OpenAPI `Profile.injuries[]`). */
@Serializable
data class InjuryDto(
    /** neck | shoulder | elbow | wrist | upper_back | lower_back | hip | knee | ankle | other */
    val bodyArea: String,
    /** left | right | both */
    val side: String? = null,
    val note: String? = null,
)
