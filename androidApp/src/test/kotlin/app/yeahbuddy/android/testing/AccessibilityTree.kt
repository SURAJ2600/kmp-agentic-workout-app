// What TalkBack (and Maestro) can actually reach: the Compose view's accessibility nodes. Compose's own test finders
// (onNodeWithTag …) walk the whole semantics tree, so they also "see" nodes hidden under a full-screen scrim or
// dialog; the accessibility provider leaves out nodes that are covered, so a test that asks it catches a layer
// that hides (or fails to hide) the one below. Run such tests with @GraphicsMode(NATIVE): Compose works out what is
// covered with android.graphics.Region, which Robolectric's default LEGACY mode only fakes (then nothing is covered).
package app.yeahbuddy.android.testing

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo

/** Every text and content description in [root]'s Compose views that accessibility services are given. */
fun accessibleLabels(root: View): List<String> = composeViews(root).flatMap { view ->
    val provider = view.accessibilityNodeProvider ?: return@flatMap emptyList()
    // Compose uses its semantics ids as virtual view ids: small numbers, so trying a range finds them all.
    (0 until MAX_VIRTUAL_ID).mapNotNull { provider.createAccessibilityNodeInfo(it) }
        .filter(AccessibilityNodeInfo::isVisibleToUser)
        .flatMap { listOfNotNull(it.text?.toString(), it.contentDescription?.toString()) }
}

private fun composeViews(view: View): List<View> = buildList {
    if (view.javaClass.simpleName == "AndroidComposeView") add(view)
    if (view is ViewGroup) (0 until view.childCount).forEach { addAll(composeViews(view.getChildAt(it))) }
}

private const val MAX_VIRTUAL_ID = 2_000
