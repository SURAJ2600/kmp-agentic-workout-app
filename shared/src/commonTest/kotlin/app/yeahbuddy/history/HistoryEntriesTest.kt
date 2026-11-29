// Unit tests for the title a history row shows: the workout's own title, else "<Split> day" for push / pull / legs,
// else "Workout" (plan edge case "untitled / long title → '<Split> day' / 'Workout'").
package app.yeahbuddy.history

import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryEntriesTest {

    @Test
    fun given_anOwnTitle_when_titled_then_itWins_evenWithASplit() {
        assertEquals("Upper A", HistoryEntries.title("Upper A", "push"))
    }

    @Test
    fun given_noTitle_when_titledByPushPullOrLegs_then_splitDay() {
        assertEquals("Push day", HistoryEntries.title(null, "push"))
        assertEquals("Pull day", HistoryEntries.title(null, "pull"))
        assertEquals("Leg day", HistoryEntries.title(null, "legs"))
    }

    @Test
    fun given_aBlankTitle_when_titled_then_treatedAsNoTitle() {
        assertEquals("Pull day", HistoryEntries.title("   ", "pull"))
        assertEquals("Workout", HistoryEntries.title("", null))
    }

    @Test
    fun given_noTitleAndNoOrAnOtherSplit_when_titled_then_workout() {
        assertEquals("Workout", HistoryEntries.title(null, null))
        assertEquals("Workout", HistoryEntries.title(null, "core"))
    }
}
