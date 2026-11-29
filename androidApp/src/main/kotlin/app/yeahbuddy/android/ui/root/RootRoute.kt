// The root of the UI, switching on the session: nothing while loading, the welcome pages for a new (or signed-out)
// user, "One last step" for a new account's consents, "Please sign in again" when the account's session ended, the
// 4-tab app for a guest or an account. On top of that it hosts the auth flow: the save-progress sheet
// and one full-screen auth screen at a time (Create account or Sign in), with Back closing it.
// M04: after "Get started" onboarding shows instead of the tabs until it is finished (OnboardingGate), and the
// health-consent screen comes up once per app open, dismissible, when the user agreed to an older text.
// M06: the ownership sheet over the app when this phone's workouts aren't the signed-in account's (OwnershipViewModel).
package app.yeahbuddy.android.ui.root

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.yeahbuddy.android.flavor.FlavorAuth
import app.yeahbuddy.android.ui.auth.ConsentRoute
import app.yeahbuddy.android.ui.auth.CreateAccountRoute
import app.yeahbuddy.android.ui.auth.SaveProgressRoute
import app.yeahbuddy.android.ui.auth.SignInAgainScreen
import app.yeahbuddy.android.ui.auth.SignInRoute
import app.yeahbuddy.android.ui.companion.CompanionTab
import app.yeahbuddy.android.ui.consent.HealthConsentRoute
import app.yeahbuddy.android.ui.onboarding.OnboardingRoute
import app.yeahbuddy.android.ui.profile.ProfileRoute
import app.yeahbuddy.android.ui.shell.AppShell
import app.yeahbuddy.android.ui.today.TodayTab
import app.yeahbuddy.android.ui.welcome.WelcomePager
import app.yeahbuddy.android.ui.workout.ActiveWorkoutRoute
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.sync.OwnershipConflict
import org.koin.compose.viewmodel.koinViewModel

private const val SHEET_KEY = "save_progress_sheet"
private const val CONSENT_KEY = "consent"

@Suppress("LongMethod") // hosts every top-level screen: session states, auth flow (M02), onboarding gate (M04)
@Composable
fun RootRoute(
    modifier: Modifier = Modifier,
    viewModel: RootViewModel = koinViewModel(),
    ownership: OwnershipViewModel = koinViewModel(),
) {
    val session by viewModel.state.collectAsStateWithLifecycle()
    val signInToBackUp by ownership.signInToBackUp.collectAsStateWithLifecycle()
    val conflict by ownership.conflict.collectAsStateWithLifecycle()
    val ownershipBusy by ownership.busy.collectAsStateWithLifecycle()
    val needsOnboarding by viewModel.needsOnboarding.collectAsStateWithLifecycle()
    val showReconsent by viewModel.showReconsentPrompt.collectAsStateWithLifecycle()
    val welcomeNotice by viewModel.welcomeNotice.collectAsStateWithLifecycle()
    var screen by rememberSaveable { mutableStateOf<AuthScreen?>(null) }
    var signInEmail by rememberSaveable { mutableStateOf("") }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }

    LifecycleResumeEffect(viewModel) {
        viewModel.retry()
        onPauseOrDispose {}
    }

    fun open(next: AuthScreen, email: String = "") {
        screen?.let { viewModel.screenClosed(it.name) }
        signInEmail = email
        screen = next
    }

    fun closeScreen() {
        screen?.let { viewModel.screenClosed(it.name) }
        screen = null
    }

    fun closeSheet() {
        viewModel.screenClosed(SHEET_KEY)
        sheetOpen = false
    }

    SessionLeftEffects(session, onLeftReady = { if (sheetOpen) closeSheet() }) { viewModel.screenClosed(CONSENT_KEY) }

    // testTagsAsResourceId: lets Maestro/UiAutomator see testTag(...) values as resource ids.
    Box(modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        // Hidden from TalkBack (and E2E) while an auth screen covers it; kept composed so the tab stays selected.
        Box(Modifier.fillMaxSize().then(if (screen != null) Modifier.clearAndSetSemantics {} else Modifier)) {
            SessionContent(
                session = session,
                showUid = viewModel.showUid,
                onStartAsGuest = viewModel::getStarted,
                onHaveAccount = {
                    viewModel.dismissWelcomeNotice()
                    open(AuthScreen.SIGN_IN)
                },
                onSaveProgress = { sheetOpen = true },
                onSignInAgain = { email ->
                    viewModel.startOver()
                    open(AuthScreen.SIGN_IN, email)
                },
                onStartOver = viewModel::startOver,
                signInToBackUp = signInToBackUp,
                welcomeNotice = welcomeNotice,
                consent = { ConsentRoute(viewModel.screenOwner(CONSENT_KEY)) },
                needsOnboarding = needsOnboarding,
                onboarding = { ScreenRoute(viewModel.screenOwner(RootViewModel.ONBOARDING)) { OnboardingRoute() } },
                showReconsent = showReconsent,
                reconsent = {
                    ReconsentPrompt(viewModel.screenOwner(RootViewModel.RECONSENT), viewModel::dismissReconsent)
                },
            )
        }

        screen?.let { open ->
            CompositionLocalProvider(LocalViewModelStoreOwner provides viewModel.screenOwner(open.name)) {
                when (open) {
                    AuthScreen.CREATE_ACCOUNT -> CreateAccountRoute(
                        onBack = ::closeScreen,
                        onDone = ::closeScreen,
                        onGoToSignIn = { email -> open(AuthScreen.SIGN_IN, email) },
                    )

                    AuthScreen.SIGN_IN -> SignInRoute(
                        initialEmail = signInEmail,
                        onBack = ::closeScreen,
                        onDone = ::closeScreen,
                    )
                }
            }
            BackHandler(onBack = ::closeScreen) // registered after the shell's, so it wins
        }

        if (sheetOpen && session is SessionState.Ready) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides viewModel.screenOwner(SHEET_KEY)) {
                SaveProgressRoute(
                    onDismiss = ::closeSheet,
                    onContinueWithEmail = {
                        closeSheet()
                        open(AuthScreen.CREATE_ACCOUNT)
                    },
                )
            }
        }

        OwnershipLayer(
            conflict,
            ownershipBusy,
            OwnershipActions(
                onAddToAccount = ownership::onAddToAccount,
                onDeleteLocal = ownership::onDeleteLocal,
                onSignInAsPrevious = ownership::onSignInAsPrevious,
            ),
            session = session,
            covered = screen != null || sheetOpen,
        )

        FlavorAuth.Overlay() // dev: the Emulator account dialog, above everything
    }
}

/**
 * M06: whose workouts are these? Asked once the user is in the app (or on "Please sign in again" after "Start over"),
 * with no auth screen or sheet [covered] it.
 */
@Composable
private fun OwnershipLayer(
    conflict: OwnershipConflict?,
    busy: Boolean,
    actions: OwnershipActions,
    session: SessionState,
    covered: Boolean,
) {
    val inApp = session is SessionState.Ready || session is SessionState.NeedsSignIn // the latter: "Start over"
    if (conflict != null && inApp && !covered) OwnershipSheet(conflict, busy, actions)
}

/**
 * A link from the sheet ends on "One last step" before the sheet hears it's done: [onLeftReady] closes it for good,
 * so it doesn't come back once the consents are given. The consent ticks start empty for each account that needs
 * them: [onLeftConsent] drops its ViewModel once it's done.
 */
@Composable
private fun SessionLeftEffects(session: SessionState, onLeftReady: () -> Unit, onLeftConsent: () -> Unit) {
    val leftReady by rememberUpdatedState(onLeftReady)
    val leftConsent by rememberUpdatedState(onLeftConsent)
    val ready = session is SessionState.Ready
    LaunchedEffect(ready) { if (!ready) leftReady() }
    val needsConsent = session is SessionState.NeedsConsent
    LaunchedEffect(needsConsent) { if (!needsConsent) leftConsent() }
}

/** M04: s-consent over the app after the consent text changed. "I agree" and "Not now" both end it through the gate. */
@Composable
private fun ReconsentPrompt(owner: ViewModelStoreOwner, onDismiss: () -> Unit) {
    ScreenRoute(owner) { HealthConsentRoute(onBack = onDismiss, onAgree = {}, onNotNow = {}) }
    BackHandler(onBack = onDismiss) // like "Not now"
}

/** [content] with its ViewModels in [owner] (RootViewModel's home for them). */
@Composable
private fun ScreenRoute(owner: ViewModelStoreOwner, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

/** "One last step" with its ViewModel in [owner] (RootViewModel's home for it). */
@Composable
private fun ConsentRoute(owner: ViewModelStoreOwner) {
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { ConsentRoute() }
}

/**
 * What the session shows: nothing while loading, the welcome pages, One last step, Please sign in again, onboarding
 * (M04, while [needsOnboarding]) or the 4-tab app, with the [reconsent] prompt over it while [showReconsent].
 * [consent], [onboarding], [reconsent] and [todayContent] are slots, so tests can route without Koin.
 */
@Suppress("LongParameterList") // one callback per user intent
@Composable
internal fun SessionContent(
    session: SessionState,
    showUid: Boolean,
    onStartAsGuest: () -> Unit,
    onHaveAccount: () -> Unit,
    onSaveProgress: () -> Unit,
    onSignInAgain: (email: String) -> Unit,
    onStartOver: () -> Unit,
    consent: @Composable () -> Unit,
    // M06: "Please sign in again" opened by the ownership sheet's "Sign in as …" (its title says why).
    signInToBackUp: Boolean = false,
    // M17: the one-time "This account is being deleted…" line on the welcome pages.
    welcomeNotice: String? = null,
    needsOnboarding: Boolean = false,
    onboarding: @Composable () -> Unit = {},
    showReconsent: Boolean = false,
    reconsent: @Composable () -> Unit = {},
    todayContent: @Composable (onBrowsePrograms: () -> Unit) -> Unit = { TodayTab(onBrowsePrograms = it) },
    // M05: the open-workout layer around the tabs (Koin); tests pass a stand-in.
    activeWorkout: @Composable (content: @Composable (miniBar: @Composable () -> Unit) -> Unit) -> Unit = {
        ActiveWorkoutRoute(content = it)
    },
) {
    when (session) {
        SessionState.Loading -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}

        SessionState.Welcome ->
            WelcomePager(onStartAsGuest = onStartAsGuest, onHaveAccount = onHaveAccount, notice = welcomeNotice)

        is SessionState.NeedsConsent -> consent()

        is SessionState.NeedsSignIn -> SignInAgainScreen(
            session,
            onSignIn = onSignInAgain,
            onStartOver = onStartOver,
            toBackUp = signInToBackUp,
        )

        is SessionState.Ready -> if (needsOnboarding) {
            onboarding()
        } else {
            Box(Modifier.fillMaxSize()) {
                // The prompt is modal: while it shows, TalkBack must not reach the tabs behind it, nor an open
                // workout (M05 draws it beside the tabs, so the whole shell is wrapped). The shell stays composed
                // (its tab and workout keep their place), only out of the semantics tree.
                Box(if (showReconsent) Modifier.clearAndSetSemantics {} else Modifier) {
                    AppShell(
                        companionLocked = session.isGuest,
                        onLockedCompanionClick = onSaveProgress,
                        todayContent = todayContent,
                        activeWorkout = activeWorkout,
                        companionContent = {
                            CompanionTab(owner = session.uid.orEmpty(), onSaveProgress = onSaveProgress)
                        },
                        profileContent = {
                            ProfileRoute(
                                account = session,
                                showUid = showUid,
                                onSaveProgress = onSaveProgress,
                            )
                        },
                    )
                }
                if (showReconsent) reconsent()
            }
        }
    }
}
