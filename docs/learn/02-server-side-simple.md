# The server side, simply (read this before server-and-database.md)

One story, in order. No step needs anything from a later step. Android comparisons in *italics*.

---

## Step 1 — Why we need a server at all
The phone can't keep everything itself: your workouts must survive losing the phone, the AI coach runs on a computer we control, and payments must be checked somewhere trustworthy. So the app talks to **our server** over the internet.

```
Phone app  ──HTTP request──►  our server  ──►  database
           ◄──JSON answer───
```
*Like an Android app calling a backend with Retrofit — except here we also write the backend.*

## Step 2 — The server program: Ktor
Our server is a normal **Kotlin program** in `server/api/`. It uses **Ktor**, a library that listens for web requests and decides what to answer.

```kotlin
get("/v1/config") {                 // "when someone asks for /v1/config…"
    call.respond(ConfigResponse(…)) // "…send back this object as JSON"
}
```
- A **route** = an address the app can call (`/v1/config`, `/healthz`).
- The answer is **JSON**, built from the same `ConfigResponse` class the apps use (shared KMP code).
- Run it: `./gradlew :server:api:run` → it listens on `http://localhost:8080`.

*A route is like a screen in a NavHost: a path that leads to one piece of code.*

## Step 3 — Where data lives: the database (Postgres)
Data the server must keep (users, later workouts and sets) lives in a **database**. We use **Postgres**, the most common open-source database. It stores data in **tables** — like spreadsheets with fixed columns:

```
identity.users
┌──────────────┬───────────────────┬─────────────────────┐
│ id           │ email             │ created_at          │
├──────────────┼───────────────────┼─────────────────────┤
│ fb-uid-123   │ sam@example.com   │ 2026-11-17 10:00    │
└──────────────┴───────────────────┴─────────────────────┘
```
*Like Room on the phone — but one big shared database on the server instead of one per phone.*

**"pgvector"** is an *optional add-on* for Postgres that lets it search for "similar" text using AI number-lists. We use it only in M11 (coach memory). Until then, read `pgvector/pgvector:pg16` as simply **"Postgres 16"**.

## Step 4 — Running Postgres without installing it: Docker
Installing Postgres by hand is fiddly and every computer ends up slightly different. **Docker** solves this: we **download Postgres as a ready-made package** (an **image**) and **run** it (a **container**).

| Word | Meaning | *Android comparison* |
|---|---|---|
| image | ready-made package (e.g. "Postgres 16") | *an APK / emulator system image* |
| container | that package running | *the app running / an emulator started* |
| Docker Desktop | the Mac app that runs containers | *the emulator program* |

Start our local services with one command:
```bash
./scripts/dev-up.sh     # starts Postgres (+ a fake Firebase sign-in + a fake email inbox) in Docker, then the server
```
Postgres is **never installed on your Mac** — it only exists inside the container.

## Step 5 — Creating the tables: migrations (Flyway)
An empty Postgres has no tables. We create them with numbered SQL files called **migrations**, in `server/migrations/src/main/resources/db/migration/`:

```
V001__init.sql   → turn on add-ons, create identity.users
V002__roles.sql  → create the database "users" with limited permissions
```
**Flyway** runs these files **in order, once each**, every time the server starts, and remembers which ones already ran. **Rule: never edit a file that already ran — add V003, V004…**

*Exactly like Room `Migration(1, 2)` — numbered steps from one schema version to the next.*

## Step 6 — Least privilege: database roles
The server doesn't log in to Postgres as the all-powerful owner. It logs in as **`app_api`**, which can read and write rows but **can't** delete tables. If someone ever tricked the server, the damage is limited.

| Role | Can |
|---|---|
| `app_owner` | everything (only Flyway uses it, to create tables) |
| `app_api` | read/write user rows — not change tables |
| `app_readonly` | read non-personal data only |

*Like Android permissions: each part gets only what it needs.*

## Step 7 — Proving it works: tests
Two kinds of server tests (`./gradlew :server:core:test :server:api:test`):
1. **Route tests** — fake requests to the server in memory, check the JSON answers (no database).
2. **Database tests** (`DatabaseIT`) — the test **starts its own temporary Postgres in Docker** (via the **Testcontainers** library), runs the migrations, logs in as each role and checks the permissions, then **deletes** that Postgres. Your local database is never touched.

*Like testing Room with a fresh in-memory database instead of your real app data.*

## Step 8 — The same thing on GitHub (CI)
When you push, GitHub **rents a fresh Linux computer** that already has Docker, runs the same tests (the database test starts its own temporary Postgres there too), and shows ✅ or ❌. Nobody installs Postgres there either.

## Step 9 — Health checks
- `GET /healthz` → "is the server program alive?" (always quick, no database)
- `GET /readyz` → "can it reach the database?" (`db: up` / `db: down`)
Cloud hosting will call these to know when to restart or send traffic.

---

## The whole picture
```
                  your Mac                                     GitHub (CI)
┌───────────────────────────────────────────────┐   ┌──────────────────────────────┐
│ Phone app ──HTTP──► Ktor server :8080          │   │ fresh Linux machine          │
│                        │ logs in as app_api    │   │  ./gradlew test              │
│                        ▼                       │   │   └─ temporary Postgres      │
│   Docker: Postgres 16 container :5432          │   │      (Docker) → tests → gone │
│     tables created by Flyway V001, V002        │   └──────────────────────────────┘
└───────────────────────────────────────────────┘
```

## Try it (5 minutes)
```bash
./scripts/dev-up.sh                         # 1. start Postgres in Docker + the server
curl localhost:8080/healthz                 # 2. alive?
curl localhost:8080/readyz                  # 3. database reachable?  → "db":"up"
curl localhost:8080/v1/config               # 4. a real route returning JSON
docker compose -f infra/local/docker-compose.yml exec postgres psql -U app_owner yeahbuddy
  \dt identity.*                            # 5. see the users table Flyway created
  \q
./scripts/dev-up.sh --stop                  # 6. stop the server
```

**Next:** once this feels clear, read [server-and-database.md](server-and-database.md) for the details (plugins, connection pool, security headers, building the server image).
