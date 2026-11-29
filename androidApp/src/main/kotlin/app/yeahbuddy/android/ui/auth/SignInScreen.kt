// Sign in (s-sign-in): "I already have an account" lands here. Google/Apple or email + password. A wrong password
// shows one generic hint (decision 2); the "you signed up with …" banner only when the SDK says so.
// "Forgot password?" is hidden until password-reset email exists (M15, decision 3).
package app.yeahbuddy.android.ui.auth

import android.content.res.Configuration
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.AuthMessage
import app.yeahbuddy.auth.AuthUiState
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

/** [initialEmail] pre-fills the email (Create account found the email already has an account). */
@Composable
fun SignInRoute(
    initialEmail: String,
    onBack: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AuthViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(initialEmail) {
        if (initialEmail.isNotBlank() && viewModel.state.value.email.isBlank()) viewModel.onEmailChange(initialEmail)
    }
    AuthNavigationEffect(state.navigation, viewModel::navigationHandled, onDone)
    SignInScreen(
        state = state,
        onBack = onBack,
        onProvider = viewModel::signInWith,
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onSignIn = viewModel::signInWithEmail,
        modifier = modifier,
    )
    if (state.switchAccountPrompt != null) SwitchAccountDialog(viewModel::confirmSwitch, viewModel::cancelSwitch)
}

@Composable
fun SignInScreen(
    state: AuthUiState,
    onBack: () -> Unit,
    onProvider: (IdpProvider) -> Unit,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AuthScaffold(
        title = stringResource(R.string.sign_in_title),
        onBack = onBack,
        modifier = modifier,
        bottom = {
            YbButton(
                text = stringResource(R.string.sign_in_button),
                onClick = onSignIn,
                enabled = !state.busy,
                busy = state.busy,
                modifier = Modifier.testTag(TestIds.AUTH_SIGN_IN),
            )
        },
    ) {
        Text(
            stringResource(R.string.sign_in_heading),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.sign_in_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = LocalSpacing.current.sm),
        )
        IdpButtons(!state.busy, onProvider, TestIds.AUTH_APPLE, TestIds.AUTH_GOOGLE)
        OrWithEmailDivider()
        EmailField(state, onEmailChange)
        AuthMessageBanner(state.message)
        PasswordField(
            value = state.password,
            onValueChange = onPasswordChange,
            error = state.passwordError,
            placeholder = stringResource(R.string.auth_password),
            imeAction = ImeAction.Done,
            onImeAction = onSignIn,
        )
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignInPreview() = YeahBuddyTheme {
    SignInScreen(
        state = AuthUiState(email = "sam.lee@mail.com", message = AuthMessage.USE_OTHER_SIGN_IN_METHOD),
        onBack = {},
        onProvider = {},
        onEmailChange = {},
        onPasswordChange = {},
        onSignIn = {},
    )
}

@Preview(name = "Wrong password", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignInWrongPasswordPreview() = YeahBuddyTheme {
    SignInScreen(
        state = AuthUiState(
            email = "sam.lee@mail.com",
            password = "nope",
            message = AuthMessage.WRONG_EMAIL_OR_PASSWORD,
        ),
        onBack = {},
        onProvider = {},
        onEmailChange = {},
        onPasswordChange = {},
        onSignIn = {},
    )
}
