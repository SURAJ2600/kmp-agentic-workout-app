// Admin service entry point (port 8090). `module()` wires the real things (Postgres as app_admin, Firebase Admin SDK
// against the Auth emulator locally, the bootstrap super admin); `configureAdmin()` is the testable part.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.core.auth.FirebaseAdmin
import app.yeahbuddy.server.core.auth.FirebaseConfig
import app.yeahbuddy.server.core.auth.FirebaseIdTokenVerifier
import app.yeahbuddy.server.core.auth.installIpRateLimit
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.installServiceBasics
import com.google.firebase.auth.FirebaseAuth
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking

fun Application.module() {
    val config = environment.config
    val adminConfig = AdminConfig.from(config)
    // Refuses to start if the emulator is pointed at a real project or APP_ENV isn't local/dev (FirebaseConfig).
    val firebase = FirebaseAdmin.app(FirebaseConfig.from(config))
    // Flyway migrates as the owner (db.migrate.*), then the pool logs in as app_admin (db.*).
    val db = Database.connect(app = DbConfig.from(config), migrate = DbConfig.migrationFrom(config))
    monitor.subscribe(ApplicationStopped) { db.close() }

    val ctx = AdminContext(
        db = AdminDb(db.exposed),
        config = adminConfig,
        idTokens = FirebaseIdTokenVerifier(FirebaseAuth.getInstance(firebase)),
    )
    runBlocking { bootstrapSuperAdmin(ctx.db, adminConfig.bootstrapEmail) }
    configureAdmin(ctx, isDbUp = { db.isUp() })
}

fun Application.configureAdmin(ctx: AdminContext, isDbUp: (suspend () -> Boolean)? = null) {
    installServiceBasics(isDbUp, ctx.config.pageSecurity)
    installIpRateLimit(ctx.config.signInPerMinute) // POST /session only (loginRoutes)
    routing {
        staticResources("/static", "static")
        get("/") { call.respondRedirect(HOME) }
        loginRoutes(ctx)
        mfaRoutes(ctx)
        val exercises = ExerciseService(ctx)
        val publish = PublishService(ctx)
        val ai = AiService(ctx)
        val companion = CompanionService(ctx)
        // Content, the AI and coach pages (read), the reports queue and the audit log: every admin.
        // Admins & roles, AI changes, coach persona and limit changes: super admins only.
        requireAdmin(ctx) {
            exerciseRoutes(exercises, publish)
            mediaRoutes(ctx, exercises)
            programRoutes(ProgramService(ctx), exercises)
            publishRoutes(publish)
            auditRoutes(AuditService(ctx))
            aiReadRoutes(ai, AiUsageService(ctx))
            companionReadRoutes(companion)
            reportRoutes(companion) // the reports queue is moderation work: every admin
        }
        requireAdmin(ctx, AdminRole.SUPER_ADMIN) {
            adminsRoutes(AdminsService(ctx))
            aiWriteRoutes(ai)
            companionWriteRoutes(companion)
        }
    }
}
