// The 3 welcome pages (s-welcome-1…3), shown on first start and after signing out. Swipe or the main button moves
// on ("Get started" on page 1, "Continue" on page 2, as in the design); on the last page "Get started" and, on every
// page, "Skip" open the app as a guest; "I already have an account" opens Sign in.
// The buttons stay put below the pager; each page scrolls on its own when a large font makes it taller.
// M17: after the account was deleted (or signed in to during its 30 days) a banner on top says when it will be gone.
package app.yeahbuddy.android.ui.welcome

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewScreenSizes
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import kotlinx.coroutines.launch

/** [button]: the main button's label. Tests tap it by tag (next / get started), never by label. */
private class WelcomePage(val title: Int, val body: Int, val button: Int, val art: @Composable () -> Unit)

private val pages = listOf(
    WelcomePage(R.string.welcome_1_title, R.string.welcome_1_body, R.string.welcome_get_started) { AthletesArt() },
    WelcomePage(R.string.welcome_2_title, R.string.welcome_2_body, R.string.welcome_continue) { CompanionArt() },
    WelcomePage(R.string.welcome_3_title, R.string.welcome_3_body, R.string.welcome_get_started) { BodyMapArt() },
)

@Composable
fun WelcomePager(
    onStartAsGuest: () -> Unit,
    onHaveAccount: () -> Unit,
    modifier: Modifier = Modifier,
    notice: String? = null,
) {
    val spacing = LocalSpacing.current
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val isLast = pager.currentPage == pages.lastIndex
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = YbTokens.Layout.MaxWidth.form).fillMaxSize().padding(horizontal = spacing.xl),
            ) {
                notice?.let { YbBanner(it, Modifier.padding(top = spacing.md).testTag(TestIds.WELCOME_NOTICE)) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    YbTextButton(onClick = onStartAsGuest, modifier = Modifier.testTag(TestIds.WELCOME_SKIP)) {
                        Text(stringResource(R.string.welcome_skip), style = MaterialTheme.typography.labelMedium)
                    }
                }
                HorizontalPager(pager, Modifier.weight(1f).testTag(TestIds.WELCOME_PAGER)) { index ->
                    WelcomePageContent(pages[index], index)
                }
                YbButton(
                    text = stringResource(pages[pager.currentPage].button),
                    onClick = {
                        if (isLast) {
                            onStartAsGuest()
                        } else {
                            scope.launch {
                                pager.animateScrollToPage(pager.currentPage + 1)
                            }
                        }
                    },
                    modifier = Modifier
                        .padding(top = spacing.xl3)
                        .testTag(if (isLast) TestIds.WELCOME_GET_STARTED else TestIds.WELCOME_NEXT),
                )
                YbTextButton(
                    onClick = onHaveAccount,
                    modifier = Modifier.fillMaxWidth().padding(
                        vertical = spacing.sm,
                    ).testTag(TestIds.WELCOME_HAVE_ACCOUNT),
                ) { Text(stringResource(R.string.welcome_have_account), style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

/** Art centred in the space above the text; the whole page scrolls if a large font makes it too tall. */
@Composable
private fun WelcomePageContent(page: WelcomePage, index: Int, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier) // with SpaceBetween: centres the art in the space above the text
            Box(Modifier.padding(vertical = spacing.lg)) { page.art() }
            Column(Modifier.fillMaxWidth()) {
                PageIndicator(index, pages.size)
                Text(
                    stringResource(page.title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(top = spacing.xl, bottom = spacing.sm).semantics { heading() },
                )
                Text(
                    stringResource(page.body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Three short bars, the current one in the text colour (design `.progress`). TalkBack reads "Page 1 of 3". */
@Composable
private fun PageIndicator(current: Int, count: Int, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.welcome_page_of, current + 1, count)
    Row(
        modifier.width(INDICATOR_WIDTH).semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs),
    ) {
        repeat(count) { i ->
            val color = if (i ==
                current
            ) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
            Box(
                Modifier.weight(
                    1f,
                ).height(LocalSpacing.current.xs).background(color, RoundedCornerShape(YbTokens.Radius.xs)),
            )
        }
    }
}

private val INDICATOR_WIDTH = YbTokens.Space.xl6 + YbTokens.Space.sm // 72dp, as in the design

@PreviewLightDark
@PreviewScreenSizes
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun WelcomePagerPreview() = YeahBuddyTheme { WelcomePager(onStartAsGuest = {}, onHaveAccount = {}) }
