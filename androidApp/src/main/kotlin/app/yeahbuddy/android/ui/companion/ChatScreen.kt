// The companion chat (s-chat / s-android-chat): a header with the coach's face, name and persona (menu: Edit
// companion), one banner when something is wrong (paused, offline, rate limited, failed + Retry…), the messages
// (the reply streams in; "Bolt is thinking…" until its first words; plan cards and M11 memory chips under the reply),
// the starter chips on an empty chat, and the input with a counter from 1,800 characters. Everything shown is
// decided by CompanionChatStore.
package app.yeahbuddy.android.ui.companion

import android.content.res.Configuration
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbBannerTone
import app.yeahbuddy.android.ui.components.YbChip
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.companion.ChatBanner
import app.yeahbuddy.companion.ChatBannerKind
import app.yeahbuddy.companion.ChatEvent
import app.yeahbuddy.companion.ChatItem
import app.yeahbuddy.companion.ChatUiState
import app.yeahbuddy.testing.TestIds
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import org.koin.compose.viewmodel.koinViewModel

/** [onOpenConsent]: the server wants the health consent again (the tab's gate shows it). */
@Composable
fun ChatRoute(
    onEditCompanion: () -> Unit,
    onOpenConsent: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CompanionChatViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openConsent by rememberUpdatedState(onOpenConsent)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ChatEvent.ReportSent -> Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                is ChatEvent.ExercisesMissing -> Toast.makeText(context, event.message, Toast.LENGTH_LONG).show()
                is ChatEvent.MemoryNotice -> Toast.makeText(context, event.message, Toast.LENGTH_LONG).show()
                ChatEvent.OpenConsent -> openConsent()
            }
        }
    }
    ChatScreen(state, viewModel.actions.copy(onEditCompanion = onEditCompanion), modifier)
}

@Composable
fun ChatScreen(state: ChatUiState, actions: ChatActions, modifier: Modifier = Modifier) {
    var reporting by rememberSaveable { mutableStateOf<String?>(null) }
    Surface(modifier.fillMaxSize().testTag(TestIds.CHAT_SCREEN), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .keyboardPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ChatHeaderBar(state.header, onEditCompanion = actions.onEditCompanion)
            val column = Modifier.widthIn(max = YbTokens.Layout.MaxWidth.reading).fillMaxWidth()
            state.banner?.let {
                ChatBannerRow(it, actions.onRetry, column.padding(horizontal = LocalSpacing.current.xl))
            }
            Box(column.weight(1f)) {
                if (state.loading) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else {
                    MessageList(state, actions, onReport = { reporting = it })
                }
            }
            if (state.suggestions.isNotEmpty()) SuggestionChips(state.suggestions, actions.onSuggestion, column)
            ChatInput(state, actions, column)
        }
    }
    reporting?.let { id ->
        ReportSheet(onSend = { reason, comment -> actions.onReport(id, reason, comment) }, onDismiss = {
            reporting =
                null
        })
    }
}

@Composable
private fun ChatBannerRow(banner: ChatBanner, onRetry: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(top = LocalSpacing.current.sm), horizontalAlignment = Alignment.End) {
        YbBanner(text = banner.text, tone = banner.kind.tone(), modifier = Modifier.testTag(TestIds.CHAT_BANNER))
        val retryId = banner.retryMessageId
        if (banner.actionLabel != null && retryId != null) {
            YbTextButton(onClick = { onRetry(retryId) }, modifier = Modifier.testTag(TestIds.CHAT_RETRY)) {
                Text(banner.actionLabel.orEmpty(), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private fun ChatBannerKind.tone() = when (this) {
    ChatBannerKind.RECONNECTING, ChatBannerKind.OTHER_DEVICE -> YbBannerTone.INFO
    ChatBannerKind.FAILED -> YbBannerTone.ERROR
    else -> YbBannerTone.WARNING
}

@Composable
private fun MessageList(state: ChatUiState, actions: ChatActions, onReport: (String) -> Unit) {
    val list = rememberLazyListState()
    FollowNewest(list, state)
    LoadOlderAtTop(list, state.canLoadOlder, actions.onLoadOlder)
    val spacing = LocalSpacing.current
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(horizontal = spacing.xl, vertical = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(state.messages, key = { it.key }, contentType = { it::class }) { item ->
            ChatItemRow(item, state, actions, onReport)
        }
        if (state.typing) {
            item(key = "typing") {
                Text(
                    state.typingText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(TestIds.CHAT_TYPING),
                )
            }
        }
    }
}

@Composable
private fun ChatItemRow(item: ChatItem, state: ChatUiState, actions: ChatActions, onReport: (String) -> Unit) {
    when (item) {
        is ChatItem.User -> UserMessageRow(item, onRetry = { actions.onRetry(item.id) })

        // A card can come before the reply's first words: nothing to show yet ("thinking…" is).
        is ChatItem.Assistant -> if (item.text.isNotEmpty()) {
            val report = if (item.canReport && !item.reported) ({ onReport(item.id) }) else null
            AssistantMessageRow(item, state.header, onReport = report)
        }

        is ChatItem.Plan -> PlanCard(
            item.card,
            onStart = { actions.onStartPlan(item.card.cardId) },
            onDismiss = { actions.onDismissPlan(item.card.cardId) },
        )

        is ChatItem.Memory -> MemoryChip(item.chip, onUndo = { actions.onUndoMemory(item.chip.cardId) })
    }
}

/** Keeps the newest message in view while the reply grows (unless the user scrolled up to read). */
@Composable
private fun FollowNewest(list: LazyListState, state: ChatUiState) {
    val last = state.messages.lastOrNull()
    val growing = (last as? ChatItem.Assistant)?.text?.length ?: 0
    val count = state.messages.size + if (state.typing) 1 else 0
    LaunchedEffect(count, growing) {
        if (count > 0 && (!list.canScrollForward || growing == 0)) list.animateScrollToItem(count - 1)
    }
}

@Composable
private fun LoadOlderAtTop(list: LazyListState, canLoadOlder: Boolean, onLoadOlder: () -> Unit) {
    val load by rememberUpdatedState(onLoadOlder)
    val can by rememberUpdatedState(canLoadOlder)
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex == 0 && list.layoutInfo.totalItemsCount > 0 }
            .distinctUntilChanged()
            .filter { it && can }
            .collect { load() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionChips(suggestions: List<String>, onSuggestion: (Int) -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    FlowRow(
        modifier.padding(horizontal = spacing.xl, vertical = spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        suggestions.forEachIndexed { i, text ->
            YbChip(text = text, onClick = { onSuggestion(i) }, modifier = Modifier.testTag(TestIds.chatSuggestion(i)))
        }
    }
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ChatScreenPreview() = YeahBuddyTheme { ChatScreen(ChatPreviewData.conversation, ChatActions()) }

@Preview(name = "Empty, dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ChatEmptyPreview() = YeahBuddyTheme { ChatScreen(ChatPreviewData.empty, ChatActions()) }

@Preview(name = "Paused, dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ChatPausedPreview() = YeahBuddyTheme { ChatScreen(ChatPreviewData.paused, ChatActions()) }
