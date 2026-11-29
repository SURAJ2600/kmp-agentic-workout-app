// The coach's memory tools over Postgres (as app_api), docs/plans/M11-interfaces.md §3: save_memory (row + event +
// chip read back from the events), a retried turn (already_saved, the same single chip), a save after Undo (blocked),
// at most 3 saves per message, refs that only reach this turn's user's memories, a consent withdrawn mid-turn
// (no_consent, nothing written), and update_memory / forget_memory with their chips.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.BilledTo
import app.yeahbuddy.server.companion.CompanionDb.owner
import app.yeahbuddy.server.companion.CompanionDb.ownerInt
import app.yeahbuddy.server.companion.tools.ForgetMemoryTool
import app.yeahbuddy.server.companion.tools.MemoryRefs
import app.yeahbuddy.server.companion.tools.SaveMemoryTool
import app.yeahbuddy.server.companion.tools.ToolContext
import app.yeahbuddy.server.companion.tools.ToolTurn
import app.yeahbuddy.server.companion.tools.UpdateMemoryTool
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.UndoOutcome
import kotlinx.coroutines.test.runTest
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class MemoryToolsIT {
    private val db = CompanionDb.db.exposed
    private val store = MemoryStore(db)
    private val cards = MemoryCards(store)

    private val events = CopyOnWriteArrayList<CompanionStreamEvent>()
    private val chips get() = events.map { (it as CompanionStreamEvent.Card).card as MemoryCardDto }

    private fun context(uid: String) =
        ToolContext(AiCallContext(AiTask.CHAT, BilledTo.USER, uid, UUID.randomUUID()), { events += it })

    /** A user message sent a minute ago and its reply: what a turn answers. */
    private class Message(val uid: String, val id: UUID, val replyId: UUID, val sentAt: OffsetDateTime)

    private fun message(uid: String): Message {
        val id = UUID.randomUUID()
        val reply = UUID.randomUUID()
        owner(
            """
            INSERT INTO companion.chat_messages (id, user_id, role, content, status, created_at)
                VALUES ('$id', '$uid', 'user', 'hi', 'streaming', now() - interval '1 minute');
            INSERT INTO companion.chat_messages (id, user_id, role, status, reply_to_id)
                VALUES ('$reply', '$uid', 'assistant', 'streaming', '$id');
            """,
        )
        return Message(uid, id, reply, OffsetDateTime.now().minusMinutes(1))
    }

    /** One turn answering [message] (a retry is a new turn for the same message). */
    private fun turn(message: Message, refs: List<UUID> = emptyList()) = ToolTurn(
        uid = message.uid,
        replyId = message.replyId,
        zone = ZoneId.of("UTC"),
        units = "kg",
        consented = true,
        memoryRefs = MemoryRefs(refs),
        sourceMessageId = message.id,
        sourceMessageAt = message.sentAt,
    )

    private suspend fun save(turn: ToolTurn, args: String) =
        SaveMemoryTool(store, cards, turn).call(args, context(turn.uid))

    private fun memories(uid: String) = ownerInt("SELECT count(*) FROM memory.memories WHERE user_id = '$uid'")

    private fun changes(uid: String) = ownerInt("SELECT count(*) FROM memory.memory_events WHERE user_id = '$uid'")

    private val knee =
        """{"category":"injury","text":"My left knee hurts","entities":["Knee","left"],"severity":"low"}"""

    @Test
    fun given_injury_when_saved_then_rowEventAndOneChipFromTheEvents() = runTest {
        val me = CompanionDb.newUser().uid
        val turn = turn(message(me))

        assertEquals("""{"ref":"m1","status":"saved"}""", save(turn, knee))

        val chip = chips.single()
        assertEquals(listOf("saved", "My left knee hurts", "injury"), listOf(chip.action, chip.text, chip.category))
        assertTrue(chip.canUndo)
        assertFalse(chip.undone)
        assertEquals(1, memories(me))
        assertEquals(1, changes(me))
        assertEquals("{knee,left}", entities(me)) // normalised by the vocabulary
    }

    @Test
    fun given_savedThenTurnRetried_when_savedAgain_then_alreadySaved_noDuplicate_sameSingleChip() = runTest {
        val me = CompanionDb.newUser().uid
        val message = message(me)
        save(turn(message), knee)
        val first = chips.single()
        events.clear()

        val retried = save(turn(message), knee) // a new turn for the same message id

        assertEquals("""{"ref":"m1","status":"already_saved"}""", retried)
        assertEquals(listOf(first), chips) // the chip of the first try, read back, not a new one
        assertEquals(1, memories(me))
        assertEquals(1, changes(me))
        assertEquals(listOf(first), cards.forReplies(me, mapOf(message.replyId to message.id))[message.replyId])
    }

    @Test
    fun given_savedThenUndone_when_theSameMessageIsRetried_then_blocked_andNothingSaved() = runTest {
        val me = CompanionDb.newUser().uid
        val message = message(me)
        save(turn(message), knee)
        val chip = chips.single()
        assertIs<UndoOutcome.Undone>(store.undo(me, UUID.fromString(chip.memoryId), UUID.fromString(chip.id)))
        events.clear()

        assertEquals("""{"status":"blocked"}""", save(turn(message), knee))

        assertEquals(0, memories(me))
        assertEquals(emptyList(), events)
        assertEquals(emptyMap(), cards.forReplies(me, mapOf(message.replyId to message.id)))
    }

    @Test
    fun given_fourSavesInOneTurn_when_called_then_theFourthIsRefused() = runTest {
        val me = CompanionDb.newUser().uid
        val turn = turn(message(me))
        val results = (1..4).map { save(turn, """{"category":"goal","text":"Goal number $it"}""") }

        assertEquals(listOf("m1", "m2", "m3").map { """{"ref":"$it","status":"saved"}""" }, results.take(3))
        assertEquals("""{"error":"at most 3 memory saves per message"}""", results[3])
        assertEquals(3, memories(me))
    }

    @Test
    fun given_refs_when_unknownOrAnotherUsersMemory_then_unknownRefError_andNothingChanged() = runTest {
        val other = CompanionDb.newUser().uid
        val otherTurn = turn(message(other))
        save(otherTurn, knee)
        val theirs = UUID.fromString(chips.single().memoryId)
        val me = CompanionDb.newUser().uid
        val turn = turn(message(me), refs = listOf(theirs)) // even a ref that somehow points at their memory
        events.clear()

        val update = UpdateMemoryTool(store, cards, turn)
        assertEquals("""{"error":"unknown ref m9"}""", update.call("""{"ref":"m9","text":"x"}""", context(me)))
        assertEquals("""{"error":"unknown ref m1"}""", update.call("""{"ref":"m1","text":"x"}""", context(me)))
        val forget = ForgetMemoryTool(store, cards, turn)
        assertEquals("""{"error":"unknown ref m1"}""", forget.call("""{"ref":"m1"}""", context(me)))
        assertEquals("""{"error":"unknown ref 7"}""", forget.call("""{"ref":"7"}""", context(me)))

        assertEquals(emptyList(), events)
        assertEquals(1, changes(other)) // their memory untouched
    }

    @Test
    fun given_consentWithdrawnMidTurn_when_toolsCalled_then_noConsent_andNothingWritten() = runTest {
        val me = CompanionDb.newUser().uid
        val message = message(me)
        save(turn(message), """{"category":"goal","text":"Run a 10k"}""")
        val goal = UUID.fromString(chips.single().memoryId)
        CompanionDb.grantConsent(me, granted = false) // withdrawn while the turn runs
        events.clear()
        val turn = turn(message, refs = listOf(goal))

        assertEquals("""{"error":"no_consent"}""", save(turn, knee))
        assertEquals(
            """{"error":"no_consent"}""",
            UpdateMemoryTool(store, cards, turn).call("""{"ref":"m1","text":"Run a 5k"}""", context(me)),
        )
        assertEquals(
            """{"error":"no_consent"}""",
            ForgetMemoryTool(store, cards, turn).call("""{"ref":"m1"}""", context(me)),
        )

        assertEquals(1, changes(me)) // only the save from before the withdrawal
        assertEquals(emptyList(), events)
    }

    @Test
    fun given_savedFact_when_updatedThenForgotten_byRef_then_chipsForEachChange() = runTest {
        val me = CompanionDb.newUser().uid
        val turn = turn(message(me))
        val gear = """{"category":"equipment","text":"Home gym","equipment":{"lacks":["barbell"],"has":["dumbbell"]}}"""
        save(turn, gear)
        assertEquals("{has:dumbbell,lacks:barbell}", entities(me))

        val update = UpdateMemoryTool(store, cards, turn)
        val forget = ForgetMemoryTool(store, cards, turn)
        assertEquals("""{"ref":"m1","status":"updated"}""", update.call("""{"ref":"m1","text":"Gym"}""", context(me)))
        assertEquals("""{"ref":"m1","status":"unchanged"}""", update.call("""{"ref":"m1","text":"Gym"}""", context(me)))
        assertEquals("""{"ref":"m1","status":"forgotten"}""", forget.call("""{"ref":"m1"}""", context(me)))

        assertEquals(listOf("saved", "updated", "forgotten"), chips.map { it.action })
        val now = cards.forReplies(me, mapOf(turn.replyId to checkNotNull(turn.sourceMessageId)))[turn.replyId]!!
        assertEquals(listOf(false, false, true), now.map { it.canUndo }) // only the latest change can be undone
    }

    private fun entities(uid: String): String? = CompanionDb.asOwner { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT entities::text FROM memory.memories WHERE user_id = '$uid'")
                .use { if (it.next()) it.getString(1) else null }
        }
    }
}
