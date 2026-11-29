// Stand-in for tabs whose features arrive in later milestones (Workouts, Companion, Profile).
package app.yeahbuddy.android.ui.placeholder

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbScreenColumn
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme

@Composable
fun PlaceholderScreen(title: String, modifier: Modifier = Modifier) {
    YbScreenColumn(gap = LocalSpacing.current.sm, modifier = modifier) {
        Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
        Text(
            stringResource(R.string.placeholder_coming_soon),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f)
@Composable
private fun PlaceholderPreview() = YeahBuddyTheme { PlaceholderScreen("Profile") }
