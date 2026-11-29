// The chat's input must ride on top of the keyboard. imePadding() would pad by the whole keyboard height, but the chat
// ends above the tab bar, so that leaves a gap the size of the bar: this pads only by the part of the keyboard that
// actually covers this layout. (The activity uses adjustResize: the window no longer pans, the app moves things.)
package app.yeahbuddy.android.ui.companion

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView

@Composable
fun Modifier.keyboardPadding(): Modifier {
    val density = LocalDensity.current
    val root = LocalView.current
    var below by remember { mutableIntStateOf(0) } // pixels between this layout's bottom and the window's
    val keyboard = WindowInsets.ime.getBottom(density)
    val cover = with(density) { (keyboard - below).coerceAtLeast(0).toDp() }
    return onGloballyPositioned { below = (root.height - it.boundsInRoot().bottom).toInt().coerceAtLeast(0) }
        .padding(bottom = cover)
}
