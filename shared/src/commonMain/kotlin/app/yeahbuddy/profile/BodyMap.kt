// The body map on s-injuries: where each tappable joint sits on the front and back figure, in the design's
// 120 x 240 viewBox, and which one a tap hits. Both apps draw and hit-test from this one table, so a tap on the
// left knee means the same thing on Android, iOS and the server (InjuryDto bodyArea "knee", side "left"). It also
// turns taps into the injury list the user picked (one entry per body area; left + right = "both").
//
// The front view is a person facing you, so it is mirrored: the user's LEFT side is on the RIGHT of the screen.
// The back view is not mirrored. Every joint has a square hit area of HIT_SIZE units; the squares never overlap,
// and drawn at MIN_SCALE (dp per unit) or bigger each one is at least 48 dp wide and tall (Material touch target).
package app.yeahbuddy.profile

import app.yeahbuddy.model.account.InjuryDto

enum class BodyView { FRONT, BACK }

/** One tappable joint. [side] is left/right from the USER's point of view, null for neck and back. */
data class BodyMapRegion(
    val view: BodyView,
    /** One of [ProfileRules.bodyAreas] (never "other": that one is a chip, not on the map). */
    val bodyArea: String,
    val side: String?,
    /** Centre of the joint marker and of its hit square, in viewBox units. */
    val centerX: Float,
    val centerY: Float,
) {
    /** Stable id for accessibility nodes and E2E, e.g. "front_knee_left". */
    val id: String get() = listOfNotNull(view.name.lowercase(), bodyArea, side).joinToString("_")

    val hitLeft: Float get() = centerX - BodyMap.HIT_SIZE / 2
    val hitTop: Float get() = centerY - BodyMap.HIT_SIZE / 2
    val hitRight: Float get() = centerX + BodyMap.HIT_SIZE / 2
    val hitBottom: Float get() = centerY + BodyMap.HIT_SIZE / 2

    /** True when ([x], [y]) is inside the hit square (left/top edges included, right/bottom excluded). */
    fun contains(x: Float, y: Float): Boolean = x >= hitLeft && x < hitRight && y >= hitTop && y < hitBottom
}

object BodyMap {
    const val VIEW_WIDTH = 120f
    const val VIEW_HEIGHT = 240f

    /** Smallest size the apps may draw the map at: 2 dp per unit (240 x 480 dp). */
    const val MIN_SCALE = 2f

    /** Side of each joint's hit square in viewBox units: 48 dp at [MIN_SCALE]. */
    const val HIT_SIZE = 24f

    /** Radius of the visible joint marker, in viewBox units (the design's knee circle). */
    const val MARKER_RADIUS = 7f

    private const val MIDDLE = VIEW_WIDTH / 2

    // Joints with a side, as (area, x on the SCREEN-LEFT half, y). The screen-right twin is mirrored around MIDDLE.
    private val pairedJoints = listOf(
        Triple("shoulder", 34f, 48f),
        Triple("elbow", 26f, 88f),
        Triple("hip", 48f, 112f),
        Triple("wrist", 22f, 136f),
        Triple("knee", 48f, 184f),
        Triple("ankle", 48f, 226f),
    )

    private val front: List<BodyMapRegion> = buildView(BodyView.FRONT, centre = listOf("neck" to 36f))
    private val back: List<BodyMapRegion> =
        buildView(BodyView.BACK, centre = listOf("neck" to 36f, "upper_back" to 64f, "lower_back" to 88f))

    private fun buildView(view: BodyView, centre: List<Pair<String, Float>>): List<BodyMapRegion> {
        // Front: the user's left is on the screen's right. Back: the user's left is on the screen's left.
        val screenLeftSide = if (view == BodyView.FRONT) ProfileRules.SIDE_RIGHT else ProfileRules.SIDE_LEFT
        val screenRightSide = if (view == BodyView.FRONT) ProfileRules.SIDE_LEFT else ProfileRules.SIDE_RIGHT
        return centre.map { (area, y) -> BodyMapRegion(view, area, null, MIDDLE, y) } +
            pairedJoints.flatMap { (area, x, y) ->
                listOf(
                    BodyMapRegion(view, area, screenLeftSide, x, y),
                    BodyMapRegion(view, area, screenRightSide, VIEW_WIDTH - x, y),
                )
            }
    }

    fun regions(view: BodyView): List<BodyMapRegion> = if (view == BodyView.FRONT) front else back

    /** The joint whose hit square holds ([x], [y]) in viewBox units, or null for a tap on nothing. */
    fun hit(view: BodyView, x: Float, y: Float): BodyMapRegion? = regions(view).firstOrNull { it.contains(x, y) }

    /** The region for [bodyArea] on [side] in [view], or null when that view doesn't show it. */
    fun region(view: BodyView, bodyArea: String, side: String?): BodyMapRegion? =
        regions(view).firstOrNull { it.bodyArea == bodyArea && it.side == side }

    /** True when [bodyArea] on [side] (null for neck and back) shows as selected; "both" covers each side. */
    fun isSelected(selected: List<InjuryDto>, bodyArea: String, side: String?): Boolean =
        selected.any { it.bodyArea == bodyArea && (it.side == side || it.side == ProfileRules.SIDE_BOTH) }

    /**
     * Taps [bodyArea] on [side] (left/right, or null for areas without sides). One entry per body area: tapping
     * the second side turns it into "both", tapping a side of "both" leaves the other one. A new area beyond
     * [ProfileRules.MAX_INJURIES] is refused ([selected] comes back unchanged). Notes stay with their entry.
     */
    fun toggleInjury(selected: List<InjuryDto>, bodyArea: String, side: String?): List<InjuryDto> {
        val index = selected.indexOfFirst { it.bodyArea == bodyArea }
        if (index < 0) {
            return if (selected.size >= ProfileRules.MAX_INJURIES) selected else selected + InjuryDto(bodyArea, side)
        }
        val current = selected[index]
        val next = when {
            side == null || current.side == side -> null
            current.side == null -> current.copy(side = side)
            current.side == ProfileRules.SIDE_BOTH -> current.copy(side = opposite(side))
            else -> current.copy(side = ProfileRules.SIDE_BOTH)
        }
        return if (next == null) selected - current else selected.toMutableList().also { it[index] = next }
    }

    private fun opposite(side: String) = if (side ==
        ProfileRules.SIDE_LEFT
    ) {
        ProfileRules.SIDE_RIGHT
    } else {
        ProfileRules.SIDE_LEFT
    }
}
