// The tappable body map on s-injuries. The figure (the design's 120 × 240 drawing) is painted on a Canvas; every joint
// from the shared BodyMap table sits on top as its own 48dp toggle, so TalkBack finds each one as a checkbox ("Left
// knee, Selected") and E2E can tap it by id. Drawn at BodyMap.MIN_SCALE (2 dp per unit = 240 × 480 dp), where the
// shared table guarantees the 48dp squares never overlap. The front view is mirrored: the user's left is on the
// screen's right, which the R / L letters under the feet say too. A picked joint fills with the warning colour.
package app.yeahbuddy.android.ui.onboarding

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.profile.BodyMap
import app.yeahbuddy.profile.BodyMapRegion
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.testing.TestIds

@Composable
internal fun BodyMapCanvas(
    view: BodyView,
    selected: List<InjuryDto>,
    onToggle: (BodyMapRegion) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale = BodyMap.MIN_SCALE
    val viewLabel = stringResource(if (view == BodyView.FRONT) R.string.injuries_front else R.string.injuries_back)
    val mapLabel = stringResource(R.string.injuries_map_label, viewLabel)
    Box(
        modifier
            .size((BodyMap.VIEW_WIDTH * scale).dp, (BodyMap.VIEW_HEIGHT * scale).dp)
            .semantics { contentDescription = mapLabel }
            .testTag(TestIds.ONBOARDING_BODY_MAP),
    ) {
        Figure(view, selected)
        SideLetters(view)
        BodyMap.regions(view).forEach { region ->
            JointToggle(region, BodyMap.isSelected(selected, region.bodyArea, region.side), onToggle)
        }
    }
}

@Composable
private fun Figure(view: BodyView, selected: List<InjuryDto>) {
    val shape = YbColors.surface
    val outline = YbColors.outline
    val joint = YbColors.surfaceRaised
    val jointOutline = YbColors.outlineStrong
    val warning = YbColors.warning
    val pickedFill = warning.copy(alpha = PICKED_FILL_ALPHA).compositeOver(joint)
    val silhouette = if (view == BodyView.FRONT) frontSilhouette else backSilhouette
    Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
        val unit = size.width / BodyMap.VIEW_WIDTH
        silhouette.forEach { part ->
            drawPart(part, unit, shape)
            drawPart(part, unit, outline, Stroke(width = HAIRLINE * unit))
        }
        BodyMap.regions(view).forEach { region ->
            val picked = BodyMap.isSelected(selected, region.bodyArea, region.side)
            val center = Offset(region.centerX * unit, region.centerY * unit)
            val radius = BodyMap.MARKER_RADIUS * unit
            drawCircle(if (picked) pickedFill else joint, radius, center)
            drawCircle(
                if (picked) warning else jointOutline,
                radius,
                center,
                style = Stroke(width = (if (picked) PICKED_STROKE else HAIRLINE) * unit),
            )
        }
    }
}

/**
 * "R" bottom-left and "L" bottom-right on the front (mirrored), the other way round on the back. Laid over a figure
 * (also M07's muscle map); [modifier] can inset the letters.
 */
@Composable
internal fun SideLetters(view: BodyView, modifier: Modifier = Modifier) {
    val front = view == BodyView.FRONT
    Box(modifier.fillMaxSize().clearAndSetSemantics {}) {
        Text(
            if (front) SIDE_R else SIDE_L,
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
            modifier = Modifier.align(Alignment.BottomStart),
        )
        Text(
            if (front) SIDE_L else SIDE_R,
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

/** The 48dp toggle over one joint's hit square. */
@Composable
private fun JointToggle(region: BodyMapRegion, picked: Boolean, onToggle: (BodyMapRegion) -> Unit) {
    val scale = BodyMap.MIN_SCALE
    val label = injuryLabel(region.bodyArea, region.side)
    val state = stringResource(if (picked) R.string.injury_state_selected else R.string.injury_state_not_selected)
    Box(
        Modifier
            .offset((region.hitLeft * scale).dp, (region.hitTop * scale).dp)
            .size((BodyMap.HIT_SIZE * scale).dp)
            .clip(CircleShape)
            .toggleable(value = picked, role = Role.Checkbox, onValueChange = { onToggle(region) })
            .semantics {
                contentDescription = label
                stateDescription = state
            }
            .testTag("${TestIds.ONBOARDING_BODY_MAP}_${region.id}"),
    )
}

/** One rounded rectangle of the figure in viewBox units; a circle is a square with radius = half its side. */
private class Part(val x: Float, val y: Float, val w: Float, val h: Float, val r: Float)

private fun circle(cx: Float, cy: Float, r: Float) = Part(cx - r, cy - r, 2 * r, 2 * r, r)

private fun DrawScope.drawPart(part: Part, unit: Float, color: Color, stroke: Stroke? = null) {
    val topLeft = Offset(part.x * unit, part.y * unit)
    val size = Size(part.w * unit, part.h * unit)
    val corner = CornerRadius(part.r * unit)
    if (stroke ==
        null
    ) {
        drawRoundRect(color, topLeft, size, corner)
    } else {
        drawRoundRect(color, topLeft, size, corner, style = stroke)
    }
}

// The figure from the design's SVG (s-injuries, s-welcome-3), without its knee circles: the joints come from BodyMap.
@Suppress("MagicNumber")
private val frontSilhouette = listOf(
    circle(60f, 20f, 14f),
    Part(29f, 40f, 18f, 18f, 9f), Part(73f, 40f, 18f, 18f, 9f),
    Part(46f, 42f, 13f, 22f, 5f), Part(61f, 42f, 13f, 22f, 5f),
    Part(47f, 67f, 26f, 34f, 6f),
    Part(28f, 61f, 12f, 36f, 6f), Part(80f, 61f, 12f, 36f, 6f),
    Part(25f, 100f, 11f, 38f, 5.5f), Part(84f, 100f, 11f, 38f, 5.5f),
    Part(46f, 104f, 28f, 17f, 6f),
    Part(43f, 124f, 15f, 52f, 7.5f), Part(62f, 124f, 15f, 52f, 7.5f),
    Part(44f, 196f, 12f, 40f, 6f), Part(64f, 196f, 12f, 40f, 6f),
)

@Suppress("MagicNumber")
private val backSilhouette = listOf(
    circle(60f, 20f, 14f),
    Part(47f, 34f, 26f, 10f, 5f),
    Part(29f, 40f, 18f, 18f, 9f), Part(73f, 40f, 18f, 18f, 9f),
    Part(46f, 47f, 13f, 28f, 5f), Part(61f, 47f, 13f, 28f, 5f),
    Part(49f, 78f, 22f, 22f, 6f),
    Part(28f, 61f, 12f, 36f, 6f), Part(80f, 61f, 12f, 36f, 6f),
    Part(25f, 100f, 11f, 38f, 5.5f), Part(84f, 100f, 11f, 38f, 5.5f),
    Part(46f, 103f, 28f, 20f, 8f),
    Part(43f, 126f, 15f, 50f, 7.5f), Part(62f, 126f, 15f, 50f, 7.5f),
    Part(44f, 182f, 12f, 52f, 6f), Part(64f, 182f, 12f, 52f, 6f),
)

private const val HAIRLINE = 1f
private const val PICKED_STROKE = 2.5f
private const val PICKED_FILL_ALPHA = 0.5f
private const val SIDE_L = "L"
private const val SIDE_R = "R"
