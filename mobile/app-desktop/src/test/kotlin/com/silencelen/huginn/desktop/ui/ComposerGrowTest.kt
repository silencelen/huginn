package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.Composer
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * THE DESKTOP COMPOSER GROWS WITH ITS DRAFT (Train F, F6).
 *
 * A reported bug: the box stayed one line tall when the text went to a new line,
 * so the draft had to be brought into view with the arrow keys. Drawn as the
 * session column lays it out (a weighted body above, the frame in a padded
 * column below), at three widths and three draft lengths, in a window tall
 * enough that the cap is the 160 dp constant.
 */
@OptIn(ExperimentalTestApi::class)
class ComposerGrowTest {

    private val widths = listOf(520, 760, 1280)

    private fun draft(lines: Int) = List(lines) { "line ${it + 1}" }.joinToString("\n")

    private fun window(w: Int, h: Int = 800, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(Size(w.toFloat(), h.toFloat()), Density(1f)) { block() }

    private fun SkikoComposeUiTest.frame(onPane: @androidx.compose.runtime.Composable () -> Unit = {}, text: () -> String) {
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth())
                    onPane()
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        ComposerFrame(
                            value = TextFieldValue(text()),
                            onValueChange = {},
                            placeholder = { "Send" },
                            attach = {},
                            interruptLabel = "Interrupt",
                            showInterrupt = false,
                            onInterrupt = {},
                            canSend = true,
                            onSend = {},
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun SkikoComposeUiTest.boxHeight(): Float =
        onNodeWithTag("composer.box").fetchSemanticsNode().size.height.toFloat()

    /**
     * A GUARD for both views (F6b): under a card stack that takes 0.7 of what it
     * is handed, laid out by [com.silencelen.huginn.desktop.ui.common.CardsOverComposer]
     * as the session and chat views do, twelve lines draw the box exactly as tall
     * as with no card, inside the window. A plain column there handed the frame
     * the 0.3 the stack left, and the box stayed one line tall at 360 px.
     */
    @Test
    fun `under a card stack the box grows as it does with no card`() {
        for (h in listOf(360, 720)) {
            var bare = 0f
            window(1280, h) { frame { draft(12) }; bare = boxHeight() }
            window(1280, h) {
                setContent {
                    HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth())
                            com.silencelen.huginn.desktop.ui.common.CardsOverComposer(cards = {
                                com.silencelen.huginn.ui.PinnedCards(share = 0.7f) { Box(Modifier.fillMaxSize()) }
                            }) {
                                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                    ComposerFrame(
                                        value = TextFieldValue(draft(12)), onValueChange = {}, placeholder = { "Send" },
                                        attach = {}, interruptLabel = "Interrupt", showInterrupt = false,
                                        onInterrupt = {}, canSend = true, onSend = {},
                                    )
                                }
                            }
                        }
                    }
                }
                waitForIdle()
                assertEquals(bare, boxHeight(), 1f, "$h px: under the card the box drew ${boxHeight()}, with none $bare")
                val box = onNodeWithTag("composer.box").fetchSemanticsNode().boundsInRoot
                assertTrue(box.bottom <= h + 1f, "$h px: the box was drawn past the window: $box")
            }
        }
    }

    @Test
    fun `one line is one line tall at every width`() {
        for (w in widths) window(w) {
            frame { draft(1) }
            assertEquals(Composer.FIELD_MIN_DP, boxHeight(), 1f, "width $w")
        }
    }

    @Test
    fun `three lines make the box taller than one line at every width`() {
        for (w in widths) window(w) {
            frame { draft(3) }
            assertTrue(boxHeight() > Composer.FIELD_MIN_DP + 20f, "width $w: three lines drew a ${boxHeight()} px box")
        }
    }

    @Test
    fun `twelve lines grow the box to its cap and no further at every width`() {
        for (w in widths) window(w) {
            frame { draft(12) }
            assertEquals(Composer.FIELD_MAX_DP, boxHeight(), 1f, "width $w")
        }
    }

    @Test
    fun `the box grows one line at a time`() {
        window(760) {
            var lines by mutableStateOf(1)
            frame { draft(lines) }
            val seen = mutableListOf<Float>()
            for (n in 1..5) { lines = n; waitForIdle(); seen += boxHeight() }
            for (i in 1 until seen.size) assertTrue(seen[i] > seen[i - 1], "line ${i + 1} did not grow the box: $seen")
            lines = 1; waitForIdle()
            assertEquals(Composer.FIELD_MIN_DP, boxHeight(), 1f, "it did not shrink back")
        }
    }

    @Test
    fun `a long wrapping line grows the box at a narrow width`() {
        window(520) {
            frame { "word ".repeat(120) }
            assertTrue(boxHeight() > Composer.FIELD_MIN_DP + 20f, "a wrapped draft drew a ${boxHeight()} px box")
        }
    }

    @Test
    fun `with a tall band above the box the composer is still usable`() {
        window(760, h = 600) {
            frame(onPane = { Box(Modifier.fillMaxWidth().height(380.dp)) }) { draft(12) }
            assertTrue(boxHeight() > Composer.FIELD_MIN_DP + 20f, "a squeezed pane drew a ${boxHeight()} px box")
        }
    }

    /** Typed for real: a state-holding field, focused, text entered the way a keyboard does. */
    private fun SkikoComposeUiTest.typedFrame(onPane: @androidx.compose.runtime.Composable () -> Unit = {}) {
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) {
                var field by androidx.compose.runtime.remember { mutableStateOf(TextFieldValue("")) }
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth())
                    onPane()
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        ComposerFrame(
                            value = field,
                            onValueChange = { field = it },
                            placeholder = { "Send" },
                            attach = {},
                            interruptLabel = "Interrupt",
                            showInterrupt = false,
                            onInterrupt = {},
                            canSend = true,
                            onSend = {},
                            fieldModifier = Modifier.testTag("composer.field"),
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun `typing lines into the focused box grows it at every width`() {
        for (w in widths) window(w) {
            typedFrame()
            val field = onNodeWithTag("composer.field")
            field.performClick()
            field.performTextInput("one")
            waitForIdle()
            val one = boxHeight()
            field.performTextInput("\ntwo\nthree\nfour")
            waitForIdle()
            assertTrue(boxHeight() > one + 20f, "width $w: typed four lines, the box went $one -> ${boxHeight()}")
        }
    }
}
