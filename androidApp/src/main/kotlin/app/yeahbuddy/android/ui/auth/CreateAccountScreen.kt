// Create account (s-create-account): link Google, Apple or email + password to the guest (same UID). The consents
// (16+, Terms + Privacy, marketing) come after, on the "One last step" screen.
package app.yeahbuddy.android.ui.auth

import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.AuthUiState
import app.yeahbuddy.auth.FieldError
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.auth.PolicyLinks
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun CreateAccountRoute(
    onBack: () -> Unit,
    onDone: () -> Unit,
    onGoToSignIn: (email: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AuthViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    AuthNavigationEffect(state.navigation, viewModel::navigationHandled, onDone, onGoToSignIn)
    CreateAccountScreen(
        state = state,
        actions = CreateAccountActions(
            onBack = onBack,
            onProvider = viewModel::continueWith,
            onEmailChange = viewModel::onEmailChange,
            onPasswordChange = viewModel::onPasswordChange,
            onCreate = viewModel::createAccount,
        ),
        modifier = modifier,
    )
    if (state.switchAccountPrompt != null) SwitchAccountDialog(viewModel::confirmSwitch, viewModel::cancelSwitch)
}

/** Everything the user can do on the screen (one object keeps the Screen's parameter list readable). */
class CreateAccountActions(
    val onBack: () -> Unit,
    val onProvider: (IdpProvider) -> Unit,
    val onEmailChange: (String) -> Unit,
    val onPasswordChange: (String) -> Unit,
    val onCreate: () -> Unit,
)

@Composable
fun CreateAccountScreen(state: AuthUiState, actions: CreateAccountActions, modifier: Modifier = Modifier) {
    AuthScaffold(
        title = stringResource(R.string.create_account_title),
        onBack = actions.onBack,
        modifier = modifier,
        bottom = {
            YbButton(
                text = stringResource(R.string.create_account_button),
                onClick = actions.onCreate,
                enabled = state.canCreateAccount,
                busy = state.busy,
                modifier = Modifier.testTag(TestIds.AUTH_CREATE_ACCOUNT),
            )
            Text(
                stringResource(R.string.create_account_footer),
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
    ) {
        IdpButtons(!state.busy, actions.onProvider, TestIds.AUTH_APPLE, TestIds.AUTH_GOOGLE)
        OrWithEmailDivider()
        EmailField(state, actions.onEmailChange)
        PasswordField(
            value = state.password,
            onValueChange = actions.onPasswordChange,
            error = state.passwordError,
            help = stringResource(R.string.create_account_password_help),
            imeAction = ImeAction.Done,
            onImeAction = actions.onCreate,
        )
        AuthMessageBanner(state.message)
    }
}

@Composable
internal fun EmailField(state: AuthUiState, onEmailChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val error = emailErrorText(state.emailError)
    YbTextField(
        value = state.email,
        onValueChange = onEmailChange,
        label = stringResource(R.string.auth_email),
        modifier = modifier,
        inputModifier = Modifier.testTag(TestIds.AUTH_EMAIL),
        help = error,
        isError = error != null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
    )
}

@Composable
internal fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    error: FieldError?,
    imeAction: ImeAction,
    onImeAction: () -> Unit,
    modifier: Modifier = Modifier,
    help: String? = null,
    placeholder: String? = null,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val errorText = passwordErrorText(error)
    YbTextField(
        value = value,
        onValueChange = onValueChange,
        label = stringResource(R.string.auth_password),
        modifier = modifier,
        inputModifier = Modifier.testTag(TestIds.AUTH_PASSWORD),
        placeholder = placeholder,
        help = errorText ?: help,
        isError = errorText != null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        keyboardActions = KeyboardActions(onDone = { onImeAction() }),
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    painterResource(if (visible) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    contentDescription = stringResource(
                        if (visible) R.string.auth_hide_password else R.string.auth_show_password,
                    ),
                )
            }
        },
    )
}

internal object PreviewAuth {
    val links = PolicyLinks("https://example.test/terms", "https://example.test/privacy")
    val noActions = CreateAccountActions({}, {}, {}, {}, {})
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CreateAccountPreview() = YeahBuddyTheme {
    CreateAccountScreen(
        state = AuthUiState(
            email = "sam.lee@mail.com",
            password = "secret-pass",
        ),
        actions = PreviewAuth.noActions,
    )
}

@Preview(name = "Errors", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CreateAccountErrorsPreview() = YeahBuddyTheme {
    CreateAccountScreen(
        state = AuthUiState(
            email = "sam",
            password = "short",
            emailError = FieldError.INVALID_EMAIL,
            passwordError = FieldError.PASSWORD_TOO_SHORT,
        ),
        actions = PreviewAuth.noActions,
    )
}
