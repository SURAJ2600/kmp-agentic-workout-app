// The muscle figure's table: every region inside the 120 x 240 viewBox, every shown muscle group drawn at least once,
// no two regions of a view overlapping, paired muscles mirrored with the user's sides, unique ids.
package app.yeahbuddy.profile

import app.yeahbuddy.rules.MuscleGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MuscleMapTest {

    private val all = BodyView.entries.flatMap { MuscleMap.regions(it) }

    @Test
    fun given_everyRegion_when_checked_then_insideTheViewBox() {
        all.forEach {
            assertTrue(it.x >= 0f && it.y >= 0f, "${it.id} starts outside")
            assertTrue(it.right <= MuscleMap.VIEW_WIDTH && it.bottom <= MuscleMap.VIEW_HEIGHT, "${it.id} ends outside")
            assertTrue(it.width > 0f && it.height > 0f && it.cornerRadius <= minOf(it.width, it.height) / 2, it.id)
        }
        BodyView.entries.flatMap { MuscleMap.outline(it) }.forEach {
            assertTrue(it.centerX - it.radius >= 0f && it.centerX + it.radius <= MuscleMap.VIEW_WIDTH, it.name)
            assertTrue(it.centerY - it.radius >= 0f && it.centerY + it.radius <= MuscleMap.VIEW_HEIGHT, it.name)
        }
    }

    @Test
    fun given_theEightShownGroups_when_checked_then_eachHasARegion_andOtherHasNone() {
        val drawn = all.map { it.group }.toSet()

        MuscleGroup.entries.filter { it.row != null }.forEach { assertTrue(it in drawn, "$it is not on the figure") }
        assertTrue(MuscleGroup.OTHER !in drawn)
    }

    @Test
    fun given_eachView_when_regionsCompared_then_noneOverlap() {
        BodyView.entries.forEach { view ->
            val regions = MuscleMap.regions(view)
            regions.forEachIndexed { i, a ->
                regions.drop(i + 1).forEach { b -> assertTrue(!a.overlaps(b), "${a.id} overlaps ${b.id}") }
            }
        }
    }

    @Test
    fun given_pairedMuscles_when_checked_then_mirrored_andFrontIsTheUsersRightOnTheScreenLeft() {
        val left = MuscleMap.regions(BodyView.FRONT).single { it.id == "front_chest_left" }
        val right = MuscleMap.regions(BodyView.FRONT).single { it.id == "front_chest_right" }

        assertTrue(right.x < left.x) // the user's right chest is on the screen's left
        assertEquals(MuscleMap.VIEW_WIDTH, right.x + left.right)
        assertTrue(MuscleMap.regions(BodyView.BACK).single { it.id == "back_lats_left" }.x < MuscleMap.VIEW_WIDTH / 2)
        assertEquals(all.size, all.map { it.id }.toSet().size)
    }

    @Test
    fun given_twoRectangles_when_theyOnlyTouch_then_noOverlap() {
        val a = MuscleMap.regions(BodyView.FRONT).single { it.id == "front_deltoid_right" }
        val chest = MuscleMap.regions(BodyView.FRONT).single { it.id == "front_chest_right" }

        assertEquals(a.right, chest.x) // they touch
        assertTrue(!a.overlaps(chest))
        assertTrue(a.overlaps(a.copy(x = a.x + 1f)))
    }
}
