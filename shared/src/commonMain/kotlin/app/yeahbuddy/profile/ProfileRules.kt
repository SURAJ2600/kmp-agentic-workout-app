// Onboarding and profile rules: the allowed values and ranges, the PATCH /v1/me/profile check, which fields are
// health data, age <-> birth year and the session-length chips (unit conversions: BodyUnits; map taps: BodyMap).
// Pure Kotlin (no I/O, no clock), so the apps and the server run exactly the same checks: a body the phone accepts
// never comes back as a 400.
package app.yeahbuddy.profile

import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.UpdateProfileRequest
import kotlin.math.abs

/** Result of [ProfileRules.validate]. */
sealed interface ProfileValidation {
    /** Every field is allowed; [request] is the cleaned copy to store (notes trimmed, training days sorted). */
    data class Valid(val request: UpdateProfileRequest) : ProfileValidation

    /** The first field that isn't allowed. [message] names the rule, never the value sent (it may be health data). */
    data class Invalid(val field: String, val message: String) : ProfileValidation
}

object ProfileRules {
    val goals = setOf("build_muscle", "lose_fat", "get_stronger", "general_fitness")
    val experiences = setOf("new", "under_1y", "1_3y", "over_3y")
    val locationTypes = setOf("full_gym", "home_dumbbells", "bodyweight")
    val sexes = setOf("female", "male", "other", "undisclosed")
    val bodyAreas =
        setOf("neck", "shoulder", "elbow", "wrist", "upper_back", "lower_back", "hip", "knee", "ankle", "other")

    const val SIDE_LEFT = "left"
    const val SIDE_RIGHT = "right"
    const val SIDE_BOTH = "both"
    val sides = setOf(SIDE_LEFT, SIDE_RIGHT, SIDE_BOTH)

    val daysPerWeekRange = 1..7
    val sessionMinutesRange = 10..240
    val heightCmRange = 50.0..260.0
    val weightKgRange = 20.0..400.0
    const val MIN_BIRTH_YEAR = 1900
    const val MIN_AGE = 16
    const val MAX_INJURIES = 10
    const val MAX_NOTE_LENGTH = 300

    /** Session-length chips on s-schedule; the last one reads "75+" and is stored as 75. */
    val sessionLengthChips = listOf(30, 45, 60, 75)
    const val OPEN_ENDED_MINUTES = 75

    // ---- PATCH /v1/me/profile ----

    /**
     * Checks [request] field by field (absent fields are skipped). [currentYear] is the latest calendar year the
     * sender could be in: the phone passes its local year; the server passes the year at UTC+14, so a phone that is
     * already past New Year isn't refused for a birth year that is valid there.
     */
    fun validate(request: UpdateProfileRequest, currentYear: Int): ProfileValidation {
        val cleaned = request.copy(
            trainingDays = request.trainingDays?.sorted(),
            injuries = request.injuries?.map { it.copy(note = cleanNote(it.note)) },
        )
        return firstProblem(cleaned, currentYear) ?: ProfileValidation.Valid(cleaned)
    }

    private fun firstProblem(r: UpdateProfileRequest, currentYear: Int): ProfileValidation.Invalid? =
        answersProblem(r) ?: r.trainingDays?.let { trainingDaysProblem(it, r.daysPerWeek) }
            ?: healthProblem(r, currentYear)

    private fun answersProblem(r: UpdateProfileRequest): ProfileValidation.Invalid? = when {
        r.goal != null && r.goal !in goals -> invalid("goal", "goal is not one of the allowed values")

        r.experience != null && r.experience !in experiences ->
            invalid("experience", "experience is not one of the allowed values")

        r.daysPerWeek != null && r.daysPerWeek !in daysPerWeekRange -> invalid("daysPerWeek", "daysPerWeek must be 1-7")

        r.sessionMinutes != null && r.sessionMinutes !in sessionMinutesRange ->
            invalid("sessionMinutes", "sessionMinutes must be 10-240")

        r.locationType != null && r.locationType !in locationTypes ->
            invalid("locationType", "locationType is not one of the allowed values")

        else -> null
    }

    private fun trainingDaysProblem(days: List<Int>, daysPerWeek: Int?): ProfileValidation.Invalid? = when {
        days.any { it !in daysPerWeekRange } -> invalid("trainingDays", "trainingDays must be weekdays 1-7")

        days.toSet().size != days.size -> invalid("trainingDays", "trainingDays must name each day at most once")

        // [] clears the weekdays (stored as NULL), so it goes with any count; null leaves them as they are.
        days.isNotEmpty() && daysPerWeek != null && days.size != daysPerWeek ->
            invalid("trainingDays", "trainingDays must be empty or have daysPerWeek entries")

        else -> null
    }

    private fun healthProblem(r: UpdateProfileRequest, currentYear: Int): ProfileValidation.Invalid? = when {
        r.heightCm != null && r.heightCm !in heightCmRange -> invalid("heightCm", "heightCm must be 50-260")

        r.weightKg != null && r.weightKg !in weightKgRange -> invalid("weightKg", "weightKg must be 20-400")

        r.birthYear != null && r.birthYear !in MIN_BIRTH_YEAR..maxBirthYear(currentYear) ->
            invalid("birthYear", "birthYear must be $MIN_BIRTH_YEAR or later and at least $MIN_AGE years ago")

        r.sex != null && r.sex !in sexes -> invalid("sex", "sex is not one of the allowed values")

        r.injuries != null -> injuriesProblem(r.injuries)

        else -> null
    }

    private fun injuriesProblem(injuries: List<InjuryDto>): ProfileValidation.Invalid? = when {
        injuries.size > MAX_INJURIES -> invalid("injuries", "injuries must be at most $MAX_INJURIES")

        injuries.any { it.bodyArea !in bodyAreas } -> invalid("injuries", "bodyArea is not one of the allowed values")

        injuries.any { it.side != null && it.side !in sides } -> invalid("injuries", "side must be left, right or both")

        injuries.distinctBy { it.bodyArea to it.side }.size != injuries.size ->
            invalid("injuries", "injuries must name each body area and side at most once")

        injuries.any { (it.note?.length ?: 0) > MAX_NOTE_LENGTH } ->
            invalid("injuries", "note must be at most $MAX_NOTE_LENGTH characters")

        else -> null
    }

    private fun invalid(field: String, message: String) = ProfileValidation.Invalid(field, message)

    /** Control characters (new lines, tabs, ...) become spaces, then the note is trimmed; blank becomes null. */
    fun cleanNote(note: String?): String? =
        note?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")?.trim()?.ifEmpty { null }

    /** True when [request] carries health data, which the server stores only with a current health_ai consent. */
    fun touchesHealthData(request: UpdateProfileRequest): Boolean = with(request) {
        heightCm != null || weightKg != null || birthYear != null || sex != null || injuries != null
    }

    /** [request] without its health data: what is still sent when the user hasn't (or no longer) agreed. */
    fun withoutHealthData(request: UpdateProfileRequest): UpdateProfileRequest =
        request.copy(heightCm = null, weightKg = null, birthYear = null, sex = null, injuries = null)

    // ---- Age (only the birth year is stored) ----

    fun maxBirthYear(currentYear: Int): Int = currentYear - MIN_AGE

    fun birthYearForAge(age: Int, currentYear: Int): Int = currentYear - age

    /** The age shown for [birthYear]: it goes up on 1 January, as only the year is known. */
    fun ageFor(birthYear: Int, currentYear: Int): Int = currentYear - birthYear

    // ---- Session length ----

    /** The chip to highlight for [minutes]: the nearest one (ties go to the shorter), 75 and above -> "75+". */
    fun sessionLengthChip(minutes: Int?): Int? = minutes?.let { m ->
        if (m >= OPEN_ENDED_MINUTES) OPEN_ENDED_MINUTES else sessionLengthChips.minBy { abs(it - m) }
    }
}
