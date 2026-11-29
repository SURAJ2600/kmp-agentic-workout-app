// ExportJob against a REAL Postgres, connected as app_worker like the worker: the file holds every section of the
// allow-list and nothing else (no push token, install hash, fingerprint or idempotency data, no other user's rows,
// no tombstoned training rows); an empty account gives valid empty sections; an account that started deleting gets
// `failed` / `account_deleting` and no file; a 20k-message chat is streamed inside the test JVM's 256 MB heap.
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.io.InputStream
import java.sql.Connection
import java.time.Clock
import java.util.UUID
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class ExportJobIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            val worker = DbConfig(postgres.jdbcUrl, "app_worker", TestPostgres.ROLE_PASSWORD)
            db = Database.connect(app = worker, migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()

        private val TOP_LEVEL_KEYS = listOf(
            "schemaVersion", "generatedAt", "account", "profile", "consents", "devices", "dataRequests", "training",
            "companion", "chat", "cards", "reports", "memories", "memoryHistory", "forgottenTopics", "aiUsage",
        )
        private val FORBIDDEN_KEYS = setOf(
            "pushToken", "push_token", "installIdHash", "install_id_hash", "fingerprint", "requestHash", "key",
            "contentHash", "userId", "user_id",
        )
    }

    private val job by lazy { ExportJob(db.exposed, DbExportStore, Clock.systemUTC(), maxPerRun = 100) }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun queueExport(uid: String): UUID = UUID.randomUUID().also { id ->
        asOwner {
            it.run(
                "INSERT INTO identity.data_requests (id, user_id, kind, status) " +
                    "VALUES ('$id', '$uid', 'export', 'queued')",
            )
        }
    }

    private fun request(id: UUID): Pair<String, String?> = asOwner { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT status, error FROM identity.data_requests WHERE id = '$id'").use {
                it.next()
                it.getString(1) to it.getString(2)
            }
        }
    }

    private fun <T> file(request: UUID, read: (InputStream) -> T): T = asOwner { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT body FROM identity.export_files WHERE request_id = '$request'").use {
                assertTrue(it.next(), "no export file")
                GZIPInputStream(it.getBinaryStream(1)).use(read)
            }
        }
    }

    private fun json(request: UUID): JsonObject = file(request) {
        Json.parseToJsonElement(it.reader().readText()).jsonObject
    }

    private fun uid() = "uid-${UUID.randomUUID()}"

    @Test
    fun given_userWithDataEverywhere_when_built_then_everySection_noSecrets_andNoOtherUsersRows() = runBlocking {
        val exercise = asOwner { it.seedExercise() }
        val a = asOwner { it.seedEverything(uid(), exercise) }
        val b = asOwner { it.seedEverything(uid(), exercise) }
        val request = queueExport(a.uid)

        assertEquals(JobRunResponse(processed = 1, failed = 0), job.runQueued())

        assertEquals("done" to null, request(request))
        val text = file(request) { it.reader().readText() }
        val doc = Json.parseToJsonElement(text).jsonObject
        assertEquals(TOP_LEVEL_KEYS, doc.keys.toList())
        assertEquals(1, doc["schemaVersion"]!!.jsonPrimitive.content.toInt())
        assertEquals(a.uid, doc["account"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        val training = doc["training"]!!.jsonObject
        assertEquals(listOf("workouts", "personalRecords", "exerciseSettings"), training.keys.toList())
        val workouts = training["workouts"]!!.jsonArray
        assertEquals(listOf("Push day ${a.uid}"), workouts.map { it.jsonObject["title"]!!.jsonPrimitive.content })
        val sets = workouts.single().jsonObject["exercises"]!!.jsonArray.single().jsonObject["sets"]!!.jsonArray
        assertEquals(8, sets.single().jsonObject["reps"]!!.jsonPrimitive.content.toInt())
        listOf("consents", "devices", "chat", "cards", "reports", "memories", "memoryHistory", "forgottenTopics")
            .forEach { assertTrue(doc[it]!!.jsonArray.isNotEmpty(), "$it is empty") }
        assertEquals(2, doc["chat"]!!.jsonArray.size)
        assertEquals(2, doc["aiUsage"]!!.jsonArray.size)
        assertEquals("summary of ${a.uid}", doc["companion"]!!.jsonObject["summary"]!!.jsonPrimitive.content)

        assertEquals(emptySet(), keysIn(doc) intersect FORBIDDEN_KEYS)
        listOf(a.pushToken, a.installHash, a.requestHash, fingerprintOf(a.uid), "Tombstoned").forEach {
            assertFalse(it in text, "the export contains $it")
        }
        listOf(b.uid, b.chatText, b.pushToken).forEach { assertFalse(it in text, "the export contains B's $it") }
    }

    @Test
    fun given_userWithNoData_when_built_then_validEmptySections() = runBlocking {
        val uid = uid()
        asOwner { it.seedUser(uid, provider = "anonymous") }
        val request = queueExport(uid)

        job.runQueued()

        val doc = json(request)
        assertEquals(TOP_LEVEL_KEYS, doc.keys.toList())
        assertEquals(JsonNull, doc["profile"])
        assertEquals(JsonNull, doc["companion"])
        assertEquals(JsonNull, doc["account"]!!.jsonObject["email"])
        val training = doc["training"]!!.jsonObject
        listOf(training["workouts"], training["personalRecords"], doc["chat"], doc["memories"], doc["aiUsage"])
            .forEach { assertEquals(JsonArray(emptyList()), it) }
        assertEquals(1, doc["dataRequests"]!!.jsonArray.size) // this export itself
    }

    @Test
    fun given_accountStartedDeleting_when_run_then_failedAccountDeleting_andNoFile() = runBlocking {
        val uid = uid()
        asOwner { it.seedUser(uid, status = "deleting") }
        val request = queueExport(uid)

        assertEquals(JobRunResponse(processed = 0, failed = 1), job.runQueued())

        assertEquals("failed" to ExportJob.ACCOUNT_DELETING, request(request))
        assertEquals(0, asOwner { it.queryInt("SELECT count(*) FROM identity.export_files WHERE user_id = '$uid'") })
    }

    @Test
    fun given_20kMessages_when_built_then_streamedWithinTheHeapCap() = runBlocking {
        val uid = uid()
        asOwner {
            it.seedUser(uid)
            it.run(
                "INSERT INTO companion.chat_messages (id, user_id, role, content, status, created_at) " +
                    "SELECT gen_random_uuid(), '$uid', 'user', repeat('x', $MESSAGE_CHARS), 'complete', " +
                    "now() - n * interval '1 second' FROM generate_series(1, $MESSAGES) n",
            )
        }
        val request = queueExport(uid)

        // ~160 MB of chat text: collecting it (rows, then one JSON string) would not fit in the 256 MB test heap.
        assertEquals(JobRunResponse(processed = 1, failed = 0), job.runQueued())

        assertEquals(MESSAGES, file(request) { it.countOf("\"role\":\"user\"") })
    }

    /** Every object key anywhere in [element]. */
    private fun keysIn(element: JsonElement): Set<String> = when (element) {
        is JsonObject -> element.keys + element.values.flatMap { keysIn(it) }
        is JsonArray -> element.flatMap { keysIn(it) }.toSet()
        else -> emptySet()
    }

    /** Occurrences of [needle] (no self-overlap) in the stream, read once without keeping it. */
    private fun InputStream.countOf(needle: String): Int {
        val target = needle.toByteArray()
        var matched = 0
        var count = 0
        buffered().use { input ->
            while (true) {
                val b = input.read().takeIf { it >= 0 } ?: break
                matched = if (b.toByte() == target[matched]) {
                    matched + 1
                } else if (b.toByte() == target[0]) {
                    1
                } else {
                    0
                }
                if (matched == target.size) {
                    count++
                    matched = 0
                }
            }
        }
        return count
    }
}

private const val MESSAGES = 20_000
private const val MESSAGE_CHARS = 8_000
