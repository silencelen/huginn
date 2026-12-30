package com.silencelen.huginn.desktop.look

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.ServedWindow
import com.silencelen.huginn.desktop.ui.WindowRig
import com.silencelen.huginn.settings.TextSize
import com.silencelen.huginn.settings.ThemeChoice
import com.silencelen.huginn.ui.theme.DarkLook
import com.silencelen.huginn.ui.theme.HuginnLook
import com.silencelen.huginn.ui.theme.PaperLook
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app's whole window as it turns light and dark, with whatever is open in it at that moment. */
@OptIn(ExperimentalTestApi::class)
class LookWindowTest {
    private val at = ServedWindow()
    private val dir = createTempDirectory("huginn-look").toFile()
    private val before = DesktopSettings(File(dir, "settings.json"))

    // Followed, and not only remembered: a test before this one may still be asking its computer, and that answer is of another window.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    init { AppLook.follow(before, scope, NoLook) }

    private fun look(light: Boolean) { before.setTheme(if (light) ThemeChoice.LIGHT else ThemeChoice.DARK) }

    @AfterTest
    fun dark() { look(light = false); scope.cancel(); dir.deleteRecursively() }

    private fun grounds(l: HuginnLook) = l.scheme.run { setOf(background, surfaceContainerLowest, surfaceContainerLow, surfaceContainer, surfaceContainerHigh, surfaceContainerHighest) }

    /** How many dots of the window are of one of the grounds of [l], all that lies over it included. */
    private fun WindowRig.of(l: HuginnLook): Int {
        val all = test.onAllNodes(isRoot()).onFirst().captureToImage().toPixelMap()
        val its = grounds(l); var n = 0
        for (y in 0 until all.height) for (x in 0 until all.width) if (all[x, y] in its) n++
        return n
    }

    /** [least]: under Ctrl K the page is dimmed, and only what is over it has its own colour. */
    private fun WindowRig.turns(what: String, least: Int = 100_000) {
        for (light in listOf(true, false, true, false)) {
            val (now, was) = if (light) PaperLook to DarkLook else DarkLook to PaperLook
            look(light); frames(6)
            assertTrue(of(now) > least, "$what, ${now.name}: ${of(now)}")
            assertEquals(0, of(was), "$what: what is left of ${was.name}")
        }
    }

    @Test
    fun `the list, a menu, a question and Ctrl K turn with it while they are open`() = at.open {
        assertEquals(emptySet<Color>(), grounds(DarkLook) intersect grounds(PaperLook), "control: they can be told apart")
        turns("the list")
        at.menuOf(this, "orchard")
        assertTrue(test.onAllNodes(hasText("Rename…") and hasAnyAncestor(isPopup())).fetchSemanticsNodes().isNotEmpty(), "control: ${at.screen(this)}")
        turns("a menu")
        at.inMenu(this, "Rename…")
        assertTrue(at.question(this), "control: ${at.screen(this)}")
        turns("a question", least = 20_000)
        at.key(this, Key.Escape); at.key(this, Key.Escape)
        at.finds(this, "orch")
        assertTrue(at.keys.palette.value)
        turns("Ctrl K", least = 20_000)
    }

    @Test
    fun `Ctrl with plus, minus and 0 sets the size of the text, and over whatever is open`() = at.open(View.SESSIONS) {
        val size = store.settings.textSize
        assertEquals(TextSize.USUAL, size.value)
        at.key(this, Key.Equals, ctrl = true)
        val larger = size.value
        assertTrue(larger > TextSize.USUAL)
        at.key(this, Key.K, ctrl = true)
        assertTrue(at.keys.palette.value)
        at.key(this, Key.Equals, ctrl = true)
        assertTrue(size.value > larger, "over Ctrl K")
        assertTrue(at.keys.palette.value)
        at.key(this, Key.Minus, ctrl = true)
        assertEquals(larger, size.value)
        at.key(this, Key.Zero, ctrl = true)
        assertEquals(TextSize.USUAL, size.value)
    }
}
