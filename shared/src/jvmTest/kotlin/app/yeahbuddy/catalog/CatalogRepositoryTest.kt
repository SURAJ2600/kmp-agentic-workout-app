// The local catalog against a real in-memory SQLite: seeding from the bundled snapshot, applying deltas in one
// transaction, hidden rows, the reseed/replace rules, and the search and filter SQL the grid uses.
package app.yeahbuddy.catalog

import app.yeahbuddy.catalog.CatalogTestGraph.Companion.MEDIA
import app.yeahbuddy.db.TrainingRows
import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.model.catalog.ExerciseMediaDto
import app.yeahbuddy.model.catalog.MediaKind
import app.yeahbuddy.testing.CatalogFixtures.delta
import app.yeahbuddy.testing.CatalogFixtures.exercise
import app.yeahbuddy.testing.CatalogFixtures.json
import app.yeahbuddy.testing.CatalogFixtures.program
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogRepositoryTest {

    private suspend fun CatalogTestGraph.names(query: ExerciseQuery = ExerciseQuery()) =
        repo.observeExercises(query).first().map { it.name }

    private suspend fun CatalogTestGraph.ids() = repo.observeExercises(ExerciseQuery()).first().map { it.id }

    // ---- seeding ----

    @Test
    fun given_emptyPhone_when_seeded_then_snapshotLoaded_andItsVersionKept() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1"), exercise("e2"))))

        graph.repo.seedIfNeeded()

        assertEquals(listOf("e1", "e2"), graph.ids())
        assertEquals(5, graph.storedVersion())
    }

    @Test
    fun given_phoneNewerThanSnapshot_when_seeded_then_phoneCopyKept() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("old"))))
        graph.repo.apply(delta(9, exercise("fresh")), since = 0, etag = "\"catalog-9-0\"")

        graph.repo.seedIfNeeded()

        assertEquals(listOf("fresh"), graph.ids())
        assertEquals(9, graph.storedVersion())
    }

    @Test
    fun given_snapshotNewerAfterAppUpdate_when_seeded_then_replacesEverything_andForgetsEtag() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(12, exercise("e1"))))
        graph.repo.apply(delta(9, exercise("e1"), exercise("gone")), since = 0, etag = "\"catalog-9-0\"")

        graph.repo.seedIfNeeded()

        assertEquals(listOf("e1"), graph.ids())
        assertEquals(12, graph.storedVersion())
        assertNull(graph.db.catalogQueries.state().executeAsOne().etag)
    }

    @Test
    fun given_brokenSnapshot_when_seeded_then_emptyLibrary_andReported() = runTest {
        val graph = CatalogTestGraph(snapshot = "{ not json")

        graph.repo.seedIfNeeded()

        assertEquals(emptyList(), graph.ids())
        assertEquals(1, graph.recorded.size)
    }

    @Test
    fun given_noSnapshot_when_seeded_then_emptyLibrary_withoutError() = runTest {
        val graph = CatalogTestGraph(snapshot = null)

        graph.repo.seedIfNeeded()

        assertEquals(0L, graph.repo.observeVisibleCount().first())
        assertNull(graph.storedVersion())
    }

    // ---- refresh / deltas ----

    @Test
    fun given_delta_when_refreshed_then_sendsSinceAndEtag_upsertsChanged_andKeepsOthers() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1", name = "Row"), exercise("e2"))))
        graph.repo.seedIfNeeded()
        graph.answerDelta(delta(6, exercise("e1", name = "Barbell row"), exercise("e3")), etag = "\"catalog-6-5\"")

        val outcome = graph.repo.refresh()

        assertEquals(CatalogRefresh.UPDATED, outcome)
        assertEquals("http://10.0.2.2:8080/v1/catalog?since=5", graph.requests.single().url.toString())
        assertNull(graph.requests.single().headers[HttpHeaders.IfNoneMatch]) // the snapshot has no ETag
        assertEquals(listOf("Barbell row", "Exercise e2", "Exercise e3"), graph.names())
        assertEquals(6, graph.storedVersion())

        graph.answerDelta(delta(6))
        graph.repo.refresh()
        assertEquals("\"catalog-6-5\"", graph.requests.last().headers[HttpHeaders.IfNoneMatch])
    }

    @Test
    fun given_hiddenInDelta_when_refreshed_then_goneFromGridAndDetail_butRowKept() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1"), exercise("e2"))))
        graph.repo.seedIfNeeded()
        graph.answerDelta(delta(6, exercise("e1", status = CatalogStatus.HIDDEN)))

        graph.repo.refresh()

        assertEquals(listOf("e2"), graph.ids())
        assertNull(graph.repo.observeExercise("e1").first())
        assertEquals(1L, graph.repo.observeVisibleCount().first())
        assertEquals(2L, graph.count("catalog_exercise"))
    }

    @Test
    fun given_exerciseUsedInAWorkout_when_newSnapshotDropsIt_then_keptHidden_andUnusedOneDeleted() = runTest {
        // A newer bundled snapshot (app update) is a full replace: it must not delete what old workouts point at.
        val graph = CatalogTestGraph(snapshot = json(delta(12, exercise("e1"))))
        graph.repo.apply(
            delta(9, exercise("e1"), exercise("used", name = "Bench press"), exercise("unused")),
            since = 0,
            etag = null,
        )
        graph.db.workoutQueries.upsertWorkoutExercise(TrainingRows.workoutExercise("we1", "w1", exerciseId = "used"))

        graph.repo.seedIfNeeded()

        assertEquals(listOf("e1"), graph.ids())
        assertNull(graph.repo.observeExercise("used").first())
        assertEquals(1L, graph.count("catalog_exercise WHERE id = 'used' AND hidden = 1 AND name = 'Bench press'"))
        assertEquals(0L, graph.count("catalog_exercise WHERE id = 'unused'"))
    }

    @Test
    fun given_exerciseUsedInAWorkout_when_fullReplaceStillHasIt_then_visibleAndUpdated() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(delta(9, exercise("used", name = "Bench")), since = 0, etag = null)
        graph.db.workoutQueries.upsertWorkoutExercise(TrainingRows.workoutExercise("we1", "w1", exerciseId = "used"))

        graph.repo.apply(delta(2, exercise("used", name = "Bench press")), since = 9, etag = null) // server reset

        assertEquals(listOf("Bench press"), graph.names())
        assertEquals(1L, graph.count("catalog_exercise"))
    }

    @Test
    fun given_programWithAHiddenExercise_when_itemsRead_then_hiddenOneFlagged_andListShowsPublishedOnly() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(
            delta(
                1,
                exercise("e1", name = "Row"),
                exercise("e2", status = CatalogStatus.HIDDEN),
                programs = listOf(program("p1", listOf("e1", "e2", "missing")), program("p2", emptyList())),
            ),
            since = 0,
            etag = null,
        )

        val items = graph.db.catalogQueries.programItems("p1").executeAsList()

        assertEquals(listOf("e1", "e2", "missing"), items.map { it.exercise_id })
        assertEquals(listOf(0L, 1L, 1L), items.map { it.exercise_hidden })
        assertEquals("Row", items.first().exercise_name)
        assertEquals(listOf("p1", "p2"), graph.db.catalogQueries.visiblePrograms().executeAsList().map { it.id })
    }

    @Test
    fun given_unknownStatusFromNewerServer_when_applied_then_treatedAsHidden() = runTest {
        val graph = CatalogTestGraph()

        graph.repo.apply(delta(1, exercise("e1", status = "archived")), since = 0, etag = null)

        assertEquals(emptyList(), graph.ids())
    }

    @Test
    fun given_badRowHalfwayThroughDelta_when_applied_then_wholeDeltaRolledBack() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1", name = "Row"))))
        graph.repo.seedIfNeeded()
        // e2 has two images at the same position: the primary key fails after e1 was already updated.
        val clash = exercise("e2").let { e ->
            e.copy(media = e.media + ExerciseMediaDto(MediaKind.IMAGE, "http://x/1.jpg", position = 0, path = "1.jpg"))
        }

        assertFailsWith<Exception> { graph.repo.apply(delta(6, exercise("e1", name = "Renamed"), clash), 5, null) }

        assertEquals(listOf("Row"), graph.names())
        assertEquals(5, graph.storedVersion())
    }

    @Test
    fun given_serverVersionBelowSince_when_refreshed_then_fullReplace() = runTest {
        // The server's catalog was reset (version 2 < our 5): it sent everything, so rows it no longer has go too.
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1"), exercise("stale"))))
        graph.repo.seedIfNeeded()
        graph.answerDelta(delta(2, exercise("e1")))

        graph.repo.refresh()

        assertEquals(listOf("e1"), graph.ids())
        assertEquals(2, graph.storedVersion())
    }

    @Test
    fun given_serverBehindWithEmptyDelta_when_refreshed_then_bundledCatalogAndVersionKept() = runTest {
        // A server with an older, empty catalog (e.g. not imported yet) must not wipe the bundled snapshot.
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1"), exercise("e2"))))
        graph.repo.seedIfNeeded()
        graph.answerDelta(delta(2))

        graph.repo.refresh()

        assertEquals(listOf("e1", "e2"), graph.ids())
        assertEquals(5, graph.storedVersion())
    }

    @Test
    fun given_serverBehindWithOnlyPrograms_when_refreshed_then_stillFullReplace() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("stale"))))
        graph.repo.seedIfNeeded()
        graph.answerDelta(delta(2, programs = listOf(program("p1", emptyList()))))

        graph.repo.refresh()

        assertEquals(emptyList(), graph.ids())
        assertEquals(1L, graph.count("catalog_program"))
        assertEquals(2, graph.storedVersion())
    }

    @Test
    fun given_sinceZero_when_refreshed_then_fullReplace() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(delta(0, exercise("local")), since = 1, etag = null) // stored version 0
        graph.answerDelta(delta(3, exercise("e1")))

        graph.repo.refresh()

        assertEquals("http://10.0.2.2:8080/v1/catalog?since=0", graph.requests.single().url.toString())
        assertEquals(listOf("e1"), graph.ids())
    }

    @Test
    fun given_localGuest_when_refreshed_then_noAccount_andNothingSent() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1"))), canSync = false)

        val outcome = graph.repo.refresh()

        assertEquals(CatalogRefresh.NO_ACCOUNT, outcome)
        assertTrue(graph.requests.isEmpty())
        assertEquals(listOf("e1"), graph.ids()) // the bundled catalog is still there
    }

    @Test
    fun given_304_when_refreshed_then_upToDate_andNothingChanges() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1"))))

        val outcome = graph.repo.refresh()

        assertEquals(CatalogRefresh.UP_TO_DATE, outcome)
        assertEquals(5, graph.storedVersion())
    }

    @Test
    fun given_offline_when_refreshed_then_offline_andLocalCopyKept() = runTest {
        val graph = CatalogTestGraph(snapshot = json(delta(5, exercise("e1"))))
        graph.answerOffline()

        val outcome = graph.repo.refresh()

        assertEquals(CatalogRefresh.OFFLINE, outcome)
        assertEquals(listOf("e1"), graph.ids())
    }

    @Test
    fun given_programsInDelta_when_applied_then_programAndOrderedItemsStored_andReplacedOnUpdate() = runTest {
        val graph = CatalogTestGraph()

        graph.repo.apply(delta(1, exercise("e1"), programs = listOf(program("p1", listOf("e1", "e1")))), 0, null)
        graph.repo.apply(delta(2, programs = listOf(program("p1", listOf("e1")))), 1, null)

        assertEquals(1L, graph.count("catalog_program"))
        assertEquals(1L, graph.count("catalog_program_item"))
    }

    // ---- reads: search, filters, order, detail ----

    @Test
    fun given_catalog_when_browsed_then_featuredFirst_thenAtoZ_ignoringCase() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(
            delta(
                1,
                exercise("1", name = "squat"),
                exercise("2", name = "Bench press", featured = true),
                exercise("3", name = "Arnold press"),
                exercise("4", name = "Deadlift", featured = true),
            ),
            since = 0,
            etag = null,
        )

        assertEquals(listOf("Bench press", "Deadlift", "Arnold press", "squat"), graph.names())
    }

    @Test
    fun given_search_when_browsed_then_matchesNameAndMuscles_ignoringCaseAccentsAndHyphens() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(
            delta(
                1,
                exercise("1", name = "Pull-up", primaryMuscles = listOf("lats")),
                exercise("2", name = "Développé couché", primaryMuscles = listOf("chest")),
                exercise(
                    "3",
                    name = "Barbell row",
                    primaryMuscles = listOf("middle back"),
                    secondaryMuscles = listOf("biceps"),
                ),
            ),
            since = 0,
            etag = null,
        )

        assertEquals(listOf("Pull-up"), graph.names(ExerciseQuery("PULL UP")))
        assertEquals(listOf("Développé couché"), graph.names(ExerciseQuery("developpe")))
        assertEquals(listOf("Barbell row"), graph.names(ExerciseQuery("bicep")))
        assertEquals(emptyList(), graph.names(ExerciseQuery("%")))
    }

    @Test
    fun given_filters_when_browsed_then_allSetFiltersApply_withAnd() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(
            delta(
                1,
                exercise("1", name = "Barbell row", bodyPart = "back", equipment = "barbell", level = "intermediate"),
                exercise("2", name = "Cable row", bodyPart = "back", equipment = "cable", level = "beginner"),
                exercise("3", name = "Bench press", bodyPart = "chest", equipment = "barbell", level = "beginner"),
                exercise("4", name = "Stretch", bodyPart = "back", equipment = "barbell", category = "stretching"),
            ),
            since = 0,
            etag = null,
        )

        val backBarbell = ExerciseFilters(bodyPart = "back", equipment = "barbell")
        assertEquals(listOf("Barbell row", "Stretch"), graph.names(ExerciseQuery(filters = backBarbell)))
        assertEquals(
            listOf("Barbell row"),
            graph.names(ExerciseQuery(filters = backBarbell.copy(level = "intermediate", category = "strength"))),
        )
        assertEquals(listOf("Bench press"), graph.names(ExerciseQuery("bench", ExerciseFilters(equipment = "barbell"))))
    }

    @Test
    fun given_catalog_when_filterOptions_then_valuesPresent_bodyPartsInLibraryOrder_equipmentMostCommonFirst() =
        runTest {
            val graph = CatalogTestGraph()
            graph.repo.apply(
                delta(
                    1,
                    exercise("1", bodyPart = "legs", equipment = "barbell"),
                    exercise("2", bodyPart = "chest", equipment = "dumbbell"),
                    exercise("3", bodyPart = "chest", equipment = "dumbbell", level = "expert"),
                    exercise("4", bodyPart = "core", equipment = "cable", status = CatalogStatus.HIDDEN),
                ),
                since = 0,
                etag = null,
            )

            val options = graph.repo.observeFilterOptions().first()

            assertEquals(listOf("chest", "legs"), options.bodyParts.map { it.value })
            assertEquals(listOf("dumbbell", "barbell"), options.equipment.map { it.value })
            assertEquals(listOf("Beginner", "Expert"), options.levels.map { it.label })
        }

    @Test
    fun given_exercise_when_cardAndDetail_then_imagesFromAppMediaBase_inOrder_withLabels() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(
            delta(
                1,
                exercise(
                    "row",
                    name = "Barbell row",
                    equipment = "barbell",
                    level = "intermediate",
                    primaryMuscles = listOf("lats", "middle back"),
                    secondaryMuscles = listOf("biceps"),
                    instructions = listOf("Hinge.", "Pull.", "Lower."),
                    imagePaths = listOf("exercises/row/0.jpg", "exercises/row/1.jpg"),
                ),
                exercise("bare", imagePaths = emptyList()),
            ),
            since = 0,
            etag = null,
        )

        val cards = graph.repo.observeExercises(ExerciseQuery()).first().associateBy { it.id }
        assertEquals(MEDIA + "exercises/row/0.jpg", cards.getValue("row").imageUrl)
        assertEquals("Barbell · Intermediate", cards.getValue("row").subtitle)
        assertNull(cards.getValue("bare").imageUrl)

        val detail = graph.repo.observeExercise("row").first()!!
        assertEquals(listOf(MEDIA + "exercises/row/0.jpg", MEDIA + "exercises/row/1.jpg"), detail.imageUrls)
        assertEquals(listOf("Hinge.", "Pull.", "Lower."), detail.instructions)
        assertEquals("lats, middle back", detail.primaryMuscles)
        assertEquals("biceps", detail.secondaryMuscles)
        assertEquals("Pull", detail.splitLabel)
    }

    @Test
    fun given_muscleInPrimaryAndSecondary_when_detail_then_shownOnceAsPrimary() = runTest {
        val graph = CatalogTestGraph()
        graph.repo.apply(
            delta(
                1,
                // "All Fours Quad Stretch" in the dataset: the same muscle in both lists.
                exercise("quad", primaryMuscles = listOf("quadriceps"), secondaryMuscles = listOf("quadriceps")),
                exercise(
                    "lunge",
                    primaryMuscles = listOf("quadriceps", "quadriceps"),
                    secondaryMuscles = listOf("glutes", "quadriceps", "hamstrings", "glutes"),
                ),
            ),
            since = 0,
            etag = null,
        )

        val quad = graph.repo.observeExercise("quad").first()!!
        assertEquals("quadriceps", quad.primaryMuscles)
        assertNull(quad.secondaryMuscles)
        val lunge = graph.repo.observeExercise("lunge").first()!!
        assertEquals("quadriceps", lunge.primaryMuscles)
        assertEquals("glutes, hamstrings", lunge.secondaryMuscles)
    }
}
