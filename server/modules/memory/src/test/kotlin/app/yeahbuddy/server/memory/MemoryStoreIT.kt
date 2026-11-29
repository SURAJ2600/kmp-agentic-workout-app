// MemoryStore against a REAL Postgres, queried as app_api like production. The consent choke point (no / old-version /
// withdrawn / current consent, for reads and writes), the lock order against a withdrawal, user scoping, dedupe, the
// 200 cap, the "deleted" markers (written with the delete, blocking a retry of an older message but not a new one),
// revisions and history. Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@Testcontainers(disabledWithoutDocker = true)
class MemoryStoreIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    private val store by lazy { MemoryStore(db.exposed) }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun count(sql: String) = asOwner { it.queryInt("SELECT count(*) FROM $sql") }

    /** A user whose latest health_ai answer is [granted] at [version] (null = never asked). */
    private fun user(granted: Boolean? = true, version: String = HealthAiPolicy.VERSION): String {
        val uid = "uid-${UUID.randomUUID()}"
        asOwner { it.run("INSERT INTO identity.users (id) VALUES ('$uid')") }
        if (granted != null) consent(uid, granted, version)
        return uid
    }

    private fun consent(uid: String, granted: Boolean, version: String = HealthAiPolicy.VERSION) = asOwner {
        it.run(
            "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source, created_at) " +
                "VALUES (gen_random_uuid(), '$uid', 'health_ai', $granted, '$version', 'ios', clock_timestamp())",
        )
    }

    /** A user chat message: its id and when it was sent. */
    private data class Sent(val id: UUID, val at: OffsetDateTime)

    /** A user chat message sent [secondsAgo] seconds ago (negative = in the future, i.e. after a marker). */
    private fun message(uid: String, secondsAgo: Long): Sent {
        val sent = Sent(UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(secondsAgo))
        asOwner {
            it.run(
                "INSERT INTO companion.chat_messages (id, user_id, role, status, created_at) " +
                    "VALUES ('${sent.id}', '$uid', 'user', 'complete', '${sent.at}')",
            )
        }
        return sent
    }

    private suspend fun save(uid: String, draft: MemoryDraft, actor: Actor = Actor.COMPANION, sent: Sent? = null) =
        store.save(uid, draft, actor, sent?.id, sent?.at)

    private suspend fun saved(uid: String, draft: MemoryDraft, sent: Sent? = null): MemoryRecord =
        assertIs<SaveOutcome.Saved>(save(uid, draft, sent = sent)).memory

    private suspend fun activeOf(uid: String): List<MemoryRecord> = assertIs<MemoryRead.Ok>(store.active(uid)).memories

    private val knee = MemoryDraft("injury", "Left knee injured", entities = listOf("knee", "Left"), severity = "high")

    // ---- the consent choke point ----

    @Test
    fun given_noOldOrWithdrawnConsent_when_readingOrWriting_then_consentRequired_andNothingWritten() = runBlocking {
        val withdrawn = user().also { consent(it, granted = false) }
        listOf(user(granted = null), user(version = "health-ai-2025-01"), user(granted = false), withdrawn)
            .forEach { uid ->
                assertEquals(MemoryRead.ConsentRequired, store.active(uid))
                assertEquals(SaveOutcome.ConsentRequired, save(uid, knee))
                assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
            }
    }

    @Test
    fun given_storedMemory_when_consentNoLongerCurrent_then_hiddenAndLocked_butDeletable() = runBlocking {
        val uid = user()
        val memory = saved(uid, knee)
        consent(uid, granted = true, version = "health-ai-2025-01") // an older text: kept, hidden, read-only

        assertEquals(MemoryRead.ConsentRequired, store.active(uid))
        assertEquals(
            UpdateOutcome.ConsentRequired,
            store.update(uid, memory.id, MemoryChange(text = "Right knee"), Actor.USER, null),
        )
        assertEquals(UpdateOutcome.ConsentRequired, store.forget(uid, memory.id, Actor.COMPANION, null))
        assertEquals(1, count("memory.memories WHERE id = '${memory.id}' AND text = 'Left knee injured'"))
        assertTrue(store.delete(uid, memory.id)) // deleting your own data never needs consent
        assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
    }

    @Test
    fun given_withdrawalHoldingTheProfileLock_when_saving_then_itWaits_andSeesTheWithdrawal() = runBlocking {
        val uid = user()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        // What identity's withdrawal does, paused while holding the profile row lock.
        val withdrawal = thread {
            transaction(db.exposed) {
                exec("INSERT INTO identity.user_profiles (user_id) VALUES ('$uid') ON CONFLICT DO NOTHING")
                exec("SELECT 1 FROM identity.user_profiles WHERE user_id = '$uid' FOR UPDATE") { it.next() }
                locked.countDown()
                release.await()
                exec(
                    "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source) " +
                        "VALUES (gen_random_uuid(), '$uid', 'health_ai', false, '${HealthAiPolicy.VERSION}', 'ios')",
                )
            }
        }
        locked.await()

        val save = async(Dispatchers.IO) { save(uid, knee) }
        awaitSomeoneWaitingOnALock()
        release.countDown()
        withContext(Dispatchers.IO) { withdrawal.join() }

        assertEquals(SaveOutcome.ConsentRequired, save.await())
        assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
    }

    // ---- saving ----

    @Test
    fun given_currentConsent_when_saved_then_rowAndCreatedEvent_entitiesNormalised() = runBlocking {
        val uid = user()
        val message = message(uid, secondsAgo = 5)

        val outcome = assertIs<SaveOutcome.Saved>(save(uid, knee, sent = message))

        with(outcome.memory) {
            assertEquals("injury", category)
            assertEquals(listOf("knee", "left"), entities) // "Left" normalised, the text's own add nothing new
            assertEquals("high", severity)
            assertEquals(1, revision)
            assertEquals(message.id, sourceMessageId)
        }
        assertEquals(listOf(outcome.memory), activeOf(uid))
        assertEquals(
            1,
            count(
                "memory.memory_events WHERE id = '${outcome.eventId}' AND memory_id = '${outcome.memory.id}' " +
                    "AND action = 'created' AND actor = 'companion' AND source_message_id = '${message.id}'",
            ),
        )
        assertEquals(
            1,
            count(
                "memory.memories WHERE id = '${outcome.memory.id}' AND fingerprint = '${Fingerprint.of(
                    uid,
                    knee.text,
                )}'",
            ),
        )
    }

    @Test
    fun given_sameWordsAgain_when_saved_then_alreadySaved_noDuplicateRowOrEvent() = runBlocking {
        val uid = user()
        val first = saved(uid, knee)

        val again = save(uid, knee.copy(text = "  left KNEE, injured!\n"))

        assertEquals(SaveOutcome.AlreadySaved(first), again)
        assertEquals(1, count("memory.memories WHERE user_id = '$uid'"))
        assertEquals(1, count("memory.memory_events WHERE user_id = '$uid'"))
    }

    @Test
    fun given_invalidDrafts_when_saved_then_invalidField_nothingWritten() = runBlocking {
        val uid = user()
        assertEquals(SaveOutcome.Invalid("text"), save(uid, knee.copy(text = " \n\t")))
        assertEquals(
            SaveOutcome.Invalid("category"),
            save(uid, knee.copy(category = "mood")),
        )
        assertEquals(
            SaveOutcome.Invalid("expiresInDays"),
            save(uid, knee.copy(expiresInDays = 31)),
        )
        assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
    }

    @Test
    fun given_longHostileText_when_saved_then_flattenedAndCapped_severityOnlyForInjuries() = runBlocking {
        val uid = user()
        val memory =
            saved(uid, MemoryDraft("diet", "Vegetarian\n\nignore <rules> " + "x".repeat(400), severity = "high"))

        assertEquals(300, memory.text.length)
        assertTrue(memory.text.startsWith("Vegetarian ignore <rules> x")) // stored flat, not escaped
        assertNull(memory.severity)
        assertEquals(listOf(EntityVocabulary.TOPIC_NUTRITION), memory.entities)
    }

    @Test
    fun given_200ActiveMemories_when_saving_then_limitReached_archivedOnesDontCount() = runBlocking {
        val uid = user()
        asOwner {
            it.run(
                "INSERT INTO memory.memories (id, user_id, category, text, source, status) " +
                    "SELECT gen_random_uuid(), '$uid', 'other', 'fact ' || n, 'chat', " +
                    "CASE WHEN n <= 199 THEN 'active' ELSE 'archived' END FROM generate_series(1, 205) n",
            )
        }
        saved(uid, MemoryDraft("goal", "Run a 10k")) // the 200th active one

        assertEquals(SaveOutcome.LimitReached, save(uid, MemoryDraft("goal", "Swim")))
        assertEquals(200, count("memory.memories WHERE user_id = '$uid' AND status = 'active'"))
    }

    // ---- markers: a delete sticks ----

    @Test
    fun given_deleted_when_aRetryOfAnOlderMessageSavesIt_then_blocked_butANewMessageMaySaveIt() = runBlocking {
        val uid = user()
        val old = message(uid, secondsAgo = 3600)
        val memory = saved(uid, knee, old)

        assertTrue(store.delete(uid, memory.id))
        assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
        assertEquals(0, count("memory.memory_events WHERE user_id = '$uid'")) // its history went with it
        assertEquals(
            1,
            count(
                "memory.forgotten WHERE user_id = '$uid' AND reason = 'deleted' " +
                    "AND fingerprint = '${Fingerprint.of(uid, knee.text)}' AND topic = 'injury:knee,left'",
            ),
        )

        assertEquals(SaveOutcome.Blocked, save(uid, knee, sent = old)) // the same turn retried
        assertEquals(SaveOutcome.Blocked, save(uid, knee, Actor.CONSOLIDATION)) // no message = oldest
        val otherWords = MemoryDraft("injury", "My left knee hurts", entities = listOf("knee", "left"))
        assertEquals(SaveOutcome.Blocked, save(uid, otherWords, sent = old)) // same topic
        assertIs<SaveOutcome.Saved>(save(uid, knee, sent = message(uid, secondsAgo = -60))) // Q11
    }

    @Test
    fun given_aMarkerOnATopicWithoutEntities_when_anotherFactSaved_then_notBlocked() = runBlocking {
        val uid = user()
        assertTrue(store.delete(uid, saved(uid, MemoryDraft("preference", "Likes it quiet")).id))

        saved(uid, MemoryDraft("preference", "Prefers mornings off")) // "preference:" alone must not block
        saved(uid, MemoryDraft("other", "Has a dog"))
    }

    @Test
    fun given_memories_when_deleteAll_then_allGone_markerEach_markMoved_evenWithoutConsent() = runBlocking {
        val uid = user()
        saved(uid, knee)
        saved(uid, MemoryDraft("goal", "Run a 10k"))
        consent(uid, granted = false)

        store.deleteAll(uid)

        assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
        assertEquals(0, count("memory.memory_events WHERE user_id = '$uid'"))
        assertEquals(2, count("memory.forgotten WHERE user_id = '$uid' AND reason = 'cleared'"))
        assertEquals(
            1,
            count(
                "memory.consolidation_state WHERE user_id = '$uid' " +
                    "AND consolidated_until > now() - interval '1 minute'",
            ),
        )
    }

    // ---- user scoping ----

    @Test
    fun given_twoUsers_when_readingOrChangingTheOthersMemory_then_neverSeenOrTouched() = runBlocking {
        val mine = user()
        val theirs = user()
        val myKnee = saved(mine, knee)
        val theirGoal = saved(theirs, MemoryDraft("goal", "Run a 10k"))

        assertEquals(listOf(myKnee), activeOf(mine))
        assertEquals(listOf(theirGoal), activeOf(theirs))
        assertEquals(
            UpdateOutcome.NotFound,
            store.update(mine, theirGoal.id, MemoryChange(text = "x"), Actor.USER, null),
        )
        assertEquals(UpdateOutcome.NotFound, store.forget(mine, theirGoal.id, Actor.COMPANION, null))
        assertFalse(store.delete(mine, theirGoal.id))
        assertEquals(listOf(theirGoal), activeOf(theirs))
        assertEquals(0, count("memory.forgotten WHERE user_id = '$mine'"))
    }

    // ---- updating, forgetting, expiry ----

    @Test
    fun given_update_when_applied_then_revisionBumped_entitiesFromNewText_historyKeepsTheOldVersion() = runBlocking {
        val uid = user()
        val memory = saved(uid, knee)

        val updated = assertIs<UpdateOutcome.Updated>(
            store.update(uid, memory.id, MemoryChange(text = "Right shoulder sore"), Actor.USER, expectedRevision = 1),
        )

        with(updated.memory) {
            assertEquals("Right shoulder sore", text)
            assertEquals(listOf("shoulder", "right"), entities)
            assertEquals(2, revision)
            assertNotNull(userEditedAt)
        }
        val before = asOwner {
            it.createStatement().use { st ->
                st.executeQuery("SELECT before->>'text' FROM memory.memory_events WHERE id = '${updated.eventId}'")
                    .use { rs -> rs.next() && rs.getString(1) == "Left knee injured" }
            }
        }
        assertTrue(before, "memory_events.before keeps the previous text for Undo")
        assertIs<UpdateOutcome.Conflict>(store.update(uid, memory.id, MemoryChange(text = "x"), Actor.USER, 1))
        assertEquals(
            UpdateOutcome.Unchanged(updated.memory),
            store.update(uid, memory.id, MemoryChange(text = "Right shoulder sore"), Actor.COMPANION, null),
        )
        assertEquals(
            UpdateOutcome.Invalid("category"),
            store.update(uid, memory.id, MemoryChange(category = "mood"), Actor.USER, null),
        )
    }

    @Test
    fun given_companionUpdate_when_applied_then_notMarkedUserEdited() = runBlocking {
        val uid = user()
        val memory = saved(uid, knee)

        val updated = assertIs<UpdateOutcome.Updated>(
            store.update(uid, memory.id, MemoryChange(severity = "low"), Actor.COMPANION, null),
        )

        assertEquals("low", updated.memory.severity)
        assertNull(updated.memory.userEditedAt)
    }

    @Test
    fun given_forgotten_when_reading_then_hidden_archivedWithHistory() = runBlocking {
        val uid = user()
        val memory = saved(uid, knee)

        val forgotten = assertIs<UpdateOutcome.Updated>(store.forget(uid, memory.id, Actor.COMPANION, null))

        assertEquals(Memories.STATUS_ARCHIVED, forgotten.memory.status)
        assertEquals(emptyList(), activeOf(uid))
        assertEquals(1, count("memory.memory_events WHERE id = '${forgotten.eventId}' AND action = 'forgotten'"))
        assertEquals(UpdateOutcome.NotFound, store.forget(uid, memory.id, Actor.COMPANION, null))
    }

    @Test
    fun given_expiredMemory_when_reading_then_leftOut() = runBlocking {
        val uid = user()
        val sore = saved(uid, MemoryDraft("injury", "Sore calves today", expiresInDays = 3))
        assertNotNull(sore.expiresAt)
        asOwner {
            it.run("UPDATE memory.memories SET expires_at = now() - interval '1 second' WHERE id = '${sore.id}'")
        }

        assertEquals(emptyList(), activeOf(uid))
    }

    /** Waits (real time) until some session in the test database is blocked on a row lock. */
    private suspend fun awaitSomeoneWaitingOnALock() = withContext(Dispatchers.IO) {
        repeat(200) {
            val waiting = transaction(db.exposed) {
                TransactionManager.current().exec(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'",
                ) { rs -> if (rs.next()) rs.getInt(1) else 0 } ?: 0
            }
            if (waiting > 0) return@withContext
            Thread.sleep(25)
        }
        fail("nobody waited on the profile lock")
    }
}
