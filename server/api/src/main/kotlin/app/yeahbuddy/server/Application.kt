// Server entry point. EngineMain (see build.gradle.kts) reads application.conf, then calls `module()`.
// `module()` wires real dependencies; `configureApi()` is the testable part (tests pass fakes).
package app.yeahbuddy.server

import app.yeahbuddy.model.ConfigResponse
import app.yeahbuddy.server.ai.AiApi
import app.yeahbuddy.server.ai.AiSettings
import app.yeahbuddy.server.ai.AiWiring
import app.yeahbuddy.server.catalog.CatalogRepository
import app.yeahbuddy.server.companion.CompanionApi
import app.yeahbuddy.server.companion.CompanionConfig
import app.yeahbuddy.server.companion.companionRoutes
import app.yeahbuddy.server.core.AppConfig
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.auth.FirebaseAdmin
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.auth.installApiAuth
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.http.ExposedIdempotencyStore
import app.yeahbuddy.server.core.installServiceBasics
import app.yeahbuddy.server.identity.IdentityApi
import app.yeahbuddy.server.identity.IdentityRepository
import app.yeahbuddy.server.identity.IdentityService
import app.yeahbuddy.server.identity.identityRoutes
import app.yeahbuddy.server.memory.MemoryHealthData
import app.yeahbuddy.server.memory.MemoryService
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.memoryRoutes
import app.yeahbuddy.server.routes.catalogRoutes
import app.yeahbuddy.server.routes.configRoutes
import app.yeahbuddy.server.routes.localMediaStore
import app.yeahbuddy.server.routes.mediaRoutes
import app.yeahbuddy.server.training.SyncRepository
import app.yeahbuddy.server.training.SyncService
import app.yeahbuddy.server.training.syncRoutes
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.routing.routing

fun Application.module() {
    // Plugins (and Sentry) go in first so a failing DB start-up is reported too. Requests only arrive after
    // module() returns, so the health check never sees `db` before it is set.
    lateinit var db: Database
    val config = environment.config
    // Decided now, not on first use: an unsafe AI setup (dev code or no key outside local/dev) stops start-up.
    val ai = AiWiring.create(
        settings = AiSettings.from(config),
        env = DeployEnv.parse(config.propertyOrNull("app.env")?.getString()),
        db = { db.exposed },
    )
    // Built on first use (after `db` connects). Chat turns run in its own scope, cancelled when the server stops.
    val companion = lazy { CompanionApi(db.exposed, ai.gateway, CompanionConfig.from(config)) }
    configureApi(
        appConfig = AppConfig.from(config),
        isDbUp = { db.isUp() },
        // Firebase Admin; refuses to start if the emulator is pointed at a real project (FirebaseConfig).
        auth = FirebaseAdmin.apiAuth(config),
        // Built on first use, i.e. after `db` below is connected (requests only arrive after module() returns).
        identity = lazy {
            IdentityApi(
                service = IdentityService(
                    // Withdrawal wipe and onboarding injuries go to the memory module (M11), which owns memory.*.
                    IdentityRepository(db.exposed, MemoryHealthData),
                    FirebaseAdmin.sessionRevoker(config),
                    companionOf = { uid -> companion.value.companions.find(uid) },
                ),
                idempotency = ExposedIdempotencyStore(db.exposed),
            )
        },
        catalog = lazy { CatalogRepository(db.exposed, config.property("media.baseUrl").getString()) },
        sync = lazy { SyncService(SyncRepository(db.exposed)) },
        ai = ai,
        companion = companion,
        // Q23: an injury/gear change on the Memory screen withdraws older plan cards too, like the coach's tools.
        memory = lazy {
            MemoryService(MemoryStore(db.exposed, onSafetyFact = companion.value.cards::dismissProposed))
        },
    )

    // Runs Flyway migrations as the owner (db.migrate.*), then serves requests as app_api (db.*).
    db = Database.connect(
        app = DbConfig.from(environment.config),
        migrate = DbConfig.migrationFrom(environment.config),
    )
    monitor.subscribe(ApplicationStopped) {
        // Companion first: its close() waits for running turns to settle spend and save, which needs ai + db open.
        if (companion.isInitialized()) companion.value.close()
        ai.close()
        db.close()
    }
}

/**
 * [identity] / [catalog] / [sync] = null leave out /v1/me* / /v1/catalog / /v1/sync (HTTP-only tests without a
 * database); /v1/config then reports catalog version 0. /media/{path} is mounted only in local/dev with a media
 * folder (localMediaStore). [ai] = null leaves kill switches at their defaults (all on); its dev routes exist only
 * when AiWiring found the dev extension (local/dev runs and tests, never the image). [companion] = null leaves out
 * /v1/companion*. [memory] = null leaves out /v1/memories.
 */
fun Application.configureApi(
    appConfig: AppConfig,
    isDbUp: suspend () -> Boolean,
    auth: ApiAuth,
    identity: Lazy<IdentityApi>? = null,
    catalog: Lazy<CatalogRepository>? = null,
    sync: Lazy<SyncService>? = null,
    ai: AiApi? = null,
    companion: Lazy<CompanionApi>? = null,
    memory: Lazy<MemoryService>? = null,
) {
    installServiceBasics(isDbUp)
    installApiAuth(auth) // routes opt in with authenticatedUser { } (App Check, ID token, rate limit)
    val media = localMediaStore(environment.config)
    routing {
        configRoutes(
            appConfig,
            catalogVersion = { catalog?.value?.latestVersion() ?: 0 },
            killSwitches = { ai?.configKillSwitches() ?: ConfigResponse.KillSwitches() },
        )
        identity?.let { identityRoutes(it) }
        catalog?.let { catalogRoutes(it) }
        sync?.let { syncRoutes(it) }
        media?.let { mediaRoutes(it) }
        companion?.let { companionRoutes(it) }
        memory?.let { memoryRoutes(it) }
        ai?.devExtension?.let { dev -> authenticatedUser { with(dev) { devRoutes(ai.gateway) } } }
    }
}

private suspend fun AiApi.configKillSwitches(): ConfigResponse.KillSwitches =
    killSwitches.snapshot().configSwitches().let { ConfigResponse.KillSwitches(it.companion, it.photo) }
