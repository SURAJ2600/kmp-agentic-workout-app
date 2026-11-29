// Exercise images in the editor (s-ex-ed "Images" panel): upload, remove, reorder, and /media/* so admins can see
// them. Upload rules: at most 5 MB; JPEG, PNG or WebP by the declared type AND by the file's first bytes (a renamed
// .exe or an SVG with script never gets in); the file name the browser sends is ignored: the server makes the path
// (exercises/<slug>/<uuid>.<ext>), so nobody can write outside the media folder or overwrite another file.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.catalog.MediaPaths
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveMultipart
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.html.FlowContent
import kotlinx.html.InputType
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.id
import kotlinx.html.img
import kotlinx.html.input
import kotlinx.html.small
import kotlinx.html.span
import kotlinx.io.readByteArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** What an image upload may be. */
object ImageRules {
    const val MAX_BYTES = 5 * 1024 * 1024
    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
    private val WEBP = "WEBP".toByteArray()
    private const val WEBP_TAG_AT = 8 // RIFF <4-byte size> WEBP

    /** The file's real type from its first bytes: "jpg" | "png" | "webp", or null for anything else. */
    fun sniff(bytes: ByteArray): String? = when {
        bytes.startsWith(JPEG) -> "jpg"

        bytes.startsWith(PNG) -> "png"

        bytes.startsWith("RIFF".toByteArray()) && bytes.size >= WEBP_TAG_AT + WEBP.size &&
            bytes.copyOfRange(WEBP_TAG_AT, WEBP_TAG_AT + WEBP.size).contentEquals(WEBP) -> "webp"

        else -> null
    }

    /** The declared Content-Type that goes with each real type. */
    val declared = mapOf("jpg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp")

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
}

fun Route.mediaRoutes(ctx: AdminContext, exercises: ExerciseService) {
    post("/exercises/{id}/media") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val exercise = exercises.get(id) ?: return@post call.notFound()
        call.upload(ctx, exercises, exercise)
    }

    post("/exercises/{id}/media/remove") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val path = call.receiveParameters()["path"].orEmpty()
        // The file stays on disk: a published exercise keeps showing it until the next Publish.
        val updated = call.rejections { exercises.removeMedia(call.actor(), id, path) } ?: return@post
        call.respondMediaPanel(updated)
    }

    post("/exercises/{id}/media/move") {
        val id = call.uuidParam() ?: return@post call.notFound()
        val form = call.receiveParameters()
        val up = form["dir"] == "up"
        val updated = call.rejections { exercises.moveMedia(call.actor(), id, form["path"].orEmpty(), up) }
            ?: return@post
        call.respondMediaPanel(updated)
    }

    // Admins see drafts' images too, so the panel serves media itself (behind the same gate as every page).
    get("/media/{path...}") {
        val path = call.parameters.getAll("path").orEmpty().joinToString("/")
        val bytes = if (MediaPaths.isSafe(path)) ctx.media.read(path) else null
        val type = ImageRules.declared[path.substringAfterLast('.').replace("jpeg", "jpg")]
        if (bytes == null || type == null) return@get call.notFound()
        call.response.header("Cache-Control", "private, max-age=300")
        call.respondBytes(bytes, ContentType.parse(type))
    }
}

/** Checks the upload, stores it under a server-made path, then adds it to the exercise (or removes the file again). */
private suspend fun ApplicationCall.upload(ctx: AdminContext, exercises: ExerciseService, exercise: ExerciseEdit) {
    when (val upload = receiveImage()) {
        is Upload.Rejected -> respondMediaPanel(exercise, upload.message, HttpStatusCode.UnprocessableEntity)

        is Upload.Accepted -> {
            val path = MediaPaths.requireSafe("exercises/${exercise.slug}/${newId()}.${upload.ext}")
            ctx.media.put(path, upload.bytes, ImageRules.declared.getValue(upload.ext))
            var saved = false
            try {
                val updated = exercises.changeMedia(actor(), exercise.id, "exercise.media_add") {
                    it + MediaRef("image", path)
                }
                saved = true
                respondMediaPanel(updated)
            } finally {
                if (!saved) ctx.media.delete(path) // the database said no: don't leave an orphan file
            }
        }
    }
}

private const val PARSER_LIMIT = 6L * 1024 * 1024

internal sealed interface Upload {
    class Accepted(val bytes: ByteArray, val ext: String) : Upload

    class Rejected(val message: String) : Upload
}

private suspend fun ApplicationCall.receiveImage(): Upload {
    var result: Upload = Upload.Rejected("Choose an image to upload.")
    // The whole request is capped by http.maxBodyBytes (6 MB, 413 above it); the parser's own per-part limit sits at
    // that cap too, so a 5-6 MB file reaches the check below and gets a clear message instead of a parser error.
    receiveMultipart(formFieldLimit = PARSER_LIMIT).forEachPart { part ->
        if (part is PartData.FileItem && part.name == "file") {
            val bytes = part.provider().readRemaining(ImageRules.MAX_BYTES.toLong() + 1).readByteArray()
            val ext = ImageRules.sniff(bytes)
            result = when {
                bytes.isEmpty() -> Upload.Rejected("The file is empty.")

                bytes.size > ImageRules.MAX_BYTES -> Upload.Rejected("Images can be at most 5 MB.")

                ext == null -> Upload.Rejected("Only JPEG, PNG or WebP images.")

                part.contentType?.toString() != ImageRules.declared[ext] ->
                    Upload.Rejected("The file's type doesn't match its content.")

                else -> Upload.Accepted(bytes, ext)
            }
        }
        part.dispose()
    }
    return result
}

suspend fun ApplicationCall.respondMediaPanel(
    exercise: ExerciseEdit,
    error: String? = null,
    status: HttpStatusCode = HttpStatusCode.OK,
) = respondFragment(status) {
    mediaPanel(exercise, error)
    // The save form must carry the new updated_at, or its next save would look stale (409).
    input(InputType.hidden, name = "updated_at") {
        id = "updated-at"
        value = exercise.updatedAt.toString()
        attributes["hx-swap-oob"] = "true"
    }
}

fun FlowContent.mediaPanel(ex: ExerciseEdit, error: String? = null) {
    div("pnl") {
        id = "media-panel"
        div("pnl-h") {
            div("ht") {
                +"Images"
                small { +"${ex.media.size} · first one is the cover" }
            }
        }
        div("pnl-b g") {
            flash(error, error = true)
            div("media-grid") {
                ex.media.forEachIndexed { index, media ->
                    div("media-item") {
                        div("thumb lg has-img") { img(src = "/media/${media.path}", alt = "Image ${index + 1}") }
                        div("acts") {
                            mediaButton(ex.id, media.path, MOVE_UP, enabled = index > 0)
                            mediaButton(ex.id, media.path, MOVE_DOWN, enabled = index < ex.media.lastIndex)
                            mediaButton(ex.id, media.path, REMOVE, enabled = true)
                        }
                    }
                }
            }
            if (ex.media.isEmpty()) span("cap") { +"No images yet: the app shows a placeholder." }
            form(classes = "row ac gap8") {
                attributes["hx-post"] = "/exercises/${ex.id}/media"
                attributes["hx-encoding"] = "multipart/form-data"
                attributes["hx-target"] = "#media-panel"
                attributes["hx-swap"] = "outerHTML"
                input(InputType.file, name = "file", classes = "in sm") {
                    accept = "image/jpeg,image/png,image/webp"
                    attributes["aria-label"] = "Image file"
                    required = true
                }
                button(classes = "btn sm") { +"Upload" }
            }
            span("cap") { +"JPEG, PNG or WebP, up to 5 MB." }
        }
    }
}

/** One image button: which POST it makes and what it shows. */
private class MediaAction(val action: String, val text: String, val label: String, val extra: Map<String, String>)

private val MOVE_UP = MediaAction("move", "↑", "Move earlier", mapOf("dir" to "up"))
private val MOVE_DOWN = MediaAction("move", "↓", "Move later", mapOf("dir" to "down"))
private val REMOVE = MediaAction("remove", "Remove", "Remove image", emptyMap())

private fun FlowContent.mediaButton(id: UUID, path: String, button: MediaAction, enabled: Boolean) {
    button(classes = "btn sm ghost") {
        attributes["aria-label"] = button.label
        attributes["hx-post"] = "/exercises/$id/media/${button.action}"
        attributes["hx-target"] = "#media-panel"
        attributes["hx-swap"] = "outerHTML"
        attributes["hx-vals"] = buildJsonObject {
            put("path", path)
            button.extra.forEach { (k, v) -> put(k, v) }
        }.toString()
        disabled = !enabled
        +button.text
    }
}
