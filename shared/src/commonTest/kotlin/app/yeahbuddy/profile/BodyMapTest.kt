package app.yeahbuddy.profile

import app.yeahbuddy.model.account.InjuryDto
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BodyMapTest {

    private val sidedAreas = listOf("shoulder", "elbow", "wrist", "hip", "knee", "ankle")

    @Test
    fun given_frontView_when_listed_then_neckPlusEachSidedJointOnBothSides() {
        val front = BodyMap.regions(BodyView.FRONT)

        assertEquals(13, front.size)
        assertNotNull(BodyMap.region(BodyView.FRONT, "neck", null))
        sidedAreas.forEach { area ->
            listOf("left", "right").forEach { side ->
                assertNotNull(BodyMap.region(BodyView.FRONT, area, side), "$area $side")
            }
        }
        assertNull(BodyMap.region(BodyView.FRONT, "lower_back", null)) // the back is only on the back view
    }

    @Test
    fun given_backView_when_listed_then_itAddsUpperAndLowerBack() {
        val back = BodyMap.regions(BodyView.BACK)

        assertEquals(15, back.size)
        assertNotNull(BodyMap.region(BodyView.BACK, "upper_back", null))
        assertNotNull(BodyMap.region(BodyView.BACK, "lower_back", null))
    }

    @Test
    fun given_everyRegion_when_checked_then_itsAreaIsAnApiBodyArea_andIdsAreUnique() {
        val all = BodyView.entries.flatMap { BodyMap.regions(it) }

        all.forEach { assertTrue(it.bodyArea in ProfileRules.bodyAreas, it.id) }
        all.forEach { assertTrue(it.side == null || it.side in setOf("left", "right"), it.id) }
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals("front_knee_left", BodyMap.region(BodyView.FRONT, "knee", "left")?.id)
    }

    @Test
    fun given_frontView_when_screenRightKneeTapped_then_itIsTheUsersLeftKnee() {
        // Facing the user: their left knee is on the right of the screen (the design's selected "Left knee").
        val hit = BodyMap.hit(BodyView.FRONT, x = 72f, y = 184f)

        assertEquals("knee", hit?.bodyArea)
        assertEquals("left", hit?.side)
        assertEquals("right", BodyMap.hit(BodyView.FRONT, x = 48f, y = 184f)?.side)
    }

    @Test
    fun given_backView_when_screenRightKneeTapped_then_itIsTheUsersRightKnee() {
        assertEquals("right", BodyMap.hit(BodyView.BACK, x = 72f, y = 184f)?.side)
        assertEquals("left", BodyMap.hit(BodyView.BACK, x = 48f, y = 184f)?.side)
    }

    @Test
    fun given_tapsOnEachRegionsCentreAndEdges_when_hit_then_thatRegion() {
        BodyView.entries.flatMap { BodyMap.regions(it) }.forEach { region ->
            listOf(
                region.centerX to region.centerY,
                region.hitLeft to region.hitTop,
                region.hitRight - 0.01f to region.hitBottom - 0.01f,
            ).forEach { (x, y) -> assertEquals(region, BodyMap.hit(region.view, x, y), "${region.id} at $x,$y") }
        }
    }

    @Test
    fun given_tapOnEmptySpace_when_hit_then_nothing() {
        assertNull(BodyMap.hit(BodyView.FRONT, x = 2f, y = 2f))
        assertNull(BodyMap.hit(BodyView.FRONT, x = 60f, y = 160f)) // between the thighs
        assertNull(BodyMap.hit(BodyView.BACK, x = 119f, y = 239f))
    }

    @Test
    fun given_smallestScale_when_drawn_then_everyHitAreaIsAtLeast48dp() {
        assertTrue(BodyMap.HIT_SIZE * BodyMap.MIN_SCALE >= 48f)
        BodyView.entries.flatMap { BodyMap.regions(it) }.forEach { region ->
            assertTrue((region.hitRight - region.hitLeft) * BodyMap.MIN_SCALE >= 48f, region.id)
            assertTrue((region.hitBottom - region.hitTop) * BodyMap.MIN_SCALE >= 48f, region.id)
        }
    }

    @Test
    fun given_eachView_when_hitAreasCompared_then_noneOverlap_andAllFitInTheViewBox() {
        BodyView.entries.forEach { view ->
            val regions = BodyMap.regions(view)
            regions.forEach { r ->
                assertTrue(r.hitLeft >= 0f && r.hitTop >= 0f, r.id)
                assertTrue(r.hitRight <= BodyMap.VIEW_WIDTH && r.hitBottom <= BodyMap.VIEW_HEIGHT, r.id)
            }
            regions.forEachIndexed { i, a ->
                regions.drop(i + 1).forEach { b ->
                    val overlap =
                        abs(a.centerX - b.centerX) < BodyMap.HIT_SIZE && abs(a.centerY - b.centerY) < BodyMap.HIT_SIZE
                    assertTrue(!overlap, "${a.id} overlaps ${b.id}")
                }
            }
        }
    }

    @Test
    fun given_pairedJoint_when_compared_then_mirroredAroundTheMiddle() {
        sidedAreas.forEach { area ->
            val left = assertNotNull(BodyMap.region(BodyView.FRONT, area, "left"))
            val right = assertNotNull(BodyMap.region(BodyView.FRONT, area, "right"))
            assertEquals(BodyMap.VIEW_WIDTH, left.centerX + right.centerX, area)
            assertTrue(left.centerX > right.centerX, "$area: the user's left is on the screen's right")
            assertEquals(left.centerY, right.centerY, area)
        }
    }

    // ---- injuries picked on the map ----

    @Test
    fun given_leftKnee_when_rightKneeTapped_then_oneEntryForBoth() {
        val left = BodyMap.toggleInjury(emptyList(), "knee", "left")

        val both = BodyMap.toggleInjury(left, "knee", "right")

        assertEquals(listOf(InjuryDto("knee", "both")), both)
        assertTrue(BodyMap.isSelected(both, "knee", "left"))
        assertTrue(BodyMap.isSelected(both, "knee", "right"))
    }

    @Test
    fun given_bothKnees_when_leftTapped_then_onlyTheRightStays() {
        val selected = listOf(InjuryDto("knee", "both", note = "sore"))

        val result = BodyMap.toggleInjury(selected, "knee", "left")

        assertEquals(listOf(InjuryDto("knee", "right", note = "sore")), result)
        assertFalse(BodyMap.isSelected(result, "knee", "left"))
    }

    @Test
    fun given_selectedArea_when_tappedAgain_then_removed() {
        val selected = listOf(InjuryDto("lower_back"), InjuryDto("knee", "left"))

        assertEquals(listOf(InjuryDto("knee", "left")), BodyMap.toggleInjury(selected, "lower_back", null))
        assertEquals(listOf(InjuryDto("lower_back")), BodyMap.toggleInjury(selected, "knee", "left"))
    }

    @Test
    fun given_areaWithoutSide_when_aSideTapped_then_thatSide() {
        assertEquals(
            listOf(InjuryDto("hip", "left")),
            BodyMap.toggleInjury(listOf(InjuryDto("hip")), "hip", "left"),
        )
    }

    @Test
    fun given_tenEntries_when_aNewAreaTapped_then_refused_butASecondSideStillMerges() {
        // Ten entries with a new area still free: the server sent both knees as separate entries.
        val full = listOf("neck", "upper_back", "lower_back", "other").map { InjuryDto(it) } +
            listOf("shoulder", "elbow", "wrist", "hip").map { InjuryDto(it, "left") } +
            listOf(InjuryDto("knee", "left"), InjuryDto("knee", "right"))
        assertEquals(10, full.size)

        assertEquals(full, BodyMap.toggleInjury(full, "ankle", "left"))
        assertEquals(InjuryDto("hip", "both"), BodyMap.toggleInjury(full, "hip", "right")[7])
        assertEquals(9, BodyMap.toggleInjury(full, "neck", null).size)
    }
}
