// The nightly consolidation against a REAL Postgres, run as app_worker (V014's grants) like the worker service.
// Two model stand-ins: the real AiGateway over the fake provider (FakeMemoryScript, kill switch, soft limit, ai_calls)
// and a scripted gateway that replies with exactly the ops a test needs. Covers: add / update / merge / deactivate,
// "a block must stick" (forgotten fingerprint or topic never re-added, only complete USER messages after the mark
// read), user-edited rows and revision races left alone, the injury ban (Q7), consent withdrawn or a clear-all while
// the model thinks, the run pause on AiBlocked with marks kept, and the sweep. Skipped when Docker isn't running.
package app.yeahbuddy.server.memory.consolidation

import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.ai.AiGatewayConfig
import app.yeahbuddy.server.ai.AiRepository
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiResult
import app.yeahbuddy.server.ai.AiUsage
import app.yeahbuddy.server.ai.DefaultAiGateway
import app.yeahbuddy.server.ai.DenyAllAccessPolicy
import app.yeahbuddy.server.ai.FakeAiProvider
import app.yeahbuddy.server.ai.FinishReason
import app.yeahbuddy.server.ai.KillSwitches
import app.yeahbuddy.server.ai.SpendGuard
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.memory.Actor
import app.yeahbuddy.server.memory.MemoryChange
import app.yeahbuddy.server.memory.MemoryDraft
import app.yeahbuddy.server.memory.MemoryRead
import app.yeahbuddy.server.memory.MemoryRecord
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.SaveOutcome
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class ConsolidationIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var apiDb: Database
        private lateinit var workerDb: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            apiDb = Database.connect(app = postgres.api(), migrate = postgres.owner())
            workerDb = Database.connect(
                app = DbConfig(postgres.jdbcUrl, "app_worker", TestPostgres.ROLE_PASSWORD),
                migrate = postgres.owner(),
            )
            asOwner(
                """
                INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source)
                VALUES ('test/memory', 1000000, 1000000, 'manual');
                INSERT INTO ai.model_routes (task, primary_model, max_output_tokens, max_cost_micros)
                VALUES ('memory_upkeep', 'test/memory', 800, 10000);
                """,
            )
        }

        @AfterAll
        @JvmStatic
        fun close() {
            workerDb.close()
            apiDb.close()
        }

        private fun asOwner(sql: String) = postgres.connectAs(postgres.username, postgres.password) { it.run(sql) }

        private fun count(sql: String) =
            postgres.connectAs(postgres.username, postgres.password) { it.queryInt("SELECT count(*) FROM $sql") }
    }

    private val apiStore by lazy { MemoryStore(apiDb.exposed) }
    private val workerStore by lazy { MemoryStore(workerDb.exposed) }
    private val consolidation by lazy { ConsolidationStore(workerDb.exposed, workerStore, Clock.systemUTC()) }

    /** Counts calls into [real]; [during] runs while the "model" thinks (before the reply comes back). */
    private class Counting(private val real: AiGateway, private val during: suspend () -> Unit = {}) : AiGateway {
        val calls = AtomicInteger()

        override fun stream(ctx: AiCallContext, request: AiRequest) = real.stream(ctx, request)

        override suspend fun complete(ctx: AiCallContext, request: AiRequest): AiResult {
            calls.incrementAndGet()
            during()
            return real.complete(ctx, request)
        }
    }

    private val realGateway by lazy {
        DefaultAiGateway(
            repository = AiRepository(workerDb.exposed),
            killSwitches = KillSwitches(workerDb.exposed),
            spendGuard = SpendGuard(workerDb.exposed, Clock.systemUTC()),
            access = DenyAllAccessPolicy, // system-billed: never asked
            provider = FakeAiProvider(),
            config = AiGatewayConfig(),
        )
    }

    /** A gateway that answers `{"ops":[ops…]}`. */
    private fun scripted(vararg ops: String) = object : AiGateway {
        override fun stream(ctx: AiCallContext, request: AiRequest) = error("not used")

        override suspend fun complete(ctx: AiCallContext, request: AiRequest) = AiResult(
            text = """{"ops":[${ops.joinToString(",")}]}""",
            toolCalls = emptyList(),
            finishReason = FinishReason.STOP,
            model = "scripted",
            attempt = 1,
            usage = AiUsage(0, 0, 0, estimated = false),
            callId = UUID.randomUUID(),
            creditsCharged = 0,
        )
    }

    private fun job(gateway: AiGateway) = ConsolidationJob(consolidation, gateway)

    // ---- fixtures ----

    private fun user(): String {
        val uid = "uid-${UUID.randomUUID()}"
        asOwner("INSERT INTO identity.users (id) VALUES ('$uid')")
        consent(uid, granted = true, at = "now() - interval '1 day'")
        return uid
    }

    private fun consent(uid: String, granted: Boolean, at: String = "clock_timestamp()") = asOwner(
        "INSERT INTO identity.consents (id, user_id, kind, granted, policy_version, source, created_at) " +
            "VALUES (gen_random_uuid(), '$uid', 'health_ai', $granted, '${HealthAiPolicy.VERSION}', 'ios', $at)",
    )

    private data class Sent(val id: UUID, val at: OffsetDateTime)

    /** A chat message [secondsAgo] seconds ago (negative = from now on: after anything written so far). */
    private fun message(
        uid: String,
        text: String,
        secondsAgo: Long = 600,
        role: String = "user",
        status: String = "complete",
    ): Sent {
        val sent = Sent(UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(secondsAgo))
        asOwner(
            "INSERT INTO companion.chat_messages (id, user_id, role, status, content, created_at) " +
                "VALUES ('${sent.id}', '$uid', '$role', '$status', '$text', '${sent.at}')",
        )
        return sent
    }

    private suspend fun saved(uid: String, draft: MemoryDraft, sent: Sent? = null): MemoryRecord =
        assertIs<SaveOutcome.Saved>(apiStore.save(uid, draft, Actor.COMPANION, sent?.id, sent?.at)).memory

    private suspend fun active(uid: String): List<MemoryRecord> = assertIs<MemoryRead.Ok>(apiStore.active(uid)).memories

    private suspend fun activeTexts(uid: String) = active(uid).map { it.text }.toSet()

    private fun markIsNever(uid: String) =
        count("memory.consolidation_state WHERE user_id = '$uid' AND consolidated_until = '1970-01-01Z'") == 1

    private val knee = MemoryDraft("injury", "Left knee injured", entities = listOf("knee", "left"))

    // ---- the fake model end to end ----

    @Test
    fun given_rememberMessage_when_consolidated_then_added_markMoved_andNextRunHasNothingNew() = runBlocking {
        val uid = user()
        val sent = message(uid, "remember I am vegetarian")
        message(uid, "remember I am vegan", role = "assistant") // the coach's words are never read
        message(uid, "remember I like knives", status = "blocked") // a blocked message stays blocked
        message(uid, "remember I like rowing", status = "failed")
        val gateway = Counting(realGateway)

        assertEquals(ConsolidationResult(ConsolidationOutcome.OK, 1), job(gateway).consolidate(uid))

        assertEquals(setOf("remember I am vegetarian"), activeTexts(uid))
        val added = active(uid).single()
        assertEquals("consolidation", added.source)
        assertEquals(sent.id, added.sourceMessageId)
        assertEquals(1, count("memory.memory_events WHERE user_id = '$uid' AND actor = 'consolidation'"))
        assertEquals(1, count("ai.ai_calls WHERE user_id = '$uid' AND task = 'memory_upkeep' AND status = 'ok'"))
        assertEquals(
            1,
            count("memory.consolidation_state WHERE user_id = '$uid' AND last_outcome = 'ok' AND lease_until IS NULL"),
        )

        assertEquals(ConsolidationOutcome.NOTHING_NEW, job(gateway).consolidate(uid).outcome)
        assertEquals(1, gateway.calls.get())
    }

    // ---- what the scripted model may change ----

    @Test
    fun given_scriptedOps_when_consolidated_then_addUpdateMergeDeactivateAllApplied() = runBlocking {
        val uid = user()
        val evening = saved(uid, MemoryDraft("schedule", "Trains in the evening")) // m1
        saved(uid, MemoryDraft("schedule", "Evening sessions")) // m2
        saved(uid, MemoryDraft("goal", "Run a marathon")) // m3
        saved(uid, MemoryDraft("equipment", "Has a rower")) // m4
        message(uid, "I sold my rower, I train evenings, my goal is a half marathon, I hate burpees")

        val result = job(
            scripted(
                """{"op":"merge","keep":"m1","drop":["m2"],"text":"Trains in the evening"}""",
                """{"op":"update","ref":"m3","text":"Run a half marathon"}""",
                """{"op":"deactivate","ref":"m4"}""",
                """{"op":"add","category":"preference","text":"Hates burpees","from":["u1"]}""",
            ),
        ).consolidate(uid)

        assertEquals(ConsolidationResult(ConsolidationOutcome.OK, 4), result)
        assertEquals(setOf("Trains in the evening", "Run a half marathon", "Hates burpees"), activeTexts(uid))
        assertEquals(evening.id, active(uid).single { it.text == "Trains in the evening" }.id)
        assertEquals(1, count("memory.memory_events WHERE user_id = '$uid' AND action = 'merged'"))
        assertEquals(
            2,
            count("memory.memories WHERE user_id = '$uid' AND status = 'archived' AND archived_at IS NOT NULL"),
        )
        assertEquals(
            4,
            count("memory.memory_events WHERE user_id = '$uid' AND actor = 'consolidation'"), // merged/updated/…
        )
    }

    // ---- a block must stick ----

    @Test
    fun given_deletedMemory_when_modelAddsItAgainFromOlderChat_then_neverReAdded_butANewMessageMaySave() = runBlocking {
        val uid = user()
        val oldVeg = message(uid, "remember I am vegetarian", secondsAgo = 900)
        val oldKnee = message(uid, "my left knee is hurt", secondsAgo = 800)
        apiStore.delete(uid, saved(uid, MemoryDraft("diet", "remember I am vegetarian"), oldVeg).id)
        apiStore.delete(uid, saved(uid, knee, oldKnee).id)
        message(uid, "remember I am vegetarian again", secondsAgo = -1) // u3: said again after the delete (Q11)

        val result = job(
            scripted(
                // same words (fingerprint) and other words, same topic, both citing chat from before the delete
                """{"op":"add","category":"diet","text":"remember I am vegetarian","from":["u1"]}""",
                """{"op":"add","category":"injury","text":"Left knee hurts","entities":["knee","left"],""" +
                    """"from":["u2"]}""",
                // citing an old AND the new message still counts the oldest: blocked
                """{"op":"add","category":"injury","text":"Knee pain","entities":["left","knee"],"from":["u3","u2"]}""",
                """{"op":"add","category":"diet","text":"Vegetarian again","from":["u3"]}""",
            ),
        ).consolidate(uid)

        assertEquals(ConsolidationResult(ConsolidationOutcome.OK, 1), result)
        assertEquals(setOf("Vegetarian again"), activeTexts(uid))
    }

    @Test
    fun given_clearAll_when_nextRun_then_olderChatIsNeverReadAgain() = runBlocking {
        val uid = user()
        message(uid, "remember I am vegetarian")
        apiStore.deleteAll(uid) // moves the mark to now

        val gateway = Counting(realGateway)
        assertEquals(ConsolidationOutcome.NOTHING_NEW, job(gateway).consolidate(uid).outcome)
        assertEquals(0, gateway.calls.get())
    }

    // ---- what is left alone ----

    @Test
    fun given_userEditedRow_orAnEditWhileTheModelThinks_when_consolidated_then_leftAlone() = runBlocking {
        val uid = user()
        val edited = saved(uid, MemoryDraft("goal", "Run a marathon"))
        apiStore.update(uid, edited.id, MemoryChange(text = "Run a 10k"), Actor.USER, null) // locked from now on
        val racing = saved(uid, MemoryDraft("schedule", "Trains in the evening"))
        message(uid, "I changed everything")
        val script = scripted(
            """{"op":"update","ref":"m1","text":"Run a marathon"}""",
            """{"op":"deactivate","ref":"m1"}""",
            """{"op":"update","ref":"m2","text":"Trains in the morning"}""",
        )
        // The user edits m2 while the model thinks: its revision moves, so the update is skipped.
        val gateway = Counting(script) {
            apiStore.update(uid, racing.id, MemoryChange(text = "Trains at noon"), Actor.USER, null)
        }

        assertEquals(ConsolidationResult(ConsolidationOutcome.OK, 0), job(gateway).consolidate(uid))
        assertEquals(setOf("Run a 10k", "Trains at noon"), activeTexts(uid))
    }

    @Test
    fun given_injury_when_modelDeactivatesOrMergesIt_then_itStaysActive() = runBlocking {
        val uid = user()
        saved(uid, knee) // m1
        saved(uid, MemoryDraft("injury", "Knee hurts on the left")) // m2
        message(uid, "my knee is fine now")

        val result = job(
            scripted(
                """{"op":"deactivate","ref":"m1"}""",
                """{"op":"merge","keep":"m2","drop":["m1"],"text":"Knee"}""",
            ),
        ).consolidate(uid)

        assertEquals(ConsolidationResult(ConsolidationOutcome.OK, 0), result)
        assertEquals(setOf("Left knee injured", "Knee hurts on the left"), activeTexts(uid))
    }

    @Test
    fun given_injuryReworded_when_consolidated_then_itKeepsItsBodyAreas() = runBlocking {
        val uid = user()
        saved(uid, knee)
        message(uid, "it is getting better")

        job(scripted("""{"op":"update","ref":"m1","text":"Getting better"}""")).consolidate(uid)

        assertEquals(listOf("knee", "left"), active(uid).single().entities)
    }

    // ---- consent and wipes while the model thinks ----

    @Test
    fun given_consentWithdrawnWhileTheModelThinks_when_applying_then_nothingApplied() = runBlocking {
        val uid = user()
        message(uid, "remember I am vegetarian")
        val gateway = Counting(realGateway) { consent(uid, granted = false) }

        assertEquals(ConsolidationOutcome.CONSENT_REQUIRED, job(gateway).consolidate(uid).outcome)
        assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
        assertTrue(markIsNever(uid))
    }

    @Test
    fun given_clearAllWhileTheModelThinks_when_applying_then_theBatchIsThrownAway() = runBlocking {
        val uid = user()
        message(uid, "remember I am vegetarian")
        val gateway = Counting(realGateway) { apiStore.deleteAll(uid) }

        assertEquals(ConsolidationOutcome.STALE, job(gateway).consolidate(uid).outcome)
        assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
    }

    @Test
    fun given_noCurrentConsent_when_run_then_notDue_andNothingRead() = runBlocking {
        val uid = user()
        message(uid, "remember I am vegetarian")
        consent(uid, granted = false)
        val gateway = Counting(realGateway)

        assertTrue(uid !in job(gateway).startRun(maxUsers = 10_000))
        assertEquals(ConsolidationOutcome.CONSENT_REQUIRED, job(gateway).consolidate(uid).outcome)
        assertEquals(0, gateway.calls.get())
    }

    @Test
    fun given_accountBeingDeleted_when_run_then_notDue_andNoModelCall() = runBlocking {
        val uid = user()
        message(uid, "remember I am vegetarian")
        asOwner("UPDATE identity.users SET status = 'deleting' WHERE id = '$uid'")
        val gateway = Counting(realGateway)

        assertTrue(uid !in job(gateway).startRun(maxUsers = 10_000))
        assertEquals(ConsolidationOutcome.CONSENT_REQUIRED, job(gateway).consolidate(uid).outcome)
        assertEquals(0, gateway.calls.get())
        assertEquals(0, count("ai.ai_calls WHERE user_id = '$uid'"))
    }

    // ---- money: AiBlocked stops the whole run ----

    @Test
    fun given_killSwitch_when_run_then_firstUserPauses_restSkipped_andEveryMarkStays() =
        pausesTheRun("UPDATE ai.kill_switches SET is_off = true, reason = 'test' WHERE key = 'task:memory_upkeep'") {
            asOwner("UPDATE ai.kill_switches SET is_off = false, reason = NULL WHERE key = 'task:memory_upkeep'")
        }

    @Test
    fun given_softSpendLimit_when_run_then_firstUserPauses_restSkipped_andEveryMarkStays() =
        pausesTheRun("UPDATE ai.spend_settings SET soft_limit_micros = 1") {
            // less than one call costs
            asOwner("UPDATE ai.spend_settings SET soft_limit_micros = 2000000")
        }

    private fun pausesTheRun(stop: String, undo: () -> Unit) = runBlocking {
        val users = List(3) { user().also { message(it, "remember I am vegetarian") } }
        val gateway = Counting(realGateway)
        val job = job(gateway)
        asOwner(stop)
        try {
            assertTrue(job.startRun(maxUsers = 10_000).containsAll(users))
            val outcomes = users.map { job.consolidate(it).outcome }

            assertEquals(
                listOf(ConsolidationOutcome.PAUSED, ConsolidationOutcome.SKIPPED, ConsolidationOutcome.SKIPPED),
                outcomes,
            )
            assertEquals(1, gateway.calls.get()) // one call, then nobody else is asked
            users.forEach { uid ->
                assertTrue(markIsNever(uid) || count("memory.consolidation_state WHERE user_id = '$uid'") == 0)
                assertEquals(0, count("memory.memories WHERE user_id = '$uid'"))
            }
        } finally {
            undo()
        }
        // The next run starts fresh and gets through.
        job.startRun(maxUsers = 10_000)
        assertEquals(ConsolidationOutcome.OK, job.consolidate(users.first()).outcome)
    }

    // ---- sweep ----

    @Test
    fun given_expiredAndOldArchivedRows_when_swept_then_expiredArchived_oldPurged_recentKept() = runBlocking {
        val uid = user()
        val sore = saved(uid, MemoryDraft("injury", "Sore shoulder", expiresInDays = 1))
        val forever = saved(uid, knee)
        val old = saved(uid, MemoryDraft("goal", "Old goal"))
        val recent = saved(uid, MemoryDraft("goal", "Recent goal"))
        asOwner(
            """
            UPDATE memory.memories SET expires_at = now() - interval '1 minute' WHERE id = '${sore.id}';
            UPDATE memory.memories SET status = 'archived', archived_at = now() - interval '8 days' WHERE id = '${old.id}';
            UPDATE memory.memories SET status = 'archived', archived_at = now() - interval '6 days'
                WHERE id = '${recent.id}';
            """,
        )

        val result = Sweep(workerDb.exposed, workerStore, Clock.systemUTC()).run(maxUsers = 10_000)

        assertTrue(result.expired >= 1 && result.purged >= 1)
        assertEquals(listOf(forever.id), active(uid).map { it.id }) // an injury WITH an end date expires (Q7)
        assertEquals(
            1,
            count("memory.memory_events WHERE memory_id = '${sore.id}' AND action = 'expired' AND actor = 'system'"),
        )
        assertEquals(0, count("memory.memories WHERE id = '${old.id}'"))
        assertEquals(1, count("memory.memories WHERE id = '${recent.id}'"))
    }
}
