# catalog-import

Loads the exercise dataset into the catalog, publishes the first catalog version locally, and exports the snapshot
the apps bundle (`shared/catalog/catalog-snapshot.json`).

## Dataset (pinned)

[free-exercise-db](https://github.com/yuhonas/free-exercise-db) — 876 exercises, ~2 JPGs each, Unlicense (public
domain: fine for a paid app, no attribution needed).

**Pinned commit: `f00c92c7dcf1216a928a52c3706c7ce8e2f71ed5`** (2026-09-27). Import exactly this commit, so every
environment ends up with the same rows, ids and featured list as the committed snapshot. Moving to a newer commit is a
deliberate change: re-run the whole sequence below and commit the new snapshot and `featured.txt` together.

The clone and the copied images are git-ignored (`infra/local/free-exercise-db/`, `infra/local/media/`).

## Run it locally (from the repo root, local Docker Postgres up: `./scripts/dev-up.sh`)

```sh
# 1. Get the dataset at the pinned commit (once)
git clone https://github.com/yuhonas/free-exercise-db.git infra/local/free-exercise-db
git -C infra/local/free-exercise-db checkout f00c92c7dcf1216a928a52c3706c7ce8e2f71ed5

# 2. Import: 876 draft exercises + 1,746 images into infra/local/media (safe to re-run: nothing duplicates)
./gradlew :tools:catalog-import:run --args="import --source infra/local/free-exercise-db"

# 3. Publish everything as catalog version 1, featured from featured.txt (local/dev only)
./gradlew :tools:catalog-import:run --args="publish-initial"

# 4. Optional: rewrite the bundled snapshot from this database
./gradlew :tools:catalog-import:run --args="export-snapshot"
```

The API then serves the images at `http://localhost:8080/media/exercises/<slug>/<n>.jpg` (local/dev only) and the
catalog at `GET /v1/catalog?since=0`.

Start over: `docker compose -f infra/local/docker-compose.yml down -v` (wipes the whole local database), then
steps 2–3.

## Commands

| Command | What it does |
|---|---|
| `import --source <dir> [--media-dir infra/local/media] [--update]` | New records become **drafts** (found again by `source_key` = dataset id). Existing rows are left alone. With `--update`: drafts are rewritten from the dataset; for published/hidden rows only the fields that differ go into `pending` (an admin's own pending edits win) — published values are never overwritten. Missing image files are always copied. |
| `publish-initial [--featured tools/catalog-import/featured.txt]` | Marks every draft for publishing, sets `featured` (listed in `featured.txt`, or used by a program), and runs a normal Publish. Refuses unless `APP_ENV` is `local` or `dev` (the Gradle `run` task defaults it to `local`). |
| `export-snapshot [--out shared/catalog/catalog-snapshot.json] [--media-base-url …]` | Writes what `GET /v1/catalog?since=0` returns now: one exercise per line, ordered by id, same database = same bytes. |
| `suggest-featured --source <dir> [--out tools/catalog-import/featured.txt]` | Rewrites `featured.txt` with the heuristic (see `Featured.kt`). Only for a first version or a new dataset commit — it overwrites hand edits. |

Database settings (env): `DB_URL` (default `jdbc:postgresql://localhost:5432/yeahbuddy`), `CATALOG_DB_USER` /
`CATALOG_DB_PASSWORD` (default `app_admin` / `local_role_pw`: writes run as the admin service's role),
`FLYWAY_USER` / `FLYWAY_PASSWORD` (pending migrations run first, as the owner, like the API does at start-up).

## How the dataset is mapped

- `slug` from the name (`"Barbell Bench Press - Medium Grip"` → `barbell-bench-press-medium-grip`); fixed once the
  row exists.
- `id` is a name-based UUID (version 5) of the dataset id — the same in every environment, so phones that seeded from
  the snapshot recognise the rows the server later changes. (Rows made in the admin panel get UUIDv7 as usual.)
- `body_part` from the main muscle (lats/middle back/lower back/traps → back, biceps/triceps/forearms → arms, …);
  category `cardio` → cardio, `olympic weightlifting`/`strongman` → full_body.
- `ppl_tag`: legs/core/cardio/full_body follow the body part; upper-body moves follow the dataset's `force`
  (push/pull), else the muscle; stretches get none.
- Empty `equipment` → `other` (one of the dataset's own values). `force` / `mechanic` stay empty when the dataset
  has none — fill them in the admin panel (PRD import plan, step 3).
- Images → `exercises/<slug>/<position>.jpg` through the `MediaStore` (local disk now, a bucket in M19).

## featured.txt (~150)

Compound strength moves with common equipment (barbell, dumbbell, body only, cable, machine), beginner or
intermediate, at most 11 per main muscle; plus beginner isolation moves with gym equipment, at most 4 per main
muscle; plus a few textbook staples (bench press, back squat, military press, …). Shorter dataset names win within a
muscle (the plain version), and band/chain/Smith/leverage/kettlebell variations are skipped. Every exercise a program
uses is featured too. Edit the file freely before `publish-initial`; after it, the admin panel owns the flag.
