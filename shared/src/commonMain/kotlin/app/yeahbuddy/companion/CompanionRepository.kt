// The companion's trip to the server (M10): the user's coach (name, face, persona, tone), the chat history, and the
// streamed reply to each message. Like an Android Repository over Retrofit, with one twist: send() returns a Flow of
// stream events and never throws; every failure becomes a CompanionStreamEvent.Error the chat store can act on.
// The companion is also kept in Settings (per user) so the chat header shows offline. Message text is never stored.
// M17: [resets] ticks when the companion is gone (reset here, or found missing after a reset on another phone: a 404
// on the companion, a 409 companion_required on a send), so the gate and an open chat drop what they show and read the
// server again.
package app.yeahbuddy.companion

import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.core.UuidV7IdGenerator
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CardConfirmRequest
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.MessageWithReply
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.model.companion.ReportRequest
import app.yeahbuddy.model.companion.ResetCompanionRequest
import app.yeahbuddy.model.companion.SendMessageRequest
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * Error codes the chat acts on: the server's (§4 and the `error` event) plus three this app adds for a stream that
 * never reached the server ([OFFLINE]), broke after it started ([STREAM_LOST]) or answered something unreadable.
 */
object CompanionErrorCode {
    const val OFFLINE = "offline"
    const val STREAM_LOST = "stream_lost"
    const val UNEXPECTED = "unexpected"

    const val CONSENT_REQUIRED = AppError.Api.CONSENT_REQUIRED
    const val ACCOUNT_REQUIRED = "account_required"
    const val COMPANION_REQUIRED = "companion_required"
    const val TURN_IN_PROGRESS = "turn_in_progress"
    const val CONFLICT = "conflict"
    const val RATE_LIMITED = "rate_limited"
    const val NOT_FOUND = "not_found"
}

/** What Settings keeps for the offline header: whose companion it is, and its persona's name. */
@Serializable
internal data class CachedCompanion(val owner: String, val companion: CompanionDto, val personaName: String? = null)

@Suppress("TooManyFunctions") // one function per endpoint the companion screens use
class CompanionRepository(
    private val api: ApiClient,
    private val settings: Settings,
    /** The signed-in user's uid (null = nobody, or a local guest): the cache belongs to it. */
    private val uid: () -> String?,
    private val clock: Clock,
    /** Idempotency keys for the reset. */
    private val ids: IdGenerator = UuidV7IdGenerator,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _resets = MutableStateFlow(0)

    /** Counts the times the companion went away while the app ran (only changes matter, not the number). */
    val resets: StateFlow<Int> = _resets.asStateFlow()

    /** Personas rarely change: read once per run, so setup and the header don't ask again. */
    private var personaCache: List<PersonaPresetDto>? = null

    /** Also fills in the cached companion's persona name (a fresh install caches the companion before the list). */
    suspend fun personas(): ApiResult<List<PersonaPresetDto>> = personaCache?.let { ApiResult.Ok(it) }
        ?: api.getPersonas().also {
            if (it is ApiResult.Ok) {
                personaCache = it.value
                cachedCompanion()?.let(::remember)
            }
        }

    /** The user's coach; Ok(null) = none yet (404). Kept in Settings, see [cachedCompanion]. */
    suspend fun companion(): ApiResult<CompanionDto?> = when (val result = api.getCompanion()) {
        is ApiResult.Ok -> ApiResult.Ok(result.value.also(::remember))

        is ApiResult.Failure -> if (result.error.isNotFound()) {
            if (cached() != null) gone() else forget() // gone = reset on another phone while this one showed it
            ApiResult.Ok(null)
        } else {
            result
        }
    }

    suspend fun saveCompanion(c: CompanionDto): ApiResult<CompanionDto> =
        api.putCompanion(c).also { if (it is ApiResult.Ok) remember(it.value) }

    /**
     * "Reset companion" (M17): the name, style, chat and cards go on the server ([deleteMemory]: every memory too).
     * On success the cached companion is forgotten and [resets] ticks.
     */
    suspend fun reset(deleteMemory: Boolean): ApiResult<Unit> =
        api.resetCompanion(ResetCompanionRequest(deleteMemory), ids.newId()).also { if (it is ApiResult.Ok) gone() }

    /** The last companion the server gave this user (null for anyone else): the chat header offline. */
    fun cachedCompanion(): CompanionDto? = cached()?.companion

    /** Its persona's name, when the personas were read since it was cached. */
    fun cachedPersonaName(): String? = cached()?.personaName

    /**
     * The reply to [request], event by event. Always ends with exactly one Done or Error: an error status before the
     * stream is an Error with the server's code (and `resetsAt` = now + Retry-After), no connection is
     * [CompanionErrorCode.OFFLINE], a stream the server accepted that then broke or ended early is
     * [CompanionErrorCode.STREAM_LOST] (the turn may still finish there: poll [message]). A 409 `companion_required`
     * (reset on another phone) also ticks [resets].
     */
    fun send(request: SendMessageRequest): Flow<CompanionStreamEvent> = channelFlow {
        var started = false
        var ended = false
        val result = api.streamCompanionMessage(request, onOpen = { started = true }) { event ->
            if (!ended) {
                ended = event is CompanionStreamEvent.Done || event is CompanionStreamEvent.Error
                send(event)
            }
        }
        if (!ended) {
            val failure = (result as? ApiResult.Failure)?.error
            send(failure?.let { errorEvent(it, started) } ?: streamLost())
            if ((failure as? AppError.Api)?.code == CompanionErrorCode.COMPANION_REQUIRED) gone()
        }
    }

    suspend fun message(id: String): ApiResult<MessageWithReply> = api.getCompanionMessage(id)

    /** A page of messages, newest first; [cursor] = the previous page's `nextCursor` (null = the newest page). */
    suspend fun history(cursor: String?): ApiResult<MessagePage> = api.getCompanionMessages(cursor, ChatRules.PAGE_SIZE)

    suspend fun report(id: String, reason: String, comment: String?): ApiResult<Unit> =
        api.reportCompanionMessage(id, ReportRequest(reason, comment))

    suspend fun confirmCard(cardId: String, workoutId: String): ApiResult<Unit> =
        api.confirmCompanionCard(cardId, CardConfirmRequest(workoutId))

    suspend fun dismissCard(cardId: String): ApiResult<Unit> = api.dismissCompanionCard(cardId)

    private fun errorEvent(error: AppError, started: Boolean): CompanionStreamEvent.Error = when (error) {
        is AppError.Api -> CompanionStreamEvent.Error(
            code = error.code,
            message = error.message,
            resetsAt = error.retryAfterSeconds?.let { clock.now() + it.seconds },
        )

        AppError.Offline -> if (started) streamLost() else local(CompanionErrorCode.OFFLINE)

        is AppError.Unexpected -> if (started) streamLost() else local(CompanionErrorCode.UNEXPECTED)
    }

    private fun streamLost() = local(CompanionErrorCode.STREAM_LOST)

    /** An error this app made up (no server message). */
    private fun local(code: String) = CompanionStreamEvent.Error(code, message = "")

    private fun AppError.isNotFound() = this is AppError.Api && code == CompanionErrorCode.NOT_FOUND

    private fun remember(companion: CompanionDto) {
        val owner = uid() ?: return
        // Personas not read yet in this run: keep the name cached before, if it is still the same persona.
        val persona = personaCache?.firstOrNull { it.id == companion.personaPresetId }?.name
            ?: cached()?.takeIf { it.companion.personaPresetId == companion.personaPresetId }?.personaName
        settings.putString(KEY, json.encodeToString(CachedCompanion(owner, companion, persona)))
    }

    private fun forget() = settings.remove(KEY)

    private fun gone() {
        forget()
        _resets.value++
    }

    private fun cached(): CachedCompanion? {
        val stored = settings.getStringOrNull(KEY) ?: return null
        val value = try {
            json.decodeFromString<CachedCompanion>(stored)
        } catch (ignored: SerializationException) {
            null
        }
        return value?.takeIf { it.owner == uid() }
    }

    private companion object {
        const val KEY = "companion.cached"
    }
}
