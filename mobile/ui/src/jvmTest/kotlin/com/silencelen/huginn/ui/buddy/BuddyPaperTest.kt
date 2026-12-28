package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import javax.imageio.ImageIO
import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDE = 480
private const val TALL = 480

/** The paper that the buddy holds up, as it is drawn. Set `BUDDY_SHOTS=<dir>` to also write the pictures. */
@OptIn(ExperimentalTestApi::class)
class BuddyPaperTest {
    private val pressed = mutableListOf<String>()
    private var parts = listOf<TellPart>()
    private var calls by mutableStateOf(emptyList<DeskCall>())

    private fun asks(name: String, words: String, about: String = "") = DeskCall("sess:$name", "$name needs you", words, asks = true, name = name, about = about)
    private fun news(title: String, words: String) = DeskCall("chat:$title", title, words, asks = false)
    private val four = listOf(asks("website", "Shall I delete the old pictures?"), asks("photos", "Which summer do you mean?"), asks("recipes", "Do you want to proceed?", "\nlp -d kitchen pancakes.pdf\nPrint it"), news("Trip to Rome", "Your answer is there"))

    private fun shown(of: List<DeskCall>, x: Int = 380, tall: Int = TALL, dark: Boolean = false, picture: String? = null, test: DesktopComposeUiTest.() -> Unit) = runDesktopComposeUiTest(width = WIDE, height = tall) {
        pressed.clear()
        calls = of
        setContent {
            HuginnTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(if (dark) Color(0xFF16203C) else Color(0xFF7D8FA8))) {
                    BuddyPaper(calls, listOf(TellAnswer("Later") { pressed += "later" }), BubbleBox(x - 34, tall - 8 - 78, x + 34, tall - 8), still = true, dark = dark, goes = false, onPick = { pressed += it }, onPlaced = { parts = it })
                }
            }
        }
        waitForIdle()
        val dir = System.getenv("BUDDY_SHOTS")
        if (picture != null && dir != null) ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(File(dir).apply { mkdirs() }, "paper-$picture.png"))
        test()
    }

    private fun lines() = parts.subList(1, parts.size - 1).map { it.box }

    @Test
    fun `all there is stands on it, each in a line of its own that can be pressed, and what waits besides`() = shown(four, picture = "four") {
        onNodeWithText(PAPER_TITLE).assertExists()
        assertEquals("website" to "Shall I delete the old pictures?", paperLine(four[0]))
        assertEquals("recipes" to "Do you want to proceed? lp -d kitchen pancakes.pdf · Print it", paperLine(four[2]))
        assertEquals("Do you want to proceed? Empty it · rm -rf build", paperLine(asks("x", "Do you want to proceed?", "Bash command\n  Empty it\n\n  rm -rf build\n  and more")).second)
        assertEquals("Do you want to proceed? make clean · Empty it", paperLine(asks("x", "Do you want to proceed?", "make clean\nEmpty it")).second)
        assertEquals("Shall I? Bash command", paperLine(asks("x", "Shall I?", "Bash command")).second)
        assertEquals("Trip to Rome" to "Your answer is there", paperLine(four[3]))
        for (it in four) onNodeWithTag("$TELL_TAG.line.${it.key}").performClick()
        onNodeWithText("Later").performClick()
        assertEquals(four.map { it.key } + "later", pressed)
        assertEquals(4, lines().size)
        val sheet = parts.last().box
        for ((a, b) in lines().zipWithNext()) assertEquals(a.bottom, b.top)
        for (it in parts) assertTrue(BubbleBox(0, 0, WIDE, TALL).holds(it.box), "$it")
        for (it in lines()) assertTrue(sheet.holds(it) && it.tall >= 36, "$it on $sheet")
        assertTrue(!parts.first().box.meets(sheet), "${parts.first()} $sheet")
        // What is said to be there is where it is seen.
        for ((it, at) in four.zip(lines())) onNodeWithTag("$TELL_TAG.line.${it.key}").getUnclippedBoundsInRoot().let { seen ->
            with(Density(1f)) { assertTrue(abs(seen.top.toPx() - at.top) <= 1 && abs(seen.left.toPx() - at.left) <= 1 && abs(seen.bottom.toPx() - at.bottom) <= 1, "$it: $seen $at") }
        }
    }

    @Test
    fun `it is over whoever holds it, on the side that has more room`() {
        for (x in listOf(40, 100, 380, 440)) shown(four, x, picture = "at-$x") {
            val sheet = parts.last().box
            assertTrue(x in sheet.left..sheet.right, "$x: $sheet")
            // In its hands, and not before its face.
            assertTrue(sheet.bottom in TALL - 8 - 78..TALL - 8 - 60, "$sheet")
            assertEquals(x < WIDE / 2, sheet.x > x, "$sheet")
        }
    }

    @Test
    fun `where there are more than it has room for it says how many`() {
        val many = List(9) { asks("session $it", "Do you want to make this edit to a file whose name is so long that it takes a second line?") }
        shown(many, picture = "many") {
            assertEquals(5, lines().size)
            onNodeWithText("and 4 more").assertExists()
        }
        shown(many, tall = 700, picture = "tall") {
            assertEquals(6, lines().size, "no more than that in any case")
            onNodeWithText("and 3 more").assertExists()
        }
        shown(many, tall = 300, picture = "low") {
            assertTrue(lines().size in 2..3, "${lines()}")
            onNodeWithText("and ${9 - lines().size} more").assertExists()
            for (it in parts) assertTrue(BubbleBox(0, 0, WIDE, 300).holds(it.box), "$it")
        }
        shown(many.take(6), tall = 700) { assertTrue(onAllNodes(hasTestTag("$TELL_TAG.line.sess:session 5")).fetchSemanticsNodes().size == 1) }
    }

    @Test
    fun `a name that is very long leaves room for what is asked`() {
        val name = "a session whose name goes on and on until nobody knows any more how it began"
        shown(listOf(asks(name, "Shall I delete the old pictures?"), four[1]), picture = "long") {
            val line = onNodeWithTag("$TELL_TAG.line.sess:$name").fetchSemanticsNode().config
            val said = line[SemanticsProperties.Text].joinToString("") { it.text }
            assertTrue(said.length < 80 && said.endsWith("\u2026  Shall I delete the old pictures?"), said)
            assertEquals(listOf("$name. Shall I delete the old pictures?"), line[SemanticsProperties.ContentDescription], "whoever has it read out hears all of it")
        }
    }

    @Test
    fun `one that goes makes room for the others, and in the dark it is the same paper`() = shown(four, dark = true, picture = "dark") {
        calls = four.drop(1)
        waitForIdle()
        assertEquals(3, lines().size)
        onNodeWithTag("$TELL_TAG.line.sess:photos").performClick()
        assertEquals(listOf("sess:photos"), pressed)
    }
}
