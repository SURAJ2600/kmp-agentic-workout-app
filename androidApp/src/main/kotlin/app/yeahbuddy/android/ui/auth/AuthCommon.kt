// Pieces the save-progress sheet, Create account and Sign in share: the Apple/Google buttons, the "or with email"
// divider, the form message banner, the legal text with Terms/Privacy links (One last step) and the "switch
// account" dialog.
package app.yeahbuddy.android.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbBannerTone
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.auth.AuthMessage
import app.yeahbuddy.auth.FieldError
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.auth.PolicyLinks
import app.yeahbuddy.testing.TestIds

/** "Continue with Apple" (filled) over "Continue with Google" (tonal, outlined), as on every auth screen. */
@Composable
internal fun IdpButtons(
    enabled: Boolean,
    onProvider: (IdpProvider) -> Unit,
    appleTag: String,
    googleTag: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        YbButton(
            text = stringResource(R.string.auth_continue_apple),
            onClick = { onProvider(IdpProvider.APPLE) },
            enabled = enabled,
            minHeight = Sizes.buttonSecondary,
            modifier = Modifier.testTag(appleTag),
        )
        YbButton(
            text = stringResource(R.string.auth_continue_google),
            onClick = { onProvider(IdpProvider.GOOGLE) },
            enabled = enabled,
            style = YbButtonStyle.TONAL_OUTLINED,
            modifier = Modifier.testTag(googleTag),
        )
    }
}

/** A hairline, "or with email", a hairline. */
@Composable
internal fun OrWithEmailDivider(modifier: Modifier = Modifier) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.md),
    ) {
        val line = Modifier.weight(1f).height(YbTokens.Border.hairline).drawBehind {
            drawLine(outline, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height)
        }
        Box(line)
        Text(
            stringResource(R.string.auth_or_with_email),
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
        )
        Box(line)
    }
}

/** The form-level message (wrong password, no connection, …) as a banner, or nothing. */
@Composable
internal fun AuthMessageBanner(message: AuthMessage?, modifier: Modifier = Modifier) {
    message ?: return
    val bannerModifier = modifier.testTag(TestIds.AUTH_MESSAGE)
    when (message) {
        AuthMessage.USE_OTHER_SIGN_IN_METHOD -> YbBanner(
            text = stringResource(R.string.auth_message_use_other_method_body),
            lead = stringResource(R.string.auth_message_use_other_method_title),
            modifier = bannerModifier,
        )

        else -> YbBanner(text = stringResource(message.textRes()), tone = YbBannerTone.ERROR, modifier = bannerModifier)
    }
}

private fun AuthMessage.textRes(): Int = when (this) {
    AuthMessage.WRONG_EMAIL_OR_PASSWORD -> R.string.auth_message_wrong_email_or_password
    AuthMessage.USE_OTHER_SIGN_IN_METHOD -> R.string.auth_message_use_other_method_body
    AuthMessage.WEAK_PASSWORD -> R.string.auth_message_weak_password
    AuthMessage.NO_CONNECTION -> R.string.auth_message_no_connection
    AuthMessage.SIGN_IN_UNAVAILABLE -> R.string.auth_message_unavailable
    AuthMessage.SOMETHING_WENT_WRONG -> R.string.auth_message_something_wrong
}

/** The text under an email field for its error, or null. */
@Composable
internal fun emailErrorText(error: FieldError?): String? = when (error) {
    null -> null
    FieldError.REQUIRED -> stringResource(R.string.auth_error_email_required)
    else -> stringResource(R.string.auth_error_email_invalid)
}

@Composable
internal fun passwordErrorText(error: FieldError?): String? = when (error) {
    null -> null
    FieldError.REQUIRED -> stringResource(R.string.auth_error_password_required)
    else -> stringResource(R.string.auth_error_password_short)
}

/**
 * [template] has %1$s for "Terms" and %2$s for "Privacy Policy". With [links] those words become underlined links
 * to the documents; without (config not loaded yet) they are plain words.
 */
@Composable
internal fun legalText(template: Int, links: PolicyLinks?): AnnotatedString {
    val terms = stringResource(R.string.auth_terms)
    val privacy = stringResource(R.string.auth_privacy)
    val raw = stringResource(template, TERMS_MARK, PRIVACY_MARK)
    val linkStyle = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        var rest = raw
        while (rest.isNotEmpty()) {
            val next = listOf(TERMS_MARK, PRIVACY_MARK).mapNotNull { mark ->
                rest.indexOf(mark).takeIf { it >= 0 }?.let {
                    it to
                        mark
                }
            }
                .minByOrNull { it.first }
            if (next == null) {
                append(rest)
                break
            }
            val (index, mark) = next
            append(rest.substring(0, index))
            val (word, url) = if (mark == TERMS_MARK) terms to links?.terms else privacy to links?.privacy
            if (url != null) withLink(LinkAnnotation.Url(url, linkStyle)) { append(word) } else append(word)
            rest = rest.substring(index + mark.length)
        }
    }
}

// Placeholders that can't appear in real text, swapped for the link words above.
private const val TERMS_MARK = "\u0001T\u0001"
private const val PRIVACY_MARK = "\u0001P\u0001"

/**
 * "Switch to that account?" when the Google/Apple account already has its own user. M06: this phone's workouts can be
 * added to it next (the ownership sheet asks).
 */
@Composable
internal fun SwitchAccountDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.auth_switch_title)) },
        text = { Text(stringResource(R.string.auth_switch_body)) },
        confirmButton = {
            YbTextButton(onClick = onConfirm, modifier = Modifier.testTag(TestIds.AUTH_SWITCH_CONFIRM)) {
                Text(stringResource(R.string.auth_switch_confirm))
            }
        },
        dismissButton = {
            YbTextButton(onClick = onCancel, modifier = Modifier.testTag(TestIds.AUTH_SWITCH_CANCEL)) {
                Text(stringResource(R.string.auth_switch_cancel))
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

/** Auth forms stay at the design's form width on unfolded foldables and tablets. */
internal val AuthFormMaxWidth = YbTokens.Layout.MaxWidth.form
