// Body of PATCH /v1/me/profile (OpenAPI uses the `Profile` schema; `trainingDays` is an M04 addition). Every field
// is optional: absent or null leaves the stored value as it is. Checked by app.yeahbuddy.profile.ProfileRules on
// both the phone and the server. Height, weight, birth year, sex and injuries are health data: the server stores
// them only with a current health_ai consent (HealthAiPolicy), otherwise the whole request fails with 403.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class UpdateProfileRequest(
    val goal: String? = null,
    val experience: String? = null,
    val daysPerWeek: Int? = null,
    val sessionMinutes: Int? = null,
    val locationType: String? = null,
    /** ISO weekdays 1 = Monday … 7 = Sunday, each at most once; as many as [daysPerWeek] when both are sent. */
    val trainingDays: List<Int>? = null,
    val heightCm: Double? = null,
    val weightKg: Double? = null,
    val birthYear: Int? = null,
    val sex: String? = null,
    /** Replaces every onboarding injury the server holds; an empty list clears them. */
    val injuries: List<InjuryDto>? = null,
    /** Any value marks onboarding done; the server stores its own time, once. */
    val onboardingCompletedAt: Instant? = null,
)
