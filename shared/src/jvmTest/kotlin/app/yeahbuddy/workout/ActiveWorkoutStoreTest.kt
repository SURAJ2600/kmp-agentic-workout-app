// The app-wide session store over a real DB, in virtual time (the clock follows the test scheduler): starting,
// the rest countdown and its platform alarm, ±15 s and Skip, surviving process death, the PR event, finishing.
package app.yeahbuddy.workout

import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.testing.FakeRestAlarm
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import app.yeahbuddy.testing.WorkoutFixtures.item
import app.yeahbuddy.testing.WorkoutFixtures.program
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActiveWorkoutStoreTest {

    private class Observed(val store: ActiveWorkoutStore, val events: MutableList<ActiveWorkoutEvent>) {
        val session: ActiveSession get() = assertIs<ActiveWorkoutState.Active>(store.state.value).session
        val current: CurrentExercise get() = session.current!!
    }

    /** A fresh phone, or (with [from]) the same phone after the process was killed: same DB and settings. */
    private fun TestScope.graph(from: WorkoutTestGraph? = null): WorkoutTestGraph = if (from == null) {
        WorkoutTestGraph(clock = TestClock(scheduler = testScheduler)).apply {
            catalog(exercise("bench", "Bench press"), exercise("row", "Barbell row", split = "pull"))
        }
    } else {
        WorkoutTestGraph(TestClock(scheduler = testScheduler), from.driver, from.settings, idPrefix = "restart")
    }

    /** A store with a screen collecting its state and the app shell collecting its events. */
    private fun TestScope.observe(g: WorkoutTestGraph): Observed {
        val store = g.store(backgroundScope)
        val events = mutableListOf<ActiveWorkoutEvent>()
        backgroundScope.launch { store.events.collect { events += it } }
        backgroundScope.launch { store.state.collect {} }
        runCurrent()
        return Observed(store, events)
    }

    private fun TestScope.act(block: () -> Unit) {
        block()
        runCurrent()
    }

    @Test
    fun given_noWorkout_when_observed_then_none() = runTest {
        val o = observe(graph())

        assertEquals(ActiveWorkoutState.None, o.store.state.value)
    }

    @Test
    fun given_aProgram_when_started_then_theSessionOpensOnItsFirstExercise() = runTest {
        val g = graph()
        g.program(program("pull", name = "Pull day"), item("pull", 0, "row", sets = 4), item("pull", 1, "bench"))
        val o = observe(g)

        act { o.store.startProgram("pull") }

        val opened = assertIs<ActiveWorkoutEvent.Opened>(o.events.single())
        assertEquals(o.session.workoutId, opened.workoutId)
        assertEquals("Pull day", o.session.title)
        assertEquals("pull", o.session.split)
        assertEquals(listOf("Barbell row", "Bench press"), o.session.course.map { it.name })
        assertEquals(listOf(true, false), o.session.course.map { it.current })
        assertEquals("Exercise 1 of 2 · set 1 of 4", o.current.position)
        assertNull(o.current.hint) // first time: no "Last time"
        assertEquals(MiniBar("Pull day 0:00", "Barbell row · set 1 of 4"), o.session.miniBar)
    }

    @Test
    fun given_aSetIsCompleted_when_timePasses_then_theRestCountsDown_andTheAlarmIsSetForItsEnd() = runTest {
        val g = graph()
        val o = observe(g)
        act { o.store.addExercise("bench") }
        act { o.store.onWeightEntered(o.current.nextSetId!!, "60") }

        act { o.store.onCompleteSet() }

        val rest = o.session.rest!!
        assertEquals("1:30", rest.remaining)
        assertEquals("Rest · set 2 of 3 next", rest.title)
        assertEquals("Next: Bench press, 60 kg × 8", rest.next)
        assertEquals(
            g.alarm.pending,
            FakeRestAlarm.Alert(rest.endsAtMs, "Rest done", "Next: Bench press, 60 kg × 8"),
        )
        assertEquals("Exercise 1 of 1 · set 2 of 3", o.current.position)

        advanceTimeBy(30_000)
        runCurrent()

        assertEquals("1:00", o.session.rest!!.remaining)
        assertEquals(MiniBar("Rest 1:00", "Bench press · set 2 of 3 next"), o.session.miniBar)
        assertEquals("0:30", o.session.elapsed)
    }

    @Test
    fun given_aRunningRest_when_plusMinusAndSkip_then_theAlarmMovesAndGoes() = runTest {
        val g = graph()
        val o = observe(g)
        act { o.store.addExercise("bench") }
        act { o.store.onCompleteSet() }
        val end = o.session.rest!!.endsAtMs

        act { o.store.onRestPlus() }
        assertEquals(end + 15_000, g.alarm.pending?.endsAtMs)
        assertEquals("1:45", o.session.rest!!.remaining)

        act { o.store.onRestMinus() }
        act { o.store.onRestMinus() }
        assertEquals(end - 15_000, g.alarm.pending?.endsAtMs)

        act { o.store.onSkipRest() }
        assertNull(g.alarm.pending)
        assertNull(o.session.rest)
    }

    @Test
    fun given_theAppIsKilledMidRest_when_itStartsAgain_then_setsAndTheRemainingRestComeBack() = runTest {
        val before = graph()
        val o = observe(before)
        act { o.store.addExercise("bench") }
        act { o.store.onCompleteSet() }
        advanceTimeBy(20_000)
        runCurrent()

        val after = graph(from = before) // same database file, new process
        val restarted = observe(after)

        assertEquals(o.session.workoutId, restarted.session.workoutId)
        assertEquals(listOf(true, false, false), restarted.current.sets.map { it.completed })
        assertEquals("1:10", restarted.session.rest!!.remaining)
        assertEquals(o.session.rest!!.endsAtMs, after.alarm.pending?.endsAtMs) // alarm set again
    }

    @Test
    fun given_theRestRanOutWhileKilled_when_itStartsAgain_then_noRest_andNoAlarm() = runTest {
        val before = graph()
        val o = observe(before)
        act { o.store.addExercise("bench") }
        act { o.store.onCompleteSet() }
        advanceTimeBy(120_000)

        val after = graph(from = before)
        val restarted = observe(after)

        assertNull(restarted.session.rest)
        assertNull(after.alarm.pending)
        assertNull(after.db.trainingQueries.activeSession().executeAsOne().rest_ends_at)
    }

    @Test
    fun given_aHeavierSet_when_completed_then_onePrEvent_andNoneForTheNextSetAtThatWeight() = runTest {
        val g = graph()
        val o = observe(g)
        act { o.store.addExercise("bench") }
        act { o.store.onWeightEntered(o.current.nextSetId!!, "60") }
        repeat(3) { act { o.store.onCompleteSet() } }
        act { o.store.onFinishClicked() }
        act { o.store.addExercise("bench") }
        act { o.store.onWeightEntered(o.current.nextSetId!!, "65") } // planned sets 2 and 3 follow

        act { o.store.onCompleteSet() }
        act { o.store.onCompleteSet() }

        val prs = o.events.filterIsInstance<ActiveWorkoutEvent.PrAchieved>()
        assertEquals(1, prs.size, "${o.events}")
        assertEquals(PrKind.MAX_WEIGHT, prs.single().kind)
        // 60 × 8 missed the 8–12 range last time, so the plan is the top of the range: 12 reps
        assertEquals("Heaviest weight" to "65 kg × 12", prs.single().label to prs.single().value)
        assertTrue(o.current.sets.first().isPr)
    }

    @Test
    fun given_setsLeft_when_finishTapped_then_confirmFirst_thenFinishedWithTheNotificationPromptOnce() = runTest {
        val g = graph()
        val o = observe(g)
        act { o.store.addExercise("bench") }
        act { o.store.onWeightEntered(o.current.nextSetId!!, "60") }
        act { o.store.onCompleteSet() }

        act { o.store.onFinishClicked() }

        val confirm = assertIs<ActiveWorkoutEvent.ConfirmFinish>(o.events.last()).confirm
        assertEquals("1 of 1 exercises done.", confirm.exercisesDone)
        assertEquals("2 sets of bench press aren’t logged and won’t be saved.", confirm.lost)
        assertEquals(StatValue("1", "set") to StatValue("480", "kg"), confirm.sets to confirm.volume)
        assertEquals("1 set" to "480 kg", confirm.sets.text to confirm.volume.text)

        act { o.store.onFinishConfirmed() }
        val first = assertIs<ActiveWorkoutEvent.Finished>(o.events.last())
        assertTrue(first.showNotificationPrompt)
        assertEquals(ActiveWorkoutState.None, o.store.state.value)
        assertNull(g.alarm.pending)

        act { o.store.addExercise("bench") }
        repeat(3) { act { o.store.onCompleteSet() } }
        act { o.store.onFinishClicked() } // everything done: no sheet
        val second = assertIs<ActiveWorkoutEvent.Finished>(o.events.last())
        assertEquals(false, second.showNotificationPrompt)
    }

    @Test
    fun given_aSetDoneAndARestRunning_when_finishedForSignOut_then_savedLikeAFinish_alarmGone_noSummary() = runTest {
        val g = graph()
        val o = observe(g)
        act { o.store.addExercise("bench") }
        act { o.store.onWeightEntered(o.current.nextSetId!!, "60") }
        act { o.store.onCompleteSet() } // the rest alarm is set
        val id = o.session.workoutId
        val eventsBefore = o.events.size
        assertTrue(o.store.isOpen())

        o.store.finishForSignOut()
        runCurrent()

        val saved = g.workout(id)
        assertEquals(g.clock.now().toEpochMilliseconds(), saved.ended_at)
        assertTrue(saved.calories_est != null)
        assertNull(g.alarm.pending)
        assertEquals(eventsBefore, o.events.size) // no summary screen: the app is signing out
        assertEquals(false, o.store.isOpen())
        assertEquals(ActiveWorkoutState.None, o.store.state.value)
    }

    @Test
    fun given_nothingDone_when_finishConfirmed_then_discarded() = runTest {
        val o = observe(graph())
        act { o.store.addExercise("bench") }

        act { o.store.onFinishClicked() }
        assertTrue(assertIs<ActiveWorkoutEvent.ConfirmFinish>(o.events.last()).confirm.discards)
        act { o.store.onFinishConfirmed() }

        assertEquals(ActiveWorkoutEvent.Discarded, o.events.last())
        assertEquals(ActiveWorkoutState.None, o.store.state.value)
    }

    @Test
    fun given_anOpenWorkout_when_anotherIsStarted_then_askFirst_andDiscardAndStartNewSwapsThem() = runTest {
        val g = graph()
        g.program(program("pull", name = "Pull day"), item("pull", 0, "row"))
        val o = observe(g)
        act { o.store.addExercise("bench") }
        val first = o.session.workoutId

        act { o.store.startProgram("pull") }
        assertEquals(ActiveWorkoutEvent.AlreadyActive(first), o.events.last())

        act { o.store.onDiscardAndStartNew() }
        assertIs<ActiveWorkoutEvent.Opened>(o.events.last())
        assertEquals("Pull day", o.session.title)
        assertTrue(g.workout(first).deleted)
    }

    @Test
    fun given_steppers_when_tapped_then_weightMovesByAPlateStep_andRepsByOne() = runTest {
        val o = observe(graph())
        act { o.store.addExercise("bench") }
        val setId = o.current.nextSetId!!

        act { o.store.onWeightStep(setId, 1) }
        act { o.store.onWeightStep(setId, 1) }
        act { o.store.onRepsStep(setId, -1) }

        assertEquals("5" to "7", o.current.next!!.weight to o.current.next!!.repsText)
    }

    @Test
    fun given_aDoneSetWithItsRestRunning_when_unticked_then_theRestAndAlarmStop() = runTest {
        val g = graph()
        val o = observe(g)
        act { o.store.addExercise("bench") }
        act { o.store.onCompleteSet() }
        val setId = o.current.sets.first().setId

        act { o.store.onToggleSet(setId) }

        assertEquals(false, o.current.sets.first().completed)
        assertNull(o.session.rest)
        assertNull(g.alarm.pending)
    }

    @Test
    fun given_startTappedTwice_when_bothLand_then_bothOpenTheSameWorkout_andNothingAsksToDiscardIt() = runTest {
        val g = graph()
        g.program(program("pull", name = "Pull day"), item("pull", 0, "row"))
        val o = observe(g)

        act {
            o.store.startProgram("pull")
            o.store.startProgram("pull")
        }

        val opened = o.events.map { assertIs<ActiveWorkoutEvent.Opened>(it).workoutId }
        assertEquals(listOf(o.session.workoutId, o.session.workoutId), opened)
        act { o.store.onDiscardAndStartNew() } // a stale "Discard and start new" must not throw it away
        assertEquals(opened.first(), o.session.workoutId)
        assertEquals(0L, g.count("workout", "deleted = 1"))
    }

    // ---- M07: repeat and the Today card ----

    @Test
    fun given_aFinishedWorkout_when_repeated_then_theSessionOpensWithItsExercises() = runTest {
        val g = graph()
        val source = g.logSession("bench", 60.0 to 12, 60.0 to 12)
        val o = observe(g)

        act { o.store.startRepeat(source) }

        assertIs<ActiveWorkoutEvent.Opened>(o.events.single())
        assertEquals("repeat", g.workout(o.session.workoutId).source)
        assertEquals(listOf("Bench press"), o.session.course.map { it.name })
        assertEquals("Exercise 1 of 1 · set 1 of 2", o.current.position)
    }

    @Test
    fun given_aDeletedSource_when_repeated_then_notFound() = runTest {
        val g = graph()
        val source = g.logSession("bench", 60.0 to 12)
        g.repo.deleteWorkout(source)
        val o = observe(g)

        act { o.store.startRepeat(source) }

        assertEquals(ActiveWorkoutEvent.NotFound, o.events.single())
        assertEquals(ActiveWorkoutState.None, o.store.state.value)
    }

    @Test
    fun given_anOpenWorkout_when_aRepeatIsStarted_then_askFirst_andDiscardAndStartNewKeepsTheSource() = runTest {
        val g = graph()
        val source = g.logSession("row", 60.0 to 12)
        val o = observe(g)
        act { o.store.addExercise("bench") }
        val first = o.session.workoutId

        act { o.store.startRepeat(source) }
        assertEquals(ActiveWorkoutEvent.AlreadyActive(first), o.events.last())
        act { o.store.onDiscardAndStartNew() }

        assertIs<ActiveWorkoutEvent.Opened>(o.events.last())
        assertTrue(g.workout(first).deleted)
        assertEquals("repeat", g.workout(o.session.workoutId).source)
        assertEquals(listOf("Barbell row"), o.session.course.map { it.name })
    }

    @Test
    fun given_aProgramOfTheSplit_when_theTodayCardStarts_then_itOpens_asATodayCardWorkout() = runTest {
        val g = graph()
        g.program(program("pull", name = "Pull day"), item("pull", 0, "row"))
        g.logSession("row", 60.0 to 12) // a program beats a repeat
        val o = observe(g)

        act { o.store.startToday("pull") }

        assertIs<ActiveWorkoutEvent.Opened>(o.events.single())
        val workout = g.workout(o.session.workoutId)
        assertEquals(
            listOf("today_card", "pull", "Pull day"),
            listOf(workout.source, workout.program_id, workout.title),
        )
    }

    @Test
    fun given_noProgramButAWorkoutOfTheSplit_when_theTodayCardStarts_then_thatWorkoutIsRepeated() = runTest {
        val g = graph()
        g.logSession("bench", 60.0 to 12, 60.0 to 12, 60.0 to 12, 60.0 to 12)
        val o = observe(g)

        act { o.store.startToday("push") }

        val workout = g.workout(o.session.workoutId)
        assertEquals("today_card" to "Push day", workout.source to workout.title)
        assertEquals("Exercise 1 of 1 · set 1 of 4", o.current.position)
    }

    @Test
    fun given_nothingOfTheSplit_when_theTodayCardStarts_then_anEmptyWorkoutTitledBySplit() = runTest {
        val g = graph()
        val o = observe(g)

        act { o.store.startToday("legs") }

        assertEquals("Leg day", o.session.title)
        assertEquals(emptyList(), o.session.course)
    }

    @Test
    fun given_anOpenWorkout_when_theTodayCardStarts_then_discardAndStartNewKeepsItsChoice() = runTest {
        val g = graph()
        val source = g.logSession("row", 60.0 to 12, 60.0 to 12)
        val o = observe(g)
        act { o.store.addExercise("bench") }

        act { o.store.startToday("pull") }
        assertIs<ActiveWorkoutEvent.AlreadyActive>(o.events.last())
        act { o.store.onDiscardAndStartNew() }

        val workout = g.workout(o.session.workoutId)
        assertEquals("today_card" to "Pull day", workout.source to workout.title)
        assertEquals(listOf("Barbell row"), o.session.course.map { it.name })
        assertTrue(source != workout.id)
    }

    @Test
    fun given_theTodayCardTappedTwice_when_bothLand_then_bothOpenTheSameWorkout() = runTest {
        val g = graph()
        g.logSession("bench", 60.0 to 12)
        val o = observe(g)

        act {
            o.store.startToday("push")
            o.store.startToday("push")
        }

        val opened = o.events.map { assertIs<ActiveWorkoutEvent.Opened>(it).workoutId }
        assertEquals(listOf(o.session.workoutId, o.session.workoutId), opened)
        assertEquals(0L, g.count("workout", "deleted = 1"))
    }

    @Test
    fun given_skipTappedWhileTheAlertTextIsBeingRead_when_theCompleteCarriesOn_then_noAlarmIsLeftSet() = runTest {
        val io = HeldDispatcher(StandardTestDispatcher(testScheduler))
        val g = WorkoutTestGraph(clock = TestClock(scheduler = testScheduler), io = io)
        g.catalog(exercise("bench", "Bench press"))
        val store = g.store(backgroundScope)
        store.addExercise("bench")
        runCurrent()

        io.holding = true
        store.onCompleteSet()
        runCurrent() // held: reading which set is next
        io.runHeld()
        runCurrent() // held: the completeSet write
        io.runHeld()
        runCurrent() // the set is done and its rest saved; held: the re-read for the alert text
        io.holding = false
        store.onSkipRest()
        runCurrent()
        io.runHeld()
        runCurrent()

        assertNull(g.db.trainingQueries.activeSession().executeAsOne().rest_ends_at)
        assertNull(g.alarm.pending)
    }
}
