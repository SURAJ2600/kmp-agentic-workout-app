// Worker service: background jobs. M11 adds the nightly memory consolidation, M17 the privacy jobs (WorkerWiring
// decides, from APP_ENV, whether the job endpoints exist at all). Shutdown order (plan M11 §4 row 4):
//   ApplicationStopping -> drain the export poller and the task queue (cancel + join: a build's transaction ends,
//                          leases released, spend settled by the gateway)
//   ApplicationStopped  -> close the AI clients, then the DB pools
package app.repcoach.server.worker

import app.repcoach.server.ai.AiSettings
import app.repcoach.server.ai.AiWiring
import app.repcoach.server.core.auth.DeployEnv
import app.repcoach.server.core.auth.FirebaseAdmin
import app.repcoach.server.core.auth.FirebaseConfig
import app.repcoach.server.core.db.Database
import app.repcoach.server.core.db.DbConfig
import app.repcoach.server.core.installServiceBasics
import app.repcoach.server.worker.privacy.Anonymiser
import app.repcoach.server.worker.privacy.FirebaseAccountEraser
import app.repcoach.server.worker.privacy.PrivacyJobsConfig
import app.repcoach.server.worker.privacy.PrivacyWiring
import app.repcoach.server.worker.privacy.privacyRoutes
import app.repcoach.server.worker.tasks.taskRoutes
import com.google.firebase.auth.FirebaseAuth
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.ApplicationStopping
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking

fun Application.module() {
    val config = environment.config
    val env = DeployEnv.parse(config.propertyOrNull("app.env")?.getString())
    if (!WorkerWiring.jobsEnabled(env)) {
        configureWorker(jobs = null)
        return
    }
    // Runs Flyway migrations as the owner (db.migrate.*), then works as app_worker (db.*).
    val db = Database.connect(app = DbConfig.from(config), migrate = DbConfig.migrationFrom(config))
    val ai = AiWiring.create(settings = AiSettings.from(config), env = env, db = { db.exposed })
    // The hard delete's own login: app_privacy, the only role that may delete accounts and anonymise ai_calls.
    val privacyDb = Database.open(PrivacyWiring.privacyDbConfig(config))
    val firebase = FirebaseAuth.getInstance(FirebaseAdmin.app(FirebaseConfig.from(config)))
    val privacy = PrivacyWiring.jobs(
        config = PrivacyJobsConfig.from(config),
        workerDb = db.exposed,
        privacyDb = privacyDb.exposed,
        anonymiser = Anonymiser.from(config, env),
        erasers = listOf(FirebaseAccountEraser(firebase)),
    )
    val jobs = WorkerWiring.jobs(MemoryJobsConfig.from(config), db.exposed, ai.gateway, privacy)
    configureWorker(jobs, isDbUp = { db.isUp() })
    installShutdown(jobs, listOf(ai, privacyDb, db))
    jobs.start()
}

/** [jobs] = null: /healthz only (no job endpoints). */
fun Application.configureWorker(jobs: WorkerJobs?, isDbUp: (suspend () -> Boolean)? = null) {
    installServiceBasics(isDbUp)
    if (jobs != null) {
        routing {
            taskRoutes(jobs.memory, jobs.queue)
            privacyRoutes(jobs.privacy)
        }
    }
}

/** Drains [jobs] while everything is still open, then closes [resources] in order. */
fun Application.installShutdown(jobs: WorkerJobs, resources: List<AutoCloseable>) {
    monitor.subscribe(ApplicationStopping) { runBlocking { jobs.drain() } }
    monitor.subscribe(ApplicationStopped) { resources.forEach { it.close() } }
}
