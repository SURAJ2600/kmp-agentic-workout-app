// The art at the top of each welcome page, drawn from tokens (no bitmaps):
//  1. the five athlete pictograms on their split colours at 16% (pictogramLarge 96)
//  2. a static preview of the companion: Rex's face, a question, his answer and a memory chip
//  3. a front/back body map with the left knee and lower back marked, and the caution banner
// The pictures repeat what the text says, so TalkBack gets one short description per page (or none).
package app.yeahbuddy.android.ui.welcome

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbBannerTone
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens

// ---- 1. Athletes ----------------------------------------------------------------------------------------------

/** 3 + 2 roundels; they shrink on very narrow screens so three still fit side by side. */
@Composable
internal fun AthletesArt(modifier: Modifier = Modifier) {
    val gap = LocalSpacing.current.lg
    val c = YbColors
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val size = minOf(Sizes.pictogramLarge, (maxWidth - gap * 2) / 3)
        Column(verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                Roundel(R.drawable.pg_push, c.splitPush, size)
                Roundel(R.drawable.pg_pull, c.splitPull, size)
                Roundel(R.drawable.pg_legs, c.splitLegs, size)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                Roundel(R.drawable.pg_core, c.splitCore, size)
                Roundel(R.drawable.pg_cardio, c.splitCardio, size)
            }
        }
    }
}

@Composable
private fun Roundel(@DrawableRes pictogram: Int, color: Color, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).background(color.copy(alpha = YbTokens.Color.Split.tintAlpha), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(pictogram),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(size * PICTOGRAM_SCALE),
        )
    }
}

private const val PICTOGRAM_SCALE = 0.76f // the design's `.roundel svg { width: 76% }`

// ---- 2. Companion ---------------------------------------------------------------------------------------------

@Composable
internal fun CompanionArt(modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics {},
        verticalArrangement = Arrangement.spacedBy(spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(Sizes.pictogramLarge).background(YbColors.surfaceRaised, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.welcome_2_rex_face), style = MaterialTheme.typography.displaySmall)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.welcome_2_rex_name), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.welcome_2_rex_role),
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
            )
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Bubble(stringResource(R.string.welcome_2_user_message), YbColors.surfaceRaised)
        }
        Bubble(
            stringResource(R.string.welcome_2_rex_face) + " ",
            YbColors.surfaceRaised,
            bold = stringResource(R.string.welcome_2_rex_label),
            rest = stringResource(R.string.welcome_2_rex_message),
            modifier = Modifier.fillMaxWidth(),
        )
        MemoryChip()
    }
}

@Composable
private fun Bubble(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    bold: String? = null,
    rest: String? = null,
) {
    val spacing = LocalSpacing.current
    Text(
        buildAnnotatedString {
            append(text)
            bold?.let { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(it) } }
            rest?.let { append(" $it") }
        },
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .background(color, RoundedCornerShape(YbTokens.Radius.md))
            .padding(horizontal = spacing.md, vertical = spacing.sm),
    )
}

@Composable
private fun MemoryChip(modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Row(
        modifier
            .fillMaxWidth()
            .border(YbTokens.Border.hairline, MaterialTheme.colorScheme.outline, RoundedCornerShape(YbTokens.Radius.sm))
            .padding(horizontal = spacing.md, vertical = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Text(
            stringResource(R.string.welcome_2_memory),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(stringResource(R.string.welcome_2_memory_undo), style = MaterialTheme.typography.labelLarge)
    }
}

// ---- 3. Body map ----------------------------------------------------------------------------------------------

/** One region of the body map in the design's 120 × 240 grid; a circle is a square with radius = half its side. */
private class Region(val x: Float, val y: Float, val w: Float, val h: Float, val r: Float, val marked: Boolean = false)

private fun circle(cx: Float, cy: Float, r: Float, marked: Boolean = false) =
    Region(cx - r, cy - r, 2 * r, 2 * r, r, marked)

// Coordinates copied from the design's SVG (s-welcome-3).
@Suppress("MagicNumber")
private val front = listOf(
    circle(60f, 20f, 14f),
    Region(29f, 40f, 18f, 18f, 9f), Region(73f, 40f, 18f, 18f, 9f),
    Region(46f, 42f, 13f, 22f, 5f), Region(61f, 42f, 13f, 22f, 5f),
    Region(47f, 67f, 26f, 34f, 6f),
    Region(28f, 61f, 12f, 36f, 6f), Region(80f, 61f, 12f, 36f, 6f),
    Region(25f, 100f, 11f, 38f, 5.5f), Region(84f, 100f, 11f, 38f, 5.5f),
    Region(46f, 104f, 28f, 17f, 6f),
    Region(43f, 124f, 15f, 52f, 7.5f), Region(62f, 124f, 15f, 52f, 7.5f),
    circle(50f, 185f, 7f), circle(70f, 185f, 7f, marked = true), // left knee (the figure faces you)
    Region(44f, 196f, 12f, 40f, 6f), Region(64f, 196f, 12f, 40f, 6f),
)

@Suppress("MagicNumber")
private val back = listOf(
    circle(60f, 20f, 14f),
    Region(47f, 34f, 26f, 10f, 5f),
    Region(29f, 40f, 18f, 18f, 9f), Region(73f, 40f, 18f, 18f, 9f),
    Region(46f, 47f, 13f, 28f, 5f), Region(61f, 47f, 13f, 28f, 5f),
    Region(49f, 78f, 22f, 22f, 6f, marked = true), // lower back
    Region(28f, 61f, 12f, 36f, 6f), Region(80f, 61f, 12f, 36f, 6f),
    Region(25f, 100f, 11f, 38f, 5.5f), Region(84f, 100f, 11f, 38f, 5.5f),
    Region(46f, 103f, 28f, 20f, 8f),
    Region(43f, 126f, 15f, 50f, 7.5f), Region(62f, 126f, 15f, 50f, 7.5f),
    Region(44f, 182f, 12f, 52f, 6f), Region(64f, 182f, 12f, 52f, 6f),
)

@Composable
internal fun BodyMapArt(modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    val description = stringResource(R.string.welcome_3_body_map)
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.semantics(mergeDescendants = true) { contentDescription = description },
            horizontalArrangement = Arrangement.spacedBy(spacing.xl),
        ) {
            Figure(front, stringResource(R.string.welcome_3_front))
            Figure(back, stringResource(R.string.welcome_3_back))
        }
        YbBanner(
            text = stringResource(R.string.welcome_3_banner_text),
            lead = stringResource(R.string.welcome_3_banner_region),
            tone = YbBannerTone.WARNING,
            icon = R.drawable.ic_personal_injury,
            modifier = Modifier.padding(top = spacing.xl).widthIn(max = BANNER_MAX_WIDTH),
        )
    }
}

@Composable
private fun Figure(regions: List<Region>, label: String, modifier: Modifier = Modifier) {
    val fill = YbColors.surfaceRaised
    val outline = YbColors.outlineStrong
    val warning = YbColors.warning
    val markedFill = warning.copy(alpha = MARKED_FILL_ALPHA).compositeOver(fill)
    Column(modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(FIGURE_WIDTH, FIGURE_HEIGHT)) {
            val scale = size.width / GRID_WIDTH
            regions.forEach { region ->
                drawRegion(region, scale, if (region.marked) markedFill else fill)
                val stroke = Stroke(width = (if (region.marked) MARKED_STROKE else HAIRLINE_STROKE) * scale)
                drawRegion(region, scale, if (region.marked) warning else outline, stroke)
            }
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun DrawScope.drawRegion(region: Region, scale: Float, color: Color, stroke: Stroke? = null) {
    val topLeft = Offset(region.x * scale, region.y * scale)
    val size = Size(region.w * scale, region.h * scale)
    val corner = CornerRadius(region.r * scale)
    if (stroke ==
        null
    ) {
        drawRoundRect(color, topLeft, size, corner)
    } else {
        drawRoundRect(color, topLeft, size, corner, style = stroke)
    }
}

private const val GRID_WIDTH = 120f
private const val HAIRLINE_STROKE = 1f
private const val MARKED_STROKE = 2.5f
private const val MARKED_FILL_ALPHA = 0.5f
private val FIGURE_WIDTH = 110.dp // the design's SVG size
private val FIGURE_HEIGHT = 220.dp
private val BANNER_MAX_WIDTH = 320.dp

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun WelcomeArtPreview() = YeahBuddyTheme {
    Surface {
        Column(
            Modifier.padding(LocalSpacing.current.xl),
            verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.xl3),
        ) {
            AthletesArt()
            CompanionArt()
            BodyMapArt()
        }
    }
}
