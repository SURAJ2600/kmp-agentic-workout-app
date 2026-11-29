// s-consent: may the coach use the user's health details? A separate, explicit screen: four plain answers (what, why,
// where, your control), an unticked "I'm 16 or older" box when the age isn't confirmed yet, and two equal choices.
// Nothing is pre-ticked. Shown in onboarding before the injury question, from Profile before body stats or to turn
// AI use back on, and once per app open as a dismissible prompt after the consent text changed.
package app.yeahbuddy.android.ui.consent

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.auth.AuthScaffold
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbCheckboxRow
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.profile.HealthConsentEvent
import app.yeahbuddy.profile.HealthConsentUiState
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

/**
 * [onBack] null hides the back arrow; the caller decides what Back means (onboarding: previous question).
 * [onAgree] / [onNotNow] run after the answer is recorded.
 */
@Composable
fun HealthConsentRoute(
    onBack: (() -> Unit)?,
    onAgree: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
    notice: String? = null,
    viewModel: HealthConsentViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val privacyUrl by viewModel.privacyUrl.collectAsStateWithLifecycle()
    val agreed by rememberUpdatedState(onAgree)
    val notNow by rememberUpdatedState(onNotNow)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                HealthConsentEvent.Agreed -> agreed()
                HealthConsentEvent.NotNow -> notNow()
            }
        }
    }
    val uriHandler = LocalUriHandler.current
    HealthConsentScreen(
        state = state,
        actions = HealthConsentActions(
            onBack = onBack,
            onAgeChange = viewModel::onAgeConfirmedChange,
            onAgree = viewModel::agree,
            onNotNow = viewModel::notNow,
            onReadPolicy = privacyUrl?.let { url -> { uriHandler.openUri(url) } },
        ),
        modifier = modifier,
        notice = notice,
    )
}

/** Everything the user can do on the screen; [onReadPolicy] null hides the link (no policy URL yet). */
class HealthConsentActions(
    val onBack: (() -> Unit)?,
    val onAgeChange: (Boolean) -> Unit,
    val onAgree: () -> Unit,
    val onNotNow: () -> Unit,
    val onReadPolicy: (() -> Unit)? = null,
)

/** [notice]: an extra line under the four answers (M10 D23: what the companion sends to the AI provider). */
@Composable
fun HealthConsentScreen(
    state: HealthConsentUiState,
    actions: HealthConsentActions,
    modifier: Modifier = Modifier,
    notice: String? = null,
) {
    AuthScaffold(
        title = if (actions.onBack != null) "" else null,
        onBack = actions.onBack,
        modifier = modifier.testTag(TestIds.HEALTH_CONSENT_SCREEN),
        bottom = { ConsentButtons(state, actions) },
    ) {
        Text(
            stringResource(R.string.health_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.health_sub),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = LocalSpacing.current.sm),
        )
        Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.lg)) {
            Point(R.drawable.ic_personal_injury, R.string.health_what, R.string.health_what_body)
            Point(R.drawable.ic_lightbulb, R.string.health_why, R.string.health_why_body)
            Point(R.drawable.ic_dns, R.string.health_where, R.string.health_where_body)
            Point(R.drawable.ic_toggle_on, R.string.health_control, R.string.health_control_body)
        }
        notice?.let { YbBanner(text = it, modifier = Modifier.padding(top = LocalSpacing.current.sm)) }
    }
}

@Composable
private fun ColumnScope.ConsentButtons(state: HealthConsentUiState, actions: HealthConsentActions) {
    actions.onReadPolicy?.let { open ->
        YbTextButton(onClick = open, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.health_policy),
                style = MaterialTheme.typography.labelMedium.copy(textDecoration = TextDecoration.Underline),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (state.showAgeCheck) {
        YbCheckboxRow(
            checked = state.ageConfirmed,
            onCheckedChange = actions.onAgeChange,
            label = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(stringResource(R.string.health_age)) }
            },
            modifier = Modifier.testTag(TestIds.HEALTH_CONSENT_AGE_CHECK),
        )
    }
    // Two equal choices: the same size and weight, neither pre-selected.
    YbButton(
        text = stringResource(R.string.health_agree),
        onClick = actions.onAgree,
        enabled = state.canAgree,
        busy = state.busy,
        modifier = Modifier.testTag(TestIds.HEALTH_CONSENT_AGREE),
    )
    YbButton(
        text = stringResource(R.string.health_not_now),
        onClick = actions.onNotNow,
        style = YbButtonStyle.TONAL,
        enabled = !state.busy,
        minHeight = Sizes.buttonPrimary,
        modifier = Modifier.testTag(TestIds.HEALTH_CONSENT_NOT_NOW),
    )
}

@Composable
private fun Point(@DrawableRes icon: Int, title: Int, body: Int) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Sizes.touchMin).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.md),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(Sizes.icon))
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val noActions = HealthConsentActions({}, {}, {}, {}, {})

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HealthConsentPreview() = YeahBuddyTheme {
    HealthConsentScreen(HealthConsentUiState(showAgeCheck = true), noActions)
}
