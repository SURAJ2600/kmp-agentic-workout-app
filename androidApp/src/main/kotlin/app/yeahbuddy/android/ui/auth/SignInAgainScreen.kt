// "Please sign in again": the account's session ended (disabled, deleted or signed out everywhere) and a fresh token
// didn't help; the phone's data was already cleared, like a sign-out. An account can sign in again (email filled
// in) or start over as someone new; a guest can't be restored, so it can only start over. No back button.
// M06: the ownership sheet's "Sign in as a@x.com" opens it too ([toBackUp]): the title then says why.
package app.yeahbuddy.android.ui.auth

import android.content.res.Configuration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.testing.TestIds

@Composable
fun SignInAgainScreen(
    session: SessionState.NeedsSignIn,
    onSignIn: (email: String) -> Unit,
    onStartOver: () -> Unit,
    modifier: Modifier = Modifier,
    toBackUp: Boolean = false,
) {
    AuthScaffold(
        title = null,
        onBack = null,
        modifier = modifier.testTag(TestIds.SIGN_IN_AGAIN_SCREEN),
        bottom = {
            if (!session.isGuest) {
                YbButton(
                    text = stringResource(R.string.sign_in_again_sign_in),
                    onClick = { onSignIn(session.email.orEmpty()) },
                    modifier = Modifier.testTag(TestIds.SIGN_IN_AGAIN_SIGN_IN),
                )
            }
            YbButton(
                text = stringResource(R.string.sign_in_again_start_over),
                onClick = onStartOver,
                style = if (session.isGuest) YbButtonStyle.FILLED else YbButtonStyle.TONAL,
                modifier = Modifier.testTag(TestIds.SIGN_IN_AGAIN_START_OVER),
            )
        },
    ) {
        Text(
            if (toBackUp && session.email != null) {
                stringResource(R.string.sign_in_again_title_backup, session.email.orEmpty())
            } else {
                stringResource(R.string.sign_in_again_title)
            },
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        YbBanner(
            text = when {
                session.isGuest -> stringResource(R.string.sign_in_again_message_guest)
                session.email != null -> stringResource(R.string.sign_in_again_message_email, session.email.orEmpty())
                else -> stringResource(R.string.sign_in_again_message)
            },
        )
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignInAgainPreview() = YeahBuddyTheme {
    SignInAgainScreen(SessionState.NeedsSignIn("sam.lee@mail.com", AuthProvider.PASSWORD), {}, {})
}

@Preview(name = "Guest", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignInAgainGuestPreview() = YeahBuddyTheme {
    SignInAgainScreen(SessionState.NeedsSignIn(email = null, provider = AuthProvider.ANONYMOUS), {}, {})
}
