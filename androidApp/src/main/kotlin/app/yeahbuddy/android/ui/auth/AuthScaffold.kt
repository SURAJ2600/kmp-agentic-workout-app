// The frame of the full-screen auth screens (Create account, Sign in, One last step, Please sign in again): top bar,
// a scrolling form and the main button pinned at the bottom above the keyboard. Also the effect that acts on
// AuthStore's navigation.
package app.yeahbuddy.android.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.yeahbuddy.android.ui.components.YbTopBar
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.auth.AuthNavigation

@Composable
internal fun AuthScaffold(
    /** Both null for the screens with no way back (One last step, Please sign in again): no top bar, same spacing. */
    title: String?,
    onBack: (() -> Unit)?,
    bottom: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = AuthFormMaxWidth).fillMaxSize().padding(horizontal = spacing.xl)) {
                if (title != null && onBack != null) {
                    YbTopBar(title = title, onBack = onBack)
                } else {
                    Spacer(Modifier.height(Sizes.touchMin))
                }
                Column(
                    Modifier.weight(
                        1f,
                    ).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(spacing.md),
                    content = content,
                )
                Column(
                    Modifier.fillMaxWidth().padding(top = spacing.sm, bottom = spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    content = bottom,
                )
            }
        }
    }
}

/** Runs AuthStore's navigation once: [onDone] after a sign-in or link, [onGoToSignIn] when the email has an account. */
@Composable
internal fun AuthNavigationEffect(
    navigation: AuthNavigation?,
    onConsume: () -> Unit,
    onDone: () -> Unit,
    onGoToSignIn: (email: String) -> Unit = {},
) {
    val consume by rememberUpdatedState(onConsume)
    val done by rememberUpdatedState(onDone)
    val goToSignIn by rememberUpdatedState(onGoToSignIn)
    LaunchedEffect(navigation) {
        val target = navigation ?: return@LaunchedEffect
        consume()
        when (target) {
            AuthNavigation.Done -> done()
            is AuthNavigation.GoToSignIn -> goToSignIn(target.email)
        }
    }
}
