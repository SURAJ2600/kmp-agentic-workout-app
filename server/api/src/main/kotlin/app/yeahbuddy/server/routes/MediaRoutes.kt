// GET /media/{path} — exercise images from the local media folder (infra/local/media), for local and dev runs ONLY.
// In staging/prod the route does not exist at all (404): a bucket behind a CDN serves the same paths (M19).
// No sign-in needed: image loaders (Coil, AsyncImage) don't send tokens, and the images are public in the cloud too.
// Path safety lives in LocalDiskMediaStore.fileFor: only server-made paths ("exercises/x/0.jpg"), never "..", and the
// resolved file must sit inside the media folder.
package app.yeahbuddy.server.routes

import app.yeahbuddy.server.catalog.LocalDiskMediaStore
import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.defaultForFilePath
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.http.content.LocalPathContent
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import java.nio.file.Files
import java.nio.file.Path

// Paths never change content (a new image gets a new path), so phones may keep them for a day.
private const val MEDIA_CACHE_CONTROL = "public, max-age=86400"

/**
 * The local media folder (`media.dir`, env MEDIA_DIR) — but only when `app.env` (APP_ENV) is local or dev.
 * Anywhere else, or with no folder configured, null: /media/{path} is then not mounted.
 */
fun localMediaStore(config: ApplicationConfig): LocalDiskMediaStore? {
    val env = DeployEnv.parse(config.propertyOrNull("app.env")?.getString())
    if (env != DeployEnv.LOCAL && env != DeployEnv.DEV) return null
    val dir = config.propertyOrNull("media.dir")?.getString()?.trim()?.ifEmpty { null }
    return dir?.let { LocalDiskMediaStore(Path.of(it)) }
}

fun Route.mediaRoutes(store: LocalDiskMediaStore) {
    get("/media/{path...}") {
        val path = call.parameters.getAll("path").orEmpty().joinToString("/")
        val file = store.fileFor(path)?.takeIf { Files.isRegularFile(it) }
            ?: throw ApiException.notFound("No such media file")
        call.response.header(HttpHeaders.CacheControl, MEDIA_CACHE_CONTROL)
        call.respond(LocalPathContent(file, ContentType.defaultForFilePath(file.fileName.toString())))
    }
}
