// Draft -> publish -> delta against a REAL Postgres (Testcontainers, migrated by the real SQL). The repository reads
// as app_api and the publisher writes as app_admin, the roles they run as in production, so a missing grant fails
// here too. Every test makes its own rows and compares versions relative to "before", so test order doesn't matter.
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.catalog

import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.model.catalog.ExerciseDto
import app.yeahbuddy.model.catalog.ExerciseMediaDto
import app.yeahbuddy.model.catalog.ProgramItemDto
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CatalogRepositoryIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var apiDb: Database
        private lateinit var adminDb: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            apiDb = Database.connect(app = postgres.api(), migrate = postgres.owner())
            val admin = DbConfig(postgres.jdbcUrl, "app_admin", TestPostgres.ROLE_PASSWORD)
            adminDb = Database.connect(app = admin, migrate = postgres.owner()) // already migrated: no-op
        }

        @AfterAll
        @JvmStatic
        fun close() {
            apiDb.close()
            adminDb.close()
        }

        private const val MEDIA_BASE = "http://localhost:8080/media/"
        private const val RACE_ROWS = 300
        private val RACE_DELAYS_MS = listOf(2L, 10L, 30L)
    }

    private val repository by lazy { CatalogRepository(apiDb.exposed, MEDIA_BASE) }
    private val publisher by lazy { CatalogPublisher(adminDb.exposed) }
    private val now = OffsetDateTime.now(ZoneOffset.UTC)

    private fun <T> asAdmin(block: (Connection) -> T) =
        postgres.connectAs("app_admin", TestPostgres.ROLE_PASSWORD, block)

    /** A new draft exercise (like the import or "New exercise" in admin), optionally already marked for publishing. */
    private fun draft(name: String = "Row", publish: Boolean = true): UUID {
        val id = UUID.randomUUID()
        asAdmin {
            it.run(
                "INSERT INTO catalog.exercises (id, slug, name, body_part, equipment, level, category, " +
                    "primary_muscles, instructions) VALUES ('$id', 'ex-$id', '$name', 'back', 'barbell', 'beginner', " +
                    "'strength', '{lats}', '[\"Hinge.\", \"Pull.\"]')",
            )
        }
        if (publish) edit(id, """{"status": "published"}""")
        return id
    }

    /** Like an admin saving a form: merges [json] into the row's pending edits. */
    private fun edit(id: UUID, json: String, table: String = "exercises") = asAdmin {
        it.run("UPDATE catalog.$table SET pending = coalesce(pending, '{}') || '$json'::jsonb WHERE id = '$id'")
    }

    private fun publish(note: String? = null) = runBlocking {
        publisher.publish(adminId = null, note = note, now = now)
    }

    private fun delta(since: Long) = runBlocking { repository.delta(since) }

    private fun latest() = runBlocking { repository.latestVersion() }

    private fun pendingOf(id: UUID): String? = asAdmin { conn ->
        conn.createStatement().use { st ->
            st.executeQuery("SELECT pending::text FROM catalog.exercises WHERE id = '$id'").use {
                it.next()
                it.getString(1)
            }
        }
    }

    private fun List<ExerciseDto>.find(id: UUID) = singleOrNull { it.id == id.toString() }

    @Test
    fun publish_shipsMarkedDrafts_withEveryField_andStampsTheNewVersion() {
        val before = latest()
        val id = draft()

        val result = publish(note = "first")

        assertEquals(before + 1, result.version)
        assertEquals(result.version, latest())
        val shipped = delta(before).exercises.find(id)!!
        assertEquals("Row", shipped.name)
        assertEquals(CatalogStatus.PUBLISHED, shipped.status)
        assertEquals(listOf("lats"), shipped.primaryMuscles)
        assertEquals(listOf("Hinge.", "Pull."), shipped.instructions)
        assertEquals(90, shipped.defaultRestSeconds)
        assertNull(pendingOf(id))
        assertEquals(result.version, delta(before).version)
    }

    @Test
    fun drafts_neverLeaveTheServer_untilMarkedForPublishing() {
        val unmarked = draft(name = "Secret", publish = false)
        edit(unmarked, """{"name": "Still secret"}""") // edits on a draft don't make it go out
        val before = latest()

        publish()

        assertNull(delta(0).exercises.find(unmarked))
        assertNull(delta(before).exercises.find(unmarked))
        assertEquals("""{"name": "Still secret"}""", pendingOf(unmarked))
    }

    @Test
    fun editsToAPublishedExercise_areInvisible_untilTheNextPublish() {
        val id = draft(name = "Row")
        val v1 = publish().version

        edit(id, """{"name": "Bent-over row", "level": "intermediate", "met": 5.5, "force": "pull"}""")

        assertEquals(v1, latest())
        assertEquals("Row", delta(0).exercises.find(id)!!.name)
        assertNull(delta(v1).exercises.find(id))

        val v2 = publish().version

        val shipped = delta(v1).exercises.find(id)!!
        assertEquals("Bent-over row", shipped.name)
        assertEquals("intermediate", shipped.level)
        assertEquals(5.5, shipped.met)
        assertEquals("pull", shipped.force)
        assertNull(delta(v2).exercises.find(id))
    }

    @Test
    fun hidingAndPublishing_shipsTheRowAsHidden() {
        val id = draft()
        val v1 = publish().version
        edit(id, """{"status": "hidden"}""")

        publish()

        assertEquals(CatalogStatus.HIDDEN, delta(v1).exercises.find(id)!!.status)
        assertEquals(CatalogStatus.HIDDEN, delta(0).exercises.find(id)!!.status)
    }

    @Test
    fun sinceAheadOfTheServer_getsEverything_andSinceLatestGetsNothing() {
        draft()
        val latest = publish().version

        val all = delta(0)
        assertEquals(all, delta(latest + 1_000))
        assertTrue(all.exercises.isNotEmpty())

        val none = delta(latest)
        assertEquals(latest, none.version)
        assertTrue(none.exercises.isEmpty() && none.programs.isEmpty())
        assertFailsWith<IllegalArgumentException> { delta(-1) }
    }

    @Test
    fun media_andProgramItems_shipInOrder_andPendingReplacesThem() {
        val id = draft()
        edit(
            id,
            """{"media": [{"path": "exercises/row/1.jpg", "position": 1},
                          {"kind": "image", "path": "exercises/row/0.jpg", "position": 0}]}""",
        )
        val programId = UUID.randomUUID()
        asAdmin {
            it.run(
                "INSERT INTO catalog.programs (id, slug, name, split, level, location_type, pending) VALUES " +
                    "('$programId', 'prog-$programId', 'Pull', 'pull', 'beginner', 'full_gym', " +
                    "'{\"status\": \"published\", \"items\": [{\"exercise_id\": \"$id\", \"position\": 0, " +
                    "\"sets\": 3, \"rep_min\": 8, \"rep_max\": 12, \"rest_seconds\": 90}]}')",
            )
        }
        val firstPublish = publish()
        val v1 = firstPublish.version
        assertEquals(1, firstPublish.programs)

        val first = delta(v1 - 1)
        assertEquals(
            listOf(
                ExerciseMediaDto("image", MEDIA_BASE + "exercises/row/0.jpg", 0, "exercises/row/0.jpg"),
                ExerciseMediaDto("image", MEDIA_BASE + "exercises/row/1.jpg", 1, "exercises/row/1.jpg"),
            ),
            first.exercises.find(id)!!.media,
        )
        val program = first.programs.single { it.id == programId.toString() }
        assertEquals(listOf(ProgramItemDto(id.toString(), 0, 3, 8, 12, 90)), program.items)

        edit(id, """{"media": [{"path": "exercises/row/new.jpg", "position": 0}]}""")
        edit(programId, """{"name": "Pull B", "items": []}""", table = "programs")
        val v2 = publish().version

        val second = delta(v1)
        assertEquals(listOf("exercises/row/new.jpg"), second.exercises.find(id)!!.media.map { it.path })
        val renamed = second.programs.single { it.id == programId.toString() }
        assertEquals("Pull B", renamed.name)
        assertTrue(renamed.items.isEmpty())
        assertEquals(v2, second.version)
    }

    @Test
    fun malformedPending_rollsTheWholePublishBack() {
        val good = draft(name = "Good")
        val bad = draft(name = "Bad")
        edit(bad, """{"slug": "renamed"}""") // the stable key is not editable
        val before = latest()

        assertFailsWith<IllegalArgumentException> { publish() }

        assertEquals(before, latest())
        assertNull(delta(0).exercises.find(good))
        assertEquals("""{"status": "published"}""", pendingOf(good))

        asAdmin { it.run("UPDATE catalog.exercises SET pending = pending - 'slug' WHERE id = '$bad'") }
        publish() // cleaned up, so the shared container stays publishable for the other tests
    }

    @Test
    fun twoConcurrentPublishes_makeTwoVersions_andLoseNothing() {
        val ids = (1..5).map { draft(name = "Concurrent $it") }
        val before = latest()

        val results = runBlocking {
            List(2) { async(Dispatchers.IO) { publisher.publish(null, "click $it", now) } }.awaitAll()
        }

        assertEquals(setOf(before + 1, before + 2), results.map { it.version }.toSet())
        assertEquals(ids.size, results.sumOf { it.exercises }) // each edit published exactly once
        val shipped = delta(before).exercises.filter { e -> ids.any { it.toString() == e.id } }
        assertEquals(ids.size, shipped.size)
        ids.forEach { assertNull(pendingOf(it)) }
    }

    @Test
    fun editsSavedDuringAPublish_areNeverWiped() {
        // Many rows make Publish take a while (it updates them one by one), so admin saves fired a few ms after it
        // starts land mid-publish. Without the row locks, Publish would clear `pending` over saves to rows it
        // had read but not yet updated.
        val tag = UUID.randomUUID().toString().take(8)
        val rows = "slug LIKE 'race-$tag-%'"
        asAdmin {
            it.run(
                "INSERT INTO catalog.exercises (id, slug, name, body_part, equipment, level, category, pending) " +
                    "SELECT gen_random_uuid(), 'race-$tag-' || g, 'start', 'core', 'none', 'beginner', 'strength', " +
                    "'{\"status\": \"published\"}' FROM generate_series(1, $RACE_ROWS) g",
            )
        }
        publish()

        RACE_DELAYS_MS.forEach { delayMs ->
            asAdmin { it.run("UPDATE catalog.exercises SET pending = '{\"name\": \"before\"}' WHERE $rows") }
            runBlocking {
                listOf(
                    async(Dispatchers.IO) { publisher.publish(null, null, now) },
                    async(Dispatchers.IO) {
                        Thread.sleep(delayMs)
                        // One save per row, each its own commit, last rows first: the ones Publish reaches last.
                        asAdmin { conn ->
                            (RACE_ROWS downTo 1).forEach { g ->
                                conn.run(
                                    "UPDATE catalog.exercises SET pending = coalesce(pending, '{}') || " +
                                        "'{\"name\": \"during $delayMs\"}' WHERE slug = 'race-$tag-$g'",
                                )
                            }
                        }
                    },
                ).awaitAll()
            }

            // Every row either shipped the new name, or still has it waiting for the next publish.
            val lost = asAdmin {
                it.queryInt(
                    "SELECT count(*) FROM catalog.exercises WHERE $rows AND name <> 'during $delayMs' " +
                        "AND (pending IS NULL OR pending->>'name' <> 'during $delayMs')",
                )
            }
            assertEquals(0, lost, "edits lost when saved $delayMs ms into a publish")
            publish()
        }
    }

    @Test
    fun publishedRows_stayReadableByTheApi_andTheVersionRowRecordsWhoAndWhy() {
        val admin = UUID.randomUUID()
        draft()

        val version = runBlocking { publisher.publish(admin, "spring refresh", now) }.version

        postgres.connectAs(postgres.username, postgres.password) { conn ->
            assertEquals(
                1,
                conn.queryInt(
                    "SELECT count(*) FROM catalog.catalog_versions WHERE version = $version " +
                        "AND published_by = '$admin' AND note = 'spring refresh'",
                ),
            )
        }
    }
}
