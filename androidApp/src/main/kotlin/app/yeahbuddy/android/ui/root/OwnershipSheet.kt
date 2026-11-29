// M06: the ownership sheet, over the app when the workouts on this phone aren't the signed-in account's (D2, D3).
// It can't be swiped or backed away: sync stays paused until the user picks a button.
package app.yeahbuddy.android.ui.root

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.sync.OwnershipConflict
import app.yeahbuddy.testing.TestIds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OwnershipSheet(
    conflict: OwnershipConflict,
    busy: Boolean,
    actions: OwnershipActions,
    modifier: Modifier = Modifier,
) {
    ModalBottomSheet(
        onDismissRequest = {}, // never: an answer is needed
        // The sheet is its own window: Maestro needs the test-tag switch here too.
        modifier = modifier.semantics { testTagsAsResourceId = true },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden },
        ),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        scrimColor = YbColors.scrim,
        dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        OwnershipContent(conflict, busy, actions)
    }
}

/** The sheet's content, without the sheet (previews and tests). */
@Composable
fun OwnershipContent(
    conflict: OwnershipConflict,
    busy: Boolean,
    actions: OwnershipActions,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(
        modifier.fillMaxWidth().padding(spacing.xl).testTag(TestIds.OWNERSHIP_SHEET),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            title(conflict),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = spacing.md).semantics { heading() },
        )
        when (conflict) {
            is OwnershipConflict.GuestData -> {
                YbButton(
                    text = stringResource(R.string.ownership_add_to_account),
                    onClick = actions.onAddToAccount,
                    enabled = !busy,
                    modifier = Modifier.testTag(TestIds.OWNERSHIP_ADD_TO_ACCOUNT),
                )
                DeleteButton(stringResource(R.string.ownership_delete_local), busy, actions.onDeleteLocal)
            }

            is OwnershipConflict.OtherAccount -> {
                YbButton(
                    text = conflict.previousEmail?.let { stringResource(R.string.ownership_sign_in_previous, it) }
                        ?: stringResource(R.string.ownership_sign_in_unknown),
                    onClick = actions.onSignInAsPrevious,
                    enabled = !busy,
                    modifier = Modifier.testTag(TestIds.OWNERSHIP_SIGN_IN_PREVIOUS),
                )
                DeleteButton(stringResource(R.string.ownership_delete_other), busy, actions.onDeleteLocal)
            }
        }
    }
}

@Composable
private fun DeleteButton(text: String, busy: Boolean, onClick: () -> Unit) {
    YbButton(
        text = text,
        onClick = onClick,
        enabled = !busy,
        style = YbButtonStyle.DANGER,
        modifier = Modifier.testTag(TestIds.OWNERSHIP_DELETE_LOCAL),
    )
}

@Composable
private fun title(conflict: OwnershipConflict): String = when (conflict) {
    is OwnershipConflict.GuestData -> {
        val email = conflict.accountEmail ?: stringResource(R.string.ownership_your_account)
        if (conflict.workouts > 0) {
            pluralStringResource(R.plurals.ownership_guest_title, conflict.workouts, conflict.workouts, email)
        } else {
            stringResource(R.string.ownership_guest_changes_title, email)
        }
    }

    is OwnershipConflict.OtherAccount -> {
        val email = conflict.previousEmail ?: stringResource(R.string.ownership_another_account)
        val count = conflict.unsyncedWorkouts
        if (count > 0) {
            pluralStringResource(R.plurals.ownership_other_title, count, count, email)
        } else {
            stringResource(R.string.ownership_other_changes_title, email)
        }
    }
}

private val noOwnershipActions = OwnershipActions({}, {}, {})

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OwnershipGuestPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        OwnershipContent(OwnershipConflict.GuestData(3, "sam.lee@mail.com"), busy = false, noOwnershipActions)
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun OwnershipOtherAccountPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        OwnershipContent(OwnershipConflict.OtherAccount(2, "a@x.com"), busy = false, noOwnershipActions)
    }
}
