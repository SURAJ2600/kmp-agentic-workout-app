// The Companion tab without a current health consent (M10 D3): "Your coach needs your OK" with "Review consent",
// which opens the existing s-consent screen plus the companion's extra line (D23: what goes to the AI provider).
// "I agree" changes the consent in ProfileRepository; the gate hears it and moves on by itself.
package app.yeahbuddy.android.ui.companion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.consent.HealthConsentRoute
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

/** [owner] keys the consent screen's ViewModel to this account, so its ticks never carry over to another one. */
@Composable
fun CompanionConsentGate(owner: String, onAnswer: () -> Unit, modifier: Modifier = Modifier) {
    var reviewing by rememberSaveable { mutableStateOf(false) }
    if (reviewing) {
        val close = {
            reviewing = false
            onAnswer()
        }
        BackHandler { reviewing = false }
        HealthConsentRoute(
            onBack = { reviewing = false },
            onAgree = close,
            onNotNow = close,
            notice = CompanionText.CONSENT_EXTRA,
            modifier = modifier,
            viewModel = koinViewModel(key = "companion-consent-$owner"),
        )
    } else {
        CompanionNotice(
            title = CompanionText.CONSENT_DECLINED_TITLE,
            body = CompanionText.CONSENT_DECLINED_BODY,
            action = CompanionText.CONSENT_REVIEW,
            onAction = { reviewing = true },
            modifier = modifier.testTag(TestIds.COMPANION_CONSENT_GATE),
            actionModifier = Modifier.testTag(TestIds.COMPANION_CONSENT_REVIEW),
        )
    }
}

/** A centred title, body and one button: the consent gate, the guest prompt, and paused / offline / unavailable. */
@Composable
fun CompanionNotice(
    title: String?,
    body: String,
    action: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionModifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.padding(horizontal = spacing.xl),
            verticalArrangement = Arrangement.spacedBy(spacing.md, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val width = Modifier.widthIn(max = YbTokens.Layout.MaxWidth.form)
            title?.let {
                Text(it, style = MaterialTheme.typography.headlineSmall, modifier = width.semantics { heading() })
            }
            Text(
                body,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = width,
            )
            action?.let {
                YbButton(text = it, onClick = onAction, modifier = width.padding(top = spacing.sm).then(actionModifier))
            }
        }
    }
}
