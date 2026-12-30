package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.DarkLook
import com.silencelen.huginn.ui.theme.HuginnLook
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.LightLook
import com.silencelen.huginn.ui.theme.PaperLook
import java.io.File
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** What LooksContrastTest and LooksSourceTest do not look at. */
@OptIn(ExperimentalTestApi::class)
class LooksReviewTest {
    private fun ratio(ink: Color, ground: Color): Float {
        val a = ink.compositeOver(ground).luminance()
        val b = ground.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    private fun lightness(c: Color): Double = c.luminance().toDouble().let { if (it > 0.008856) 116 * cbrt(it) - 16 else 903.3 * it }

    /** The badges on the rail are dots of one size: "needs you" on Sessions, "is down" on Apps. */
    private fun apart(l: HuginnLook) = abs(lightness(l.colors.stateAttention) - lightness(l.colors.stateError))

    @Test
    fun `needs you and failed are not equally dark - dark`() = assertTrue(apart(DarkLook) >= 12, "${apart(DarkLook)}")

    @Test
    fun `needs you and failed are not equally dark - the phone's light`() = assertTrue(apart(LightLook) >= 12, "${apart(LightLook)}")

    @Test
    fun `needs you and failed are not equally dark - paper`() = assertTrue(apart(PaperLook) >= 12, "${apart(PaperLook)}")

    /** A command and what it said lie on a tool's card (`surfaceContainer`), not in a code block. */
    private fun onACard(l: HuginnLook, held: Boolean): List<String> {
        val card = l.scheme.surfaceContainer
        // The veil of a held card lies over its words, too.
        fun seen(c: Color) = if (held) l.scheme.onSurface.copy(alpha = 0.08f).compositeOver(c) else c
        return with(l.syntax) { mapOf("keyword" to keyword, "string" to string, "number" to number, "comment" to comment, "function" to function, "meta" to meta, "added" to added, "removed" to removed) }
            .mapValues { ratio(seen(it.value), seen(card)) }.filter { it.value < 4.5f }.map { "%s %s %.2f".format(l.name, it.key, it.value) }
    }

    @Test
    fun `a command on its card can be read`() = assertEquals(emptyList(), listOf(DarkLook, PaperLook, LightLook).flatMap { onACard(it, held = false) })

    @Test
    fun `and with the mouse over it`() = assertEquals(emptyList(), listOf(DarkLook, PaperLook).flatMap { onACard(it, held = true) })

    /** The rule of LooksSourceTest, for a colour that is handed on under another name. */
    @Test
    fun `no word is given the colour of an edge by another name`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val found = listOf("ui/src/commonMain", "app/src/main", "app-desktop/src/main").flatMap { d -> File(root, d).walkTopDown().filter { it.extension == "kt" }.toList() }
            .flatMap { f -> f.readLines().filter { Regex("""\b[a-z]+Color = .*\.outline(Variant)?\b""").containsMatchIn(it.substringBefore("//")) }.map { "${f.name}: ${it.trim()}" } }
        assertEquals(emptyList(), found)
    }

    /** Somebody is in the middle of one long answer, which is one row of the list, and makes the letters larger to read on. */
    @Test
    fun `the line somebody reads in a long answer stays on the screen`() = runComposeUiTest {
        var scale by mutableStateOf(1f)
        val list = LazyListState()
        val lines = 120
        setContent {
            HuginnTheme(darkTheme = true, textScale = scale) {
                Box(Modifier.size(600.dp, 500.dp)) {
                    FollowNewest(list, itemCount = 5, revision = 0, key = 0)
                    LazyColumn(Modifier.fillMaxSize(), list) {
                        items(5, key = { it }) { i -> if (i == 2) Text((1..lines).joinToString("\n") { "Line $it" }) else Text("Hello.") }
                    }
                }
            }
        }
        waitForIdle()
        fun row() = list.layoutInfo.visibleItemsInfo.first { it.index == 2 }
        // Which line is at the top edge.
        fun reads(): Double = -row().offset.toDouble() / row().size * lines
        runOnIdle { runBlocking { list.scrollToItem(2, 0) } }
        waitForIdle()
        val half = row().size / 2
        runOnIdle { runBlocking { list.scrollToItem(2, half) } }
        waitForIdle()
        val was = reads()
        scale = 1.5f
        waitForIdle()
        val tall = list.layoutInfo.viewportSize.height.toDouble() / row().size * lines
        val now = reads()
        assertTrue(was in now - 1..now + tall, "line ${was.toInt()} was at the top, now lines ${now.toInt()} to ${(now + tall).toInt()} are on the screen")
    }
}
