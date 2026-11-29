// The exercise editor end to end inside the server: HTTP form -> ExerciseService -> Postgres (as app_admin), then
// what phones would get (CatalogRepository.delta, the same code GET /v1/catalog uses). The plan's cases: pending
// edits invisible until Publish, Publish ships a new version, audit before/after, XSS escaped, stale save -> 409.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.RowStatus
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parameters
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class ExerciseEditorIT {

    private val h = AdminHarness()
    private val data = CatalogTestData(h)
    private val me = h.signedIn()

    private suspend fun HttpClient.save(id: UUID, form: Parameters): HttpResponse =
        submitForm("/exercises/$id", form) { write(me) }

    private suspend fun HttpClient.publish(): Long {
        val response = submitForm("/publish", parameters { append("note", "test ${h.run}") }) { write(me) }
        val location = assertNotNull(response.headers[HttpHeaders.Location], response.status.toString())
        return location.substringAfter("published=").toLong()
    }

    private suspend fun shipped(id: UUID, since: Long) =
        data.repository.delta(since).exercises.firstOrNull { it.id == id.toString() }

    @Test
    fun editOfAPublishedExercise_waitsInPending_untilPublish_thenShipsAsTheNextVersion() = h.app { client ->
        val id = data.exercise("Row ${h.run}")
        val before = data.repository.latestVersion()

        val saved = client.save(id, data.exerciseForm(id, mapOf("name" to "Bent-over row ${h.run}")))

        assertEquals("/exercises/$id?saved=1", saved.headers[HttpHeaders.Location])
        assertEquals("Row ${h.run}", data.exerciseRow(id)[Exercises.name], "columns untouched")
        assertEquals("""{"name":"Bent-over row ${h.run}"}""", data.exerciseRow(id)[Exercises.pending].toString())
        assertEquals("Row ${h.run}", shipped(id, 0)?.name, "phones still get the published name")
        assertNull(shipped(id, before), "nothing new for phones yet")

        val version = client.publish()

        assertTrue(version > before)
        val after = assertNotNull(shipped(id, version - 1))
        assertEquals("Bent-over row ${h.run}", after.name)
        assertNull(data.exerciseRow(id)[Exercises.pending])
        assertEquals(version, data.exerciseRow(id)[Exercises.catalogVersion])
    }

    @Test
    fun save_writesOneAuditRow_withBeforeAndAfterOfTheChangedFieldsOnly() = h.app { client ->
        val id = data.exercise("Audit ${h.run}")

        client.save(id, data.exerciseForm(id, mapOf("name" to "Audited ${h.run}", "level" to "beginner")))

        val row = h.sql { AuditLog.selectAll().where { AuditLog.entityId eq id.toString() }.single() }
        assertEquals("exercise.update", row[AuditLog.action])
        assertEquals("""{"name":"Audit ${h.run}","level":"intermediate"}""", row[AuditLog.before].toString())
        assertEquals("""{"name":"Audited ${h.run}","level":"beginner"}""", row[AuditLog.after].toString())
    }

    @Test
    fun settingAFieldBackToItsPublishedValue_dropsItFromPending() = h.app { client ->
        val id = data.exercise("Back ${h.run}")
        client.save(id, data.exerciseForm(id, mapOf("level" to "expert")))

        client.save(id, data.exerciseForm(id, mapOf("level" to "intermediate")))

        assertNull(data.exerciseRow(id)[Exercises.pending])
    }

    @Test
    fun savingAnotherField_keepsMuscleNamesAsTheDatasetWritesThem_andRiskCodesSnakeCase() = h.app { client ->
        val id = data.exercise("Muscles ${h.run}")
        h.sql {
            Exercises.update({ Exercises.id eq id }) {
                it[primaryMuscles] = listOf("middle back", "lats")
                it[secondaryMuscles] = listOf("lower back")
                it[contraindications] = listOf("lower_back")
            }
        }

        client.save(id, data.exerciseForm(id, mapOf("level" to "beginner")))

        assertEquals("""{"level":"beginner"}""", data.exerciseRow(id)[Exercises.pending].toString())

        // Typed by hand: muscles keep their spaces, risk codes are snake_case (they match the profile's injury areas).
        client.save(
            id,
            data.exerciseForm(
                id,
                mapOf("secondary_muscles" to " Lower  Back, Traps", "contraindications" to "Lower Back, knee"),
            ),
        )

        val pending = data.exerciseRow(id)[Exercises.pending].toString()
        assertContains(pending, """"secondary_muscles":["lower back","traps"]""")
        assertContains(pending, """"contraindications":["lower_back","knee"]""")
    }

    @Test
    fun save_storesAMuscleOnce_primaryWinsOverSecondary() = h.app { client ->
        val id = data.exercise("Dup muscles ${h.run}")

        client.save(
            id,
            data.exerciseForm(
                id,
                mapOf(
                    "primary_muscles" to "Quadriceps, glutes, quadriceps",
                    "secondary_muscles" to "hamstrings, Quadriceps, glutes, hamstrings",
                ),
            ),
        )

        val pending = data.exerciseRow(id)[Exercises.pending].toString()
        assertContains(pending, """"primary_muscles":["quadriceps","glutes"]""")
        assertContains(pending, """"secondary_muscles":["hamstrings"]""")
    }

    @Test
    fun staleSave_is409_andChangesNothing() = h.app { client ->
        val id = data.exercise("Stale ${h.run}")
        val opened = data.exerciseForm(id, mapOf("name" to "First ${h.run}"))
        client.save(id, opened)

        // A second editor who opened the page before the first save posts the OLD updated_at.
        val second = client.save(
            id,
            Parameters.build {
                opened.forEach { k, v ->
                    appendAll(
                        k,
                        if (k ==
                            "name"
                        ) {
                            listOf("Second")
                        } else {
                            v
                        },
                    )
                }
            },
        )

        assertEquals(HttpStatusCode.Conflict, second.status)
        assertContains(second.bodyAsText(), "Someone saved this exercise")
        assertContains(data.exerciseRow(id)[Exercises.pending].toString(), "First ${h.run}")
    }

    @Test
    fun namesAndTextAreEscapedInEveryPage() = h.app { client ->
        val xss = "<script>alert('x')</script> ${h.run}"
        val id = data.exercise("Safe ${h.run}", status = RowStatus.DRAFT)
        client.save(id, data.exerciseForm(id, mapOf("name" to xss, "instructions" to "<img src=x onerror=alert(1)>")))

        listOf("/exercises?q=${h.run}", "/exercises/$id").forEach { path ->
            val html = client.get(path) { session(me) }.bodyAsText()
            assertFalse(html.contains("<script>alert"), path)
            assertFalse(html.contains("<img src=x"), path)
            assertContains(html, "&lt;script&gt;alert", message = path)
        }
    }

    @Test
    fun hidingAnExerciseAProgramUses_isRefused_withTheProgramsNames() = h.app { client ->
        val id = data.exercise("Used ${h.run}")
        data.program("Pull A ${h.run}", listOf(id))

        val response = client.save(id, data.exerciseForm(id, mapOf("status" to "hidden")))

        assertEquals(HttpStatusCode.Conflict, response.status)
        assertContains(response.bodyAsText(), "Pull A ${h.run}")
        assertNull(data.exerciseRow(id)[Exercises.pending])
    }

    @Test
    fun hidingAnUnusedExercise_shipsItAsHidden() = h.app { client ->
        val id = data.exercise("Unused ${h.run}")

        client.save(id, data.exerciseForm(id, mapOf("status" to "hidden")))
        val version = client.publish()

        assertEquals("hidden", shipped(id, version - 1)?.status)
    }

    @Test
    fun newExercise_isADraft_andShipsOnlyOnceMarkedPublished() = h.app { client ->
        val form = Parameters.build {
            append("name", "Pendlay row ${h.run}")
            append("body_part", "back")
            append("ppl_tag", "pull")
            append("equipment", "barbell")
            append("category", "strength")
            append("level", "intermediate")
            append("default_rest_seconds", "120")
            append("instructions", "Brace.\nRow to the chest.")
            append("status", "draft")
        }
        val created = client.submitForm("/exercises", form) { write(me) }
        val id = UUID.fromString(
            created.headers[HttpHeaders.Location]!!.substringAfter("/exercises/").substringBefore("?"),
        )
        assertEquals(RowStatus.DRAFT, data.exerciseRow(id)[Exercises.status])
        assertEquals(listOf("Brace.", "Row to the chest."), data.exerciseRow(id)[Exercises.instructions])
        assertNull(data.exerciseRow(id)[Exercises.pending], "an unmarked draft is not waiting for Publish")
        assertNull(shipped(id, 0))

        client.save(id, data.exerciseForm(id, mapOf("status" to "published")))
        val next = client.publish()
        assertEquals("Pendlay row ${h.run}", shipped(id, next - 1)?.name)
        assertEquals(RowStatus.PUBLISHED, data.exerciseRow(id)[Exercises.status])
    }

    @Test
    fun invalidValues_are422_withAMessage_andNothingIsSaved() = h.app { client ->
        val id = data.exercise("Valid ${h.run}")
        listOf(
            mapOf("level" to "pro") to "Choose a level",
            mapOf("name" to " ") to "Name is required",
            mapOf("default_rest_seconds" to "9000") to "Default rest",
            mapOf("met" to "lots") to "MET must be a number",
            mapOf("status" to "draft") to "can't go back to draft",
        ).forEach { (change, message) ->
            val response = client.save(id, data.exerciseForm(id, change))
            assertEquals(HttpStatusCode.UnprocessableEntity, response.status, "$change")
            assertContains(response.bodyAsText(), message)
        }
        assertNull(data.exerciseRow(id)[Exercises.pending])
    }

    @Test
    fun badOrDraftAlternatives_are422_pendingUnchanged_andPublishStillWorks() = h.app { client ->
        val id = data.exercise("Alt ${h.run}")
        val draft = data.exercise("Alt draft ${h.run}", status = RowStatus.DRAFT)

        listOf("not-a-uuid", draft.toString()).forEach { alternative ->
            val form = Parameters.build {
                appendAll(data.exerciseForm(id))
                append("alternative_ids", alternative)
            }
            val response = client.save(id, form)
            assertEquals(HttpStatusCode.UnprocessableEntity, response.status, alternative)
            assertContains(response.bodyAsText(), "Unknown alternative exercise")
        }

        assertNull(data.exerciseRow(id)[Exercises.pending])
        client.save(id, data.exerciseForm(id, mapOf("level" to "beginner")))
        assertTrue(client.publish() > 0, "Publish is not blocked by a bad alternative")
    }

    @Test
    fun editorWrite_withoutTheCsrfToken_isBlocked() = h.app { client ->
        val id = data.exercise("Csrf ${h.run}")

        val response = client.submitForm("/exercises/$id", data.exerciseForm(id, mapOf("name" to "Hacked"))) {
            session(me)
            header(HttpHeaders.Origin, TEST_ORIGIN)
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertNull(data.exerciseRow(id)[Exercises.pending])
    }

    @Test
    fun list_searchesByName_filtersByStatus_andShowsTheNextVersionButton() = h.app { client ->
        data.exercise("Zercher squat ${h.run}", split = "legs")
        data.exercise("Zercher hold ${h.run}", status = RowStatus.DRAFT, split = "legs")

        val all = client.get("/exercises?q=zercher+squat+${h.run}") { session(me) }.bodyAsText()
        val drafts = client.get("/exercises?q=zercher&status=draft") { session(me) }.bodyAsText()

        assertContains(all, "Zercher squat ${h.run}")
        assertFalse(all.contains("Zercher hold ${h.run}"))
        assertContains(drafts, "Zercher hold ${h.run}")
        assertFalse(drafts.contains("Zercher squat ${h.run}"))
        assertTrue(Regex("Publish catalog v\\d+ · \\d+ changes?").containsMatchIn(all))
    }

    @Test
    fun listSearch_findsASavedButUnpublishedName_andStillThePublishedOne() = h.app { client ->
        val id = data.exercise("Seal row ${h.run}")
        client.save(id, data.exerciseForm(id, mapOf("name" to "Chest-supported row ${h.run}")))

        val byNewName = client.get("/exercises?q=chest-supported+row+${h.run}") { session(me) }.bodyAsText()
        val byOldName = client.get("/exercises?q=seal+row+${h.run}") { session(me) }.bodyAsText()
        // A wildcard in the search is a plain character, in the pending name too.
        val wildcard = client.get("/exercises?q=chest%25row+${h.run}") { session(me) }.bodyAsText()

        assertContains(byNewName, "/exercises/$id")
        assertContains(byOldName, "/exercises/$id")
        assertFalse(wildcard.contains("/exercises/$id"))
    }

    @Test
    fun list_showsAMuscleInBothListsOnce() = h.app { client ->
        val id = data.exercise("Quad stretch ${h.run}")
        h.sql {
            Exercises.update({ Exercises.id eq id }) {
                it[primaryMuscles] = listOf("quadriceps")
                it[secondaryMuscles] = listOf("quadriceps")
            }
        }

        val page = client.get("/exercises?q=quad+stretch+${h.run}") { session(me) }.bodyAsText()

        assertContains(page, """<span class="mut">Quadriceps</span>""")
    }

    @Test
    fun listSearch_countIsSwappedWithTheTable() = h.app { client ->
        data.exercise("Jefferson curl ${h.run}")

        val page = client.get("/exercises?q=jefferson+curl+${h.run}") { session(me) }.bodyAsText()

        // htmx swaps #exercise-table and, out of band, the "N of M" count beside the filters (it sat outside the
        // swapped part and kept showing the unfiltered numbers).
        assertContains(page, """hx-select-oob="#exercise-count"""")
        assertTrue(Regex("""<span class="cap" id="exercise-count">1 of 1</span>""").containsMatchIn(page), page)
    }

    @Test
    fun publish_isAuditedWithTheNewVersion_inTheSameTransaction() = h.app { client ->
        val id = data.exercise("Pub ${h.run}")
        client.save(id, data.exerciseForm(id, mapOf("level" to "beginner")))

        val version = client.publish()

        val row = h.sql { AuditLog.selectAll().where { AuditLog.entityId eq "v$version" }.single() }
        assertEquals("catalog.publish", row[AuditLog.action])
        assertEquals("test ${h.run}", row[AuditLog.reason])
        assertContains(row[AuditLog.after].toString(), "\"version\":$version")
    }

    @Test
    fun publishWithNothingWaiting_is409() = h.app { client ->
        // Drain whatever other tests left waiting, then publish again.
        client.submitForm("/publish", parameters { }) { write(me) }

        val response = client.submitForm("/publish", parameters { }) { write(me) }

        assertEquals(HttpStatusCode.Conflict, response.status)
        assertContains(response.bodyAsText(), "Nothing to publish")
    }
}
