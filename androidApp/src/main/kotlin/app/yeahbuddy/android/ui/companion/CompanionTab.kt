// The Companion tab (M10): CompanionGateStore decides what it shows — the save-progress prompt for a guest, the
// health consent, the setup screen, a paused / offline / not-available notice, or the chat. "Edit companion" from
// the chat menu reopens setup over the chat (D15). The ViewModels are keyed by the account ([owner]), so another
// account signing in on this phone never sees the last one's chat. M17: the setup form is also keyed by the reset
// count, so setup after "Reset companion" starts empty instead of showing the first setup's name.
package app.yeahbuddy.android.ui.companion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.companion.CompanionGate
import app.yeahbuddy.companion.CompanionRepository
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.testing.TestIds
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun CompanionTab(
    owner: String,
    onSaveProgress: () -> Unit,
    modifier: Modifier = Modifier,
    companions: CompanionRepository = koinInject(),
) {
    val gateViewModel: CompanionGateViewModel = koinViewModel(key = "companion-gate-$owner")
    val resets by companions.resets.collectAsStateWithLifecycle()
    val gate by gateViewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(gateViewModel) { gateViewModel.refresh() } // back on the tab: the server may have changed
    Box(modifier.fillMaxSize().testTag(TestIds.COMPANION_SCREEN)) {
        when (val g = gate) {
            CompanionGate.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))

            CompanionGate.Guest -> CompanionNotice(
                title = stringResource(R.string.save_progress_title),
                body = stringResource(R.string.save_progress_body),
                action = stringResource(R.string.account_save_progress),
                onAction = onSaveProgress,
            )

            CompanionGate.NeedsConsent -> CompanionConsentGate(owner, onAnswer = gateViewModel::refresh)

            CompanionGate.NeedsSetup -> CompanionSetupRoute(
                onSave = gateViewModel::refresh,
                onBack = null,
                viewModel = koinViewModel(key = "companion-setup-$owner-$resets"), // a fresh form after each reset
            )

            CompanionGate.Ready -> ReadyCompanion(owner, onOpenConsent = gateViewModel::refresh)

            is CompanionGate.Paused -> CompanionNotice(null, g.text, CompanionText.RETRY, gateViewModel::refresh)

            is CompanionGate.Unavailable -> CompanionNotice(null, g.text, null, {})

            is CompanionGate.Offline -> CompanionNotice(null, g.text, CompanionText.RETRY, gateViewModel::refresh)
        }
    }
}

/** The chat, or "Edit companion" over it (a fresh form each time; a save refreshes the chat's header). */
@Composable
private fun ReadyCompanion(owner: String, onOpenConsent: () -> Unit) {
    val chat: CompanionChatViewModel = koinViewModel(key = "companion-chat-$owner")
    var editing by rememberSaveable { mutableStateOf(false) }
    var edits by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(chat) { chat.refreshHeader() } // back on the tab: Profile › Coach may have changed the coach
    if (editing) {
        BackHandler { editing = false }
        CompanionSetupRoute(
            onSave = {
                editing = false
                edits++
                chat.refreshHeader()
            },
            onBack = { editing = false },
            viewModel = koinViewModel(key = "companion-edit-$owner-$edits"),
        )
    } else {
        ChatRoute(onEditCompanion = { editing = true }, onOpenConsent = onOpenConsent, viewModel = chat)
    }
}
