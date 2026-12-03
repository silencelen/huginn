package com.silencelen.huginn.desktop.share

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.SHARE_BANNER_TAG
import com.silencelen.huginn.ui.SharingBanner
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The share bar is a fixed window,
 * [ShareBarModel.WIDTH] wide and [ShareBarModel.ROW_HEIGHT] a row, drawn as the
 * app's banner (one line, ellipsized). What it must say has to fit in it.
 */
@OptIn(ExperimentalTestApi::class)
class ShareBarFitTest {

    private class Seen(val cut: List<String>, val rowHeightDp: Float, val stopHeightDp: Float)

    private fun draw(line: String, compact: Boolean = true): Seen {
        val cut = mutableListOf<String>()
        var h = 0f
        var sh = 0f
        runComposeUiTest {
            setContent {
                HuginnTheme(darkTheme = true, rowMetrics = com.silencelen.huginn.ui.system.DesktopRowMetrics, rootSurface = true) {
                    Box(Modifier.width(ShareBarModel.WIDTH.dp)) {
                        Column { SharingBanner(line, onStop = {}, compact = compact) }
                    }
                }
            }
            waitForIdle()
            fun walk(n: SemanticsNode) {
                n.config.getOrNull(SemanticsProperties.Text)?.forEach { t ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                    if (layouts.any { it.hasVisualOverflow || it.isLineEllipsized(0) }) cut += t.text
                }
                n.children.forEach(::walk)
            }
            onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
            h = onNodeWithTag(SHARE_BANNER_TAG).fetchSemanticsNode().size.height / density.density
            sh = onNodeWithTag("$SHARE_BANNER_TAG.stop", useUnmergedTree = true).fetchSemanticsNode().size.height / density.density
        }
        return Seen(cut, h, sh)
    }

    /**
     * The window is `rows x ROW_HEIGHT` tall ([ShareBarModel.size]); every row
     * drawn taller than that pushes the rows under it down, so the window cuts
     * the excess off the bottom, and with a few captures the last row's Stop.
     */
    @Test
    fun `a bar row fits the height the bar's window gives it`() {
        val seen = draw(ShareBarModel.rows(listOf(Captured("1", "main", null))).single().line)
        assertTrue(
            seen.rowHeightDp <= ShareBarModel.ROW_HEIGHT,
            "a row is drawn ${seen.rowHeightDp} dp tall, the window gives each row ${ShareBarModel.ROW_HEIGHT}",
        )
    }

    @Test
    fun `the Stop is at least 28 dp tall and the line is not cut`() {
        val seen = draw(ShareBarModel.rows(listOf(Captured("1", "a-rather-long-session-name", null))).single().line)
        assertTrue(seen.stopHeightDp >= 28f, "Stop is ${seen.stopHeightDp} dp tall")
        // "Stop" itself reads as overflowing in this harness even in the old 48 dp banner (its own bounds are not cut).
        assertTrue(seen.cut.filter { it != "Stop" }.isEmpty(), "cut: ${seen.cut}")
    }

    /**
     * J5: the window [ShareBarModel.size] gives n rows holds every row's whole
     * Stop, for 1 to 5 rows. The rows are laid out at their own height here
     * (nothing squeezes the last one), as the window's content would need them.
     */
    @Test
    fun `every row keeps its full Stop at 1 to 5 rows`() {
        for (n in 1..5) {
            val rows = ShareBarModel.rows((1..n).map { Captured("$it", "session $it", null) })
            val (w, h) = ShareBarModel.size(rows.size)
            var bottoms = emptyList<Float>()
            runComposeUiTest {
                setContent {
                    HuginnTheme(darkTheme = true, rowMetrics = com.silencelen.huginn.ui.system.DesktopRowMetrics, rootSurface = true) {
                        Box(Modifier.size(w.dp, h.dp)) {
                            ShareBarRows(rows, onStop = {}, modifier = Modifier.wrapContentHeight(Alignment.Top, unbounded = true))
                        }
                    }
                }
                waitForIdle()
                bottoms = onAllNodesWithTag("$SHARE_BANNER_TAG.stop", useUnmergedTree = true).fetchSemanticsNodes()
                    .map { it.boundsInRoot.bottom / density.density }
            }
            assertEquals(n, bottoms.size)
            bottoms.forEachIndexed { i, b ->
                assertTrue(b <= h + 0.5f, "with $n rows, row ${i + 1}'s Stop ends at $b dp; the window is $h dp tall")
            }
        }
    }
}
