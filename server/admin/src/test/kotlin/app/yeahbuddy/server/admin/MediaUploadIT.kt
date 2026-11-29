// Image uploads: only real JPEG/PNG/WebP up to 5 MB, the server picks the path (the browser's file name is ignored),
// a published exercise's new image list waits in pending, a draft's is written directly; remove / reorder; and
// /media/* serves files only to signed-in admins and never outside the media folder.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.ExerciseMedia
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.RowStatus
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.nio.file.Files
import java.util.UUID
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class MediaUploadIT {

    private val h = AdminHarness()
    private val data = CatalogTestData(h)
    private val me = h.signedIn()

    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(64) { 1 }
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64) { 2 }
    private val webp = "RIFF".toByteArray() + ByteArray(4) + "WEBPVP8 ".toByteArray() + ByteArray(32)

    private suspend fun HttpClient.upload(
        id: UUID,
        bytes: ByteArray,
        type: String,
        fileName: String = "photo.png",
    ): HttpResponse = submitFormWithBinaryData(
        "/exercises/$id/media",
        formData {
            append(
                "file",
                bytes,
                Headers.build {
                    append(HttpHeaders.ContentType, type)
                    append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                },
            )
        },
    ) { write(me) }

    private fun mediaFiles(): List<String> = Files.walk(h.config.mediaDir).use { paths ->
        paths.filter(Files::isRegularFile).map { h.config.mediaDir.relativize(it).toString() }.toList()
    }

    private fun pendingMedia(id: UUID): List<String> = data.exerciseRow(id)[Exercises.pending]?.get("media")?.jsonArray
        ?.map { it.jsonObject.getValue("path").jsonPrimitive.content }.orEmpty()

    @Test
    fun pngForAPublishedExercise_isStoredUnderAServerPath_andWaitsInPending() = h.app { client ->
        val id = data.exercise("Upload ${h.run}", images = 1)

        val response = client.upload(id, png, "image/png", fileName = "../../../etc/evil.png")

        assertEquals(HttpStatusCode.OK, response.status)
        val files = mediaFiles()
        assertEquals(1, files.size)
        val path = files.single()
        assertTrue(Regex("exercises/[a-z0-9-]+/[0-9a-f-]{36}\\.png").matches(path), path)
        assertFalse(path.contains("evil"))
        assertTrue(png.contentEquals(Files.readAllBytes(h.config.mediaDir.resolve(path))))
        assertEquals(2, pendingMedia(id).size, "the old image + the new one, in pending")
        assertEquals(path, pendingMedia(id).last())
        assertEquals(1L, h.sql { ExerciseMedia.selectAll().where { ExerciseMedia.exerciseId eq id }.count() })
        assertContains(response.bodyAsText(), "hx-swap-oob") // the form's updated_at is refreshed
        assertEquals(listOf("exercise.media_add"), h.audit(id.toString()).map { it.first })
    }

    @Test
    fun jpegAndWebp_areAccepted_andADraftsImagesAreWrittenDirectly() = h.app { client ->
        val id = data.exercise("Draft ${h.run}", status = RowStatus.DRAFT)

        assertEquals(HttpStatusCode.OK, client.upload(id, jpeg, "image/jpeg").status)
        assertEquals(HttpStatusCode.OK, client.upload(id, webp, "image/webp").status)

        val rows = h.sql {
            ExerciseMedia.selectAll().where { ExerciseMedia.exerciseId eq id }.orderBy(ExerciseMedia.position)
                .map { it[ExerciseMedia.objectPath] }
        }
        assertEquals(listOf("jpg", "webp"), rows.map { it.substringAfterLast('.') })
        assertEquals(emptyList(), pendingMedia(id))
    }

    @Test
    fun wrongOrFakeFiles_areRefused_andNothingIsWritten() = h.app { client ->
        val id = data.exercise("Bad ${h.run}")
        val svg = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".toByteArray()
        listOf(
            Triple("GIF89a....".toByteArray(), "image/png", "Only JPEG, PNG or WebP"),
            Triple(svg, "image/svg+xml", "Only JPEG, PNG or WebP"),
            Triple(jpeg, "image/png", "doesn't match"),
            Triple(ByteArray(0), "image/png", "empty"),
            Triple(png + ByteArray(ImageRules.MAX_BYTES), "image/png", "at most 5 MB"),
        ).forEach { (bytes, type, message) ->
            val response = client.upload(id, bytes, type)
            assertEquals(HttpStatusCode.UnprocessableEntity, response.status, message)
            assertContains(response.bodyAsText(), message)
        }
        assertEquals(emptyList(), mediaFiles())
        assertEquals(emptyList(), pendingMedia(id))
    }

    @Test
    fun removeAndReorder_changeTheList() = h.app { client ->
        val id = data.exercise("Order ${h.run}", status = RowStatus.DRAFT)
        client.upload(id, png, "image/png")
        client.upload(id, jpeg, "image/jpeg")
        val (first, second) = h.sql {
            ExerciseMedia.selectAll().where { ExerciseMedia.exerciseId eq id }.orderBy(ExerciseMedia.position)
                .map { it[ExerciseMedia.objectPath] }
        }

        client.submitForm(
            "/exercises/$id/media/move",
            parameters {
                append("path", second)
                append("dir", "up")
            },
        ) { write(me) }
        val reordered = h.sql {
            ExerciseMedia.selectAll().where { ExerciseMedia.exerciseId eq id }.orderBy(ExerciseMedia.position)
                .map { it[ExerciseMedia.objectPath] }
        }
        assertEquals(listOf(second, first), reordered)

        client.submitForm("/exercises/$id/media/remove", parameters { append("path", second) }) { write(me) }
        val left = h.sql {
            ExerciseMedia.selectAll().where { ExerciseMedia.exerciseId eq id }.map { it[ExerciseMedia.objectPath] }
        }
        assertEquals(listOf(first), left)
    }

    @Test
    fun mediaIsServedToAdmins_only_andNeverOutsideTheMediaFolder() = h.app { client ->
        val id = data.exercise("Serve ${h.run}")
        client.upload(id, png, "image/png")
        val path = mediaFiles().single()

        val served = client.get("/media/$path") { session(me) }
        assertEquals(HttpStatusCode.OK, served.status)
        assertEquals(ContentType.Image.PNG, served.headers[HttpHeaders.ContentType]?.let(ContentType::parse))
        assertTrue(png.contentEquals(served.readRawBytes()))

        assertEquals("/login", client.get("/media/$path").headers[HttpHeaders.Location], "no session")
        listOf("/media/..%2F..%2Fetc%2Fpasswd", "/media/exercises/x/unknown.png", "/media/exercises/x/file.svg")
            .forEach { assertEquals(HttpStatusCode.NotFound, client.get(it) { session(me) }.status, it) }
    }
}
