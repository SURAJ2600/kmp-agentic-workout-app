// The frame every onboarding question shares (s-goal … s-body-stats): Back on the left (hidden on question 1, plan
// §12), Skip on the right, a 6-part progress bar, "Question n of 6", the question as a headline, its explanation,
// then the answers in a scrolling column under an opaque top bar (back, Skip, progress) and the main button pinned
// at the bottom above the keyboard. Centred at the form width (560dp) on wide windows. The main button is the
// neutral filled one: orange is for Start/Complete only.
package app.yeahbuddy.android.ui.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds

/** The 6 questions the user counts (the consent screen in between isn't one). */
internal const val QUESTION_COUNT = 6

/** What the header shows: [number] of [QUESTION_COUNT]; [showCaption] false hides "Question n of 6" (s-injuries). */
internal class QuestionHeader(
    val number: Int,
    val title: String,
    val subtitle: String? = null,
    val optional: Boolean = false,
    val showCaption: Boolean = true,
)

@Suppress("LongParameterList") // the frame's parts: header, nav, content, bottom buttons
@Composable
internal fun QuestionScaffold(
    header: QuestionHeader,
    onBack: (() -> Unit)?,
    onSkip: () -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize().testTag(TestIds.ONBOARDING_SCREEN), color = MaterialTheme.colorScheme.background) {
        Box(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = YbTokens.Layout.MaxWidth.form).fillMaxSize().padding(horizontal = spacing.xl),
            ) {
                // The top bar is opaque and drawn above the questions: scrolled content (the body map) ends at its
                // bottom edge, a gap below the progress bars, instead of showing between the bars.
                Column(
                    Modifier
                        .zIndex(1f)
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(bottom = spacing.sm),
                ) {
                    QuestionNavBar(onBack, onSkip)
                    ProgressBar(header.number, Modifier.padding(top = spacing.sm))
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().clipToBounds().verticalScroll(rememberScrollState()),
                ) {
                    QuestionTitle(header)
                    Column(
                        Modifier.padding(top = spacing.xl2, bottom = spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(spacing.sm),
                        content = content,
                    )
                }
                Column(
                    Modifier.fillMaxWidth().padding(top = spacing.sm, bottom = spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(spacing.sm),
                    content = bottom,
                )
            }
        }
    }
}

@Composable
private fun QuestionNavBar(onBack: (() -> Unit)?, onSkip: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = Sizes.touchMin), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.ONBOARDING_BACK)) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.auth_back))
            }
        }
        Spacer(Modifier.weight(1f))
        YbTextButton(onClick = onSkip, modifier = Modifier.testTag(TestIds.ONBOARDING_SKIP)) {
            Text(
                stringResource(R.string.onboarding_skip),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 6 bars of 4dp (radius xs): the first [done] in the text colour, the rest in outline. One TalkBack node. */
@Composable
private fun ProgressBar(done: Int, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.onboarding_progress, done, QUESTION_COUNT)
    Row(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs),
    ) {
        repeat(QUESTION_COUNT) { index ->
            Box(
                Modifier
                    .weight(1f)
                    .height(YbTokens.Radius.xs)
                    .background(
                        if (index <
                            done
                        ) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        RoundedCornerShape(YbTokens.Radius.xs),
                    ),
            )
        }
    }
}

@Composable
private fun QuestionTitle(header: QuestionHeader, modifier: Modifier = Modifier) = Column(modifier) {
    val spacing = LocalSpacing.current
    if (header.showCaption) {
        Text(
            stringResource(
                if (header.optional) R.string.onboarding_question_optional else R.string.onboarding_question,
                header.number,
                QUESTION_COUNT,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
            modifier = Modifier.padding(top = spacing.xl2),
        )
    }
    Text(
        header.title,
        style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier
            .padding(top = if (header.showCaption) spacing.xs + spacing.xxs else spacing.xl, bottom = spacing.sm)
            .semantics { heading() },
    )
    header.subtitle?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
