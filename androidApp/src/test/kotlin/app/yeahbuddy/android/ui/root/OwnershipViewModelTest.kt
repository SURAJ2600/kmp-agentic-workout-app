// The ownership sheet's ViewModel (M06): it shows LocalDataOwner's question, forwards the buttons (one at a time),
// and remembers that "Please sign in again" was opened by [Sign in as …] until the user leaves that screen. MockK fakes
// the shared LocalDataOwner and SessionStore (their rules are tested in :shared).
package app.yeahbuddy.android.ui.root

import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.sync.LocalDataOwner
import app.yeahbuddy.sync.OwnershipConflict
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnershipViewModelTest {

    private val main: TestDispatcher = StandardTestDispatcher()
    private val conflict = MutableStateFlow<OwnershipConflict?>(null)
    private var work: CompletableDeferred<Unit>? = null
    private val owner = mockk<LocalDataOwner> {
        every { conflict } returns this@OwnershipViewModelTest.conflict
        coEvery { addToAccount() } coAnswers { work?.await() }
        coEvery { deleteLocal() } coAnswers { work?.await() }
    }
    private val ready = SessionState.Ready(
        uid = "b",
        isGuest = false,
        email = "b@x.com",
        provider = AuthProvider.PASSWORD,
    )
    private val signInAsA = SessionState.NeedsSignIn(email = "a@x.com", provider = AuthProvider.PASSWORD)
    private val sessionState = MutableStateFlow<SessionState>(ready)
    private val session = mockk<SessionStore> {
        every { state } returns sessionState
        coEvery { switchToPreviousAccount() } coAnswers { sessionState.value = signInAsA }
        coEvery { startOver() } coAnswers {}
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(main)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = OwnershipViewModel(owner, session).also { main.scheduler.runCurrent() }

    @Test
    fun given_aQuestion_when_asked_then_theSheetShowsIt() {
        val viewModel = viewModel()
        val guestData = OwnershipConflict.GuestData(workouts = 3, accountEmail = "b@x.com")

        conflict.value = guestData

        assertEquals(guestData, viewModel.conflict.value)
    }

    @Test
    fun given_guestData_when_addToAccount_then_copied_andButtonsDisabledMeanwhile() = runTest(main) {
        val viewModel = viewModel()
        work = CompletableDeferred()

        viewModel.onAddToAccount()
        runCurrent()
        assertTrue(viewModel.busy.value)
        viewModel.onDeleteLocal() // a second tap while copying does nothing
        work?.complete(Unit)
        runCurrent()

        assertFalse(viewModel.busy.value)
        coVerify(exactly = 1) { owner.addToAccount() }
        coVerify(exactly = 0) { owner.deleteLocal() }
    }

    @Test
    fun given_aQuestion_when_deleteLocal_then_forwarded() = runTest(main) {
        val viewModel = viewModel()

        viewModel.onDeleteLocal()
        runCurrent()

        coVerify(exactly = 1) { owner.deleteLocal() }
    }

    @Test
    fun given_askedAtStartOver_when_deleteLocal_then_wipedFirst_thenOnToTheWelcomeScreens() = runTest(main) {
        sessionState.value = signInAsA // "Start over" on "Please sign in again" asked first
        val viewModel = viewModel()

        viewModel.onDeleteLocal()
        runCurrent()

        coVerifyOrder {
            owner.deleteLocal()
            session.startOver() // does nothing unless "Please sign in again" is showing
        }
    }

    @Test
    fun given_otherAccountsData_when_signInAsThem_then_signInAgainSaysWhy_untilLeft() = runTest(main) {
        val viewModel = viewModel()

        viewModel.onSignInAsPrevious()
        runCurrent()

        coVerify(exactly = 1) { session.switchToPreviousAccount() }
        assertTrue(viewModel.signInToBackUp.value)

        sessionState.value = SessionState.Welcome // "Sign in" (or Start over) leaves the screen
        runCurrent()
        assertFalse(viewModel.signInToBackUp.value)
    }

    @Test
    fun given_nobodyToSignInAs_when_signInAsPrevious_then_noReason() = runTest(main) {
        coEvery { session.switchToPreviousAccount() } coAnswers {} // no earlier account: nothing changes
        val viewModel = viewModel()

        viewModel.onSignInAsPrevious()
        runCurrent()

        assertFalse(viewModel.signInToBackUp.value)
    }

    @Test
    fun given_anAccountWhoseSessionEnded_when_signInAgainShows_then_noBackupReason() = runTest(main) {
        val viewModel = viewModel()

        sessionState.value = signInAsA // revoked elsewhere: the ordinary "Please sign in again"
        runCurrent()

        assertFalse(viewModel.signInToBackUp.value)
    }
}
