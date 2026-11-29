// The Profile tab as a list-detail layout: Material 3's ListDetailPaneScaffold shows the list or one detail at a time
// on phones (Back returns to the list) and both side by side on expanded windows, with Account open by default.
// It also runs the store's one-time events: a save closes its editor, a body-stats tap without a current health
// consent opens s-consent over the pane (its "I agree" then opens the editor), and a refused value is shown.
// M06: Sign out and the backup line come from AccountBackupViewModel (sign-out backs up first).
// M11: Memory opens the viewer with its own ViewModel (dropped when it closes, so it loads afresh next time); its
// "Review consent" opens s-consent too, and "I agree" reads the list again.
// M10 follow-up: Coach opens "Edit companion" (s-consent first without a current consent, like body stats) with its
// own ViewModel; closing it (saved or not) reads the Coach row again. The chat header reads the same cache when the
// Companion tab shows again.
// M17: Privacy & data gets its own ViewModel the same way (the export's state is read afresh on every open).
package app.yeahbuddy.android.ui.profile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.ThreePaneScaffoldNavigator
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.yeahbuddy.android.ui.companion.CompanionSetupRoute
import app.yeahbuddy.android.ui.consent.HealthConsentRoute
import app.yeahbuddy.android.ui.memory.MemoryRoute
import app.yeahbuddy.profile.ProfileEvent
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.profile.TrainingSettings
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.settings.Appearance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ProfileRoute(
    account: SessionState.Ready,
    showUid: Boolean,
    onSaveProgress: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = koinViewModel(),
    backupViewModel: AccountBackupViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val appearance by viewModel.appearance.collectAsStateWithLifecycle()
    val backupLine by backupViewModel.backupLine.collectAsStateWithLifecycle()
    val signOut by backupViewModel.signOut.collectAsStateWithLifecycle()
    val sync = AccountSync(backupLine, signOut)
    val navigator = rememberListDetailPaneScaffoldNavigator<ProfileDestination>()
    val scope = rememberCoroutineScope()
    // What s-consent opens after "I agree" (body stats), or null when it is closed.
    var consentFor by rememberSaveable { mutableStateOf<ConsentReason?>(null) }
    var invalidField by rememberSaveable { mutableStateOf<String?>(null) }
    // Bumped when the Memory viewer must read its list again (back from s-consent with "I agree").
    var memoryReload by remember { mutableIntStateOf(0) }
    ShownEffects(navigator, viewModel::onShown, viewModel::memoryClosed, viewModel::coachClosed)
    DetailClosedEffect(navigator, ProfileDestination.PRIVACY, viewModel::privacyClosed)

    fun open(destination: ProfileDestination) {
        invalidField = null
        scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, destination) }
    }

    fun bodyStats() {
        if (state.canEditBodyStats) open(ProfileDestination.BODY_STATS) else viewModel.onBodyStatsOpened()
    }

    fun coach() {
        if (state.canEditBodyStats) open(ProfileDestination.COACH) else consentFor = ConsentReason.COACH
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ProfileEvent.Saved -> closeEditor(navigator, scope)
                ProfileEvent.ShowHealthConsent -> consentFor = ConsentReason.BODY_STATS
                is ProfileEvent.Invalid -> invalidField = event.field
                ProfileEvent.HealthConsentWithdrawn -> Unit // the switch and the body stats show it
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        ProfilePane(
            navigator = navigator,
            list = { ProfileHome(account, state, onOpen = ::open, onBodyStats = ::bodyStats, onCoach = ::coach) },
            detail = { destination, onBack ->
                ProfileDetail(
                    destination = destination,
                    content = DetailContent(account, showUid, state, appearance, invalidField, sync),
                    actions = DetailActions(
                        account = accountActions(viewModel, backupViewModel, onSaveProgress, ::bodyStats),
                        onSaveBodyStats = viewModel::saveBodyStats,
                        onSaveTraining = viewModel::saveTraining,
                    ),
                    onBack = onBack,
                    memory = { back ->
                        MemoryDetail(viewModel.memoryOwner(), back, { consentFor = ConsentReason.MEMORY }, memoryReload)
                    },
                    privacy = { PrivacyScreen(viewModel.privacyOwner(), it) { consentFor = ConsentReason.PRIVACY } },
                    coach = { back -> CoachDetail(viewModel.coachOwner(), back) { closeEditor(navigator, scope) } },
                )
            },
        )
        consentFor?.let { reason ->
            ConsentOverlay(
                owner = viewModel.consentOwner(),
                onClose = {
                    consentFor = null
                    viewModel.consentClosed()
                },
                onAgree = { if (reason == ConsentReason.MEMORY) memoryReload++ else reason.then?.let(::open) },
            )
        }
    }
}

/** Profile › Memory with its own ViewModel home [owner] (see ProfileViewModel.memoryOwner). */
@Composable
private fun MemoryDetail(owner: ViewModelStoreOwner, onBack: (() -> Unit)?, onOpenConsent: () -> Unit, reload: Int) {
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        MemoryRoute(onBack, onOpenConsent, reload)
    }
}

/** Profile › Privacy & data with its own ViewModel home [owner] (see ProfileViewModel.privacyOwner). */
@Composable
private fun PrivacyScreen(owner: ViewModelStoreOwner, onBack: (() -> Unit)?, onTurnOnHealth: () -> Unit) {
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        PrivacyRoute(onTurnOnHealth = onTurnOnHealth, onBack = onBack)
    }
}

/** Profile › Coach: "Edit companion" with its own ViewModel home [owner] (see ProfileViewModel.coachOwner). */
@Composable
private fun CoachDetail(owner: ViewModelStoreOwner, onBack: (() -> Unit)?, onSave: () -> Unit) {
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        CompanionSetupRoute(onSave = onSave, onBack = onBack, viewModel = koinViewModel())
    }
}

/** s-consent over the pane, with its own ViewModel home [owner]; "I agree" closes it, then runs [onAgree]. */
@Composable
private fun ConsentOverlay(owner: ViewModelStoreOwner, onClose: () -> Unit, onAgree: () -> Unit) {
    BackHandler(onBack = onClose)
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
        HealthConsentRoute(
            onBack = onClose,
            onAgree = {
                onClose()
                onAgree()
            },
            onNotNow = onClose,
        )
    }
}

private fun accountActions(
    viewModel: ProfileViewModel,
    backup: AccountBackupViewModel,
    onSaveProgress: () -> Unit,
    onBodyStats: () -> Unit,
) = AccountActions(
    onSaveProgress = onSaveProgress,
    onSignOut = backup::onSignOutConfirmed,
    onWeightUnitChange = viewModel::onWeightUnitChange,
    onHeightUnitChange = viewModel::onHeightUnitChange,
    onAppearanceChange = viewModel::onAppearanceChange,
    onBodyStats = onBodyStats,
    backup = SignOutBackupActions(
        onRetry = backup::onSignOutConfirmed,
        onDelete = backup::onSignOutAndDelete,
        onCancel = backup::onSignOutCancelled,
        onFinishWorkout = backup::onFinishAndSignOut,
    ),
)

/**
 * Why s-consent is open: before body stats or the coach (Edit companion reads the coach from the server, which needs
 * a current consent: ProfileStore.onBodyStatsOpened), from the Privacy switch, or Memory's "Review consent". [then] is
 * the detail "I agree" opens.
 */
private enum class ConsentReason(val then: ProfileDestination?) {
    BODY_STATS(ProfileDestination.BODY_STATS),
    PRIVACY(null),
    MEMORY(null),
    COACH(ProfileDestination.COACH),
}

/**
 * Runs [onShow] each time the Profile tab is shown (the tabs compose only the selected one) and when the app comes
 * back (a chat may have made the coach or saved a memory meanwhile), and [onMemoryClose] / [onCoachClose] when the
 * Memory viewer / "Edit companion" closes.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun ShownEffects(
    navigator: ThreePaneScaffoldNavigator<ProfileDestination>,
    onShow: () -> Unit,
    onMemoryClose: () -> Unit,
    onCoachClose: () -> Unit,
) {
    val shown by rememberUpdatedState(onShow)
    LifecycleResumeEffect(Unit) {
        shown()
        onPauseOrDispose {}
    }
    DetailClosedEffect(navigator, ProfileDestination.MEMORY, onMemoryClose)
    DetailClosedEffect(navigator, ProfileDestination.COACH, onCoachClose)
}

/** Runs [onClose] when the open detail stops being [detail] (Back, a save, or another detail on a wide window). */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun DetailClosedEffect(
    navigator: ThreePaneScaffoldNavigator<ProfileDestination>,
    detail: ProfileDestination,
    onClose: () -> Unit,
) {
    val isOpen = navigator.currentDestination?.contentKey == detail
    var wasOpen by rememberSaveable(detail) { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    LaunchedEffect(isOpen) {
        if (wasOpen && !isOpen) close()
        wasOpen = isOpen
    }
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
private fun closeEditor(navigator: ThreePaneScaffoldNavigator<ProfileDestination>, scope: CoroutineScope) {
    val open = navigator.currentDestination?.contentKey
    if (open in setOf(ProfileDestination.BODY_STATS, ProfileDestination.TRAINING, ProfileDestination.COACH)) {
        scope.launch { navigator.navigateBack() }
    }
}

/**
 * The scaffold. [detail] gets the open destination (Account when nothing is open on a wide window) and the Back
 * action, null when list and detail sit side by side.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun ProfilePane(
    navigator: ThreePaneScaffoldNavigator<ProfileDestination>,
    list: @Composable () -> Unit,
    detail: @Composable (ProfileDestination, (() -> Unit)?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val value = navigator.scaffoldValue
    val twoPane = value[ListDetailPaneScaffoldRole.List] == PaneAdaptedValue.Expanded &&
        value[ListDetailPaneScaffoldRole.Detail] == PaneAdaptedValue.Expanded
    val open = navigator.currentDestination?.contentKey ?: ProfileDestination.ACCOUNT
    NavigableListDetailPaneScaffold(
        navigator = navigator,
        modifier = modifier,
        listPane = { AnimatedPane { list() } },
        detailPane = {
            AnimatedPane {
                detail(open, if (twoPane) null else ({ scope.launch { navigator.navigateBack() } }))
            }
        },
    )
}

/** What the details show. */
internal class DetailContent(
    val account: SessionState.Ready,
    val showUid: Boolean,
    val state: ProfileUiState,
    val appearance: Appearance,
    val invalidField: String?,
    val sync: AccountSync,
)

/** What the details can do; Account's own actions include the units, which body stats use too. */
internal class DetailActions(
    val account: AccountActions,
    val onSaveBodyStats: (heightCm: Double?, weightKg: Double?, age: Int?, sex: String?) -> Unit,
    val onSaveTraining: (TrainingSettings) -> Unit,
)

@Composable
private fun ProfileDetail(
    destination: ProfileDestination,
    content: DetailContent,
    actions: DetailActions,
    onBack: (() -> Unit)?,
    memory: @Composable (onBack: (() -> Unit)?) -> Unit,
    privacy: @Composable (onBack: (() -> Unit)?) -> Unit,
    coach: @Composable (onBack: (() -> Unit)?) -> Unit,
) {
    when (destination) {
        ProfileDestination.ACCOUNT -> AccountDetail(
            content.account,
            content.showUid,
            content.state,
            content.appearance,
            actions.account,
            onBack,
            sync = content.sync,
        )

        ProfileDestination.BODY_STATS -> BodyStatsDetail(
            content.state,
            content.invalidField,
            onWeightUnitChange = actions.account.onWeightUnitChange,
            onSave = actions.onSaveBodyStats,
            onBack = onBack,
        )

        ProfileDestination.TRAINING -> TrainingDetail(
            content.state,
            content.invalidField,
            actions.onSaveTraining,
            onBack,
        )

        ProfileDestination.PRIVACY -> privacy(onBack)

        ProfileDestination.MEMORY -> memory(onBack)

        ProfileDestination.COACH -> coach(onBack)
    }
}
