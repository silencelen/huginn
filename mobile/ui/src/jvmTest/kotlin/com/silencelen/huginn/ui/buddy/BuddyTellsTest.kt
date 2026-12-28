package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.DeskAnswer
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.PromptWords
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import java.io.File
import javax.imageio.ImageIO
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val WIDE = 480
private const val TALL = 480

/** What the buddy tells on the desktop, as it is drawn. Set `BUDDY_SHOTS=<dir>` to also write the pictures. */
@OptIn(ExperimentalTestApi::class)
class BuddyTellsTest {
    private val pressed = mutableListOf<String>()
    private var parts = listOf<TellPart>()
    /** It has said that there is no room for all of it. */
    private var cut = false
    /** The app's face for what is written, and its face for commands. */
    private var faces: Pair<FontFamily?, FontFamily?> = null to null

    private fun asks(vararg answers: String, words: String = "Do you want to make this edit to server.js?", title: String = "website needs you") =
        DeskCall("sess:website", title, words, asks = answers.isNotEmpty(), answers = answers.map { DeskAnswer(it, it) }, name = "website")

    private fun waits(vararg names: String) = names.map { DeskCall("sess:$it", "$it needs you", "", asks = true, name = it) }

    /** The buddy at [x], and at the lower edge of the window. */
    private fun body(x: Int) = BubbleBox(x - 34, TALL - 8 - 67, x + 34, TALL - 8)

    private fun shown(
        call: DeskCall, x: Int = 380, next: List<DeskCall> = emptyList(), still: Boolean = true, dark: Boolean = false, picture: String? = null, goes: () -> Boolean = { false }, test: DesktopComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = WIDE, height = TALL) {
        pressed.clear()
        cut = false
        setContent {
            HuginnTheme(darkTheme = true) {
                faces = MaterialTheme.typography.bodyMedium.fontFamily to LocalMonoStyle.current.fontFamily
                Box(Modifier.fillMaxSize().background(if (dark) Color(0xFF16203C) else Color(0xFF7D8FA8))) {
                    BuddyTells(
                        call, call.answers.map { TellAnswer(it.words) { pressed += it.words } }, next, body(x), null, still, dark, goes(),
                        onOpen = { pressed += "open" }, onFirst = { pressed += "first $it" }, onPlaced = { parts = it }, onCut = { cut = true },
                    )
                }
            }
        }
        waitForIdle()
        val dir = System.getenv("BUDDY_SHOTS")
        if (picture != null && dir != null) ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(File(dir).apply { mkdirs() }, "tells-$picture.png"))
        test()
    }

    private fun BubbleBox.over(it: BubbleBox) = left < it.right && it.left < right && top < it.bottom && it.top < bottom

    /** All that can be pressed: the answers, what is said, and who is still to come. */
    private fun presses(answers: Int, next: Int) = parts.take(answers + 1) + parts.takeLast(next)

    private val all = listOf(
        Triple("round", asks("Yes", "Always", "No", "Later"), waits("photos", "recipes")),
        Triple("long", asks("Yes", "Yes, and don't ask again for this folder", "No, tell Claude what to do", "Show me", "Later"), waits("photos", "a session with a long name", "recipes", "travel", "music")),
        Triple("much", asks("Yes", "No", "Later", words = "Shall I ".padEnd(900, 'o') + " " + "or not ".repeat(80), title = "a session whose name is as long as a name can be, and longer than that needs you"), waits("photos")),
        Triple("about", asks("Yes", "No", "Later", words = "Do you want to proceed?").copy(about = "npm run build\nBuild the page"), waits("photos")),
        Triple("too much", asks("Yes", "No", words = "Do you want to proceed?").copy(about = (1..60).joinToString("\n") { "rm -r old/$it" }), waits("photos", "recipes")),
        Triple("news", asks(words = "huginn has answered in Rome"), emptyList()),
    )

    @Test
    fun `nothing lies on anything else, on whichever side of the screen it stands`() {
        for ((name, call, next) in all) for (x in listOf(40, 100, 380, 440)) shown(call, x, next, picture = "$name-$x", dark = x == 100) {
            val here = presses(call.answers.size, minOf(next.size, 3))
            assertEquals(call.answers.size + 1 + minOf(next.size, 3), here.size)
            for (it in here) {
                assertTrue(it.box.left >= 0 && it.box.top >= 0 && it.box.right <= WIDE && it.box.bottom <= TALL, "$name at $x: $it is not all in the window")
                assertFalse(it.box.over(body(x).let { b -> b.copy(left = b.left + 6, right = b.right - 6, top = b.top + 4) }), "$name at $x: $it is on the buddy")
                for (other in here) if (it !== other) assertFalse(it.box.over(other.box), "$name at $x: $it and $other")
            }
            // What it says is over its head, and the answers are where there is room.
            val said = here[call.answers.size].box
            assertTrue(said.bottom <= body(x).top && x in said.left..said.right, "$name at $x: $said")
            for (it in here.take(call.answers.size)) assertTrue(if (x < WIDE / 2) it.box.left > x else it.box.right < x, "$name at $x: $it")
        }
    }

    @Test
    fun `a press on an answer says that, and one on what is said or on the next one what they are for`() {
        for ((name, call, next) in all) shown(call, next = next) {
            for (it in call.answers) onNodeWithTag("$TELL_TAG.${it.words}").performClick()
            onNodeWithTag("$TELL_TAG.said").performClick()
            for (it in next.take(3)) onNodeWithTag("$TELL_TAG.next.${it.key}").performClick()
            waitForIdle()
            assertEquals(call.answers.map { it.words } + "open" + next.take(3).map { "first ${it.key}" }, pressed, name)
        }
    }

    @Test
    fun `each answer can be read to its end, and the last of many who wait says how many more there are`() {
        val (_, call, next) = all[1]
        shown(call, next = next) {
            for (it in call.answers) {
                val laid = mutableListOf<TextLayoutResult>()
                onNodeWithText(it.words, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(laid)
                laid.single().run { assertEquals(it.words.length to false, getLineEnd(lineCount - 1) to isLineEllipsized(lineCount - 1), it.words) }
            }
            onNodeWithText("3 more", useUnmergedTree = true).assertExists()
            onNodeWithText("music", useUnmergedTree = true).assertDoesNotExist()
        }
        assertTrue(listOf("Yes", "Always", "Show me", "Later", "Allow all").all(::fitsInOne))
        assertFalse(listOf("Tomorrow", "Yes, allow all", "Yes, and don't ask again").any(::fitsInOne))
    }

    private fun DesktopComposeUiTest.laid(words: String) = mutableListOf<TextLayoutResult>().also { onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it) }.single()

    @Test
    fun `what a question is about is over it, and where there is no room for all of that it says so`() {
        val question = "Do you want to proceed?"
        for ((about, goes) in listOf(
            "npm run build\nBuild the page" to false,
            (1..12).joinToString("\n") { "echo $it" } to false,
            // A line that is wider than it is goes on in the next one.
            "tar -czf /srv/backup/website.tar.gz --exclude=node_modules --exclude=.git /srv/website /srv/photos" to false,
            (1..60).joinToString("\n") { "rm -r old/$it" } to true,
        )) shown(asks("Yes", "No", words = question).copy(about = about), next = waits("photos", "recipes")) {
            assertEquals(goes, cut, about.take(40))
            assertEquals(goes, laid(about).hasVisualOverflow, about.take(40))
            // And no row of it is there in part.
            laid(about).run { assertEquals(getLineBottom((0 until lineCount).last { getLineTop(it) < size.height }), size.height.toFloat(), 1f, about.take(40)) }
            onAllNodesWithText(PromptWords.MORE, useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(if (goes) 1 else 0, it.size, about.take(40)) }
            // The question itself is there to its end in any case.
            assertFalse(laid(question).hasVisualOverflow)
            val (over, under) = listOf(about, question).map { onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
            assertTrue(over.height > 10 && over.bottom <= under.top, "$over, $under")
        }
    }

    @Test
    fun `all of it is written in the app's own faces`() {
        val command = (1..60).joinToString("\n") { "rm -r old/$it" }
        for (long in listOf(false, true)) shown(asks("Yes", if (long) "Yes, and don't ask again for this folder" else "No", words = "Do you want to proceed?").copy(about = command), next = waits("photos")) {
            val (written, commands) = faces
            assertTrue(written != null && commands != null && written != commands)
            for (it in listOf("website needs you", "Do you want to proceed?", "Yes", if (long) "Yes, and don't ask again for this folder" else "No", "photos")) assertEquals(written, laid(it).layoutInput.style.fontFamily, it)
            for (it in listOf(command, PromptWords.MORE)) assertEquals(commands, laid(it).layoutInput.style.fontFamily, it.take(20))
        }
    }

    @Test
    fun `nor can anybody say yes to a question or to an answer that is not there to its end`() {
        for ((call, goes) in listOf(
            asks("Yes", "No") to false,
            asks("Yes", "Yes, and don't ask again for this folder") to false,
            asks("Yes", "Yes, and don't ask again for " + "commands like this one ".repeat(20)) to true,
            asks("Yes", "No", words = "Shall I ".padEnd(900, 'o')) to true,
            // What each answer means is said with the question.
            asks("Clean", "Keep", "Ask me", words = "How shall I go on with the old backups?\n" + (1..3).joinToString("\n") { "Number $it: this deletes the old backups first, all of them that are older than a year" }) to false,
            // In a round one, too: it has two rows and no more.
            asks("Yes", "WWWWWW WWWWWW") to true,
            asks("Yes", "No", title = "a session whose name is as long as a name can be, and longer than that needs you") to false,
        )) shown(call) { assertEquals(goes, cut, call.answers.last().words.take(40) + call.words.take(20)) }
    }

    @Test
    fun `they come up one after the other and all burst at once, and where nothing is to move they are there`() {
        var over by mutableStateOf(false)
        shown(asks("Yes", "No"), still = false, goes = { over }) {
            fun much() = onRoot().captureToImage().toAwtImage().run { getRGB(0, 0, width, height, null, 0, width) }.let { all -> all.count { it != all[0] } }
            val whole = much()
            mainClock.autoAdvance = false
            over = true
            mainClock.advanceTimeBy(TELL_GOES_MS / 2L)
            assertTrue(much() > 0)
            mainClock.advanceTimeBy(TELL_GOES_MS + 60L)
            assertEquals(0, much(), "of $whole")
        }
        shown(asks("Yes", "No"), still = true) { mainClock.autoAdvance = false; assertTrue(onNodeWithTag("$TELL_TAG.said").captureToImage().width > 100) }
        onlyOnce()
    }

    /** With only one that waits nobody else is named. */
    private fun onlyOnce() = shown(asks("Yes", "No")) { assertEquals(0, onAllNodes(hasTestTag("$TELL_TAG.next.sess:photos")).fetchSemanticsNodes().size) }
}
