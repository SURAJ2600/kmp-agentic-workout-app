// The privacy job endpoints (plan M17-interfaces §1). Like the memory ones: mounted only with APP_ENV=local, and only
// for callers on this machine (scripts/privacy-run.sh). M19: Cloud Scheduler with an OIDC token.
//   POST /jobs/privacy/exports      -> 200 {"processed": n, "failed": m}   build every queued export now
//   POST /jobs/privacy/hard-delete  -> 200 {"processed": n, "failed": m}   erase every account that is due
//   POST /jobs/privacy/retention    -> 200 {"processed": n, "failed": m}   old rows deleted + inactive guests purged
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.worker.tasks.requireLoopback
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import org.slf4j.LoggerFactory

fun Route.privacyRoutes(privacy: PrivacyJobs) {
    post("/jobs/privacy/exports") {
        call.requireLoopback()
        call.respond(privacy.exports.runQueued())
    }
    post("/jobs/privacy/hard-delete") {
        call.requireLoopback()
        call.respond(privacy.hardDelete.runDue())
    }
    post("/jobs/privacy/retention") {
        call.requireLoopback()
        val rows = privacy.retention.run()
        val guests = privacy.guestPurge.run()
        log.info(
            "privacy_retention chat={} exports={} idempotency_keys={} guests={} guest_failures={}",
            rows.chat,
            rows.exports,
            rows.idempotencyKeys,
            guests.processed,
            guests.failed,
        )
        call.respond(JobRunResponse(rows.total + guests.processed, guests.failed))
    }
}

private val log = LoggerFactory.getLogger("app.yeahbuddy.server.worker.privacy.PrivacyRoutes")
