// The frame of a Profile detail (s-account, s-privacy, Training, Body stats): a top bar with Back and the title when
// it stands alone (phones), just the title when it sits beside the list (wide windows), then a scrolling column at
// the form width (560dp) and an optional bottom button. [action] is a short text on the bar's right (s-memory's count).
package app.yeahbuddy.android.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.yeahbuddy.android.ui.components.TopBarTrailing
import app.yeahbuddy.android.ui.components.YbTopBar
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.generated.YbTokens

@Composable
internal fun DetailScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    action: String? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = YbTokens.Layout.MaxWidth.form).fillMaxSize().padding(horizontal = spacing.xl),
            ) {
                if (onBack != null) {
                    YbTopBar(title = title, onBack = onBack, trailing = action)
                } else {
                    Row(Modifier.padding(top = spacing.md), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f).heightIn(min = Sizes.touchMin).semantics { heading() },
                        )
                        action?.let { TopBarTrailing(it) }
                    }
                }
                Column(
                    Modifier.weight(
                        1f,
                    ).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(spacing.xl),
                    content = content,
                )
                bottom?.let {
                    Column(
                        Modifier.fillMaxWidth().padding(top = spacing.sm, bottom = spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        content = it,
                    )
                }
            }
        }
    }
}
