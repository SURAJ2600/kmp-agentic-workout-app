// Profile › Training (the design's "Training days" row opens it, plan §12): the onboarding answers, editable and
// saved together. The weekday rule is the store's (as many days as the count, or none); the editor just keeps the
// draft consistent the same way onboarding does and says when it isn't.
package app.yeahbuddy.android.ui.profile

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.onboarding.ChoiceList
import app.yeahbuddy.android.ui.onboarding.FieldLabel
import app.yeahbuddy.android.ui.onboarding.ScheduleFields
import app.yeahbuddy.android.ui.onboarding.experienceOptions
import app.yeahbuddy.android.ui.onboarding.goalOptions
import app.yeahbuddy.android.ui.onboarding.locationOptions
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.profile.ProfileRules
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.profile.TrainingSettings
import app.yeahbuddy.testing.TestIds

@Composable
fun TrainingDetail(
    state: ProfileUiState,
    invalidField: String?,
    onSave: (TrainingSettings) -> Unit,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var draft by rememberSaveable(stateSaver = TrainingDraft.Saver) {
        mutableStateOf(TrainingDraft.from(state.profile))
    }
    DetailScaffold(
        title = stringResource(R.string.training_title),
        onBack = onBack,
        modifier = modifier,
        bottom = {
            YbButton(
                text = stringResource(R.string.profile_save),
                onClick = { onSave(draft.toSettings()) },
                enabled = draft.daysMatch,
                busy = state.busy,
                modifier = Modifier.testTag(TestIds.TRAINING_SAVE),
            )
        },
    ) {
        Section(stringResource(R.string.training_goal)) {
            ChoiceList(goalOptions, draft.goal, {
                draft =
                    draft.copy(goal = it)
            })
        }
        Section(stringResource(R.string.training_experience)) {
            ChoiceList(experienceOptions, draft.experience, { draft = draft.copy(experience = it) })
        }
        Section(stringResource(R.string.training_schedule)) {
            ScheduleFields(
                draft.daysPerWeek,
                draft.trainingDays,
                draft.sessionMinutes,
                onDaysPerWeekChange = { draft = draft.withDaysPerWeek(it) },
                onTrainingDayToggle = { draft = draft.toggleDay(it) },
                onSessionMinutesSelect = { draft = draft.copy(sessionMinutes = it) },
            )
            val days = draft.daysPerWeek
            if ((!draft.daysMatch || invalidField == "trainingDays") && days != null) {
                Text(
                    pluralStringResource(R.plurals.training_invalid_days, days, days),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Section(stringResource(R.string.training_location)) {
            ChoiceList(locationOptions, draft.locationType, { draft = draft.copy(locationType = it) })
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column {
        FieldLabel(title)
        content()
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 2400)
@Composable
private fun TrainingDetailPreview() = YeahBuddyTheme {
    TrainingDetail(PreviewProfile.state, invalidField = null, onSave = {}, onBack = {})
}

/** The editor's draft. Weekdays are ISO (1 = Monday). */
data class TrainingDraft(
    val goal: String? = null,
    val experience: String? = null,
    val daysPerWeek: Int? = null,
    val trainingDays: List<Int> = emptyList(),
    val sessionMinutes: Int? = null,
    val locationType: String? = null,
) {
    /** Picked weekdays must match the count (or be none), as ProfileRules requires. */
    val daysMatch: Boolean get() = trainingDays.isEmpty() || trainingDays.size == daysPerWeek

    /** A new count drops the weekdays beyond it (latest first), like onboarding. */
    fun withDaysPerWeek(days: Int): TrainingDraft {
        val count = days.coerceIn(ProfileRules.daysPerWeekRange)
        return copy(daysPerWeek = count, trainingDays = trainingDays.take(count))
    }

    /** Toggles [day]; a day beyond the count is ignored. */
    fun toggleDay(day: Int): TrainingDraft = when {
        day in trainingDays -> copy(trainingDays = trainingDays - day)
        trainingDays.size >= (daysPerWeek ?: 0) -> this
        else -> copy(trainingDays = trainingDays + day)
    }

    fun toSettings() = TrainingSettings(
        goal = goal,
        experience = experience,
        daysPerWeek = daysPerWeek,
        sessionMinutes = sessionMinutes,
        trainingDays = trainingDays.sorted(),
        locationType = locationType,
    )

    companion object {
        fun from(profile: ProfileDto) = TrainingDraft(
            goal = profile.goal,
            experience = profile.experience,
            daysPerWeek = profile.daysPerWeek,
            trainingDays = profile.trainingDays.orEmpty(),
            sessionMinutes = profile.sessionMinutes,
            locationType = profile.locationType,
        )

        /** Saves the draft across rotation as plain values. */
        val Saver = listSaver<TrainingDraft, Any?>(
            save = {
                listOf(
                    it.goal,
                    it.experience,
                    it.daysPerWeek,
                    ArrayList(it.trainingDays),
                    it.sessionMinutes,
                    it.locationType,
                )
            },
            restore = {
                @Suppress("UNCHECKED_CAST")
                TrainingDraft(
                    it[0] as String?,
                    it[1] as String?,
                    it[2] as Int?,
                    it[3] as List<Int>,
                    it[4] as Int?,
                    it[5] as String?,
                )
            },
        )
    }
}
