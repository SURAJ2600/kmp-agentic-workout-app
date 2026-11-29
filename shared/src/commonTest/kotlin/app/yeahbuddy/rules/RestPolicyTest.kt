// Unit tests for RestPolicy: which rest applies after a set, and the ±15 s buttons.
package app.yeahbuddy.rules

import kotlin.test.Test
import kotlin.test.assertEquals

class RestPolicyTest {

    @Test
    fun given_userSetting_when_restChosen_then_userWins() {
        assertEquals(
            45,
            RestPolicy.restSeconds(45, programItemSeconds = 120, mechanic = "isolation", catalogDefaultSeconds = 90),
        )
    }

    @Test
    fun given_programItemRest_when_noUserSetting_then_programWins() {
        assertEquals(
            120,
            RestPolicy.restSeconds(null, programItemSeconds = 120, mechanic = "isolation", catalogDefaultSeconds = 90),
        )
    }

    @Test
    fun given_isolationExercise_when_noOverrides_then_60s() {
        assertEquals(60, RestPolicy.restSeconds(null, null, mechanic = "isolation", catalogDefaultSeconds = 90))
    }

    @Test
    fun given_compoundOrUnknownMechanic_when_noOverrides_then_catalogDefault() {
        assertEquals(90, RestPolicy.restSeconds(null, null, mechanic = "compound", catalogDefaultSeconds = 90))
        assertEquals(90, RestPolicy.restSeconds(null, null, mechanic = null, catalogDefaultSeconds = 90))
    }

    @Test
    fun given_outOfRangeValues_when_restChosen_then_clampedTo0To5Minutes() {
        assertEquals(300, RestPolicy.restSeconds(900, null, null, 90))
        assertEquals(0, RestPolicy.restSeconds(-5, null, null, 90))
        assertEquals(300, RestPolicy.restSeconds(null, null, null, 600))
    }

    @Test
    fun given_runningRest_when_adjusted_then_movesBy15_withinBounds() {
        assertEquals(105, RestPolicy.adjust(90, RestPolicy.ADJUST_STEP_SECONDS))
        assertEquals(75, RestPolicy.adjust(90, -RestPolicy.ADJUST_STEP_SECONDS))
        assertEquals(0, RestPolicy.adjust(10, -RestPolicy.ADJUST_STEP_SECONDS))
        assertEquals(300, RestPolicy.adjust(295, RestPolicy.ADJUST_STEP_SECONDS))
    }
}
