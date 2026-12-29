package com.silencelen.huginn.desktop.ui.common

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.window.Popup
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the window knows of all that somebody can have open in it. */
@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class OpenThingsTest {
    private val things = OpenThings()
    private var over by mutableStateOf<(@Composable () -> Unit)?>(null)
    private val shut = { over = null }

    @Composable
    private fun InWindow() {
        SeesWhatOpens(things)
        HuginnTheme(darkTheme = true, rootSurface = true) {
            Box(Modifier.fillMaxSize()) {
                ContextMenuArea({ listOf(HuginnMenuItem("Copy") {}) }) { Text("a row") }
                over?.invoke()
            }
        }
    }

    @Test
    fun `it knows of each dialog, menu and sheet while that is there, and a tip is none`() = runComposeUiTest {
        setContent { InWindow() }
        assertFalse(things.any)
        val each: List<Pair<String, @Composable () -> Unit>> = listOf(
            "a dialog" to { AlertDialog(shut, confirmButton = {}, text = { Text("words") }) },
            "a menu" to { DropdownMenu(true, shut) { Text("words") } },
            "a sheet" to { ModalBottomSheet(shut) { Text("words") } },
            "what is drawn in the window itself" to { IsOpen(things) },
            "two of them" to { AlertDialog(shut, confirmButton = {}, text = { Text("words"); DropdownMenu(true, shut) { Text("more") } }) },
        )
        for ((what, thing) in each) {
            runOnIdle { over = thing }
            waitForIdle()
            assertTrue(things.any, what)
            runOnIdle(shut)
            waitForIdle()
            assertFalse(things.any, "$what is closed")
        }
        runOnIdle { over = { Popup { Text("a tip") } } }
        onNodeWithText("a tip").assertExists()
        assertFalse(things.any, "a tip")
        runOnIdle(shut)
        // The menu of a row, which a right click opens.
        onNodeWithText("a row").performMouseInput { rightClick() }
        onNodeWithText("Copy").assertExists()
        assertEquals(true, things.any)
    }

    /** Only that row is composed then, in a composition within another. */
    @Test
    fun `it knows of the menu of a row deep in a list, and that it is closed`() = runSkikoComposeUiTest(Size(400f, 300f)) {
        mainClock.autoAdvance = false
        var asked by mutableStateOf(false)
        setContent {
            SeesWhatOpens(things)
            HuginnTheme(darkTheme = true, rootSurface = true) {
                LazyColumn { item { LazyRow { item { Text("a row"); if (asked) DropdownMenu(true, shut) { Text("words") } } } } }
            }
        }
        repeat(2) {
            for (open in listOf(true, false)) {
                asked = open
                repeat(40) { mainClock.advanceTimeByFrame() }
                assertEquals(open, things.any)
            }
        }
    }

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun `a window in which nothing happens is not drawn for it, with a menu open or none`() = runSkikoComposeUiTest(Size(400f, 300f)) {
        mainClock.autoAdvance = false
        setContent { InWindow() }
        for (thing in listOf<(@Composable () -> Unit)?>(null, { DropdownMenu(true, shut) { Text("words") } }, null)) {
            over = thing
            repeat(60) { mainClock.advanceTimeByFrame() }
            assertEquals(thing != null, things.any)
            assertEquals(0, (1..60).count { mainClock.advanceTimeByFrame(); scene.hasInvalidations() })
        }
    }

    @Test
    fun `in a scene that it does not know nothing is open, and it says so without a fault`() {
        class Known(@Suppress("unused") private val focusedLayer: Any?)
        assertFalse(takesKeyboard(null)())
        assertFalse(takesKeyboard("a scene of another Compose")())
        assertFalse(takesKeyboard(Known(null))())
        assertTrue(takesKeyboard(Known("a dialog"))())
    }
}
