// Pieces both exercise screens draw: the library photo (with its placeholder) and the split pictogram; also the
// split's hue and spoken name.
package app.yeahbuddy.android.ui.exercises

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import coil3.compose.AsyncImage

/**
 * A library photo. The placeholder (surfaceRaised + image icon) is always drawn underneath: it shows while loading,
 * offline before the first view, and when there is no image ([url] null). Coil keeps viewed photos in its disk cache,
 * so they show offline afterwards.
 */
@Composable
internal fun ExercisePhoto(url: String?, contentDescription: String?, modifier: Modifier = Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        Icon(
            painterResource(R.drawable.ic_image),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(Sizes.icon),
        )
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** The split's athlete pictogram in its colour; nothing for untagged or full-body exercises (no pictogram yet). */
@Composable
internal fun SplitPictogram(split: String?, size: Dp, modifier: Modifier = Modifier) {
    val (icon, tint) = splitArt(split) ?: return
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = modifier.size(size))
}

@Composable
private fun splitArt(split: String?): Pair<Int, Color>? = when (split) {
    "push" -> R.drawable.pg_push to YbColors.splitPush
    "pull" -> R.drawable.pg_pull to YbColors.splitPull
    "legs" -> R.drawable.pg_legs to YbColors.splitLegs
    "core" -> R.drawable.pg_core to YbColors.splitCore
    "cardio" -> R.drawable.pg_cardio to YbColors.splitCardio
    else -> null
}

/** The split's hue, for its chip's tint; null when it has none. */
@Composable
internal fun splitColor(split: String?): Color? = splitArt(split)?.second

/**
 * The split's spoken name ("pull", "upper body") for every catalog tag and program split (iOS: SplitNames);
 * null when unknown.
 */
@Composable
internal fun splitName(split: String): String? = when (split) {
    "push" -> R.string.split_name_push
    "pull" -> R.string.split_name_pull
    "legs" -> R.string.split_name_legs
    "core" -> R.string.split_name_core
    "cardio" -> R.string.split_name_cardio
    "upper" -> R.string.split_name_upper
    "lower" -> R.string.split_name_lower
    "full_body" -> R.string.split_name_full_body
    else -> null
}?.let { stringResource(it) }
