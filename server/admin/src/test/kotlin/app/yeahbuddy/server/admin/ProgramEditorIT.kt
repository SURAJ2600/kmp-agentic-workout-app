// The program editor against Postgres: item edits of a published program wait in pending and replace the items at
// Publish; the item rules (published exercises only, sets 1-10, rep max >= rep min); variants as sibling rows.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.Programs
import app.yeahbuddy.server.catalog.RowStatus
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parameters
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
class ProgramEditorIT {

    private val h = AdminHarness()
    private val data = CatalogTestData(h)
    private val me = h.signedIn()
    private val row = data.exercise("Row ${h.run}")
    private val chin = data.exercise("Chin-up ${h.run}")

    private data class Item(val exercise: UUID, val sets: Int = 3, val repMin: Int = 8, val repMax: Int = 12)

    private fun form(program: UUID, items: List<Item>, status: String = "published", name: String? = null): Parameters {
        val p = data.programRow(program)
        return Parameters.build {
            append("updated_at", p[Programs.updatedAt].toString())
            append("name", name ?: p[Programs.name])
            append("split", p[Programs.split])
            append("level", p[Programs.level])
            append("location_type", p[Programs.locationType])
            append("status", status)
            items.forEachIndexed { i, item ->
                append("items[$i].order", "${i + 1}")
                append("items[$i].exercise", item.exercise.toString())
                append("items[$i].sets", "${item.sets}")
                append("items[$i].rep_min", "${item.repMin}")
                append("items[$i].rep_max", "${item.repMax}")
                append("items[$i].rest", "90")
            }
        }
    }

    private suspend fun HttpClient.save(program: UUID, form: Parameters): HttpResponse =
        submitForm("/programs/$program", form) { write(me) }

    @Test
    fun itemChangesOfAPublishedProgram_waitInPending_andReplaceTheItemsAtPublish() = h.app { client ->
        val program = data.program("Pull A ${h.run}", listOf(row))

        val saved = client.save(program, form(program, listOf(Item(chin, sets = 4), Item(row))))

        assertEquals("/programs/$program?saved=1", saved.headers[HttpHeaders.Location])
        assertEquals(listOf(row to 3), data.items(program), "published items untouched")
        assertContains(data.programRow(program)[Programs.pending].toString(), "\"items\"")

        val published = client.submitForm("/publish", parameters { }) { write(me) }
        val version = published.headers[HttpHeaders.Location]!!.substringAfter("published=").toLong()

        assertEquals(listOf(chin to 4, row to 3), data.items(program))
        val shipped = assertNotNull(data.repository.delta(version - 1).programs.firstOrNull { it.id == "$program" })
        assertEquals(listOf("$chin", "$row"), shipped.items.map { it.exerciseId })
        val audit = h.audit(program.toString())
        assertEquals(listOf("program.update"), audit.map { it.first })
    }

    @Test
    fun itemRules_are422() = h.app { client ->
        val program = data.program("Rules ${h.run}", listOf(row))
        val draftExercise = data.exercise("Draft ${h.run}", status = RowStatus.DRAFT)
        listOf(
            listOf(Item(row, repMin = 12, repMax = 8)) to "rep max must be at least rep min",
            listOf(Item(row, sets = 11)) to "sets must be 1-10",
            listOf(Item(row, sets = 0)) to "sets must be 1-10",
            listOf(Item(draftExercise)) to "only use published exercises",
            emptyList<Item>() to "Add at least one exercise",
        ).forEach { (items, message) ->
            val response = client.save(program, form(program, items))
            assertEquals(HttpStatusCode.UnprocessableEntity, response.status, message)
            assertContains(response.bodyAsText(), message)
        }
        assertNull(data.programRow(program)[Programs.pending])
    }

    @Test
    fun anExerciseWaitingToBeHidden_cantBeAddedToAProgram() = h.app { client ->
        val program = data.program("Hidden ${h.run}", listOf(row))
        val hiding = data.exercise("Hiding ${h.run}")
        val opened = data.exerciseForm(hiding, mapOf("status" to "hidden"))
        client.submitForm("/exercises/$hiding", opened) { write(me) }
        assertContains(data.exerciseRow(hiding)[Exercises.pending].toString(), "hidden")

        val response = client.save(program, form(program, listOf(Item(row), Item(hiding))))

        assertEquals(HttpStatusCode.UnprocessableEntity, response.status)
        assertContains(response.bodyAsText(), "only use published exercises")
        assertNull(data.programRow(program)[Programs.pending])
    }

    @Test
    fun staleSave_is409() = h.app { client ->
        val program = data.program("Stale ${h.run}", listOf(row))
        val opened = form(program, listOf(Item(chin)))
        client.save(program, opened)

        assertEquals(HttpStatusCode.Conflict, client.save(program, opened).status)
    }

    @Test
    fun newProgram_isADraft_andVariantsAreSiblingRowsShownAsTabs() = h.app { client ->
        val created = client.submitForm(
            "/programs",
            parameters {
                append("name", "Pull B ${h.run}")
                append("split", "pull")
                append("level", "intermediate")
                append("location_type", "full_gym")
            },
        ) { write(me) }
        val gym = UUID.fromString(created.headers[HttpHeaders.Location]!!.substringAfterLast("/"))
        assertEquals(RowStatus.DRAFT, data.programRow(gym)[Programs.status])

        val variant = client.submitForm(
            "/programs/$gym/variants",
            parameters {
                append("location_type", "bodyweight")
            },
        ) {
            write(me)
        }
        val bodyweight = UUID.fromString(variant.headers[HttpHeaders.Location]!!.substringAfterLast("/"))
        assertEquals("Pull B ${h.run}", data.programRow(bodyweight)[Programs.name])

        val page = client.get("/programs/$gym") { session(me) }.bodyAsText()
        assertContains(page, "/programs/$bodyweight")
        assertContains(page, "Bodyweight")
        val list = client.get("/programs") { session(me) }.bodyAsText()
        assertContains(list, "Pull B ${h.run}")

        // A draft's items are written directly (nothing to keep hidden from phones).
        client.save(gym, form(gym, listOf(Item(row)), status = "draft"))
        assertEquals(listOf(row to 3), data.items(gym))
    }
}
