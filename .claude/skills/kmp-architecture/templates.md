# New feature templates

Replace `Exercise`/`exercisedetail` with your feature. Adjust packages to match the
existing ones (the first store lives at `app.yeahbuddy.today`).

## 1. Shared — State, intents, events

```kotlin
// shared/src/commonMain/kotlin/app/yeahbuddy/exercisedetail/ExerciseDetailState.kt
package app.yeahbuddy.exercisedetail

data class ExerciseDetailState(
    val isLoading: Boolean = true,
    val exercise: ExerciseUi? = null,
    val lastSessions: List<SessionSummaryUi> = emptyList(),
    val error: ErrorUi? = null,
)

data class ExerciseUi(val id: String, val name: String, val equipment: String, val imageUrl: String?)
data class SessionSummaryUi(val dateLabel: String, val bestSet: String)

sealed interface ErrorUi {
    data object Offline : ErrorUi
    data class Generic(val requestId: String?) : ErrorUi
}

sealed interface ExerciseDetailEvent {
    data class OpenSwap(val exerciseId: String) : ExerciseDetailEvent
    data object ShowSavedToast : ExerciseDetailEvent
}
```

## 2. Shared — Repository (DB-first, outbox on write)

```kotlin
// shared/src/commonMain/kotlin/app/yeahbuddy/exercisedetail/ExerciseRepository.kt
package app.yeahbuddy.exercisedetail

interface ExerciseRepository {
    fun observeExercise(id: String): Flow<Exercise?>
    fun observeRecentSessions(exerciseId: String, limit: Long): Flow<List<SessionSummary>>
    suspend fun setFavourite(id: String, favourite: Boolean)
}

class SqlExerciseRepository(
    private val db: YeahBuddyDatabase,
    private val outbox: Outbox,
    private val clock: Clock,
    private val io: CoroutineDispatcher,
) : ExerciseRepository {

    override fun observeExercise(id: String): Flow<Exercise?> =
        db.exerciseQueries.byId(id).asFlow().mapToOneOrNull(io).map { it?.toModel() }

    override fun observeRecentSessions(exerciseId: String, limit: Long): Flow<List<SessionSummary>> =
        db.workoutQueries.recentForExercise(exerciseId, limit).asFlow().mapToList(io)
            .map { rows -> rows.map { it.toModel() } }

    override suspend fun setFavourite(id: String, favourite: Boolean) = withContext(io) {
        val now = clock.now()
        db.transaction {                                 // row + outbox in ONE transaction
            db.userExerciseSettingsQueries.setFavourite(favourite, now.toEpochMilliseconds(), id)
            outbox.enqueue(table = "user_exercise_settings", rowId = id, at = now)
        }
    }
}
```

## 3. Shared — Store

```kotlin
// shared/src/commonMain/kotlin/app/yeahbuddy/exercisedetail/ExerciseDetailStore.kt
package app.yeahbuddy.exercisedetail

class ExerciseDetailStore(
    private val exerciseId: String,
    private val repo: ExerciseRepository,
    private val logger: AppLogger,
    private val scope: CoroutineScope = MainScope(),   // Android passes viewModelScope
) {
    private val _state = MutableStateFlow(ExerciseDetailState())
    val state: StateFlow<ExerciseDetailState> = _state.asStateFlow()

    private val _events = Channel<ExerciseDetailEvent>(Channel.BUFFERED)
    val events: Flow<ExerciseDetailEvent> = _events.receiveAsFlow()

    init {
        scope.launch {
            combine(
                repo.observeExercise(exerciseId),
                repo.observeRecentSessions(exerciseId, limit = 5),
            ) { exercise, sessions -> exercise to sessions }
                .catch { error ->
                    logger.error(error, "ExerciseDetail: observe failed, exerciseId=$exerciseId")
                    _state.update { it.copy(isLoading = false, error = ErrorUi.Generic(null)) }
                }
                .collect { (exercise, sessions) ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            exercise = exercise?.toUi(),
                            lastSessions = sessions.map(SessionSummary::toUi),
                        )
                    }
                }
        }
    }

    fun onFavouriteToggled(favourite: Boolean) {
        scope.launch {
            try {
                repo.setFavourite(exerciseId, favourite)
                _events.send(ExerciseDetailEvent.ShowSavedToast)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error(e, "ExerciseDetail: favourite failed, exerciseId=$exerciseId")
                _state.update { it.copy(error = ErrorUi.Generic(null)) }
            }
        }
    }

    fun onSwapClicked() {
        scope.launch { _events.send(ExerciseDetailEvent.OpenSwap(exerciseId)) }
    }

    /** iOS calls this when the screen goes away; Android's viewModelScope cancels itself. */
    fun close() = scope.cancel()
}
```

## 4. Shared — Koin + iOS accessor

```kotlin
// di/SharedModule.kt (inside the module { } block)
single<ExerciseRepository> { SqlExerciseRepository(get(), get(), get(), get(named("io"))) }
factory { (exerciseId: String) -> ExerciseDetailStore(exerciseId, get(), get()) }

// iosMain/.../di/IosKoin.kt
object IosDependencies : KoinComponent {
    fun exerciseDetailStore(exerciseId: String): ExerciseDetailStore = get { parametersOf(exerciseId) }
}
```

## 5. Android — ViewModel + screen

```kotlin
// androidApp/src/main/kotlin/app/yeahbuddy/android/exercisedetail/ExerciseDetailViewModel.kt
class ExerciseDetailViewModel(
    exerciseId: String,
    repo: ExerciseRepository,
    logger: AppLogger,
) : ViewModel() {
    private val store = ExerciseDetailStore(exerciseId, repo, logger, viewModelScope)
    val state: StateFlow<ExerciseDetailState> = store.state
    val events: Flow<ExerciseDetailEvent> = store.events
    fun onFavouriteToggled(value: Boolean) = store.onFavouriteToggled(value)
    fun onSwapClicked() = store.onSwapClicked()
}

// Koin (android app module)
viewModel { (id: String) -> ExerciseDetailViewModel(id, get(), get()) }

// ExerciseDetailRoute.kt — see compose-ui skill for the full Route/Screen split
@Composable
fun ExerciseDetailRoute(
    exerciseId: String,
    onOpenSwap: (String) -> Unit,
    viewModel: ExerciseDetailViewModel = koinViewModel { parametersOf(exerciseId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val saved = stringResource(R.string.saved)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ExerciseDetailEvent.OpenSwap -> onOpenSwap(event.exerciseId)
                ExerciseDetailEvent.ShowSavedToast -> snackbar.showSnackbar(saved)
            }
        }
    }
    ExerciseDetailScreen(
        state = state,
        snackbarHostState = snackbar,
        onFavouriteToggled = viewModel::onFavouriteToggled,
        onSwapClicked = viewModel::onSwapClicked,
    )
}
```

## 6. iOS — @Observable model + view

```swift
// iosApp/iosApp/ExerciseDetail/ExerciseDetailModel.swift
import Shared
import Observation

@MainActor
@Observable
final class ExerciseDetailModel {
    private(set) var state: ExerciseDetailState
    private let store: ExerciseDetailStore

    init(exerciseId: String) {
        store = IosDependencies.shared.exerciseDetailStore(exerciseId: exerciseId)
        state = store.state.value
    }

    func observe() async {                       // call from .task — cancelled on disappear
        for await newState in store.state { state = newState }
    }

    func favouriteToggled(_ value: Bool) { store.onFavouriteToggled(favourite: value) }
    func swapTapped() { store.onSwapClicked() }

    isolated deinit { store.close() }            // Swift 6.2+; not .onDisappear (fires on push)
}

// ExerciseDetailView.swift — see swiftui-ui skill
struct ExerciseDetailView: View {
    @State private var model: ExerciseDetailModel
    init(exerciseId: String) { _model = State(initialValue: ExerciseDetailModel(exerciseId: exerciseId)) }

    var body: some View {
        ExerciseDetailContent(state: model.state,
                              onFavourite: model.favouriteToggled,
                              onSwap: model.swapTapped)
            .task { await model.observe() }
    }
}
```

## 7. Tests (see unit-testing skill)

```kotlin
// shared/src/commonTest/kotlin/app/yeahbuddy/exercisedetail/ExerciseDetailStoreTest.kt
class ExerciseDetailStoreTest {
    private val repo = FakeExerciseRepository()

    @Test
    fun given_exerciseInDb_when_storeStarts_then_stateShowsIt() = runTest {
        repo.exercises.value = listOf(exercise(id = "bench", name = "Bench press"))
        val store = ExerciseDetailStore("bench", repo, NoopLogger, backgroundScope)

        store.state.test {
            assertEquals(true, awaitItem().isLoading)
            assertEquals("Bench press", awaitItem().exercise?.name)
        }
    }
}
```
