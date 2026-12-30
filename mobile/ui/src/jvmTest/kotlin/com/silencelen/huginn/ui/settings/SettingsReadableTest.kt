package com.silencelen.huginn.ui.settings

import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.ui.system.WordsOnScreen.nameless
import com.silencelen.huginn.ui.system.WordsOnScreen.show
import com.silencelen.huginn.ui.system.WordsOnScreen.word
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every setting can be read whole and has a name for a screen reader, whatever the width and the size of the text. */
@OptIn(ExperimentalTestApi::class)
class SettingsReadableTest {

    private val title = "Message me when a session needs me"
    private val long = "Sent by huginn as a push notification, and over huginn's alert relay when push does not get through, so it " +
        "reaches you with this app closed. Also tells you when a long chat finishes. 365 sent so far."

    @Test
    fun `a switch is one control with its title, its state and its explanation`() = runComposeUiTest {
        val asked = mutableListOf<Boolean>()
        show(372.dp) {
            SettingsToggleRow("notify.host-alerts", title, checked = false, onCheckedChange = { asked += it }, summary = long)
        }
        assertEquals(emptyList(), nameless())
        val c = onNodeWithTag("notify.host-alerts").fetchSemanticsNode().config
        assertEquals(Role.Switch, c.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.Off, c.getOrNull(SemanticsProperties.ToggleableState))
        assertEquals(listOf(title, long), c.getOrNull(SemanticsProperties.Text)?.map { it.text })
        onNodeWithTag("notify.host-alerts").performClick()
        assertEquals(listOf(true), asked)
    }

    @Test
    fun `a title wraps and its explanation is shown whole`() {
        for (scale in listOf(1f, 1.5f)) runComposeUiTest {
            show(372.dp, scale) {
                SettingsToggleRow("notify.host-alerts", title, checked = true, onCheckedChange = {}, summary = long.take(150))
            }
            assertTrue(word(title).whole, "at $scale the title is cut")
            assertTrue(word(long.take(150)).whole, "at $scale the explanation is cut")
        }
    }

    @Test
    fun `a route's name, its kind, its state and its address stand apart at any size`() {
        for (width in listOf(300, 372)) for (scale in listOf(1f, 1.5f, 2f)) runComposeUiTest {
            show(width.dp, scale) {
                SettingsRouteListRow(RouteBook().add("Tailscale", "https://192.0.2.7:8787", 1L, id = "r1"), RouteListActions())
            }
            val name = word("Tailscale"); val kind = word("Custom"); val state = word("in use"); val address = word("https://192.0.2.7:8787")
            for (w in listOf(name, kind, state, address)) assertTrue(w.whole && !w.broken, "$width at $scale: \"${w.text}\" reads ${w.lines}")
            val each = listOf(name, kind, state, address)
            for (a in each) for (b in each) if (a !== b) {
                assertTrue(!Rect(a.at.left - 3f, a.at.top, a.at.right + 3f, a.at.bottom).overlaps(b.at), "$width at $scale: \"${a.text}\" ${a.at} runs into \"${b.text}\" ${b.at}")
            }
            assertEquals(emptyList(), nameless())
        }
    }

    @Test
    fun `the whole page of rows leaves no control without a name`() = runComposeUiTest {
        show(372.dp) {
            Column {
                SettingsToggleRow("a", "Watch continuously", true, {}, enabled = false)
                SettingsActionRow("b", "Lock the app", "Lock", {})
                SettingsNavRow("c", "Machines", {}, trailingText = "none")
                SettingsReadOnlyRow("d", "Version", value = "3.31.0", onCopy = {})
            }
        }
        assertEquals(emptyList(), nameless())
    }

    @Test
    fun `an explanation that would push the page apart opens in place`() = runComposeUiTest {
        val very = List(12) { long }.joinToString(" ")
        show(372.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsToggleRow("a", title, checked = true, onCheckedChange = { error("More is not the switch") }, summary = very)
            }
        }
        val row = onNodeWithTag("a").fetchSemanticsNode().size.height
        assertTrue(!word(very).whole, "control: it is longer than the page wants to show at once")
        onNodeWithText("More").performClick()
        waitForIdle()
        assertTrue(word(very).whole, "More does not open it")
        onNodeWithText("Less").performScrollTo().performClick()
        waitForIdle()
        assertEquals(row, onNodeWithTag("a").fetchSemanticsNode().size.height)
        assertEquals(emptyList(), nameless())
    }

    @Test
    fun `an opened explanation that becomes a short one has nothing left to shut`() = runComposeUiTest {
        var words by mutableStateOf(List(12) { long }.joinToString(" "))
        show(372.dp) { Column(Modifier.verticalScroll(rememberScrollState())) { SettingsToggleRow("a", title, checked = true, onCheckedChange = {}, summary = words) } }
        onNodeWithText("More").performClick(); waitForIdle()
        words = "Off."; waitForIdle()
        onNodeWithText("Less").assertDoesNotExist()
        onNodeWithText("More").assertDoesNotExist()
        words = List(12) { long }.joinToString(" "); waitForIdle()
        onNodeWithText("Less").assertExists()
    }

    @Test
    fun `a value and a button leave the title its room at the largest text`() = runComposeUiTest {
        show(328.dp, 2f) {
            Column {
                SettingsReadOnlyRow("v", "Last background check", value = "3h ago, on battery")
                SettingsActionRow("b", "Run setup again", "Check for updates", {}, summary = "Each step shows how it stands now.")
                SettingsNavRow("n", "Plan usage", {}, summary = "The live percentages.", trailingText = "Status")
            }
        }
        for (w in listOf("Last background check", "3h ago, on battery", "Run setup again", "Each step shows how it stands now.", "Plan usage")) {
            assertTrue(word(w).whole && !word(w).broken, "\"$w\" reads ${word(w).lines}")
        }
    }

    @Test
    fun `a desk's rows are as high as they were`() = runComposeUiTest {
        show(700.dp) {
            CompositionLocalProvider(LocalRowMetrics provides DesktopRowMetrics) {
                Column {
                    SettingsToggleRow("t", "Lock the app", true, {})
                    SettingsReadOnlyRow("v", "Version", value = "2.24.1")
                    SettingsReadOnlyRow("s", "Version", value = "2.24.1", summary = "One line.")
                }
            }
        }
        val high = listOf("t", "v", "s").map { onNodeWithTag(it).fetchSemanticsNode().size.height }
        // The switch keeps the 48 a control has here; the others are their lines and the desk's 6 above and below.
        assertEquals(listOf(60, 32, 48), high)
    }
}
