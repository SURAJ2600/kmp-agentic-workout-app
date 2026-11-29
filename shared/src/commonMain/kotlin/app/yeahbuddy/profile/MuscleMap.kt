// The muscle figure on Today and s-muscle-map: where each muscle sits on the front and back figure, in the design's
// 120 x 240 viewBox (docs/design/design-system.html), and which muscle group (rules.MuscleGroup) shades it. Both
// apps draw from this one table, so a shaded chest means the same sets on Android and iOS. Twin of BodyMap.
//
// Shapes are rounded rectangles (a circle is a square with radius = half its side). The front view is a person
// facing you, so it is mirrored: the user's LEFT side is on the RIGHT of the screen (the design labels it "R … L");
// the back view is not mirrored ("L … R"). The design's deltoids overlap the chest/lats by one unit; they are one
// unit narrower here so no two regions of a view overlap. The head and knees are drawn neutral ([outline]).
package app.yeahbuddy.profile

import app.yeahbuddy.rules.MuscleGroup

/** One shaded muscle. [side] is left/right from the USER's point of view, null for a centred muscle. */
data class MuscleMapRegion(
    val view: BodyView,
    /** Short muscle name, e.g. "chest", "lats", "calf". */
    val muscle: String,
    val side: String?,
    val group: MuscleGroup,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val cornerRadius: Float,
) {
    /** Stable id for accessibility nodes and E2E, e.g. "front_chest_left". */
    val id: String get() = listOfNotNull(view.name.lowercase(), muscle, side).joinToString("_")

    val right: Float get() = x + width
    val bottom: Float get() = y + height

    /** True when the two rectangles share any area (touching edges don't count). */
    internal fun overlaps(other: MuscleMapRegion): Boolean =
        x < other.right && other.x < right && y < other.bottom && other.y < bottom
}

/** A neutral part of the figure (head, knees): never shaded. A circle of [radius] around ([centerX], [centerY]). */
data class MuscleMapOutline(
    val view: BodyView,
    val name: String,
    val centerX: Float,
    val centerY: Float,
    val radius: Float,
)

object MuscleMap {
    const val VIEW_WIDTH = BodyMap.VIEW_WIDTH
    const val VIEW_HEIGHT = BodyMap.VIEW_HEIGHT

    private data class Shape(
        val muscle: String,
        val group: MuscleGroup,
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val r: Float,
    )

    // Paired muscles as drawn on the SCREEN-LEFT half; the screen-right twin is mirrored around the middle.
    private val frontPairs = listOf(
        Shape("deltoid", MuscleGroup.SHOULDERS_TRICEPS, 29f, 40f, 17f, 18f, 8.5f),
        Shape("chest", MuscleGroup.CHEST, 46f, 42f, 13f, 22f, 5f),
        Shape("biceps", MuscleGroup.BACK_BICEPS, 28f, 61f, 12f, 36f, 6f),
        Shape("forearm", MuscleGroup.BACK_BICEPS, 25f, 100f, 11f, 38f, 5.5f),
        Shape("quad", MuscleGroup.QUADS, 43f, 124f, 15f, 52f, 7.5f),
        Shape("shin", MuscleGroup.CALVES, 44f, 196f, 12f, 40f, 6f),
    )
    private val frontCentre = listOf(
        Shape("abs", MuscleGroup.ABS, 47f, 67f, 26f, 34f, 6f),
        Shape("hip", MuscleGroup.QUADS, 46f, 104f, 28f, 17f, 6f), // hip flexors / adductors
    )
    private val backPairs = listOf(
        Shape("rear_deltoid", MuscleGroup.SHOULDERS_TRICEPS, 29f, 40f, 17f, 18f, 8.5f),
        Shape("lats", MuscleGroup.BACK_BICEPS, 46f, 47f, 13f, 28f, 5f),
        Shape("triceps", MuscleGroup.SHOULDERS_TRICEPS, 28f, 61f, 12f, 36f, 6f),
        Shape("forearm", MuscleGroup.BACK_BICEPS, 25f, 100f, 11f, 38f, 5.5f),
        Shape("hamstring", MuscleGroup.GLUTES_HAMSTRINGS, 43f, 126f, 15f, 50f, 7.5f),
        Shape("calf", MuscleGroup.CALVES, 44f, 182f, 12f, 52f, 6f),
    )
    private val backCentre = listOf(
        Shape("traps", MuscleGroup.BACK_BICEPS, 47f, 34f, 26f, 10f, 5f),
        Shape("lower_back", MuscleGroup.LOWER_BACK, 49f, 78f, 22f, 22f, 6f),
        Shape("glutes", MuscleGroup.GLUTES_HAMSTRINGS, 46f, 103f, 28f, 20f, 8f),
    )

    private val front = buildView(BodyView.FRONT, frontCentre, frontPairs)
    private val back = buildView(BodyView.BACK, backCentre, backPairs)

    private const val HEAD_Y = 20f
    private const val HEAD_RADIUS = 14f
    private const val KNEE_Y = 185f
    private const val KNEE_X = 50f
    private const val KNEE_RADIUS = 7f

    private val frontOutline = listOf(
        MuscleMapOutline(BodyView.FRONT, "head", VIEW_WIDTH / 2, HEAD_Y, HEAD_RADIUS),
        MuscleMapOutline(BodyView.FRONT, "knee_right", KNEE_X, KNEE_Y, KNEE_RADIUS),
        MuscleMapOutline(BodyView.FRONT, "knee_left", VIEW_WIDTH - KNEE_X, KNEE_Y, KNEE_RADIUS),
    )
    private val backOutline = listOf(MuscleMapOutline(BodyView.BACK, "head", VIEW_WIDTH / 2, HEAD_Y, HEAD_RADIUS))

    private fun buildView(view: BodyView, centre: List<Shape>, pairs: List<Shape>): List<MuscleMapRegion> {
        // Front: the user's left is on the screen's right. Back: the user's left is on the screen's left.
        val screenLeftSide = if (view == BodyView.FRONT) ProfileRules.SIDE_RIGHT else ProfileRules.SIDE_LEFT
        val screenRightSide = if (view == BodyView.FRONT) ProfileRules.SIDE_LEFT else ProfileRules.SIDE_RIGHT
        return centre.map { it.region(view, null, it.x) } + pairs.flatMap {
            listOf(it.region(view, screenLeftSide, it.x), it.region(view, screenRightSide, VIEW_WIDTH - it.x - it.w))
        }
    }

    private fun Shape.region(view: BodyView, side: String?, atX: Float) =
        MuscleMapRegion(view, muscle, side, group, atX, y, w, h, r)

    /** The shaded muscles of [view], centre ones first. */
    fun regions(view: BodyView): List<MuscleMapRegion> = if (view == BodyView.FRONT) front else back

    /** The neutral head (and, on the front, knees) of [view]. */
    fun outline(view: BodyView): List<MuscleMapOutline> = if (view == BodyView.FRONT) frontOutline else backOutline
}
