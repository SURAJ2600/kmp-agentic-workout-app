// The muscle-balance figure (s-today's small front view, s-muscle-map's front and back): the shared MuscleMap's
// rounded rectangles drawn on a Canvas in the design's 120 × 240 viewBox, each filled with its group's split hue —
// more of the hue for more sets (shade 0–4), plain surfaceRaised for none — over a hairline outline. The head (and
// on the front the knees) stay neutral. The figure is a picture only: the list next to it carries the same numbers
// as text, so TalkBack reads [contentDescription] once and moves on.
package app.yeahbuddy.android.ui.history

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import app.yeahbuddy.android.ui.exercises.splitColor
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.history.ShadedRegion
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.profile.MuscleMap
import app.yeahbuddy.rules.BalanceRow
import app.yeahbuddy.rules.Shade

/** Size it with an aspect ratio of 1 : 2 (the viewBox); the drawing scales to the width. */
@Composable
fun MuscleFigureCanvas(
    view: BodyView,
    regions: List<ShadedRegion>,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val empty = YbColors.surfaceRaised
    val outline = YbColors.outlineStrong
    val fills = BalanceRow.entries.associateWith { row ->
        val hue = splitColor(row.split) ?: YbColors.textSecondary
        Shade.entries.map { if (it.share == 0.0) empty else hue.copy(alpha = it.share.toFloat()).compositeOver(empty) }
    }
    Canvas(modifier.clearAndSetSemantics { this.contentDescription = contentDescription }) {
        val unit = size.width / MuscleMap.VIEW_WIDTH
        val hairline = Stroke(width = HAIRLINE * unit)
        MuscleMap.outline(view).forEach { part ->
            val center = Offset(part.centerX * unit, part.centerY * unit)
            drawCircle(empty, part.radius * unit, center)
            drawCircle(outline, part.radius * unit, center, style = hairline)
        }
        regions.filter { it.region.view == view }.forEach { (region, shade) ->
            val fill = region.group.row?.let { fills.getValue(it)[shade.coerceIn(0, Shade.MAX.level)] } ?: empty
            val topLeft = Offset(region.x * unit, region.y * unit)
            val box = Size(region.width * unit, region.height * unit)
            val corner = CornerRadius(region.cornerRadius * unit)
            drawRoundRect(fill, topLeft, box, corner)
            drawRoundRect(outline, topLeft, box, corner, style = hairline)
        }
    }
}

private const val HAIRLINE = 1f
