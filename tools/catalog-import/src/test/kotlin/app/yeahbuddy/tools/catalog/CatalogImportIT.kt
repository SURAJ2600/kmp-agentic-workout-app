// import -> publish-initial -> export-snapshot against a REAL Postgres (Testcontainers, migrated by the real SQL),
// writing as app_admin like the tool does, with a 3-record copy of free-exercise-db (src/test/resources/fixture).
// Each test starts from an empty catalog (truncated as the owner). Skipped automatically when Docker isn't running.
package app.yeahbuddy.tools.catalog

import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.server.catalog.CatalogPublisher
import app.yeahbuddy.server.catalog.CatalogRepository
import app.yeahbuddy.server.catalog.ExerciseMedia
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.LocalDiskMediaStore
import app.yeahbuddy.server.catalog.RowStatus
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.nio.file.Files
import java.nio.file.Path
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CatalogImportIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var adminDb: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            val admin = DbConfig(postgres.jdbcUrl, "app_admin", TestPostgres.ROLE_PASSWORD)
            adminDb = Database.connect(app = admin, migrate = postgres.owner()) // the tool writes as app_admin
        }

        @AfterAll
        @JvmStatic
        fun close() = adminDb.close()

        private val fixture: Path = Path.of(CatalogImportIT::class.java.getResource("/fixture")!!.toURI())
    }

    @TempDir
    lateinit var mediaDir: Path

    private val now = OffsetDateTime.now(ZoneOffset.UTC)
    private val importer by lazy { CatalogImporter(adminDb.exposed, LocalDiskMediaStore(mediaDir)) }
    private val squatId = ExerciseMapping.idFor("Barbell_Squat")

    @BeforeEach
    fun emptyCatalog() {
        postgres.connectAs(postgres.username, postgres.password) {
            it.run(
                "TRUNCATE catalog.program_items, catalog.programs, catalog.exercise_media, catalog.exercises, " +
                    "catalog.catalog_versions RESTART IDENTITY CASCADE", // training.* (M06) references exercises
            )
        }
    }

    private fun import(update: Boolean = false) = runBlocking { importer.import(fixture, now, update) }

    private fun <T> sql(block: () -> T): T = transaction(adminDb.exposed) { block() }

    private fun exercises() = sql { Exercises.selectAll().orderBy(Exercises.slug).toList() }

    private fun mediaPaths() = sql {
        ExerciseMedia.selectAll().orderBy(ExerciseMedia.objectPath to SortOrder.ASC).map {
            it[ExerciseMedia.objectPath]
        }
    }

    private fun adminEdit(json: String) = postgres.connectAs("app_admin", TestPostgres.ROLE_PASSWORD) {
        it.run("UPDATE catalog.exercises SET pending = coalesce(pending, '{}') || '$json'::jsonb WHERE id = '$squatId'")
    }

    @Test
    fun given_dataset_when_imported_then_draftsWithMappedFields_mediaRows_andImageFiles() {
        val result = import()

        assertEquals(3, result.created)
        assertEquals(5, result.imagesCopied)
        assertTrue(result.imagesMissing.isEmpty())
        val rows = exercises()
        assertEquals(listOf("barbell-squat", "dumbbell-bicep-curl", "mystery-move"), rows.map { it[Exercises.slug] })
        assertTrue(rows.all { it[Exercises.status] == RowStatus.DRAFT && it[Exercises.catalogVersion] == 0L })

        val squat = rows.first()
        assertEquals(squatId, squat[Exercises.id])
        assertEquals("Barbell_Squat", squat[Exercises.sourceKey])
        assertEquals("legs", squat[Exercises.bodyPart])
        assertEquals("legs", squat[Exercises.pplTag])
        assertEquals(
            listOf("Set the bar on your upper back.", "Squat down.", "Stand back up."),
            squat[Exercises.instructions],
        )
        assertEquals("arms", rows[1][Exercises.bodyPart])
        assertEquals("pull", rows[1][Exercises.pplTag])

        assertEquals(
            listOf(
                "exercises/barbell-squat/0.jpg",
                "exercises/barbell-squat/1.jpg",
                "exercises/dumbbell-bicep-curl/0.jpg",
                "exercises/dumbbell-bicep-curl/1.jpg",
                "exercises/mystery-move/0.jpg",
            ),
            mediaPaths(),
        )
        assertContentEquals(
            Files.readAllBytes(fixture.resolve("exercises/Barbell_Squat/1.jpg")),
            Files.readAllBytes(mediaDir.resolve("exercises/barbell-squat/1.jpg")),
        )
    }

    @Test
    fun given_nullEquipmentForceAndMechanic_when_imported_then_equipmentIsOther_andBlankStepsDropped() {
        import()

        val mystery = exercises().single { it[Exercises.slug] == "mystery-move" }
        assertEquals("other", mystery[Exercises.equipment])
        assertNull(mystery[Exercises.force])
        assertNull(mystery[Exercises.mechanic])
        assertNull(mystery[Exercises.pplTag]) // a stretch
        assertEquals(listOf("Stretch."), mystery[Exercises.instructions])
    }

    @Test
    fun given_importedTwice_when_reRun_then_noDuplicates_andNothingChanges() {
        import()
        val before = exercises().map { it[Exercises.id] to it[Exercises.updatedAt] }
        Files.delete(mediaDir.resolve("exercises/mystery-move/0.jpg")) // e.g. someone wiped one image

        val again = import()

        assertEquals(0, again.created)
        assertEquals(3, again.unchanged)
        assertEquals(1, again.imagesCopied) // only the missing one
        assertEquals(before, exercises().map { it[Exercises.id] to it[Exercises.updatedAt] })
        assertEquals(5, mediaPaths().size)
        assertTrue(Files.isRegularFile(mediaDir.resolve("exercises/mystery-move/0.jpg")))
    }

    @Test
    fun given_adminEditedPublishedRow_when_reImported_then_publishedFieldsAreNeverOverwritten() {
        import()
        runBlocking { publishInitial(adminDb.exposed, emptySet(), now) }
        adminEdit("""{"name": "Back squat", "level": "intermediate"}""")
        runBlocking { CatalogPublisher(adminDb.exposed).publish(null, "admin rename", now) }

        // Default re-run: published rows are left alone completely.
        assertEquals(3, import().unchanged)
        val squat = exercises().first()
        assertEquals("Back squat", squat[Exercises.name])
        assertNull(squat[Exercises.pending])

        // --update: dataset differences only become pending edits, and an admin's own pending edit wins.
        adminEdit("""{"name": "Back squat (high bar)"}""")
        val updated = import(update = true)

        assertEquals(1, updated.pendingForPublished) // the other two still match the dataset
        val after = exercises().first()
        assertEquals("Back squat", after[Exercises.name])
        assertEquals("intermediate", after[Exercises.level])
        assertEquals(CatalogStatus.PUBLISHED, after[Exercises.status])
        assertEquals(
            JsonObject(mapOf("name" to JsonPrimitive("Back squat (high bar)"), "level" to JsonPrimitive("beginner"))),
            after[Exercises.pending],
        )
    }

    @Test
    fun given_draftAndUpdate_when_reImported_then_draftColumnsAreRewritten() {
        import()
        postgres.connectAs("app_admin", TestPostgres.ROLE_PASSWORD) {
            it.run("UPDATE catalog.exercises SET equipment = 'cable' WHERE id = '$squatId'")
        }

        assertEquals(3, import().unchanged)
        assertEquals("cable", exercises().first()[Exercises.equipment])

        assertEquals(3, import(update = true).updatedDrafts)
        assertEquals("barbell", exercises().first()[Exercises.equipment])
        assertEquals(5, mediaPaths().size)
    }

    @Test
    fun given_drafts_when_publishInitial_then_allPublished_featuredMarked_andSecondRunIsNoOp() {
        import()
        // A program using the curl: it gets featured even though featured.txt doesn't list it.
        val curlId = ExerciseMapping.idFor("Dumbbell_Bicep_Curl")
        postgres.connectAs("app_admin", TestPostgres.ROLE_PASSWORD) {
            it.run(
                "INSERT INTO catalog.programs (id, slug, name, split, level, location_type) VALUES " +
                    "('0193a1b2-0000-7000-8000-0000000000a1', 'arms', 'Arms', 'upper', 'beginner', 'full_gym')",
            )
            it.run(
                "INSERT INTO catalog.program_items (id, program_id, exercise_id, position, sets, rep_min, rep_max) " +
                    "VALUES ('0193a1b2-0000-7000-8000-0000000000b1', '0193a1b2-0000-7000-8000-0000000000a1', " +
                    "'$curlId', 0, 3, 8, 12)",
            )
        }

        val result = runBlocking { publishInitial(adminDb.exposed, setOf("barbell-squat"), now) }!!

        assertEquals(1L, result.version)
        assertEquals(3, result.exercises)
        val rows = exercises().associateBy { it[Exercises.slug] }
        assertTrue(rows.values.all { it[Exercises.status] == RowStatus.PUBLISHED && it[Exercises.pending] == null })
        assertEquals(
            mapOf("barbell-squat" to true, "dumbbell-bicep-curl" to true, "mystery-move" to false),
            rows.mapValues { it.value[Exercises.featured] },
        )
        assertNull(runBlocking { publishInitial(adminDb.exposed, setOf("barbell-squat"), now) })
    }

    @Test
    fun given_publishedCatalog_when_snapshotExported_then_itRoundTripsToTheApiDelta() {
        import()
        runBlocking { publishInitial(adminDb.exposed, setOf("barbell-squat"), now) }
        val repository = CatalogRepository(adminDb.exposed, "http://localhost:8080/media/")
        val out = mediaDir.resolve("snapshot/catalog-snapshot.json")

        val exported = runBlocking { Snapshot.export(repository, out) }

        val decoded = Snapshot.decode(Files.readString(out))
        assertEquals(runBlocking { repository.delta(0) }, decoded)
        assertEquals(exported, decoded)
        assertEquals(1L, decoded.version)
        assertEquals(3, decoded.exercises.size)
        val squat = decoded.exercises.single { it.slug == "barbell-squat" }
        assertEquals(squatId.toString(), squat.id)
        assertTrue(squat.featured)
        assertEquals(
            listOf("exercises/barbell-squat/0.jpg", "exercises/barbell-squat/1.jpg"),
            squat.media.map {
                it.path
            },
        )
        // Same database, same bytes: re-exporting gives an identical file (clean git diffs).
        assertEquals(Snapshot.encode(decoded), Files.readString(out))
    }
}
