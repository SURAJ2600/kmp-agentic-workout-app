// A screen's top bar: back button (48dp) on the left, then the title: centred (design `.navbar`) or, for a back
// link that names where it goes (s-exercise-detail: "← Exercises"), left-aligned next to the arrow. An optional
// [trailing] text sits on the right (s-memory: "8 items") in the place that otherwise balances the back button.
package app.yeahbuddy.android.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.Sizes

@Composable
fun YbTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    centred: Boolean = true,
    trailing: String? = null,
) {
    Row(modifier.fillMaxWidth().heightIn(min = Sizes.touchMin), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(Sizes.touchMin)) {
            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.auth_back))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = if (centred) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        when {
            trailing != null -> TopBarTrailing(trailing)
            centred -> Spacer(Modifier.size(Sizes.touchMin)) // balances the back button so the title stays centred
        }
    }
}

/** The top bar's right-hand text, at least as wide as the back button so a short one keeps the title centred. */
@Composable
fun TopBarTrailing(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End,
        modifier = modifier.widthIn(min = Sizes.touchMin),
    )
}
