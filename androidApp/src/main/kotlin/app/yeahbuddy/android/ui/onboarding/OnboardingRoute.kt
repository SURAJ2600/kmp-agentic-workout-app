// Onboarding as the root shows it after "Get started" (instead of the 4 tabs, while the shared OnboardingGate says
// so): the 6 questions, with the health-consent screen between "Where do you train?" and the injury question.
// "I agree" there opens the injury and body questions; "Not now" finishes without them. Finishing saves every
// answer at once; the gate then turns false and the root shows the app. System Back goes to the previous question.
package app.yeahbuddy.android.ui.onboarding

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbBannerTone
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.consent.HealthConsentRoute
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.onboarding.OnboardingAnswers
import app.yeahbuddy.onboarding.OnboardingStep
import app.yeahbuddy.onboarding.OnboardingUiState
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun OnboardingRoute(modifier: Modifier = Modifier, viewModel: OnboardingViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    BackHandler(enabled = state.canGoBack) { viewModel.back() }
    if (state.step == OnboardingStep.CONSENT) {
        HealthConsentRoute(
            onBack = viewModel::back,
            onAgree = { viewModel.onHealthConsentAnswered(true) },
            onNotNow = { viewModel.onHealthConsentAnswered(false) },
            modifier = modifier,
        )
    } else {
        OnboardingScreen(state, onboardingActions(viewModel), modifier)
    }
}

private fun onboardingActions(viewModel: OnboardingViewModel) = OnboardingActions(
    onGoal = viewModel::onGoalSelected,
    onExperience = viewModel::onExperienceSelected,
    onDaysPerWeek = viewModel::onDaysPerWeekChange,
    onTrainingDay = viewModel::onTrainingDayToggle,
    onSessionMinutes = viewModel::onSessionMinutesSelected,
    onLocation = viewModel::onLocationSelected,
    injuries = InjuryActions(viewModel::onInjuryToggle, viewModel::onInjuryNoteChange),
    bodyStats = BodyStatsActions(
        onWeightChange = viewModel::onWeightChange,
        onHeightChange = viewModel::onHeightChange,
        onAgeChange = viewModel::onAgeChange,
        onSexSelected = viewModel::onSexSelected,
        onWeightUnitChange = viewModel::onWeightUnitChange,
    ),
    onNext = viewModel::next,
    onSkip = viewModel::skip,
    onBack = viewModel::back,
)

/** Everything the user can do on the question screens. */
@Suppress("LongParameterList")
class OnboardingActions internal constructor(
    val onGoal: (String) -> Unit,
    val onExperience: (String) -> Unit,
    val onDaysPerWeek: (Int) -> Unit,
    val onTrainingDay: (Int) -> Unit,
    val onSessionMinutes: (Int) -> Unit,
    val onLocation: (String) -> Unit,
    internal val injuries: InjuryActions,
    internal val bodyStats: BodyStatsActions,
    val onNext: () -> Unit,
    val onSkip: () -> Unit,
    val onBack: () -> Unit,
)

/** One question screen for [OnboardingUiState.step] (never CONSENT: that is HealthConsentRoute). */
@Composable
fun OnboardingScreen(state: OnboardingUiState, actions: OnboardingActions, modifier: Modifier = Modifier) {
    val a = state.answers
    QuestionScaffold(
        header = header(state.step),
        onBack = if (state.canGoBack) actions.onBack else null,
        onSkip = actions.onSkip,
        modifier = modifier,
        bottom = {
            state.invalidField?.let { YbBanner(stringResource(R.string.onboarding_invalid), tone = YbBannerTone.ERROR) }
            YbButton(
                text = stringResource(
                    if (state.isLastStep) R.string.onboarding_finish else R.string.onboarding_continue,
                ),
                onClick = actions.onNext,
                enabled = state.canContinue,
                busy = state.busy,
                modifier = Modifier.testTag(TestIds.ONBOARDING_CONTINUE),
            )
            if (state.isLastStep) {
                YbTextButton(onClick = actions.onSkip, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.onboarding_skip_for_now), style = MaterialTheme.typography.labelLarge)
                }
            }
        },
    ) {
        when (state.step) {
            OnboardingStep.GOAL -> ChoiceList(goalOptions, a.goal, actions.onGoal)

            OnboardingStep.EXPERIENCE -> ChoiceList(experienceOptions, a.experience, actions.onExperience)

            OnboardingStep.SCHEDULE -> {
                ScheduleFields(
                    a.daysPerWeek,
                    a.trainingDays,
                    a.sessionMinutes,
                    actions.onDaysPerWeek,
                    actions.onTrainingDay,
                    actions.onSessionMinutes,
                )
                ScheduleSummary(a.daysPerWeek, a.trainingDays, a.sessionMinutes)
            }

            OnboardingStep.LOCATION -> ChoiceList(locationOptions, a.locationType, actions.onLocation)

            OnboardingStep.INJURIES -> InjuriesFields(a.injuries, actions.injuries)

            OnboardingStep.BODY_STATS -> BodyStatsFields(bodyStatsValues(state), actions.bodyStats)

            OnboardingStep.CONSENT -> Unit
        }
    }
}

private fun bodyStatsValues(state: OnboardingUiState) = with(state.answers) {
    BodyStatsValues(weightKg, heightCm, age, sex, state.weightUnit, state.heightUnit, state.invalidField)
}

@Composable
private fun header(step: OnboardingStep): QuestionHeader = when (step) {
    OnboardingStep.GOAL -> QuestionHeader(1, stringResource(R.string.goal_title), stringResource(R.string.goal_sub))

    OnboardingStep.EXPERIENCE ->
        QuestionHeader(2, stringResource(R.string.experience_title), stringResource(R.string.experience_sub))

    OnboardingStep.SCHEDULE -> QuestionHeader(3, stringResource(R.string.schedule_title))

    OnboardingStep.LOCATION ->
        QuestionHeader(4, stringResource(R.string.location_title), stringResource(R.string.location_sub))

    // The design's injury frame has no "Question 5 of 6" line (the body map needs the room).
    OnboardingStep.CONSENT, OnboardingStep.INJURIES ->
        QuestionHeader(
            5,
            stringResource(R.string.injuries_title),
            stringResource(R.string.injuries_sub),
            showCaption = false,
        )

    OnboardingStep.BODY_STATS ->
        QuestionHeader(6, stringResource(R.string.body_title), stringResource(R.string.body_sub), optional = true)
}

internal val noOnboardingActions = OnboardingActions(
    {}, {}, {}, {}, {}, {},
    InjuryActions({ _, _ -> }, { _, _ -> }),
    BodyStatsActions({}, {}, {}, {}, {}),
    {}, {}, {},
)

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun GoalPreview() = YeahBuddyTheme {
    OnboardingScreen(OnboardingUiState(answers = OnboardingAnswers(goal = "build_muscle")), noOnboardingActions)
}

@Preview(name = "Schedule", uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 900)
@Composable
private fun SchedulePreview() = YeahBuddyTheme {
    OnboardingScreen(
        OnboardingUiState(
            step = OnboardingStep.SCHEDULE,
            answers = OnboardingAnswers(daysPerWeek = 4, trainingDays = listOf(1, 3, 5, 6), sessionMinutes = 60),
        ),
        noOnboardingActions,
    )
}

@Preview(name = "Injuries", uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 1100)
@Composable
private fun InjuriesPreview() = YeahBuddyTheme {
    OnboardingScreen(
        OnboardingUiState(
            step = OnboardingStep.INJURIES,
            answers = OnboardingAnswers(
                injuries = listOf(app.yeahbuddy.model.account.InjuryDto("knee", "left", "Sore on deep squats")),
            ),
        ),
        noOnboardingActions,
    )
}

@Preview(name = "Body stats", uiMode = Configuration.UI_MODE_NIGHT_YES, heightDp = 900)
@Composable
private fun BodyStatsPreview() = YeahBuddyTheme {
    OnboardingScreen(
        OnboardingUiState(
            step = OnboardingStep.BODY_STATS,
            answers = OnboardingAnswers(weightKg = 78.0, heightCm = 180.0, age = 29, sex = "male"),
        ),
        noOnboardingActions,
    )
}
