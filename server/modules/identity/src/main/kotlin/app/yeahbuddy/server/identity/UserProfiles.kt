// Exposed DSL mapping of identity.user_profiles (V003 + V008): onboarding answers, one row per user (filled in M04).
// height, weight, birth year and sex are health data: read them only after HealthAiConsent.isCurrent says yes.
package app.yeahbuddy.server.identity

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

object UserProfiles : Table("identity.user_profiles") {
    val userId = text("user_id").references(Users.id)
    val goal = text("goal").nullable() // build_muscle | lose_fat | get_stronger | general_fitness
    val experience = text("experience").nullable() // new | under_1y | 1_3y | over_3y
    val daysPerWeek = short("days_per_week").nullable()
    val sessionMinutes = short("session_minutes").nullable()
    val locationType = text("location_type").nullable() // full_gym | home_dumbbells | bodyweight
    val trainingDays = array<Short>("training_days").nullable() // ISO weekdays 1 = Mon … 7 = Sun (V008)
    val heightCm = decimal("height_cm", precision = 5, scale = 1).nullable()
    val weightKg = decimal("weight_kg", precision = 6, scale = 2).nullable()
    val birthYear = short("birth_year").nullable()
    val sex = text("sex").nullable() // female | male | other | undisclosed
    val onboardingCompletedAt = timestampWithTimeZone("onboarding_completed_at").nullable()
    val createdAt = timestampWithTimeZone("created_at") // V008; the DB default fills it
    val updatedAt = timestampWithTimeZone("updated_at")

    override val primaryKey = PrimaryKey(userId)
}
