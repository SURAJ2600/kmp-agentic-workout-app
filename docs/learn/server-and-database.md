# Server and database — how the backend works, and how to build it by hand

Read [kmp-project-guide.md](kmp-project-guide.md) first (it explains how `:shared` reaches the server) and
have Docker running ([mac-setup.md §7](mac-setup.md)). Every file and line quoted here is from this repo.

**Android translation table** (keep it in mind for the whole guide):

| On Android you know… | On the server here | Where |
|---|---|---|
| Retrofit *interface* (client side) | Ktor **routes** (the server side of the same URLs) | `server/api/…/routes/` |
| `Application.onCreate()` | `Application.module()` | `Application.kt` |
| OkHttp interceptors | Ktor **plugins** (CallId, StatusPages, ContentNegotiation) | `Plugins.kt` |
| Room database | **Postgres** (a separate program, in Docker locally) | `infra/local/docker-compose.yml` |
| Room `@Entity` / DAO | **Exposed** `Table` object + DSL queries | `db/Users.kt` |
| Room `Migration(1, 2)` | **Flyway** `V001__init.sql`, `V002__…sql` | `server/migrations/` |
| `BuildConfig` fields | `application.conf` + environment variables | `resources/application.conf` |
| Robolectric / MockWebServer tests | Ktor `testApplication` + Testcontainers | `src/test/` |
| OkHttp `Authenticator` adding a token | Ktor **`authenticate("firebase")`** checking the token | `server/core/…/auth/` (§15) |
| APK | container **image** built by Jib | `jibDockerBuild` |

---

## 1. The big picture

```
 curl / Android / iOS
        │  HTTP GET /v1/config
        ▼
┌─────────────── server/api (Ktor, Netty engine, JDK 21) ───────────────┐
│ Plugins: CallId (X-Request-Id) → ContentNegotiation (JSON) → StatusPages│
│ Routing: healthRoutes(isDbUp)   configRoutes(appConfig)                 │
│ db/Database: HikariCP pool (5) → Flyway (on start) → Exposed queries    │
└────────────────────────────────────────┬───────────────────────────────┘
                                         │ JDBC  jdbc:postgresql://localhost:5432/yeahbuddy
                                         ▼
                         Postgres 16 + pgvector  (Docker: pgvector/pgvector:pg16)
```

Modules (from `settings.gradle.kts`):
- `:server:api` — the Ktor app (`kotlin-jvm`, `application`, `jib` plugins).
- `:server:migrations` — only SQL files, as a plain `java-library` jar.
- `:server:modules:ai` — the AI gateway (M09): schema `ai` (V011), OpenRouter client, spend guard, kill switches. Guide: [ai-gateway.md](ai-gateway.md).
- `:shared` — its **JVM target** gives the server the same `@Serializable` models the apps use.

## 2. Ktor app structure

### 2.1 How it starts: `EngineMain` + `application.conf`
`server/api/build.gradle.kts`:
```kotlin
application {
    mainClass = "io.ktor.server.netty.EngineMain" // reads src/main/resources/application.conf
}
```
1. `./gradlew :server:api:run` starts the JVM with `EngineMain` as `main()`.
2. `EngineMain` reads `application.conf` (HOCON format: a relaxed JSON).
3. It starts a Netty web server on `ktor.deployment.port` (8080, or `$PORT`).
4. It calls each function listed in `ktor.application.modules` →
   `app.yeahbuddy.server.ApplicationKt.module` (Kotlin turns top-level functions in `Application.kt` into
   a class named `ApplicationKt`).

**Android analogy:** `EngineMain` is like the Android framework creating your `Application` class from
the manifest; `application.conf` is the manifest.

### 2.2 `module()` vs `configureApi()` — the testing split
`Application.kt`:
```kotlin
fun Application.module() {
    val db = Database.connect(DbConfig.from(environment.config)) // runs Flyway migrations on start
    monitor.subscribe(ApplicationStopped) { db.close() }
    configureApi(appConfig = AppConfig.from(environment.config), isDbUp = db::isUp)
}

fun Application.configureApi(appConfig: AppConfig, isDbUp: suspend () -> Boolean) {
    installPlugins()
    routing {
        healthRoutes(isDbUp)
        configRoutes(appConfig)
    }
}
```
- `module()` = **real wiring**: opens the DB, reads config, closes the pool on shutdown.
- `configureApi()` = **everything testable**: plugins + routes, taking plain values and functions.
  Tests call `configureApi(...)` with a fake `isDbUp = { true }` — no Postgres needed.

This is constructor injection by hand. **Android analogy:** a ViewModel that takes a `Repository`
interface so tests can pass a fake. There's no Koin on the server yet; plain parameters are enough.

### 2.3 Typed config: `AppConfig.kt`
`AppConfig.from(config)` reads `app.minAppVersion.ios` / `.android` once, so routes never touch raw
config strings. `DbConfig.from(config)` does the same for `db.url`, `db.user`, `db.password`.

## 3. Plugins (`Plugins.kt`)

A Ktor **plugin** wraps every request, like an OkHttp interceptor on the server side.

| Plugin | What it does here |
|---|---|
| `ContentNegotiation { json() }` | Turns `@Serializable` objects into JSON responses and JSON bodies into objects (kotlinx.serialization). |
| `CallId` | Reads `X-Request-Id` from the request, or generates a UUID; checks it's non-blank and ≤ 64 chars; **echoes it back** in the response header. |
| `StatusPages` | Turns failures into one JSON error shape (below). |

**The error shape** (same as the OpenAPI `Error` schema in `docs/6-openapi.yaml`):
```json
{"error":{"code":"not_found","message":"No route for /nope","requestId":"req-123"}}
```

| Situation | HTTP status | `code` |
|---|---|---|
| No route matched | 404 | `not_found` |
| `BadRequestException` (e.g. bad JSON body) | 400 | `validation_failed` |
| Any other exception (logged with stack trace) | 500 | `internal` (message: "Something went wrong" — never leak internals) |

`ApplicationCall.respondError(status, code, message)` builds it, using `callId` as `requestId`.
**Why a request id?** When a user reports a bug, the id in the app's error links straight to the
server log line for that request.

Try it:
```sh
curl -i -H "X-Request-Id: req-123" localhost:8080/nope   # -i shows headers: 404 + X-Request-Id: req-123
```

## 4. Routes, and sharing models through `:shared`

| Route | File | Returns |
|---|---|---|
| `GET /healthz` | `routes/HealthRoutes.kt` | `{"status":"ok","db":"up"}` — always 200 if the process is alive; `db` is `"down"` if `SELECT 1` fails |
| `GET /v1/config` | `routes/ConfigRoutes.kt` | `ConfigResponse` — min app versions, `helpVersion`, `catalogVersion`, `dailyCredits` (50), `trialDailyCredits` (10), links |

Each route file is an **extension function on `Route`** (`fun Route.configRoutes(appConfig: AppConfig)`)
and is registered in `configureApi`'s `routing { }` block.

**Shared models:** `ConfigResponse` lives in `shared/src/commonMain/kotlin/app/yeahbuddy/model/ConfigResponse.kt`.
The server depends on `implementation(project(":shared"))`; Gradle picks the **JVM variant** of `:shared`
because `shared/build.gradle.kts` declares `jvm { }`. The server *encodes* `ConfigResponse` and the apps'
`ApiClient.getConfig()` *decodes* the very same class, so a renamed field breaks the build instead of the
app. `ApiTest.config_returnsSharedConfigResponse` proves it by decoding the response with that class.

```sh
curl -s localhost:8080/v1/config | jq      # pretty-print the config response
```

## 5. Postgres basics for an Android developer

Postgres is a database **server**: a separate program you connect to over the network, unlike SQLite/Room
which is a file inside the app.

| Term | Meaning | In this repo |
|---|---|---|
| database | a top-level container you connect to | `yeahbuddy` |
| **schema** | a folder of tables inside a database (namespacing) | `identity` (more planned: `catalog`, `training`, …) |
| table | rows and columns | `identity.users` |
| role / user | a login with permissions | `yeahbuddy` locally |
| **extension** | a plug-in that adds types/functions | `citext`, `pgcrypto`, `vector` |

Column types you'll meet:

| Type | What | Why we use it |
|---|---|---|
| `text` | any-length string | Postgres has no speed difference between `varchar(n)` and `text` |
| `timestamptz` | a moment in time, stored in UTC | every timestamp; never "local time without zone" |
| `citext` | case-insensitive text | emails: `Lifter@Example.com` = `lifter@example.com` (proved in `DatabaseIT`) |
| `uuid` | 128-bit id | planned ids (UUIDv7, generated in Kotlin) |
| `vector` | embedding (from pgvector) | planned: companion memory search (M11) |

Extensions in V001: `citext` (case-insensitive text), `pgcrypto` (`gen_random_uuid()`, hashing),
`vector` (pgvector). That's why the Docker image is `pgvector/pgvector:pg16`, not plain `postgres:16`.

Useful `psql` commands (the Postgres command-line client):
```
\l                       list databases
\dn                      list schemas
\dt identity.*           list tables in the identity schema
\d identity.users        describe a table (columns, types, indexes)
\dx                      list installed extensions
SELECT * FROM flyway_schema_history;   which migrations ran
\q                       quit
```

## 6. Local Postgres with Docker Compose

`infra/local/docker-compose.yml`, line by line:

| Part | Value | Meaning |
|---|---|---|
| `name: yeahbuddy` | | prefixes container/volume names (`yeahbuddy-postgres-1`, `yeahbuddy_pgdata`) |
| `postgres.image` | `pgvector/pgvector:pg16` | Postgres 16 with pgvector built in; runs natively on Apple Silicon |
| `ports` | `${POSTGRES_PORT:-5432}:5432` | Mac port → container port; `:-5432` means "5432 unless `.env` says otherwise" |
| `environment` | `POSTGRES_DB/USER/PASSWORD`, default `yeahbuddy` each | the image creates this DB and user on first start |
| `volumes` | `pgdata:/var/lib/postgresql/data` | data lives in a named volume, so it survives `down` |
| `healthcheck` | `pg_isready -U … -d …` every 5 s | Docker shows the container as "healthy" once Postgres accepts connections (`$$` escapes `$` in compose) |
| `mailpit` | `axllent/mailpit`, ports 8025 (web UI) + 1025 (SMTP) | fake email inbox |
| `firebase-auth` | built from `infra/local/firebase/`, ports 9099 (Auth API) + 4000 (UI) on 127.0.0.1 | **Firebase Auth emulator**: fake Firebase sign-in for the apps and the server (M02, §15) |

Overrides go in `infra/local/.env` (copy `.env.example`; `.env` is git-ignored).

```sh
cp infra/local/.env.example infra/local/.env                                   # optional: your own overrides
docker compose -f infra/local/docker-compose.yml up -d postgres                # start Postgres (detached)
docker compose -f infra/local/docker-compose.yml ps                            # should say "healthy"
docker compose -f infra/local/docker-compose.yml exec postgres psql -U app_owner yeahbuddy   # SQL prompt inside the container
docker compose -f infra/local/docker-compose.yml stop                          # pause (containers kept)
docker compose -f infra/local/docker-compose.yml down                          # remove containers, KEEP data
docker compose -f infra/local/docker-compose.yml down -v                       # RESET: also delete the volume
```

> **Gotcha:** the `POSTGRES_*` variables only take effect when the volume is **empty** (first start). If you
> change the password later, the old one still applies until you reset with `down -v`.

## 7. Flyway migrations

**What:** Flyway applies numbered SQL files to the database, once each, in order, and remembers which ran
in a table called `flyway_schema_history`. **Android analogy:** Room's `Migration(1, 2)`, but plain SQL
files, and the "version" is the file name.

### 7.1 Naming rules
```
V001__init.sql
│ │  │ └── description (underscores = spaces)
│ │  └──── TWO underscores
│ └─────── version number (we zero-pad: V001, V002, … so they sort nicely)
└───────── V = versioned migration (runs once)
```

### 7.2 `V001__init.sql` walkthrough
```sql
CREATE EXTENSION IF NOT EXISTS citext;    -- case-insensitive text (emails)
CREATE EXTENSION IF NOT EXISTS pgcrypto;  -- gen_random_uuid(), hashing
CREATE EXTENSION IF NOT EXISTS vector;    -- pgvector embeddings for the AI coach
CREATE SCHEMA IF NOT EXISTS identity;     -- a "folder" for account tables
CREATE TABLE identity.users (
    id         text PRIMARY KEY,                         -- Firebase Auth UID (a string, not a UUID)
    email      citext,                                   -- nullable: guests have no email
    created_at timestamptz NOT NULL DEFAULT now()        -- the DB fills it in
);
```

### 7.3 How the server runs them
1. `server/migrations/build.gradle.kts` is just `java-library`. Its `src/main/resources/db/migration/*.sql`
   end up **inside its jar** at `db/migration/`.
2. `server/api` adds it with `runtimeOnly(project(":server:migrations"))` → the jar is on the runtime classpath.
3. On start, `Database.connect()` runs:
   ```kotlin
   Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
   ```
   Flyway scans the classpath, compares with `flyway_schema_history`, and runs only new files.
   The server only starts serving once migrations succeed.

### 7.4 The golden rule: never edit a migration that ran
Flyway stores a **checksum** of each file it ran. Edit `V001` after it ran and the next start fails with a
checksum mismatch — and other machines (staging, prod) have already run the old text. Always add a new
file, `V002__something.sql`. Locally only, if you really must rewrite history: `down -v` to wipe the DB.

## 8. Exposed + HikariCP

### 8.1 HikariCP — the connection pool
Opening a Postgres connection is slow (network + login). A **pool** keeps a few open and lends them out.
`Database.kt`:
```kotlin
HikariConfig().apply {
    jdbcUrl = config.url; username = config.user; password = config.password
    maximumPoolSize = 5 // small on purpose: managed Postgres plans cap connections
}
```
Why 5: the design plans up to 10 API instances × 5 = 50 connections, which a small Cloud SQL instance can take.

### 8.2 Exposed — Kotlin SQL
`db/Users.kt` **describes** the table that Flyway created (Exposed does *not* create tables here):
```kotlin
object Users : Table("identity.users") {
    val id = text("id")
    val email = text("email").nullable()   // citext in Postgres; text is fine from Kotlin
    val createdAt = timestampWithTimeZone("created_at")
    override val primaryKey = PrimaryKey(id)
}
```
Queries run inside `transaction(db.exposed) { … }` (see `DatabaseIT`: `Users.insert { … }`, `Users.selectAll().count()`).
Note the Exposed **1.x** package names: `org.jetbrains.exposed.v1.core.Table`, `org.jetbrains.exposed.v1.jdbc.insert`.
Many tutorials still show the old `org.jetbrains.exposed.sql.*` packages.

### 8.3 `Database.kt` walkthrough
1. `connect(config)`: create the Hikari pool → run Flyway → wrap the pool in an Exposed `Database`.
2. `isUp()`: `SELECT 1` inside `withContext(Dispatchers.IO)`. **Why IO?** JDBC *blocks* the thread; Ktor
   handles requests on a few shared threads, so blocking calls must hop to the IO pool (same rule as
   Room's blocking calls off the main thread).
3. `close()`: closes the pool; `module()` calls it on `ApplicationStopped`.

## 9. Testing the server

```sh
./gradlew :server:api:test        # runs ApiTest + DatabaseIT (JUnit 6 platform)
```

### 9.1 `ApiTest` — fast, no database
```kotlin
testApplication {
    environment { config = MapApplicationConfig() }   // empty config: do NOT load application.conf
    application { configureApi(AppConfig("1.2.0", "1.3.0"), isDbUp = { dbUp }) }
    client.get("/healthz")
}
```
- `testApplication` runs the whole Ktor pipeline **in memory** (no port, no Netty).
- The empty `MapApplicationConfig()` matters: without it Ktor would load `application.conf`, call `module()`
  and try to connect to a real DB.
- Covered: healthz up/down, `/v1/config` decodes into the shared `ConfigResponse`, unknown route → error
  shape with the echoed request id.

### 9.2 `DatabaseIT` — real Postgres via Testcontainers
- **Testcontainers** starts a throwaway Docker container for the test and deletes it afterwards.
- It uses the **same image** as local dev: `pgvector/pgvector:pg16` (`asCompatibleSubstituteFor("postgres")`
  tells Testcontainers it's a Postgres image).
- The test runs the real `Database.connect(...)` → Flyway runs V001 → inserts a user with a mixed-case email
  → finds it with a lower-case query (proves `citext`).
- `@Testcontainers(disabledWithoutDocker = true)`: with Docker off, the test is **skipped**, not failed.

> **Gotcha:** a green `:server:api:test` with Docker off means `DatabaseIT` didn't run. Check the report at
> `server/api/build/reports/tests/test/index.html`.

## 10. Configuration and environment variables

`application.conf` uses HOCON's override trick: `url = "…"` then `url = ${?DATABASE_URL}` means "use the env
var if it's set, else keep the default". Defaults match Docker Compose, so `./gradlew :server:api:run` just works.

| Env var | Config key | Default |
|---|---|---|
| `PORT` | `ktor.deployment.port` | `8080` (Cloud Run sets `PORT` itself) |
| `DB_URL` / `DB_USER` / `DB_PASSWORD` | `db.*` | local Docker Postgres as `app_api` |
| `FLYWAY_USER` / `FLYWAY_PASSWORD` | `db.flyway.*` | `app_owner` (migrations run as the owner) |
| `APP_ENV` | `app.env` | `local` from `./gradlew :server:api:run`; must be `local`/`dev` to use the Auth emulator |
| `FIREBASE_PROJECT_ID` | `firebase.projectId` | `demo-yeahbuddy` (a `demo-` project exists only in the emulator) |
| `FIREBASE_AUTH_EMULATOR_HOST` | read by the Firebase Admin SDK | `localhost:9099` from the `run` task; **never set in staging/prod** |
| `APP_CHECK_MODE` | `appCheck.mode` | `monitor` (`off` / `monitor` / `enforce`) |
| `RATE_LIMIT_PER_MINUTE` | `rateLimit.perMinute` | `60` |
| `APP_LINK_TERMS` / `APP_LINK_PRIVACY` / `APP_LINK_SUPPORT` | `app.links.*` | `.invalid` placeholders until the domain exists (M19) |
| `MIN_APP_VERSION_IOS` / `MIN_APP_VERSION_ANDROID` | `app.minAppVersion.*` | `1.0.0` |

```sh
PORT=8090 ./gradlew :server:api:run                        # run on another port
set -a; source infra/local/.env; set +a; ./gradlew :server:api:run   # export every var in .env, then run
```
Logging: `logback.xml` prints one line per event to stdout (containers collect stdout); Hikari and Netty are
quieted to `WARN`.

## 11. Building the container with Jib

**Jib** builds a container image straight from Gradle, **without a Dockerfile**. Config in `server/api/build.gradle.kts`:
base image `eclipse-temurin:21-jre`, image name `yeahbuddy-api`, main class `EngineMain`, port 8080.

```sh
./gradlew :server:api:jibDockerBuild                       # build the image into local Docker
docker images yeahbuddy-api                                # see it
docker run --rm -p 8080:8080 \
  -e DATABASE_URL=jdbc:postgresql://host.docker.internal:5432/yeahbuddy \
  yeahbuddy-api                                            # run it against the Compose Postgres
curl localhost:8080/healthz                                # {"status":"ok","db":"up"}
```
- `host.docker.internal` is how a container reaches the Mac (inside the container, `localhost` is the
  container itself — same idea as the emulator's `10.0.2.2`).
- **amd64 note:** Jib builds a `linux/amd64` image (what cloud servers run). On Apple Silicon it runs under
  emulation: slower, fine for a smoke test. (`./gradlew :server:api:jib` would push to a registry — planned for CI.)

## 12. Planned production architecture (from the design docs — **none of this exists yet**)

Source: `docs/text/2-System-Design.txt` ("Infrastructure and deployment"), `3-Database-Design.txt`
("Cloud SQL setup"), `5-DevOps-and-Launch-Operations.txt`. Staging is **planned (M01)**, production **planned (M19)**.

| Piece | Plan |
|---|---|
| Projects / region | `<app>-staging`, `<app>-prod` (+ `<app>-ops` for Terraform state), all in `europe-west1`; everything defined in Terraform |
| Cloud Run `api` | prod: min 1 instance (no cold start), max 10, concurrency 80, 1 vCPU / 1 GiB, request timeout 5 min (chat streams) |
| Cloud Run `admin` | Ktor + HTMX admin panel, min 0 (planned M03) |
| Cloud Run `worker` | background jobs; only callable by Cloud Scheduler / Cloud Tasks with Google-signed tokens |
| Cloud Run job `migrate` | runs Flyway **before each deploy** (not on API start, as it does locally today) |
| Cloud SQL for PostgreSQL | private IP only; daily backups + point-in-time recovery; deletion protection; Sunday maintenance window |
| IAM database auth | each service's service account logs in through the Cloud SQL Java Connector — **no DB passwords**; roles `app_api`, `app_admin`, `app_worker`, `app_privacy`, `app_owner` (migrations), `app_readonly` (you, via the Cloud SQL Auth Proxy) |
| Secret Manager | OpenRouter key, RevenueCat webhook secret + API key, email provider keys, Sentry DSN — injected at deploy |
| Cloud Tasks / Scheduler | queues `email`, `push`, `memory`, `proactive`, `billing-retry`, `deletion`; daily/nightly/hourly jobs |
| Artifact Registry | images for api, admin, worker, migrate (built by Jib in GitHub Actions) |
| CI auth | GitHub Actions → Google Cloud with Workload Identity Federation (no key files) |

Planned **database conventions** (System Design "Data model", CLAUDE.md):
- **One schema per module** (`identity`, `catalog`, `training`, `sync`, `billing`, …) so ownership is visible in every query.
- **UUIDv7** primary keys generated in Kotlin (so phones can create records offline), except `identity.users.id` = Firebase UID.
- `timestamptz` in UTC; money as `bigint` micro-dollars; `text + CHECK` instead of enums.
- Synced tables carry `updated_at`, `server_version` (one global sequence) and `deleted` (built in M06).
- **Append-only** tables (`subscription_events`, `credit_ledger`, `audit_log`, `ai_calls`): a trigger rejects UPDATE/DELETE.
- Migrations follow **expand → contract**: add new columns first, deploy code, drop old ones in a later release.

## 13. Exercise: add a new endpoint + table yourself

A **practice** version of the waitlist (the real one is **planned (M15)** with Turnstile, double opt-in and
more columns — `docs/text/3-Database-Design.txt` `growth.waitlist`, `4-API-Design.txt` `POST /v1/waitlist`).
Do it on a branch you can throw away: `git switch -c practice/waitlist`.

Goal: `POST /v1/waitlist {"email":"…"}` → `202 Accepted`, stored once per email (case-insensitive).

**Step 1 — Migration** `server/migrations/src/main/resources/db/migration/V002__waitlist_practice.sql`:
```sql
CREATE SCHEMA IF NOT EXISTS growth;
CREATE TABLE growth.waitlist (
    id         uuid PRIMARY KEY DEFAULT gen_random_uuid(),   -- practice shortcut; real tables use UUIDv7 from Kotlin
    email      citext NOT NULL UNIQUE,                       -- citext → "A@x.com" and "a@x.com" collide
    created_at timestamptz NOT NULL DEFAULT now()
);
```

**Step 2 — Shared model** `shared/src/commonMain/kotlin/app/yeahbuddy/model/WaitlistRequest.kt`:
```kotlin
package app.yeahbuddy.model

import kotlinx.serialization.Serializable

@Serializable
data class WaitlistRequest(val email: String)
```

**Step 3 — Exposed table + repository** `server/api/src/main/kotlin/app/yeahbuddy/server/db/Waitlist.kt`:
```kotlin
package app.yeahbuddy.server.db

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

object Waitlist : Table("growth.waitlist") {
    val email = text("email")                           // id and created_at are filled by the DB defaults
    val createdAt = timestampWithTimeZone("created_at")
}

class WaitlistRepository(private val db: Database) {
    /** Adds the email; a duplicate is silently ignored (INSERT … ON CONFLICT DO NOTHING). */
    suspend fun join(email: String) = withContext(Dispatchers.IO) {
        transaction(db.exposed) { Waitlist.insertIgnore { it[Waitlist.email] = email } }
        Unit
    }
}
```

**Step 4 — Route** `server/api/src/main/kotlin/app/yeahbuddy/server/routes/WaitlistRoutes.kt`:
```kotlin
package app.yeahbuddy.server.routes

import app.yeahbuddy.model.WaitlistRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

fun Route.waitlistRoutes(joinWaitlist: suspend (String) -> Unit) {
    post("/v1/waitlist") {
        val email = call.receive<WaitlistRequest>().email.trim()
        if (!email.contains('@') || email.length > 254) throw BadRequestException("email is invalid") // → 400 validation_failed
        joinWaitlist(email)
        call.respond(HttpStatusCode.Accepted) // 202, same answer for new and duplicate emails (no leaking who signed up)
    }
}
```

**Step 5 — Wire it** in `Application.kt`: add a parameter and register the route.
```kotlin
fun Application.module() {
    val db = Database.connect(DbConfig.from(environment.config))
    monitor.subscribe(ApplicationStopped) { db.close() }
    val waitlist = WaitlistRepository(db)
    configureApi(AppConfig.from(environment.config), isDbUp = db::isUp, joinWaitlist = waitlist::join)
}

fun Application.configureApi(appConfig: AppConfig, isDbUp: suspend () -> Boolean, joinWaitlist: suspend (String) -> Unit) {
    installPlugins()
    routing {
        healthRoutes(isDbUp)
        configRoutes(appConfig)
        waitlistRoutes(joinWaitlist)
    }
}
```

**Step 6 — Fast test** in `ApiTest.kt`. First update the `apiTest` helper's `configureApi(...)` call to pass
`joinWaitlist = { joined += it }` (with `private val joined = mutableListOf<String>()` in the class), then:
```kotlin
@Test
fun waitlist_acceptsValidEmail() = apiTest {
    val response = client.post("/v1/waitlist") {
        contentType(ContentType.Application.Json)
        setBody("""{"email":"lifter@example.com"}""")
    }
    assertEquals(HttpStatusCode.Accepted, response.status)
    assertEquals(listOf("lifter@example.com"), joined)
}

@Test
fun waitlist_rejectsBadEmail() = apiTest {
    val response = client.post("/v1/waitlist") {
        contentType(ContentType.Application.Json)
        setBody("""{"email":"nope"}""")
    }
    assertEquals(HttpStatusCode.BadRequest, response.status)
    assertTrue(response.bodyAsText().contains(""""code":"validation_failed""""))
}
```
(Imports: `io.ktor.client.request.post`, `io.ktor.client.request.setBody`, `io.ktor.http.ContentType`, `io.ktor.http.contentType`.)

**Step 7 — Real-DB test** in `DatabaseIT.kt`, inside the `use { db -> … }` block:
```kotlin
val waitlist = WaitlistRepository(db)
waitlist.join("Lifter@Example.com")
waitlist.join("lifter@example.com")   // same email, different case → ignored thanks to citext UNIQUE
transaction(db.exposed) { assertEquals(1L, Waitlist.selectAll().count()) }
```

**Step 8 — Run and prove it:**
```sh
./gradlew :server:api:test                                                   # all tests green (Docker on)
./gradlew :server:api:run                                                    # Flyway logs "Migrating schema … to version 002"
curl -i -X POST localhost:8080/v1/waitlist -H 'Content-Type: application/json' -d '{"email":"me@example.com"}'   # HTTP/1.1 202
curl -i -X POST localhost:8080/v1/waitlist -H 'Content-Type: application/json' -d '{"email":"bad"}'              # 400 + error shape
docker compose -f infra/local/docker-compose.yml exec postgres psql -U yeahbuddy -c 'SELECT * FROM growth.waitlist;'   # the row
docker compose -f infra/local/docker-compose.yml exec postgres psql -U yeahbuddy -c 'SELECT version, description, success FROM flyway_schema_history;'
```

**Step 9 — Clean up:** this V002 ran on your local DB. If you drop the branch, also reset the DB
(`docker compose -f infra/local/docker-compose.yml down -v`) — otherwise Flyway will later see a V002 in
history that has no file, or a different V002 with another checksum, and refuse to start.

## 14. Gotchas

| Problem | Why / fix |
|---|---|
| `Connection refused` on start | Postgres isn't up: `docker compose -f infra/local/docker-compose.yml up -d postgres`, wait for "healthy". |
| `password authentication failed` | The volume was created with other credentials. Reset with `down -v`. |
| Port 8080 busy | `PORT=8090 ./gradlew :server:api:run`; find the culprit with `lsof -i :8080`. |
| Flyway "checksum mismatch" | Someone edited a migration that already ran. Restore the original; add a new `V00N`. |
| Test loads the real DB | `testApplication` without `environment { config = MapApplicationConfig() }` loads `application.conf`. |
| Exposed imports not found | Exposed 1.x uses `org.jetbrains.exposed.v1.*`; old tutorials use `org.jetbrains.exposed.sql.*`. |
| Container can't reach the DB | Inside Docker use `host.docker.internal`, not `localhost`. |

## 15. Sign-in on the server (M02): tokens, App Check, rate limit, idempotency

**The idea in one picture:**
```
phone ── Firebase SDK ──> Firebase Auth (emulator :9099 locally)      "who are you?" → ID token (a signed JWT, ~1 h)
phone ── GET /v1/me, Authorization: Bearer <ID token> ──> our Ktor server
                                     │ AppCheck   (is it our real app?)  monitor = only log
                                     │ authenticate("firebase")  → FirebaseIdTokenVerifier → UserPrincipal(uid, provider, email)
                                     │ RateLimit "user" 60/min per uid → 429
                                     └ route  → identity.users row WHERE id = uid
```
We never see passwords. Firebase signs the token; the server only checks the signature, project and expiry with the
**Firebase Admin SDK** (`FirebaseIdTokenVerifier.kt`). *Android analogy:* the app's OkHttp `Authenticator` adds the
token; this is the bouncer on the other side of the door.

| Piece | File | What it does |
|---|---|---|
| `IdTokenVerifier` + `FirebaseIdTokenVerifier` | `server/core/…/auth/` | token → `UserPrincipal`. Tests use `FakeIdTokenVerifier` (testFixtures), so most tests need no Firebase at all |
| Provider from claims | `AuthProviders.kt` | the token's `firebase.identities` (what is *linked*) + `sign_in_provider` → `anonymous` / `google` / `apple` / `password` |
| Start-up guard | `FirebaseConfig.kt` | the emulator accepts **unsigned** tokens, so it's only allowed with `APP_ENV=local|dev` **and** a `demo-` project |
| App Check | `AppCheck.kt` | header `X-Firebase-AppCheck`; `monitor` logs `app_check=missing|invalid` and continues, `enforce` → 401 `app_check_failed` (M19) |
| Rate limit | `RateLimits.kt` | Ktor `RateLimit`, keyed by uid, in memory → 429 `rate_limited` + `Retry-After` |
| Idempotency | `server/core/…/http/Idempotency.kt` + `V004` | `Idempotency-Key` header → first answer stored in `ops.idempotency_keys` for 24 h and replayed; 2-min "in progress" lease → a parallel duplicate gets 409 |
| Identity routes | `server/modules/identity/IdentityRoutes.kt` | `POST/GET/PATCH/DELETE /v1/me`, devices, consents |

**Guest → Google keeps the uid.** A guest is a Firebase *anonymous* user. "Save your progress" *links* a Google
credential to that same user, so the uid doesn't change; the app then refreshes its token (the provider inside it
changes to `google`) and calls `POST /v1/me` again, which **upserts** the same `identity.users` row. Proved three ways:
`FirebaseEmulatorIT` (REST calls to the emulator), `IdentityApiIT` (Testcontainers Postgres), and the Maestro flow
`auth_guest_link_google` + `e2e/mobile/scripts/assert-user.sh`.

**Fake Google/Apple on the emulator.** The emulator accepts a plain JSON "token" instead of a real Google one:
`accounts:signInWithIdp` with `postBody=id_token={"sub":"google-…","email":"me@example.test","email_verified":true}&providerId=google.com`.
Dev builds build that JSON in `FakeIdpCredentialSource` behind the "Emulator account" dialog. Real Google/Apple → M19.

**Tables (V003–V005).** `users` (+ provider, status, timezone, units…), `user_profiles`, `consents`
(**insert-only**: `app_api` has no UPDATE/DELETE, so a change of mind is a new row — a GDPR audit trail),
`devices` (install id stored as SHA-256), `data_requests` (account deletion, due in 30 days). `V005` adds consent kind
`age_confirmed` by replacing V003's CHECK — V003 itself is never edited.

**Look at it yourself:**
```sh
open http://localhost:4000                          # emulator UI → Authentication: fake users + providers
docker compose -f infra/local/docker-compose.yml exec postgres psql -U app_owner yeahbuddy \
  -c "SELECT id, auth_provider, email, status FROM identity.users ORDER BY created_at DESC LIMIT 5;"
# call the API as a user: get a token from the emulator, then send it
TOKEN=$(curl -s -X POST 'http://localhost:9099/identitytoolkit.googleapis.com/v1/accounts:signUp?key=any' \
  -H 'Content-Type: application/json' -d '{"returnSecureToken":true}' | jq -r .idToken)   # a new guest
curl -s -X POST localhost:8080/v1/me -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H 'X-Platform: android' -d '{"timezone":"Europe/Berlin"}' | jq          # 201 + Me (isGuest true)
```

## Check yourself

1. Why does `configureApi()` exist separately from `module()`? What would break in `ApiTest` without it?
2. A client sends `X-Request-Id: abc`. Where will `abc` appear in a 404 response?
3. How do the `.sql` files in `server/migrations` reach Flyway at runtime?
4. You need a new column on `identity.users`. Which file do you create, and which file must you **not** touch?
5. Why does `isUp()` use `withContext(Dispatchers.IO)`?
6. `./gradlew :server:api:test` passed in 3 seconds. How do you know whether `DatabaseIT` ran?
7. Inside a Jib container, why doesn't `jdbc:postgresql://localhost:5432/yeahbuddy` work?
8. Which of these are running today and which are planned: Cloud SQL, Testcontainers, the `migrate` Cloud Run job, Flyway-on-startup, IAM database auth?
9. A guest links Google. Why does the server *not* need to copy any data, and which call makes the row say `google`?
10. Why is the server allowed to trust unsigned tokens locally but never in prod? Which two settings guard it?
11. A phone retries `DELETE /v1/me` after a timeout. What stops the deletion being requested twice?

## Catalog + admin (M03)
- **Schemas:** `catalog` (exercises, media, programs, versions — V006) and `admin` (users, sessions, append-only audit_log — V007). `app_api` reads `catalog` only; `app_admin` writes it but can't delete exercises or change audit rows.
- **Draft → publish:** edits sit in `pending jsonb`; `CatalogPublisher.publish()` applies them and bumps the catalog version in one transaction. The phone asks `GET /v1/catalog?since=<its version>` and gets only newer rows, or **304 Not Modified**.
- **Admin service** (`server/admin`, port 8090) is a second Ktor app sharing `server/core`. `./scripts/dev-up.sh` starts it with the API.
- **Images:** `MediaStore` interface → `LocalDiskMediaStore` writes to git-ignored `infra/local/media/`; the API serves them at `/media/*` only in local/dev. Cloud Storage replaces it at launch (M19).

---

## Onboarding, profile and health data (M04)

> **Status.** The sections above were written for M01 to M03. This section covers what M04 added on the server (M05 changed nothing here: workouts are only on the phone until M06). The end-to-end story with the phone is in [how-it-all-works.md](how-it-all-works.md) §5.3 and §7.4; here we stay on the server and the database. Code is in `server/modules/identity/src/main/kotlin/app/yeahbuddy/server/identity/`.

### 1. Migration `V008__onboarding_profile.sql`

File: `server/migrations/src/main/resources/db/migration/V008__onboarding_profile.sql`. It does three things (read the SQL once, it is short and has comments):

1. **`identity.user_profiles` gets `created_at`** (`timestamptz NOT NULL DEFAULT now()`, then back-filled from the user's own `created_at`) **and `training_days smallint[]`** (ISO weekdays 1 = Mon to 7 = Sun; `NULL` = not chosen). A Postgres array column is like a Room `TypeConverter` for `List<Int>`, but the database understands it.
2. **CHECK constraints** (the database refuses nonsense even if the API has a bug): height 50 to 260 cm, weight 20 to 400 kg, `birth_year >= 1900`, `training_days` only values 1 to 7 and at most 7 of them. Together with the older CHECKs from V003 (goal, experience, `days_per_week` 1 to 7, `session_minutes` 10 to 240, location, sex).
3. **A new schema `memory` with one table `memory.memories`** for what the AI coach will remember. M04 writes only onboarding injuries: `category = 'injury'`, `source = 'onboarding'`, `entities = {knee,left}`, `status = 'active'`. Two indexes: `ix_memories_user_active` (partial, `WHERE status = 'active'`) and `ix_memories_entities` (GIN, for searching inside the array). Foreign key to `identity.users` with `ON DELETE CASCADE`, so deleting the account deletes the memories.

**Grants (least privilege, see §4.2 of how-it-all-works):**

| Role | `memory.memories` |
|---|---|
| `app_api` | SELECT, INSERT, UPDATE, DELETE (a PATCH replaces onboarding injuries, a withdrawal deletes them) |
| `app_privacy` | SELECT, DELETE (the privacy job) |
| `app_admin`, `app_readonly`, `app_worker` | nothing: it is health data (`app_worker` only gets schema usage) |

Also in V008: `ALTER DEFAULT PRIVILEGES` so future `memory` tables start with the same rights, but **no DELETE for the API** (an append-only table stays append-only unless its migration says otherwise).

Rule from §7.4 still holds: never edit V001 to V008; add `V009`. (V005 shows the pattern: it drops and re-creates the `consents.kind` CHECK to allow `age_confirmed`.)

### 2. `PATCH /v1/me/profile`, step by step

Route: `IdentityRoutes.kt`, `patch("/profile")` inside `route("/v1/me")` (behind `authenticatedUser`, so Firebase token and App Check are already checked). It calls `IdentityService.updateProfile`:

```
request (only the fields that are set change)
   │ 1. validProfile(request, latestCalendarYear())     IdentityValidation.kt -> shared ProfileRules.validate
   │       bad value -> 400 validation_failed (message names the field and rule, NEVER the value)
   │ 2. health = ProfileRules.touchesHealthData(clean)  height/weight/age/sex/injuries count as health data
   │ 3. activeUser(uid)                                 404 if no account, 401/403 if suspended
   ▼
IdentityRepository.updateProfile  — ONE transaction:
   a. lockProfile(uid)        ensureProfile + SELECT ... FOR UPDATE on the user's user_profiles row
   b. HealthAiConsent.isCurrent(this, uid)            newest health_ai row grants health-ai-2026-11?
   c. if (health && !consentCurrent) -> ConsentRequired   -> 403 consent_required, NOTHING written
   d. UPDATE user_profiles (answers + body stats, onboarding_completed_at only the first time, updated_at)
   e. request.injuries?.let { replaceOnboardingInjuries }  delete old active onboarding injuries, insert new
   f. return the profile view (health fields only if the consent is current)
```

- **Shared validation.** `ProfileRules` is in `:shared` (`shared/.../profile/ProfileRules.kt`). The phone runs the same rules, so a value the phone accepts never comes back as a 400. `latestCalendarYear()` uses UTC+14 so a phone already past New Year is not refused its birth year.
- **`SELECT ... FOR UPDATE`** is a row lock: "I am editing this row; everyone else who wants to lock it waits until my transaction ends". In Exposed it is `.forUpdate()` (see `lockProfile`). Android analogy: a Room `@Transaction` that holds an exclusive lock on the row.
- **Why lock first, then check consent?** A withdrawal (`PUT /v1/me/consents` with `health_ai=false`) takes the **same lock**. Without it, this could happen: the PATCH checks consent (yes), the user withdraws and the data is wiped, then the PATCH writes health data without consent. With the lock the two cannot interleave. This is the rule in the header of `HealthAiConsent.kt`: *lock, then check, then write, all in one transaction*.
- **`HealthAiConsent.isCurrent`** (companion function, `HealthAiConsent.kt`): "current" means the **newest** `health_ai` row (consents are insert-only, so a later withdrawal wins) has `granted = true` **and** `policy_version == HealthAiPolicy.VERSION` (`"health-ai-2026-11"`, in `shared/.../model/account/ConsentDto.kt`). Bump that constant when the text changes: every user is asked again.
- **403 `consent_required`** comes from `HealthAiConsent.consentRequired()`, an `ApiException` that `StatusPages` turns into JSON. The log line says only `profile_update=consent_required uid=... health=true`, never a value. **M09/M10 must call `isCurrent` / `require(uid)` before using health data in AI.**

### 3. Consent writes: the age check and the withdrawal wipe

`PUT /v1/me/consents` -> `IdentityService.recordConsents` -> `IdentityRepository.recordConsents`, one transaction:

1. **Withdrawal first:** if any item is `health_ai` with `granted=false`, take `lockProfile` before anything else.
2. **Age check:** if any item is a `health_ai` **grant**, `ageConfirmed(...)` must be true: either this request also carries `age_confirmed=true` at the current age version (`PolicyVersions.AGE`, e.g. `age-16-2026-11`) or the latest stored `age_confirmed` row is. Otherwise **403 `consent_required`** and nothing is recorded. The server enforces "16 or older" itself; it does not trust the phone's checkbox.
3. **Append one row per choice** (history is never updated, GDPR). An **old-version grant is recorded too** (so a phone with an old app cannot jam its upload queue on a 400), it just does not count as current.
4. **Withdrawal wipe:** `wipeHealthData`, in the same transaction: set `height_cm`, `weight_kg`, `birth_year`, `sex` to NULL and **hard-delete** every `memory.memories` row of category `injury`. The consent rows stay (history). M11 will widen the wipe to every health memory category.

### 4. Hiding health fields when consent is not current

`profileView` computes `healthConsentCurrent` and calls `toProfile(withHealth = healthConsentCurrent)`. So when the user said "Not now" to an updated policy, the data **stays in the table** but `GET /v1/me` returns the profile **without** height, weight, birth year, sex or injuries. Only an explicit withdrawal wipes. The phone also clears its cached copy and gets it back after the user agrees again.

### 5. `logServerErrorDetail=false`

`server/core/src/main/kotlin/app/yeahbuddy/server/core/db/Database.kt` sets the Hikari data-source property `addDataSourceProperty("logServerErrorDetail", "false")`. Without it, the PostgreSQL JDBC driver puts the **row values** into an exception message (for example `Failing row contains (..., 300.0, ...)` when a CHECK fails), and an unhandled-error log would carry a person's weight. `DbConfigTest` asserts the setting and `OnboardingMigrationsIT` proves that a failing CHECK no longer leaks the value.

### 6. Tests worth reading

| Test | What it proves |
|---|---|
| `server/core/src/test/.../db/OnboardingMigrationsIT.kt` | V008: CHECKs reject bad values, `app_admin` cannot read `memory`, no value leaks in errors |
| `server/api/src/test/kotlin/app/yeahbuddy/server/ProfileApiIT.kt` | PATCH + consent behaviour end to end on real Postgres (Testcontainers): 403 with no consent, withdrawal wipe, hidden fields |
| `server/modules/identity/src/test/.../IdentityValidationTest.kt` | the pure validation checks, no database |

Run: `./gradlew :server:api:test :server:modules:identity:test` (needs Docker running; `*IT` tests are skipped without it).

### 7. The database today

**Flyway history:** V001 init, V002 roles, V003 identity accounts, V004 ops idempotency, V005 consent age confirmed, V006 catalog, V007 admin, V008 onboarding profile.

| Schema | Tables | Notes |
|---|---|---|
| `identity` | `users`, `user_profiles`, `consents`, `devices`, `data_requests` | personal data; `app_readonly` gets nothing |
| `catalog` | `exercises`, `exercise_media`, `programs`, `program_items`, `catalog_versions` | `app_api` reads, `app_admin` writes |
| `admin` | `admin_users`, `admin_sessions`, `audit_log` | admin panel only; `audit_log` is append-only |
| `ops` | `idempotency_keys` | retried POST/PUT/DELETE replays |
| `memory` | `memories` | M04; health data; hard-deleted on withdrawal |

Since M06 (`V009__training_sync.sql`) the server has `training.*` (workouts, workout_exercises, sets, personal_records, user_exercise_settings) and `sync.*` (`applied_changes`, `purge_state`, `purge()`, `server_version_seq` + a stamping trigger). See [sync-across-devices.md](sync-across-devices.md).

**Roles** (one per service; all can log in locally with a password, group roles on Cloud SQL): `app_owner` (Flyway and DDL only), `app_api`, `app_admin`, `app_worker`, `app_privacy`, `app_readonly`.

### 8. Look inside the database (psql via `docker exec`)

Postgres runs in Docker as the container `yeahbuddy-postgres-1` (check with `docker ps`). Open a SQL prompt as the owner:
```sh
docker exec -it yeahbuddy-postgres-1 psql -U app_owner yeahbuddy
```
- `docker exec` = "run a command inside a running container"; `-it` = interactive terminal; `psql -U app_owner yeahbuddy` = the Postgres client, user `app_owner`, database `yeahbuddy`. `\q` quits, `\dt identity.*` lists tables, `\d identity.user_profiles` shows columns and CHECKs.
- One-shot form (no prompt): `docker exec yeahbuddy-postgres-1 psql -U app_owner yeahbuddy -c "select ..."`.

All queries below were run against the local database:
```sql
-- which migrations ran
select version, description from flyway_schema_history order by installed_rank;

-- the profiles, newest first (the uid is shown on the Profile tab in dev builds)
select user_id, goal, experience, days_per_week, training_days, height_cm, weight_kg, birth_year, sex,
       onboarding_completed_at
from identity.user_profiles order by updated_at desc limit 5;

-- health_ai and age consent history (insert-only: every change is a new row)
select user_id, kind, granted, policy_version, source, created_at
from identity.consents where kind in ('health_ai', 'age_confirmed') order by created_at desc limit 10;

-- is each user's health_ai consent CURRENT? (newest row grants today's text)
select distinct on (user_id) user_id, granted, policy_version,
       (granted and policy_version = 'health-ai-2026-11') as is_current
from identity.consents where kind = 'health_ai'
order by user_id, created_at desc, id desc limit 10;

-- injury memories made by onboarding
select user_id, category, text, entities, source, status from memory.memories order by created_at desc limit 10;

-- who may touch the memory table (app_admin must be all false)
select r, has_table_privilege(r, 'memory.memories', 'SELECT') as sel,
          has_table_privilege(r, 'memory.memories', 'DELETE') as del
from unnest(array['app_api', 'app_privacy', 'app_admin', 'app_worker', 'app_readonly']) r;
```
Quick checks after a manual test: `e2e/mobile/scripts/assert-profile.sh <uid> full|declined|wiped` (see [run-the-apps.md](run-the-apps.md) §9). After turning AI use off, the `user_profiles` row has NULL `height_cm`, `weight_kg`, `birth_year`, `sex`, and the `memory.memories` query returns no row for that uid.

---

## M09 addendum: the `ai` schema

M09 added migrations `V010__ops_idempotency_claim_token.sql` (fencing token column on `ops.idempotency_keys`) and `V011__ai_gateway.sql` (new schema `ai`: `model_prices`, `model_routes`, `ai_calls`, `kill_switches`, `spend_settings`, `spend_days`). Rule from §7.4 still holds: never edit V001 to V011; **the next migration is `V012`**. Money columns are `bigint` micros; `ai.ai_calls` is append-only and has no text columns. Everything else is explained in [ai-gateway.md](ai-gateway.md).
