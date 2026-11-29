// The notification pre-prompt (s-notif-prompt), slim version: after the first finished workout (never at first
// launch) one screen shows what a rest-timer alert looks like on the lock screen before Android's own dialog asks,
// so a "no" is an informed one and the one-shot system prompt isn't wasted. Only rest-timer alerts for now
// (reminders and quiet hours are M14). "Turn on notifications" → the system POST_NOTIFICATIONS dialog (Android 13+);
// "Not now" or ✕ just closes. The rest alarm still sounds and vibrates without the permission.
package app.yeahbuddy.android.ui.workout

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.core.content.ContextCompat
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds

/**
 * True when asking makes sense: Android 13+ (older versions allow notifications without asking) and not allowed
 * yet. The shared store decides *when* (once, after the first workout); this decides *whether* on this phone.
 */
fun notificationPermissionNeeded(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
    PackageManager.PERMISSION_GRANTED

/** The pre-prompt wired to the system dialog. [onClose] runs after either answer. */
@Composable
fun NotificationPromptRoute(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onClose() }
    NotificationPromptScreen(
        onAllow = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                onClose()
            }
        },
        onNotNow = onClose,
        modifier = modifier,
    )
}

@Composable
fun NotificationPromptScreen(onAllow: () -> Unit, onNotNow: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Surface(
        modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag(TestIds.NOTIF_PROMPT),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val column = Modifier.widthIn(max = YbTokens.Layout.MaxWidth.form).fillMaxWidth()
            Row(column.padding(horizontal = spacing.xs), horizontalArrangement = Arrangement.End) {
                IconButton(onClick = onNotNow, modifier = Modifier.size(Sizes.touchMin)) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.notif_prompt_close))
                }
            }
            Column(
                column.weight(1f).padding(horizontal = spacing.xl),
                verticalArrangement = Arrangement.Center,
            ) { LockScreenExample() }
            PromptCopy(onAllow, onNotNow, column.padding(horizontal = spacing.xl, vertical = spacing.lg))
        }
    }
}

@Composable
private fun PromptCopy(onAllow: () -> Unit, onNotNow: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(modifier) {
        Text(
            stringResource(R.string.notif_prompt_title),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Row(
            Modifier.padding(top = spacing.md, bottom = spacing.xl3),
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_timer), contentDescription = null)
            Text(
                stringResource(R.string.notif_prompt_rest),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        YbButton(
            text = stringResource(R.string.notif_prompt_allow),
            onClick = onAllow,
            modifier = Modifier.testTag(TestIds.NOTIF_PROMPT_ALLOW),
        )
        YbTextButton(
            onClick = onNotNow,
            modifier = Modifier.fillMaxWidth().padding(top = spacing.sm).testTag(TestIds.NOTIF_PROMPT_NOT_NOW),
        ) { Text(stringResource(R.string.notif_prompt_not_now), style = MaterialTheme.typography.labelLarge) }
        Text(
            stringResource(R.string.notif_prompt_next),
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
            modifier = Modifier.fillMaxWidth().padding(top = spacing.sm),
            textAlign = TextAlign.Center,
        )
    }
}

/** What the alert will look like: the app's name, "now", and a real rest-done line. Decorative for TalkBack. */
@Composable
private fun LockScreenExample() {
    val spacing = LocalSpacing.current
    val strong = SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    val app = stringResource(R.string.app_name)
    val now = stringResource(R.string.notif_prompt_now)
    val example = stringResource(R.string.notif_prompt_example)
    Surface(shape = RoundedCornerShape(YbTokens.Radius.md), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(spacing.md), horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
            Box(
                Modifier.size(Sizes.pictogram).background(MaterialTheme.colorScheme.surfaceContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ic_timer), contentDescription = null, Modifier.size(Sizes.iconSmall)) }
            Text(
                buildAnnotatedString {
                    withStyle(strong) { append(app) }
                    append("  ")
                    withStyle(SpanStyle(color = YbColors.textTertiary)) { append(now) }
                    append("\n")
                    append(example)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun NotificationPromptPreview() = YeahBuddyTheme { NotificationPromptScreen(onAllow = {}, onNotNow = {}) }
