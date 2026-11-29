# Catalog sync, snapshots and database locks (M03)

What the owner asked about after M03, in the order the data flows. Every claim here was checked against the code.

## 1. Two databases, not one

```
SERVER (Postgres)                                PHONE (SQLDelight = our "Room")
catalog.exercises (876)   ── GET /v1/catalog ──► catalog_exercise   (EMPTY right after install)
```
The server's database and the phone's database are separate. Right after install the phone's is empty.

## 2. Why the app ships `catalog-snapshot.json`

It is a **starter pack** for the phone's database (like Room's `createFromAsset`):

```
First launch → fill phone DB from shared/catalog/catalog-snapshot.json (v1)   ← everyone, instant, offline OK
   ├── guest (no account) → STOP. Never calls GET /v1/catalog (it needs sign-in).
   └── signed in + online → GET /v1/catalog?since=1 → only rows changed after v1
```
- **Why keep it (the owner, 2026-11-24):** guests can't download the catalog at all, and gyms often have bad signal. Without the file a new guest would see an empty library.
- **Why JSON, not a ready `.db` file:** same format as the API reply (one shared loading path), works on Android and iOS, survives later schema migrations. Cost: ~1.2 MB.
- It is read once (or again only when an app update ships a newer snapshot).

## 3. Images

The JSON stores only a **path** (`exercises/barbell-row/0.jpg`). The app builds `baseUrl + "media/" + path`.
- Not bundled: 1,746 photos ≈ 98 MB.
- Loaded once, then cached on disk (Coil on Android, `URLCache` on iOS). Offline and never seen → placeholder.
- Path, not full URL, because the address changes: `10.0.2.2` on the Android emulator, `localhost` on the iOS simulator, a CDN at launch (M19). Like Retrofit's `baseUrl` + relative paths.

## 4. Versions, ETag and 304

```
Phone: GET /v1/catalog?since=12   If-None-Match: "catalog-12-12"
Server, nothing new:  304 Not Modified (no body → saves data and battery)
Server, v13 exists:   200 + only rows changed after v12 + ETag "catalog-13-12"
```
Each Publish is a numbered release, like `git pull` asking only for new commits.

## 5. Can the phone and the server clash?

**Not for the catalog.** Data flows one way: server → phone. Users never edit exercises, so the **server always wins**:
- each row is matched by **id** (stable UUIDv5 from the dataset, so snapshot and server agree) → update if it exists, insert if new;
- hidden exercises stay on the phone with `hidden = 1` (old workouts will point at them in M05);
- the whole sync is saved in **one transaction**.

**Your own data (workouts, M05/M06) is different:** it is edited on the phone, maybe offline, maybe on two devices — real conflicts. M06 solves that with an outbox, `server_version` and `deleted` tombstones.

## 6. Draft → Publish

Each exercise row has normal columns (published, what phones read) and `pending` (edits waiting). **Publish** copies `pending` into the columns, stamps the new version and clears `pending`. Like a draft message: it only goes out when you tap Send.

## 7. Race conditions and locks

A **race condition**: two things at the same moment overwrite each other (two coroutines doing `count++` → one increment lost). Without locks, our test lost **158 of 300 edits**.

A **transaction** is an all-or-nothing box (Room's `@Transaction`). Postgres locks live inside it and are released automatically at commit or rollback.

### Lock 1: the advisory lock (one Publish at a time)

`server/modules/catalog/.../CatalogPublisher.kt:54`
```kotlin
TransactionManager.current().exec("SELECT pg_advisory_xact_lock($PUBLISH_LOCK_KEY)")
```
| Piece | Meaning |
|---|---|
| `TransactionManager.current()` | Exposed (our server-side "Room"): the transaction we're already inside |
| `.exec("…")` | run this SQL text (like Room's `execSQL`) |
| `$PUBLISH_LOCK_KEY` | Kotlin string template → the number `27973175172951911` ("catalog" in hex) |
| `pg_advisory_xact_lock(n)` | Postgres built-in: "give me key n". Free → continue. Taken → **wait on this line** |
| `xact` | the key is returned automatically when the transaction ends — no unlock line to forget |

- **Café toilet key:** one key behind the counter; take it, or wait until it's returned.
- **Only code that asks for the same key waits.** Phones fetching the catalog, admin pages, search, sign-in — none of them wait.
- **Nobody creates keys in advance.** Any number is a key; Postgres notes "transaction X holds n" in memory and forgets it when released. We chose the number. Rule: a future feature using an advisory lock must pick a **different** number.
- **Why not a Kotlin `Mutex`?** A `Mutex` only works inside one server process. The advisory lock lives in the database, so it works even with several admin servers in the cloud sharing one database.
- **Why order matters:** if v14 could save before v13, a phone might fetch v14, remember it, and never get v13.

### Lock 2: row locks (`SELECT … FOR UPDATE`)

`CatalogPublisher.kt:74-76` — locks only the rows with waiting edits. An admin **Save** on one of those rows waits until Publish commits, then lands in `pending` for the next Publish instead of being wiped. Saves on other exercises don't wait. Like `synchronized(thatRow) { … }`.

## 8. Try the lock yourself (5 minutes, touches no data)

Two terminal windows, both:
```sh
docker exec -it yeahbuddy-postgres-1 psql -U app_owner -d yeahbuddy
```
Window 1: `BEGIN;` then `SELECT pg_advisory_xact_lock(27973175172951911);` → returns at once.
Window 2: `BEGIN;` then the same SELECT → **hangs**.
Window 1: `COMMIT;` → window 2 finishes instantly. Then `COMMIT;` in window 2, `\q` in both.
See held keys from a third window: `SELECT locktype, objid, granted FROM pg_locks WHERE locktype = 'advisory';`

## 9. Quiz answers to remember

1. Saved but not published → new installs see the **old** name (edits sit in `pending`; phones read only the columns).
2. Up-to-date phone → **304**, no body, almost no data.
3. Fresh install offline → library from the **bundled snapshot**.
4. A guest never calls `GET /v1/catalog`; their library is the snapshot only.
5. Image stored as a path because **the URL changes** between devices and environments.
6. Two Publishes at once → the **advisory lock** makes the second wait; versions 13 and 14, nothing lost.
