// The Training editor's draft keeps weekdays consistent with the count, as onboarding does (the store's rule).
package app.yeahbuddy.android.ui.profile

import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.profile.ProfileValidation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TrainingDraftTest {

    private val draft = TrainingDraft.from(
        ProfileDto(daysPerWeek = 3, trainingDays = listOf(5, 1, 3), sessionMinutes = 45),
    )

    @Test
    fun given_fullWeek_when_anotherDayToggled_then_ignored_andAPickedOneComesOff() {
        assertEquals(draft, draft.toggleDay(2))
        assertEquals(listOf(5, 3), draft.toggleDay(1).trainingDays)
    }

    @Test
    fun given_fewerDays_when_countLowered_then_latestPicksDropped() {
        assertEquals(listOf(5, 1), draft.withDaysPerWeek(2).trainingDays)
        assertEquals(1, draft.withDaysPerWeek(0).daysPerWeek) // clamped to 1–7
    }

    @Test
    fun given_mismatch_when_checked_then_notSavable_untilMatchingOrNone() {
        val oneOff = draft.toggleDay(1)
        assertFalse(oneOff.daysMatch)
        assertTrue(oneOff.copy(trainingDays = emptyList()).daysMatch)
        assertTrue(draft.daysMatch)
    }

    @Test
    fun given_draft_when_saved_then_settingsWithSortedDays() {
        val settings = draft.toSettings()
        assertEquals(listOf(1, 3, 5), settings.trainingDays)
        assertEquals(3, settings.daysPerWeek)
        assertEquals(45, settings.sessionMinutes)
    }

    @Test
    fun given_noWeekdaysPicked_when_saved_then_theSharedRulesAcceptIt_andTheWeekdaysAreCleared() {
        val settings = draft.copy(trainingDays = emptyList()).withDaysPerWeek(4).toSettings()
        // What ProfileStore.saveTraining sends, checked like ProfileRepository and the server check it.
        val request = UpdateProfileRequest(daysPerWeek = settings.daysPerWeek, trainingDays = settings.trainingDays)

        val checked = assertIs<ProfileValidation.Valid>(ProfileRules.validate(request, currentYear = 2026))
        assertEquals(emptyList(), checked.request.trainingDays) // [] = clear, not "leave as is"
        assertEquals(4, checked.request.daysPerWeek)
    }
}
