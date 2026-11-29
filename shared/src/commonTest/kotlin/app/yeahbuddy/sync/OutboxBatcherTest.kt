// Outbox → push batches: one change per row (newest change id, every entry id kept so exactly those get deleted),
// parents before children, the 500-change and ~256 KB caps, and halving after a 413.
package app.yeahbuddy.sync

import app.yeahbuddy.db.Outbox
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.SyncEntity
import app.yeahbuddy.model.sync.WorkoutDto
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class OutboxBatcherTest {

    private val batcher = OutboxBatcher()

    private fun entry(changeId: String, table: String, rowId: String, at: Long) =
        Outbox(changeId, table, rowId, "upsert", at)

    private fun change(id: String, notes: String? = null) = SyncChange.of(
        "c-$id",
        WorkoutDto(id, NOW, null, "empty", null, null, notes, null, NOW, false),
    )

    @Test
    fun given_thirtyEditsToOneSet_when_coalesced_then_oneChange_withTheNewestId_andEveryEntryId() {
        val entries = (1..30).map { entry("c" + it.toString().padStart(2, '0'), "workout_set", "s1", it.toLong()) }

        val rows = batcher.coalesce(entries)

        assertEquals(1, rows.size)
        assertEquals("c30", rows.single().changeId)
        assertEquals(entries.map { it.change_id }, rows.single().outboxIds)
        assertEquals(SyncEntity.SET, rows.single().entity)
    }

    @Test
    fun given_childrenLoggedBeforeParents_when_coalesced_then_parentsFirst() {
        val entries = listOf(
            entry("c1", "personal_record", "r1", 1),
            entry("c2", "workout_set", "s1", 2),
            entry("c3", "workout_exercise", "e1", 3),
            entry("c4", "user_exercise_setting", "u1", 4),
            entry("c5", "workout", "w1", 5),
        )

        val order = batcher.coalesce(entries).map { it.rowId }

        assertEquals(listOf("u1", "w1", "e1", "s1", "r1"), order)
    }

    @Test
    fun given_rowsOnOneLevel_when_coalesced_then_orderOfTheirOldestEntryKept() {
        val entries = listOf(
            entry("c1", "workout_set", "s2", 1),
            entry("c2", "workout_set", "s1", 2),
            entry("c3", "workout_set", "s2", 3),
        )

        val rows = batcher.coalesce(entries)

        assertEquals(listOf("s2", "s1"), rows.map { it.rowId })
        assertEquals("c3", rows.first().changeId)
    }

    @Test
    fun given_601SmallChanges_when_batched_then_500First() {
        val changes = (1..601).map { change("w$it") }

        assertEquals(500, batcher.nextBatchSize(changes))
        assertEquals(101, batcher.nextBatchSize(changes.drop(500)))
    }

    @Test
    fun given_largeNotes_when_batched_then_underTheByteCap() {
        val changes = (1..200).map { change("w$it", notes = "x".repeat(2_000)) } // ~2.2 KB each

        val size = batcher.nextBatchSize(changes)

        val bytes = changes.take(size).sumOf { SyncJson.size(it) }
        assertTrue(size in 1 until 200, "size $size")
        assertTrue(bytes <= OutboxBatcher.MAX_BYTES, "bytes $bytes")
        assertTrue(bytes + SyncJson.size(changes[size]) > OutboxBatcher.MAX_BYTES, "room left for one more")
    }

    @Test
    fun given_oneChangeOverTheByteCap_when_batched_then_stillSentAlone() {
        val small = OutboxBatcher(maxBytes = 100)

        assertEquals(1, small.nextBatchSize(listOf(change("w1", notes = "x".repeat(500)), change("w2"))))
    }

    @Test
    fun given_aLimit_when_batched_then_neverMore() {
        val changes = (1..50).map { change("w$it") }

        assertEquals(20, batcher.nextBatchSize(changes, limit = 20))
        assertEquals(0, batcher.nextBatchSize(emptyList()))
    }

    @Test
    fun given_a413_when_halved_then_halfTheBatch() {
        assertEquals(250, batcher.halve(500))
        assertEquals(1, batcher.halve(3))
        assertEquals(0, batcher.halve(1))
    }

    private object SyncJson {
        fun size(change: SyncChange) = Json.encodeToString(SyncChange.serializer(), change).encodeToByteArray().size + 1
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-11-24T10:00:00Z")
    }
}
