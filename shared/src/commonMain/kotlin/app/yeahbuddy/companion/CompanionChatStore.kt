// State holder for the chat (s-chat / s-android-chat). One turn at a time: the user's message shows at once, the reply
// streams in word by word, plan cards appear under it, and every failure becomes a banner (M10 §4):
//   - 403 consent → flush the queued consent once and resend; still 403 → open the consent screen;
//   - the stream broke → "Reconnecting…" and poll GET /messages/{id} (1, 2, 4… s, up to 150 s); 404 → resend once;
//   - 409 turn_in_progress → "still answering on another device", polled the same way;
//   - paused / rate limited / offline / unavailable / failed → their banner; a failed message can be retried with the
//     same id (the server runs a failed turn again, and replays a finished one without a second model call).
// M11: memory cards become chips with Undo (MemoryChips); an injury or gear chip withdraws the waiting plan cards.
// Start on a plan card goes through the app-wide ActiveWorkoutStore (its own "Discard and start new?" dialog);
// CompanionCardStarts tells this store how it ended.
// M17: when the companion is reset (here or on another phone) the chat drops everything it shows, stops a running
// turn, and reads the (now empty) history again: the server's history replaces it, it is never merged in.
package app.yeahbuddy.companion

import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.model.companion.CardDto
import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.ChatLimits
import app.yeahbuddy.model.companion.ChatMessageDto
import app.yeahbuddy.model.companion.CompanionRules
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.ReportReason
import app.yeahbuddy.model.companion.SendMessageRequest
import app.yeahbuddy.model.companion.StreamErrorCode
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.sync.SyncNudge
import app.yeahbuddy.workout.CompanionPlan
import app.yeahbuddy.workout.CompanionStartResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.time.Clock

@Suppress("TooManyFunctions") // one intent per control on the chat screen; the turn's steps are private
class CompanionChatStore(
    private val repo: CompanionRepository,
    /** ActiveWorkoutStore.startCompanionPlan. */
    private val startPlan: (CompanionPlan) -> Unit,
    /** CompanionCardStarts.starts. */
    cardStarts: Flow<CardStart>,
    private val weights: PlanWeights,
    private val ids: IdGenerator,
    private val clock: Clock,
    /** Sends a consent the phone still queues (given offline); called once when the server answers 403 consent. */
    private val consentFlush: suspend () -> Unit = {},
    /** Opening the chat backs up unsynced workouts now, so the coach sees them (M10 §4). */
    sync: SyncNudge = SyncNudge.None,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
    /** M11: undoes a memory chip; null = no Undo. */
    memory: MemoryRepository? = null,
    /** App-wide: an undo sent just before the chat closed still reaches the server. */
    appScope: CoroutineScope = scope,
) {
    private val name: String get() = repo.cachedCompanion()?.name ?: CompanionText.DEFAULT_NAME

    private val _state = MutableStateFlow(ChatUiState(header = header()))
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private val _events = Channel<ChatEvent>(Channel.BUFFERED)
    val events: Flow<ChatEvent> = _events.receiveAsFlow()

    private val chips = MemoryChips(
        memory,
        appScope,
        scope,
        edit = { change -> update { it.copy(messages = change(it.messages)) } },
        notice = { _events.send(ChatEvent.MemoryNotice(it)) },
    )

    /** The plan cards seen in this chat, by id (Start needs the whole card). */
    private val cards = mutableMapOf<String, PlanCardDto>()
    private var nextCursor: String? = null
    private var loadingOlder = false

    /** The turn and history work of the chat shown now; a reset cancels it. */
    private var work = newWork()

    init {
        sync.requestSync(immediate = true)
        update { it }
        scope.launch { cardStarts.collect(::onCardStart) }
        scope.launch { repo.resets.drop(1).collect { restart() } }
        scope.launch(work) { loadFirstPage() }
    }

    fun onInput(s: String) = update { it.copy(input = s) }

    fun onSend() {
        val current = _state.value
        if (!current.canSend) return
        val text = current.input.trim()
        val id = ids.newId()
        update { it.copy(input = "", messages = it.messages + ChatItem.User(id, text, failed = false)) }
        runTurn(Turn(id, text))
    }

    /** A starter chip: sends its text. */
    fun onSuggestion(i: Int) {
        val text = _state.value.suggestions.getOrNull(i) ?: return
        onInput(text)
        onSend()
    }

    /** Sends a failed user message again, with the same id. */
    fun onRetry(messageId: String) {
        val current = _state.value
        val failed = current.messages.filterIsInstance<ChatItem.User>().firstOrNull { it.id == messageId && it.failed }
        if (current.sending || failed == null) return
        update { s ->
            s.copy(
                banner = null,
                messages = s.messages.filterNot { it.key == replyKey(messageId) }
                    .map { if (it is ChatItem.User && it.id == messageId) it.copy(failed = false) else it },
            )
        }
        runTurn(Turn(messageId, failed.text))
    }

    /** Start on a plan card: opens it like any workout (or asks to discard the open one first). */
    fun onStartPlan(cardId: String) {
        val card = cards[cardId] ?: return
        if (planStatus(cardId) != PlanCardStatus.PROPOSED) return // a double tap, or already started
        setPlanStatus(cardId, PlanCardStatus.STARTING)
        startPlan(card.toPlan())
    }

    /** Dismiss on a plan card: it disappears (and comes back if the server refuses). */
    fun onDismissPlan(cardId: String) {
        if (planStatus(cardId) != PlanCardStatus.PROPOSED) return
        val dismissed = cards.remove(cardId) ?: return
        update { s -> s.copy(messages = s.messages.filterNot { it.key == "card:$cardId" }) }
        scope.launch {
            val result = repo.dismissCard(cardId)
            val error = (result as? ApiResult.Failure)?.error as? AppError.Api
            if (result is ApiResult.Failure && error?.code != CompanionErrorCode.NOT_FOUND) {
                val started = error?.code == CompanionErrorCode.CONFLICT
                restoreCard(dismissed, if (started) PlanCardStatus.STARTED else PlanCardStatus.PROPOSED)
            }
        }
    }

    /** Undo on a memory chip (Q9): "Undone", or a notice when the server says it can't any more. */
    fun onUndoMemory(cardId: String) = chips.undo(cardId, _state.value.messages)

    /** "Send report": [reason] is one of ReportReason; the comment is trimmed to 500 characters. */
    fun onReport(messageId: String, reason: String, comment: String?) {
        if (reason !in ReportReason.ALL) return
        val note = comment?.trim()?.take(ReportReason.COMMENT_MAX)?.ifEmpty { null }
        scope.launch {
            if (repo.report(messageId, reason, note) is ApiResult.Ok) {
                mapAssistant(messageId) { it.copy(reported = true, canReport = false) }
                _events.send(ChatEvent.ReportSent(CompanionText.REPORT_THANKS))
            }
        }
    }

    /** Near the top of the list: the next older page, if any. */
    fun onLoadOlder() {
        val cursor = nextCursor ?: return
        if (loadingOlder) return
        loadingOlder = true
        scope.launch(work) {
            val page = repo.history(cursor)
            if (page is ApiResult.Ok) {
                nextCursor = page.value.nextCursor
                val older = itemsOf(page.value.items.reversed())
                update { it.copy(messages = older + it.messages) }
                loadWeights(older)
            }
            loadingOlder = false
        }
    }

    /** After "Edit companion" saved: the header (face, name, persona) and the texts with the name read it again. */
    fun refreshHeader() = update { it.copy(header = header()) }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    // ---- the turn ----

    private class Turn(val id: String, val text: String) {
        var consentRetried = false
        var resent = false
        var started = false

        /** The newest delta: a blocked reply ends with its notice, which replaces any partial text before it. */
        var lastDelta = ""
    }

    private fun runTurn(turn: Turn) {
        update { it.copy(sending = true, banner = null) }
        scope.launch(work) { stream(turn) }
    }

    /** The companion was reset: nothing of the old chat stays, and the first page is read from the server again. */
    private fun restart() {
        work.cancel()
        work = newWork()
        cards.clear()
        nextCursor = null
        loadingOlder = false
        update { ChatUiState(header = header()) }
        scope.launch(work) { loadFirstPage() }
    }

    private fun newWork() = SupervisorJob(scope.coroutineContext[Job])

    private suspend fun stream(turn: Turn) {
        repo.send(SendMessageRequest(id = turn.id, content = turn.text)).collect { event ->
            when (event) {
                is CompanionStreamEvent.Delta -> {
                    turn.lastDelta = event.text
                    appendReply(turn, event.text)
                }

                is CompanionStreamEvent.Card -> addAnyCard(turn, event.card)

                is CompanionStreamEvent.Credits -> Unit

                // M08
                is CompanionStreamEvent.Done -> {
                    val blocked = event.status == MessageStatus.BLOCKED
                    // The content filter streams partial words, then the notice: the server keeps the notice only.
                    finishReply(turn, event.messageId, blocked, text = turn.lastDelta.takeIf { blocked })
                }

                is CompanionStreamEvent.Error -> onTurnError(turn, event)
            }
        }
    }

    private suspend fun onTurnError(turn: Turn, error: CompanionStreamEvent.Error) {
        when (val failure = TurnFailure.of(error.code)) {
            TurnFailure.CONSENT -> if (!turn.consentRetried) {
                turn.consentRetried = true
                consentFlush()
                stream(turn)
            } else {
                failTurn(turn, banner = null)
                _events.send(ChatEvent.OpenConsent)
            }

            TurnFailure.RECONNECT -> recover(turn, ChatBannerKind.RECONNECTING)

            TurnFailure.OTHER_DEVICE -> recover(turn, ChatBannerKind.OTHER_DEVICE)

            else -> failTurn(turn, bannerOf(failure, turn, error))
        }
    }

    /**
     * Polls the message until its reply is final (1, 2, 4… s, at most 30 s apart, 150 s in all). 404 = the server
     * never got it: resend once. Offline meanwhile: keep trying.
     */
    private suspend fun recover(turn: Turn, kind: ChatBannerKind) {
        val text = if (kind == ChatBannerKind.RECONNECTING) CompanionText.RECONNECTING else CompanionText.OTHER_DEVICE
        setBanner(ChatBanner(kind, text))
        var waited = 0L
        var wait = FIRST_POLL_MS
        var outcome: Poll = Poll.Waiting
        while (outcome == Poll.Waiting && waited < RECOVER_MS) {
            delay(wait)
            waited += wait
            wait = (wait * 2).coerceAtMost(MAX_POLL_MS)
            outcome = poll(turn)
        }
        when (outcome) {
            Poll.Resend -> stream(turn)
            Poll.Waiting, Poll.Failed -> failTurn(turn, failedBanner(turn))
            Poll.Done -> Unit
        }
    }

    private enum class Poll { Waiting, Done, Failed, Resend }

    private suspend fun poll(turn: Turn): Poll = when (val result = repo.message(turn.id)) {
        is ApiResult.Ok -> {
            val reply = result.value.reply
            when {
                reply != null && reply.status in FINAL -> {
                    showReply(turn, reply)
                    finishReply(turn, reply.id, reply.status == MessageStatus.BLOCKED)
                    Poll.Done
                }

                MessageStatus.FAILED in setOf(reply?.status, result.value.message.status) -> Poll.Failed

                else -> Poll.Waiting.also { reply?.let { showReply(turn, it) } }
            }
        }

        is ApiResult.Failure -> {
            val notFound = (result.error as? AppError.Api)?.code == CompanionErrorCode.NOT_FOUND
            if (notFound && !turn.resent) Poll.Resend.also { turn.resent = true } else Poll.Waiting
        }
    }

    // ---- turn → items ----

    private fun appendReply(turn: Turn, text: String) {
        turn.started = true
        update { s ->
            val key = replyKey(turn.id)
            val existing = s.messages.firstOrNull { it.key == key } as? ChatItem.Assistant
            s.copy(
                messages = if (existing != null) {
                    s.messages.map { if (it.key == key) existing.copy(text = existing.text + text) else it }
                } else {
                    s.messages + assistant(key, text, streaming = true)
                },
            )
        }
    }

    /** A polled reply replaces whatever arrived so far (its content is the whole text). */
    private fun showReply(turn: Turn, reply: ChatMessageDto) {
        val key = replyKey(turn.id)
        update { s ->
            s.copy(messages = s.messages.filterNot { it.key == key } + assistant(key, reply.content, streaming = true))
        }
        turn.started = true
        reply.cards.forEach { addAnyCard(turn, it) }
    }

    private fun addAnyCard(turn: Turn, card: CardDto) = when (card) {
        is PlanCardDto -> addCard(turn, card)
        is MemoryCardDto -> addMemory(turn, card)
        is CardDto.Unknown -> Unit
    }

    private fun addMemory(turn: Turn, card: MemoryCardDto) {
        if (!turn.started) appendReply(turn, "")
        update { it.copy(messages = chips.add(it.messages, card)) }
    }

    private fun addCard(turn: Turn, card: PlanCardDto) {
        if (card.id in cards || card.status == CardStatus.DISMISSED) return
        if (!turn.started) appendReply(turn, "")
        cards[card.id] = card
        update { it.copy(messages = it.messages + ChatItem.Plan(planUi(card, statusOf(card), emptyMap()))) }
        loadWeights(card)
    }

    /** [text]: replaces what streamed so far (a blocked reply's notice); null = keep it. */
    private fun finishReply(turn: Turn, messageId: String, blocked: Boolean, text: String? = null) {
        if (!turn.started) appendReply(turn, "")
        update { s ->
            s.copy(
                sending = false,
                banner = null,
                messages = s.messages.map {
                    if (it is ChatItem.Assistant && it.id == replyKey(turn.id)) {
                        it.copy(
                            id = messageId,
                            text = text ?: it.text,
                            streaming = false,
                            blocked = blocked,
                            canReport = true,
                        )
                    } else {
                        it
                    }
                },
            )
        }
    }

    private fun failTurn(turn: Turn, banner: ChatBanner?) = update { s ->
        s.copy(
            sending = false,
            banner = banner,
            messages = s.messages.map {
                when {
                    it is ChatItem.User && it.id == turn.id -> it.copy(failed = true)
                    it is ChatItem.Assistant && it.id == replyKey(turn.id) -> it.copy(streaming = false)
                    else -> it
                }
            },
        )
    }

    private fun bannerOf(failure: TurnFailure, turn: Turn, error: CompanionStreamEvent.Error): ChatBanner? =
        when (failure) {
            TurnFailure.OFFLINE -> ChatBanner(ChatBannerKind.OFFLINE, CompanionText.offline(name))

            TurnFailure.PAUSED -> ChatBanner(ChatBannerKind.PAUSED, CompanionText.paused(name))

            TurnFailure.RATE_LIMITED ->
                ChatBanner(ChatBannerKind.RATE_LIMITED, CompanionText.rateLimited(secondsUntil(error)))

            TurnFailure.UNAVAILABLE -> ChatBanner(ChatBannerKind.UNAVAILABLE, CompanionText.UNAVAILABLE)

            else -> failedBanner(turn)
        }

    private fun failedBanner(turn: Turn) =
        ChatBanner(ChatBannerKind.FAILED, CompanionText.failed(name), CompanionText.RETRY, retryMessageId = turn.id)

    private fun secondsUntil(error: CompanionStreamEvent.Error): Long {
        val left = error.resetsAt?.let { it - clock.now() }?.inWholeMilliseconds ?: DEFAULT_WAIT_MS
        return ceil(left.coerceAtLeast(MIN_WAIT_MS) / MS_PER_S).toLong()
    }

    // ---- plan cards ----

    private suspend fun onCardStart(start: CardStart) {
        if (start.cardId !in cards) return
        when (start.result) {
            is CompanionStartResult.Started -> setPlanStatus(start.cardId, PlanCardStatus.STARTED)

            CompanionStartResult.AlreadyActive -> setPlanStatus(start.cardId, PlanCardStatus.PROPOSED)

            CompanionStartResult.NotFound -> {
                setPlanStatus(start.cardId, PlanCardStatus.PROPOSED)
                _events.send(ChatEvent.ExercisesMissing(CompanionText.NO_EXERCISES_HERE))
            }
        }
    }

    private fun planStatus(cardId: String): PlanCardStatus? = plan(cardId)?.status

    private fun plan(cardId: String): PlanCardUi? =
        _state.value.messages.firstNotNullOfOrNull { (it as? ChatItem.Plan)?.card?.takeIf { c -> c.cardId == cardId } }

    private fun setPlanStatus(cardId: String, status: PlanCardStatus) = mapPlan(cardId) { it.copy(status = status) }

    private fun mapPlan(cardId: String, change: (PlanCardUi) -> PlanCardUi) = update { s ->
        s.copy(
            messages = s.messages.map {
                if (it is ChatItem.Plan && it.card.cardId == cardId) it.copy(card = change(it.card)) else it
            },
        )
    }

    /** Puts a dismissed card back where it was not shown any more: at the end (rare: the server refused). */
    private fun restoreCard(card: PlanCardDto, status: PlanCardStatus) {
        cards[card.id] = card
        update { it.copy(messages = it.messages + ChatItem.Plan(planUi(card, status, emptyMap()))) }
        loadWeights(card)
    }

    private fun loadWeights(items: List<ChatItem>) =
        items.filterIsInstance<ChatItem.Plan>().forEach { cards[it.card.cardId]?.let(::loadWeights) }

    private fun loadWeights(card: PlanCardDto) = scope.launch {
        val known = card.exercises.associate { e ->
            e.exerciseId to weights.weightText(e.swap?.id ?: e.exerciseId, e.repMin..e.repMax) // what Start lifts
        }
        mapPlan(card.id) { planUi(card, it.status, known) }
    }

    // ---- history ----

    private suspend fun loadFirstPage() {
        when (val page = repo.history(null)) {
            is ApiResult.Ok -> {
                nextCursor = page.value.nextCursor
                val oldestFirst = page.value.items.reversed()
                // Reopened while the newest message is still being answered: poll it (its partial reply comes back
                // through recover) instead of showing a frozen bubble.
                val live = oldestFirst.lastOrNull { it.role == MessageRole.USER }
                    ?.takeIf { it.status == MessageStatus.STREAMING && !_state.value.sending }
                val items = itemsOf(oldestFirst.filterNot { live != null && it.replyToId == live.id })
                update {
                    it.copy(loading = false, sending = it.sending || live != null, messages = items + it.messages)
                }
                loadWeights(items)
                live?.let { recover(Turn(it.id, it.content), ChatBannerKind.RECONNECTING) }
            }

            is ApiResult.Failure -> update {
                val offline = ChatBanner(ChatBannerKind.OFFLINE, CompanionText.offline(name))
                it.copy(loading = false, banner = if (page.error == AppError.Offline) offline else it.banner)
            }
        }
    }

    /** Messages oldest first → list items (a reply's cards right under it). */
    private fun itemsOf(messages: List<ChatMessageDto>): List<ChatItem> = messages.flatMap { m ->
        when (m.role) {
            MessageRole.USER -> listOf(ChatItem.User(m.id, m.content, failed = m.status == MessageStatus.FAILED))

            else -> {
                val reply = assistant(m.id, m.content, streaming = false).copy(
                    blocked = m.status == MessageStatus.BLOCKED || m.role == MessageRole.SYSTEM_NOTICE,
                    canReport = m.role == MessageRole.ASSISTANT,
                )
                listOf(reply) + m.cards.mapNotNull { card ->
                    when (card) {
                        is PlanCardDto -> card.takeIf { it.status != CardStatus.DISMISSED }?.let {
                            cards[it.id] = it
                            ChatItem.Plan(planUi(it, statusOf(it), emptyMap()))
                        }

                        is MemoryCardDto -> chips.chip(card)

                        // with the server's undone / canUndo (Q9)

                        is CardDto.Unknown -> null
                    }
                }
            }
        }
    }

    // ---- state ----

    private fun header(): ChatHeader {
        val companion = repo.cachedCompanion()
        return ChatHeader(
            emoji = companion?.emoji ?: CompanionRules.ALLOWED_FACES.first(),
            name = name,
            personaName = repo.cachedPersonaName(),
        )
    }

    private fun setBanner(banner: ChatBanner?) = update { it.copy(banner = banner) }

    private fun mapAssistant(id: String, change: (ChatItem.Assistant) -> ChatItem.Assistant) = update { s ->
        s.copy(messages = s.messages.map { if (it is ChatItem.Assistant && it.id == id) change(it) else it })
    }

    /** Applies [change], then every derived field: Send, chips, counter, typing, texts. */
    private fun update(change: (ChatUiState) -> ChatUiState) = _state.update { old ->
        val s = change(old)
        val text = s.input.trim()
        // A card can arrive before any words: "thinking…" stays until the reply has text.
        val reply = s.messages.lastOrNull { it is ChatItem.User || it is ChatItem.Assistant } as? ChatItem.Assistant
        val lastIsReply = reply != null && reply.text.isNotEmpty()
        s.copy(
            canSend = text.isNotEmpty() && s.input.length <= ChatLimits.CONTENT_MAX && !s.sending &&
                s.banner?.kind != ChatBannerKind.UNAVAILABLE,
            typing = s.sending && !lastIsReply,
            suggestions = CompanionText.SUGGESTIONS.takeIf { s.messages.isEmpty() && !s.loading && !s.sending }
                ?: emptyList(),
            inputCounter = s.input.length.takeIf { it >= ChatRules.COUNTER_FROM }
                ?.let { CompanionText.inputCounter(it, ChatLimits.CONTENT_MAX) },
            inputPlaceholder = CompanionText.inputPlaceholder(name),
            typingText = CompanionText.typing(name),
            canLoadOlder = nextCursor != null,
        )
    }

    private companion object {
        const val FIRST_POLL_MS = 1_000L
        const val MAX_POLL_MS = 30_000L
        const val RECOVER_MS = 150_000L
        const val DEFAULT_WAIT_MS = 60_000L
        const val MIN_WAIT_MS = 1_000L
        const val MS_PER_S = 1_000.0
        val FINAL = setOf(MessageStatus.COMPLETE, MessageStatus.BLOCKED)

        fun replyKey(userMessageId: String) = "reply:$userMessageId"

        fun assistant(id: String, text: String, streaming: Boolean) =
            ChatItem.Assistant(id, text, streaming, blocked = false, reported = false, canReport = false)
    }
}

/** What a turn's error code means for the chat. */
internal enum class TurnFailure {
    CONSENT,
    RECONNECT,
    OTHER_DEVICE,
    PAUSED,
    RATE_LIMITED,
    OFFLINE,
    UNAVAILABLE,
    FAILED,
    ;

    companion object {
        private val UNAVAILABLE_CODES = setOf(
            StreamErrorCode.SUBSCRIPTION_REQUIRED,
            StreamErrorCode.CREDITS_EXHAUSTED,
            CompanionErrorCode.ACCOUNT_REQUIRED,
            CompanionErrorCode.NOT_FOUND,
        )

        fun of(code: String): TurnFailure = when (code) {
            CompanionErrorCode.CONSENT_REQUIRED -> CONSENT
            CompanionErrorCode.STREAM_LOST -> RECONNECT
            CompanionErrorCode.TURN_IN_PROGRESS -> OTHER_DEVICE
            StreamErrorCode.COMPANION_PAUSED -> PAUSED
            CompanionErrorCode.RATE_LIMITED -> RATE_LIMITED
            CompanionErrorCode.OFFLINE -> OFFLINE
            in UNAVAILABLE_CODES -> UNAVAILABLE
            else -> FAILED // model_unavailable, turn_timeout, internal, conflict, … (companion_required: a reset)
        }
    }
}

/** A plan card for the list: rows with the weight when known. */
internal fun planUi(card: PlanCardDto, status: PlanCardStatus, weights: Map<String, String?>) = PlanCardUi(
    cardId = card.id,
    title = card.title,
    summary = CompanionText.planSummary(card.exercises.size, card.estimatedMinutes),
    rows = card.exercises.map { e ->
        val weight = weights[e.exerciseId]
        val swap = e.swap
        PlanRowUi(
            exerciseId = e.exerciseId,
            name = swap?.name ?: e.name, // what Start lifts
            detail = CompanionText.planRow(e.sets, e.repMin, e.repMax, weight),
            weightText = weight,
            caution = e.caution?.takeIf { swap == null }?.let(CompanionText::caution), // kept rows only (Q2 = b)
            swapNote = swap?.let { CompanionText.swapNote(e.name, e.swapReason, e.cautionArea) },
        )
    },
    status = status,
)

internal fun statusOf(card: PlanCardDto) =
    if (card.status == CardStatus.STARTED) PlanCardStatus.STARTED else PlanCardStatus.PROPOSED
