// Health checks used by Docker/Cloud Run and by you with curl:
//   GET /healthz  liveness: 200 while the process answers. Never touches the database, so a database outage
//                 doesn't make the platform restart healthy containers.
//   GET /readyz   readiness: can this instance serve requests? For services that pass `isDbUp`, Postgres must
//                 answer too (`db` = up/down); when it doesn't, 503 so traffic goes elsewhere until it's back.
package app.yeahbuddy.server.core.http

import app.yeahbuddy.server.core.BuildInfo
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.healthRoutes(isDbUp: (suspend () -> Boolean)? = null) {
    get("/healthz") {
        call.respond(HealthResponse(status = "ok", version = BuildInfo.current.full))
    }
    get("/readyz") {
        val dbUp = isDbUp?.invoke()
        val ready = dbUp != false
        call.respond(
            if (ready) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable,
            HealthResponse(
                status = if (ready) "ok" else "unavailable",
                version = BuildInfo.current.full,
                db = dbUp?.let { if (it) "up" else "down" },
            ),
        )
    }
}
