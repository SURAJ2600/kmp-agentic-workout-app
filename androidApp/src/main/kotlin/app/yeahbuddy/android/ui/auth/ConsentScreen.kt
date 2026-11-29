// "One last step": the consents every new account gives once (and again when the policy version changes). 16 or
// older and the Terms + Privacy Policy are required, so Continue stays disabled until both are ticked; marketing
// email is optional and never pre-ticked. No back button or cancel (the owner's decision): the only way out is
// Continue (or leaving the app; it shows again on the next start). No design frame: built in the sign-in style.
package app.yeahbuddy.android.ui.auth

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbCheckboxRow
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.ConsentUiState
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun ConsentRoute(modifier: Modifier = Modifier, viewModel: ConsentViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ConsentScreen(
        state = state,
        actions = ConsentActions(
            onAgeChange = viewModel::onAgeConfirmedChange,
            onTermsChange = viewModel::onTermsAcceptedChange,
            onMarketingChange = viewModel::onMarketingOptInChange,
            onContinue = viewModel::accept,
        ),
        modifier = modifier,
    )
}

/** Everything the user can do on the screen. */
class ConsentActions(
    val onAgeChange: (Boolean) -> Unit,
    val onTermsChange: (Boolean) -> Unit,
    val onMarketingChange: (Boolean) -> Unit,
    val onContinue: () -> Unit,
)

@Composable
fun ConsentScreen(state: ConsentUiState, actions: ConsentActions, modifier: Modifier = Modifier) {
    AuthScaffold(
        title = null,
        onBack = null,
        modifier = modifier.testTag(TestIds.CONSENT_SCREEN),
        bottom = {
            YbButton(
                text = stringResource(R.string.consent_continue),
                onClick = actions.onContinue,
                enabled = state.canContinue,
                busy = state.busy,
                modifier = Modifier.testTag(TestIds.CONSENT_CONTINUE),
            )
        },
    ) {
        Text(
            stringResource(R.string.consent_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.consent_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = LocalSpacing.current.sm),
        )
        Column {
            YbCheckboxRow(
                checked = state.ageConfirmed,
                onCheckedChange = actions.onAgeChange,
                label = buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        append(stringResource(R.string.consent_age))
                    }
                },
                modifier = Modifier.testTag(TestIds.CONSENT_AGE_CHECK),
            )
            YbCheckboxRow(
                checked = state.termsAccepted,
                onCheckedChange = actions.onTermsChange,
                label = legalText(R.string.consent_terms, state.links),
                modifier = Modifier.testTag(TestIds.CONSENT_TERMS_CHECK),
            )
            YbCheckboxRow(
                checked = state.marketingOptIn,
                onCheckedChange = actions.onMarketingChange,
                label = AnnotatedString(stringResource(R.string.consent_marketing)),
                labelStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(TestIds.CONSENT_MARKETING_CHECK),
            )
        }
    }
}

private val noConsentActions = ConsentActions({}, {}, {}, {})

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ConsentPreview() = YeahBuddyTheme {
    ConsentScreen(ConsentUiState(ageConfirmed = true, links = PreviewAuth.links), noConsentActions)
}

@Preview(name = "Ready", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ConsentReadyPreview() = YeahBuddyTheme {
    ConsentScreen(ConsentUiState(ageConfirmed = true, termsAccepted = true), noConsentActions)
}
