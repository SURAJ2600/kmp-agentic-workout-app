// GET /v1/catalog?since=N — every exercise and program published or hidden after catalog version N, as the shared
// CatalogDeltaDto. Signed-in users only. Cheap to poll: the ETag names the (latest, since) pair, so a phone that is
// already up to date gets an empty 304 without the server reading any rows. Big answers are gzipped (the full
// catalog is ~1.2 MB of JSON, ~230 KB gzipped).
package app.yeahbuddy.server.routes

import app.yeahbuddy.server.catalog.CatalogRepository
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.compression.minimumSize
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

/** `private`: per user (behind auth), never in a shared cache. `no-cache`: always ask again, using the ETag. */
private const val CATALOG_CACHE_CONTROL = "private, no-cache"

// Below this many bytes gzip saves less than it costs.
private const val GZIP_MIN_BYTES = 1024L

/** [repository] is built on the first request: module() mounts routes before the database is connected. */
fun Route.catalogRoutes(repository: Lazy<CatalogRepository>) {
    authenticatedUser {
        route("/v1/catalog") {
            install(Compression) {
                gzip { minimumSize(GZIP_MIN_BYTES) }
            }
            get {
                val catalog = repository.value
                val since = call.request.queryParameters["since"]?.toLongOrNull()?.takeIf { it >= 0 }
                    ?: throw ApiException.badRequest("Query parameter 'since' must be a whole number >= 0")
                val latest = catalog.latestVersion()
                if (since == latest || call.ifNoneMatch(catalogETag(latest, since))) {
                    call.catalogHeaders(catalogETag(latest, since))
                    call.respond(HttpStatusCode.NotModified)
                    return@get
                }
                // The delta reads its own snapshot: if a Publish landed in between, its version wins in the ETag.
                val delta = catalog.delta(since)
                call.catalogHeaders(catalogETag(delta.version, since))
                call.respond(delta)
            }
        }
    }
}

/** Strong ETag for "the changes after [since], as of version [latest]". */
internal fun catalogETag(latest: Long, since: Long) = "\"catalog-$latest-$since\""

private fun ApplicationCall.catalogHeaders(etag: String) {
    response.header(HttpHeaders.ETag, etag)
    response.header(HttpHeaders.CacheControl, CATALOG_CACHE_CONTROL)
}

/** True when `If-None-Match` lists [etag] (a weak `W/` copy counts too: proxies weaken ETags when they gzip). */
private fun ApplicationCall.ifNoneMatch(etag: String): Boolean =
    request.headers.getAll(HttpHeaders.IfNoneMatch).orEmpty()
        .flatMap { it.split(',') }
        .any { it.trim().removePrefix("W/") == etag }
