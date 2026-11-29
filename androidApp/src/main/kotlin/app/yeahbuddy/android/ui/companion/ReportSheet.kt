// "Report this reply" (M10 D13): a bottom sheet with the five reasons (one must be picked), an optional comment
// (≤ 500 characters, trimmed by the store) and "Send report". The chat store sends it and shows "Reported" under
// the reply; the toast "Thanks — we'll review it." comes as a ChatEvent.
package app.yeahbuddy.android.ui.companion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbOptionCard
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.model.companion.ReportReason
import app.yeahbuddy.testing.TestIds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportSheet(onSend: (reason: String, comment: String?) -> Unit, onDismiss: () -> Unit) {
    // Fully open (the Send button is below the reasons). The sheet is its own window: its test ids need
    // testTagsAsResourceId again for Maestro.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.semantics { testTagsAsResourceId = true },
    ) {
        ReportContent(onSend = { reason, comment ->
            onSend(reason, comment)
            onDismiss()
        })
    }
}

@Composable
internal fun ReportContent(onSend: (reason: String, comment: String?) -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    var reason by rememberSaveable { mutableStateOf<String?>(null) }
    var comment by rememberSaveable { mutableStateOf("") }
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.xl)
            .padding(bottom = spacing.xl)
            .navigationBarsPadding()
            .testTag(TestIds.REPORT_SHEET),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Text(
            CompanionText.REPORT_TITLE,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            CompanionText.REPORT_REASONS.forEach { (key, label) ->
                YbOptionCard(
                    title = label,
                    detail = "",
                    selected = reason == key,
                    onClick = { reason = key },
                    modifier = Modifier.testTag(TestIds.reportReason(key)),
                )
            }
        }
        YbTextField(
            value = comment,
            onValueChange = { comment = it.take(ReportReason.COMMENT_MAX) },
            label = CompanionText.REPORT_COMMENT,
            inputModifier = Modifier.testTag(TestIds.REPORT_COMMENT),
        )
        YbButton(
            text = CompanionText.REPORT_SEND,
            onClick = { reason?.let { onSend(it, comment) } },
            enabled = reason != null,
            modifier = Modifier.testTag(TestIds.REPORT_SEND),
        )
    }
}
