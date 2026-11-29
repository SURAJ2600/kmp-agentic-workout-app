package app.yeahbuddy.profile

import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.UpdateProfileRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileRulesTest {

    private val year = 2026

    private fun validate(request: UpdateProfileRequest) = ProfileRules.validate(request, year)

    private fun assertValid(request: UpdateProfileRequest) =
        assertIs<ProfileValidation.Valid>(validate(request), request.toString()).request

    private fun assertInvalid(field: String, request: UpdateProfileRequest) {
        val result = assertIs<ProfileValidation.Invalid>(validate(request), request.toString())
        assertEquals(field, result.field)
    }

    private fun injuries(count: Int) = ProfileRules.bodyAreas.take(count).map { InjuryDto(it) }

    // ---- validate: ranges, at the edge and one step outside ----

    @Test
    fun given_everyAnswerAtItsEdges_when_validated_then_accepted() {
        listOf(
            UpdateProfileRequest(daysPerWeek = 1, sessionMinutes = 10, heightCm = 50.0, weightKg = 20.0),
            UpdateProfileRequest(daysPerWeek = 7, sessionMinutes = 240, heightCm = 260.0, weightKg = 400.0),
            UpdateProfileRequest(birthYear = 1900),
            UpdateProfileRequest(birthYear = 2010), // exactly 16 in 2026
            UpdateProfileRequest(trainingDays = listOf(1, 7)),
            UpdateProfileRequest(),
        ).forEach { assertValid(it) }
    }

    @Test
    fun given_numbersOneStepOutside_when_validated_then_theFieldIsNamed() {
        assertInvalid("daysPerWeek", UpdateProfileRequest(daysPerWeek = 0))
        assertInvalid("daysPerWeek", UpdateProfileRequest(daysPerWeek = 8))
        assertInvalid("sessionMinutes", UpdateProfileRequest(sessionMinutes = 9))
        assertInvalid("sessionMinutes", UpdateProfileRequest(sessionMinutes = 241))
        assertInvalid("heightCm", UpdateProfileRequest(heightCm = 49.9))
        assertInvalid("heightCm", UpdateProfileRequest(heightCm = 260.1))
        assertInvalid("weightKg", UpdateProfileRequest(weightKg = 19.99))
        assertInvalid("weightKg", UpdateProfileRequest(weightKg = 400.01))
        assertInvalid("birthYear", UpdateProfileRequest(birthYear = 1899))
        assertInvalid("birthYear", UpdateProfileRequest(birthYear = 2011)) // 15
    }

    @Test
    fun given_unknownEnumValues_when_validated_then_theFieldIsNamed() {
        assertInvalid("goal", UpdateProfileRequest(goal = "get_huge"))
        assertInvalid("experience", UpdateProfileRequest(experience = "10y"))
        assertInvalid("locationType", UpdateProfileRequest(locationType = "park"))
        assertInvalid("sex", UpdateProfileRequest(sex = "unknown"))
        assertInvalid("injuries", UpdateProfileRequest(injuries = listOf(InjuryDto("toe"))))
        assertInvalid("injuries", UpdateProfileRequest(injuries = listOf(InjuryDto("knee", side = "middle"))))
    }

    @Test
    fun given_everyAllowedEnumValue_when_validated_then_accepted() {
        ProfileRules.goals.forEach { assertValid(UpdateProfileRequest(goal = it)) }
        ProfileRules.experiences.forEach { assertValid(UpdateProfileRequest(experience = it)) }
        ProfileRules.locationTypes.forEach { assertValid(UpdateProfileRequest(locationType = it)) }
        ProfileRules.sexes.forEach { assertValid(UpdateProfileRequest(sex = it)) }
        ProfileRules.sides.forEach { assertValid(UpdateProfileRequest(injuries = listOf(InjuryDto("knee", it)))) }
        assertEquals(10, ProfileRules.bodyAreas.size)
    }

    @Test
    fun given_invalidValue_when_validated_then_theMessageNeverContainsTheValue() {
        // Messages may reach logs; a weight or birth year is health data.
        val result = validate(UpdateProfileRequest(weightKg = 401.5))

        assertFalse(assertIs<ProfileValidation.Invalid>(result).message.contains("401"))
    }

    // ---- validate: training days ----

    @Test
    fun given_trainingDays_when_validated_then_sortedAndMatchedToDaysPerWeek() {
        assertEquals(
            listOf(1, 3, 5, 6),
            assertValid(UpdateProfileRequest(trainingDays = listOf(6, 1, 5, 3))).trainingDays,
        )
        assertValid(UpdateProfileRequest(daysPerWeek = 2, trainingDays = listOf(2, 4)))

        assertInvalid("trainingDays", UpdateProfileRequest(trainingDays = listOf(0)))
        assertInvalid("trainingDays", UpdateProfileRequest(trainingDays = listOf(8)))
        assertInvalid("trainingDays", UpdateProfileRequest(trainingDays = listOf(1, 1)))
        assertInvalid("trainingDays", UpdateProfileRequest(daysPerWeek = 3, trainingDays = listOf(1, 2)))
    }

    @Test
    fun given_noWeekdays_when_validatedWithADayCount_then_valid_soTheWeekdaysAreCleared() {
        // [] = "clear my weekdays" (the server stores NULL); null = leave them as they are.
        assertEquals(
            emptyList(),
            assertValid(UpdateProfileRequest(daysPerWeek = 3, trainingDays = emptyList())).trainingDays,
        )
    }

    // ---- validate: injuries ----

    @Test
    fun given_tenInjuries_when_validated_then_accepted_butAnEleventhIsRefused() {
        assertValid(UpdateProfileRequest(injuries = injuries(10)))

        assertInvalid("injuries", UpdateProfileRequest(injuries = injuries(10) + InjuryDto("knee", side = "left")))
    }

    @Test
    fun given_sameAreaAndSideTwice_when_validated_then_refused_butBothSidesSeparatelyAreFine() {
        assertInvalid(
            "injuries",
            UpdateProfileRequest(injuries = listOf(InjuryDto("knee", "left"), InjuryDto("knee", "left"))),
        )

        assertValid(UpdateProfileRequest(injuries = listOf(InjuryDto("knee", "left"), InjuryDto("knee", "right"))))
    }

    @Test
    fun given_notes_when_validated_then_controlCharactersBecomeSpaces_trimmed_andBlankDropped() {
        val cleaned = assertValid(
            UpdateProfileRequest(
                injuries = listOf(
                    InjuryDto("knee", note = "  sore on\ndeep\tsquats\u0000 "),
                    InjuryDto("neck", note = " \n "),
                ),
            ),
        ).injuries

        assertEquals("sore on deep squats", cleaned?.get(0)?.note)
        assertNull(cleaned?.get(1)?.note)
    }

    @Test
    fun given_noteOf300Characters_when_validated_then_accepted_but301AreRefused() {
        assertValid(UpdateProfileRequest(injuries = listOf(InjuryDto("knee", note = "a".repeat(300)))))
        // Whitespace around it doesn't count: it is trimmed first.
        assertValid(UpdateProfileRequest(injuries = listOf(InjuryDto("knee", note = " " + "a".repeat(300) + "\n"))))

        assertInvalid("injuries", UpdateProfileRequest(injuries = listOf(InjuryDto("knee", note = "a".repeat(301)))))
    }

    // ---- health data ----

    @Test
    fun given_eachHealthField_when_checked_then_itTouchesHealthData() {
        listOf(
            UpdateProfileRequest(heightCm = 180.0),
            UpdateProfileRequest(weightKg = 80.0),
            UpdateProfileRequest(birthYear = 1990),
            UpdateProfileRequest(sex = "female"),
            UpdateProfileRequest(injuries = emptyList()), // clearing injuries is a health write too
        ).forEach { assertTrue(ProfileRules.touchesHealthData(it), it.toString()) }
    }

    @Test
    fun given_onlyTrainingAnswers_when_checked_then_noHealthData() {
        val answers = UpdateProfileRequest(
            goal = "lose_fat",
            experience = "new",
            daysPerWeek = 3,
            sessionMinutes = 45,
            locationType = "bodyweight",
            trainingDays = listOf(1, 3, 5),
        )

        assertFalse(ProfileRules.touchesHealthData(answers))
        assertEquals(
            answers,
            ProfileRules.withoutHealthData(answers.copy(heightCm = 1.0, sex = "male", injuries = injuries(1))),
        )
        assertFalse(
            ProfileRules.touchesHealthData(
                ProfileRules.withoutHealthData(UpdateProfileRequest(weightKg = 70.0, birthYear = 1990)),
            ),
        )
    }

    // ---- age ----

    @Test
    fun given_ageEnteredOnNewYearsEve_when_shownOnNewYearsDay_then_itIsOneMore() {
        val birthYear = ProfileRules.birthYearForAge(29, currentYear = 2026)

        assertEquals(1997, birthYear)
        assertEquals(29, ProfileRules.ageFor(birthYear, currentYear = 2026))
        assertEquals(30, ProfileRules.ageFor(birthYear, currentYear = 2027))
    }

    @Test
    fun given_sixteenYearOld_when_newYearPasses_then_theLatestAllowedBirthYearMovesToo() {
        val bornIn2011 = UpdateProfileRequest(birthYear = 2011)

        assertIs<ProfileValidation.Invalid>(ProfileRules.validate(bornIn2011, currentYear = 2026))
        assertIs<ProfileValidation.Valid>(ProfileRules.validate(bornIn2011, currentYear = 2027))
        assertEquals(2011, ProfileRules.maxBirthYear(2027))
    }

    // ---- session length ----

    @Test
    fun given_minutes_when_chipChosen_then_nearestChip_and75AndAboveIs75Plus() {
        assertEquals(listOf(30, 45, 60, 75), ProfileRules.sessionLengthChips)
        assertEquals(30, ProfileRules.sessionLengthChip(10))
        assertEquals(30, ProfileRules.sessionLengthChip(37))
        assertEquals(45, ProfileRules.sessionLengthChip(38))
        assertEquals(45, ProfileRules.sessionLengthChip(45))
        assertEquals(60, ProfileRules.sessionLengthChip(67))
        assertEquals(75, ProfileRules.sessionLengthChip(68))
        assertEquals(75, ProfileRules.sessionLengthChip(75))
        assertEquals(75, ProfileRules.sessionLengthChip(240))
        assertNull(ProfileRules.sessionLengthChip(null))
    }
}
