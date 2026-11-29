// The frame every tab screen shares: background surface, safe-area insets (top + sides; the navigation bar owns
// the bottom), the screen margins (xl at the sides, xl2 top and bottom) and the content max width.
package app.yeahbuddy.android.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.generated.YbTokens

/** [gap] is the space between the children; [scrollable] scrolls the column when it is taller than the screen. */
@Composable
fun YbScreenColumn(
    gap: Dp,
    modifier: Modifier = Modifier,
    scrollable: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalSpacing.current
    val scroll = rememberScrollState()
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                // Insets outside the scroll: scrolled content stops below the status bar instead of sliding under it.
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .then(if (scrollable) Modifier.verticalScroll(scroll) else Modifier)
                .widthIn(max = YbTokens.Layout.MaxWidth.content)
                .padding(horizontal = spacing.xl, vertical = spacing.xl2),
            verticalArrangement = Arrangement.spacedBy(gap),
            content = content,
        )
    }
}
