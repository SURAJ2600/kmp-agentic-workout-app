// The exercise library on the phone (like a Room DAO + a Retrofit call behind one class). The local SQLDelight
// copy is the source of truth: screens observe it and work offline. It is filled from the snapshot bundled in the
// app, then kept up to date by refresh(): GET /v1/catalog?since=<local version>, applied in one transaction.
package app.yeahbuddy.catalog

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOne
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.crash.NoopCrashReporter
import app.yeahbuddy.db.Catalog_exercise
import app.yeahbuddy.db.Catalog_exercise_media
import app.yeahbuddy.db.Catalog_program
import app.yeahbuddy.db.Catalog_program_item
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.model.catalog.CatalogDeltaDto
import app.yeahbuddy.model.catalog.CatalogStatus
import app.yeahbuddy.model.catalog.ExerciseDto
import app.yeahbuddy.model.catalog.MediaKind
import app.yeahbuddy.model.catalog.ProgramDto
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.network.CatalogFetch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Whether GET /v1/catalog may be called: it needs an account with a Firebase uid (not a local guest). */
fun interface CatalogAccess {
    fun canSync(): Boolean
}

/** What a refresh did; the list screen shows an "offline" hint for [OFFLINE]. */
enum class CatalogRefresh { UPDATED, UP_TO_DATE, NO_ACCOUNT, OFFLINE, FAILED }

/** The grid's search text and filters. */
data class ExerciseQuery(val search: String = "", val filters: ExerciseFilters = ExerciseFilters())

class CatalogRepository(
    private val db: YeahBuddyDatabase,
    private val api: ApiClient,
    private val snapshot: CatalogSnapshotSource,
    private val access: CatalogAccess,
    private val media: MediaUrlResolver,
    private val crash: CrashReporter = NoopCrashReporter,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val queries = db.catalogQueries
    private val json = Json { ignoreUnknownKeys = true }

    // One seed or refresh at a time (two screens, a double pull): never two transactions racing on the version.
    private val lock = Mutex()
    private var seedChecked = false

    /**
     * Loads the bundled snapshot when the phone has no catalog yet, or an older one than the snapshot (after an app
     * update). Checked once per process; cheap afterwards.
     */
    suspend fun seedIfNeeded() = lock.withLock { seedLocked() }

    /**
     * Asks the server for what changed since the local version. Signed-in accounts only; a local guest keeps the
     * bundled catalog. Never throws for network or server problems.
     */
    suspend fun refresh(): CatalogRefresh = lock.withLock {
        seedLocked()
        if (!access.canSync()) return@withLock CatalogRefresh.NO_ACCOUNT
        val local = withContext(io) { queries.state().executeAsOneOrNull() }
        val since = local?.version ?: 0L
        when (val result = api.getCatalog(since, local?.etag)) {
            is ApiResult.Ok -> when (val fetch = result.value) {
                CatalogFetch.NotModified -> CatalogRefresh.UP_TO_DATE

                is CatalogFetch.Updated -> {
                    withContext(io) { apply(fetch.delta, since, fetch.etag) }
                    CatalogRefresh.UPDATED
                }
            }

            is ApiResult.Failure -> when (result.error) {
                AppError.Offline -> CatalogRefresh.OFFLINE
                is AppError.Api, is AppError.Unexpected -> CatalogRefresh.FAILED
            }
        }
    }

    /** The grid, re-emitted whenever the catalog changes. */
    fun observeExercises(query: ExerciseQuery): Flow<List<ExerciseCard>> {
        val f = query.filters
        return queries.browse(f.bodyPart, f.equipment, f.level, f.category, CatalogSearch.likePattern(query.search))
            .asFlow()
            .mapToList(io)
            .map { rows ->
                val base = media.mediaBaseUrl()
                rows.map { row ->
                    ExerciseCard(
                        id = row.id,
                        name = row.name,
                        subtitle = CatalogText.subtitle(row.equipment, row.level),
                        split = row.ppl_tag,
                        imageUrl = media.resolve(base, row.image_path, row.image_url),
                    )
                }
            }
    }

    /** How many exercises the library shows ("Search 873 exercises"); 0 = nothing loaded yet. */
    fun observeVisibleCount(): Flow<Long> = queries.countVisible().asFlow().mapToOne(io)

    /** The values present in the visible catalog, for the chips and the Filters sheet. */
    fun observeFilterOptions(): Flow<FilterOptions> = combine(
        queries.bodyPartOptions().asFlow().mapToList(io),
        queries.equipmentOptions().asFlow().mapToList(io),
        queries.levelOptions().asFlow().mapToList(io),
        queries.categoryOptions().asFlow().mapToList(io),
    ) { bodyParts, equipment, levels, categories ->
        FilterOptions(
            bodyParts = CatalogText.bodyPartOptions(bodyParts),
            equipment = CatalogText.equipmentOptions(equipment),
            levels = CatalogText.levelOptions(levels),
            categories = CatalogText.options(categories),
        )
    }

    /** One exercise with its images; null when it doesn't exist or was hidden. */
    fun observeExercise(id: String): Flow<ExerciseDetail?> = combine(
        queries.visibleExercise(id).asFlow().mapToOneOrNull(io),
        queries.mediaOf(id).asFlow().mapToList(io),
    ) { exercise, mediaRows ->
        exercise?.let { toDetail(it, mediaRows, media.mediaBaseUrl()) }
    }

    private suspend fun seedLocked() {
        if (seedChecked) return
        val delta = readSnapshot()
        withContext(io) {
            val localVersion = queries.state().executeAsOneOrNull()?.version
            if (delta != null && (localVersion == null || delta.version > localVersion)) {
                apply(delta, since = 0, etag = null) // full replace; the server's ETag no longer matches
            }
        }
        seedChecked = true
    }

    private suspend fun readSnapshot(): CatalogDeltaDto? {
        val text = snapshot.read() ?: return null
        return try {
            withContext(io) { json.decodeFromString<CatalogDeltaDto>(text) }
        } catch (e: SerializationException) {
            crash.record(e) // a broken bundled file is a build bug: report it, start with an empty library
            null
        } catch (e: IllegalArgumentException) {
            crash.record(e)
            null
        }
    }

    /**
     * Applies a delta in ONE transaction: a crash or a bad row halfway leaves the old catalog and version intact.
     * The server sends everything when [since] is 0 or newer than its latest (its catalog was reset): then the local
     * copy is replaced, so rows the server no longer has disappear too — except exercises a workout used: those are
     * only hidden, so old workouts keep their name and history. And when that "everything" is empty: a server
     * behind the phone with no catalog (not imported yet) must not wipe the bundled one or lower the version.
     */
    internal fun apply(delta: CatalogDeltaDto, since: Long, etag: String?) = queries.transaction {
        val serverBehind = delta.version < since
        if (serverBehind && delta.exercises.isEmpty() && delta.programs.isEmpty()) return@transaction
        if (since == 0L || serverBehind) {
            queries.deleteAllMedia()
            queries.hideAllExercises() // the upserts below unhide every exercise the server still has
            queries.deleteUnreferencedExercises()
            queries.deleteAllItems()
            queries.deleteAllPrograms()
        }
        delta.exercises.forEach(::upsert)
        delta.programs.forEach(::upsert)
        queries.saveState(delta.version, etag)
    }

    private fun upsert(dto: ExerciseDto) {
        queries.upsertExercise(dto.toRow())
        queries.deleteMediaOf(dto.id)
        dto.media.forEach { m ->
            queries.insertMedia(Catalog_exercise_media(dto.id, m.position.toLong(), m.kind, m.path, m.url))
        }
    }

    private fun upsert(dto: ProgramDto) {
        queries.upsertProgram(
            Catalog_program(
                id = dto.id,
                slug = dto.slug,
                name = dto.name,
                split = dto.split,
                level = dto.level,
                location_type = dto.locationType,
                description = dto.description,
                hidden = dto.status != CatalogStatus.PUBLISHED,
            ),
        )
        queries.deleteItemsOf(dto.id)
        dto.items.forEach { item ->
            queries.insertItem(
                Catalog_program_item(
                    program_id = dto.id,
                    position = item.position.toLong(),
                    exercise_id = item.exerciseId,
                    sets = item.sets.toLong(),
                    rep_min = item.repMin.toLong(),
                    rep_max = item.repMax.toLong(),
                    rest_seconds = item.restSeconds?.toLong(),
                ),
            )
        }
    }

    private fun ExerciseDto.toRow() = Catalog_exercise(
        id = id,
        slug = slug,
        name = name,
        search_text = CatalogSearch.normalize((listOf(name) + primaryMuscles + secondaryMuscles).joinToString(" ")),
        body_part = bodyPart,
        primary_muscles = json.encodeToString(primaryMuscles),
        secondary_muscles = json.encodeToString(secondaryMuscles),
        equipment = equipment,
        level = level,
        category = category,
        ppl_tag = pplTag,
        force = force,
        mechanic = mechanic,
        met = met,
        default_rest_seconds = defaultRestSeconds.toLong(),
        instructions = json.encodeToString(instructions),
        contraindications = json.encodeToString(contraindications),
        alternative_ids = json.encodeToString(alternativeIds),
        featured = featured,
        // Anything but "published" (hidden, or a status a newer server adds) stays off the library.
        hidden = status != CatalogStatus.PUBLISHED,
    )

    private fun toDetail(row: Catalog_exercise, mediaRows: List<Catalog_exercise_media>, base: String): ExerciseDetail {
        // The dataset sometimes lists a muscle twice or as both primary and secondary: show it once, as primary.
        val primary = stringList(row.primary_muscles).distinct()
        val secondary = stringList(row.secondary_muscles).distinct() - primary.toSet()
        return ExerciseDetail(
            id = row.id,
            name = row.name,
            split = row.ppl_tag,
            splitLabel = row.ppl_tag?.let(CatalogText::label),
            equipment = CatalogText.label(row.equipment),
            level = CatalogText.label(row.level),
            primaryMuscles = CatalogText.muscles(primary).orEmpty(),
            secondaryMuscles = CatalogText.muscles(secondary),
            instructions = stringList(row.instructions).filter { it.isNotBlank() },
            imageUrls = mediaRows.filter {
                it.kind == MediaKind.IMAGE
            }.mapNotNull { media.resolve(base, it.path, it.url) },
        )
    }

    private fun stringList(column: String): List<String> = json.decodeFromString(column)
}
