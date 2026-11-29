// "Save your progress" (s-save-progress): a bottom sheet offering Apple, Google or email to turn the guest into an
// account (same UID). Opens from Profile › Account and when a guest taps the Companion tab. "Not now" closes it.
package app.yeahbuddy.android.ui.auth

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.AuthUiState
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveProgressRoute(
    onDismiss: () -> Unit,
    onContinueWithEmail: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AuthViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AuthNavigationEffect(state.navigation, viewModel::navigationHandled, onDone = onDismiss)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // The sheet is its own window: Maestro needs the test-tag switch here too.
        modifier = modifier.semantics { testTagsAsResourceId = true },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        scrimColor = YbColors.scrim,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        SaveProgressContent(
            state = state,
            onProvider = viewModel::continueWith,
            onContinueWithEmail = onContinueWithEmail,
            onNotNow = onDismiss,
        )
    }
    if (state.switchAccountPrompt != null) SwitchAccountDialog(viewModel::confirmSwitch, viewModel::cancelSwitch)
}

/** The sheet's content, without the sheet (previews and tests). */
@Composable
fun SaveProgressContent(
    state: AuthUiState,
    onProvider: (IdpProvider) -> Unit,
    onContinueWithEmail: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(
        modifier.fillMaxWidth().padding(
            horizontal = spacing.xl,
        ).padding(bottom = spacing.lg).testTag(TestIds.SAVE_PROGRESS_SHEET),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            stringResource(R.string.save_progress_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.save_progress_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = spacing.md),
        )
        AuthMessageBanner(state.message)
        IdpButtons(!state.busy, onProvider, TestIds.SAVE_PROGRESS_APPLE, TestIds.SAVE_PROGRESS_GOOGLE)
        YbButton(
            text = stringResource(R.string.auth_continue_email),
            onClick = onContinueWithEmail,
            enabled = !state.busy,
            style = YbButtonStyle.TONAL,
            icon = R.drawable.ic_mail,
            modifier = Modifier.testTag(TestIds.SAVE_PROGRESS_EMAIL),
        )
        YbTextButton(onClick = onNotNow, modifier = Modifier.fillMaxWidth().testTag(TestIds.SAVE_PROGRESS_NOT_NOW)) {
            Text(stringResource(R.string.save_progress_not_now), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SaveProgressPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        SaveProgressContent(AuthUiState(), onProvider = {}, onContinueWithEmail = {}, onNotNow = {})
    }
}
