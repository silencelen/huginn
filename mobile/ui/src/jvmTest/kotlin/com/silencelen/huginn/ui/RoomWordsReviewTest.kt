package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HeadroomSettings
import com.silencelen.huginn.data.PinnedRoute
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.ui.settings.RouteListActions
import com.silencelen.huginn.ui.settings.SettingsRouteListRow
import com.silencelen.huginn.ui.system.Composer
import com.silencelen.huginn.ui.system.SENT_LATER
import com.silencelen.huginn.ui.system.WordsOnScreen.show
import com.silencelen.huginn.ui.system.WordsOnScreen.words
import kotlin.test.Test
import kotlin.test.assertTrue

/** The new, longer words in the places they stand in, on a phone of 320 and one of 411 dp, with the text one to two times as large. */
@OptIn(ExperimentalTestApi::class)
class RoomWordsReviewTest {
    private fun cut(what: String, inset: Int, content: @Composable () -> Unit): List<String> {
        val bad = mutableListOf<String>()
        for (phone in listOf(320, 411)) for (size in listOf(1f, 1.5f, 2f)) runComposeUiTest {
            show((phone - inset).dp, size) { content() }
            val seen = words()
            assertTrue(seen.isNotEmpty(), what)
            for (w in seen) if (!w.whole || w.broken) bad += "$what, $phone dp, text $size: ${w.lines}"
        }
        return bad
    }

    @Test
    fun theLevelsAndTheirButtons() {
        val bad = cut("usage", 32) { HeadroomSettingsSection(HeadroomSettings(), emptyList(), {}) }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test
    fun theAddresses() {
        val book = RouteBook(routes = listOf(PinnedRoute(id = "a", name = "Home", url = "https://192.0.2.10:8787")), activeId = "a")
        val bad = cut("addresses", 32) { SettingsRouteListRow(book, RouteListActions()) }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** The message box while Claude works: Stop stands beside it, and a plus on its left. */
    @Test
    fun theHintInTheMessageBox() {
        val bad = cut("message box", 0) { Hint { Text("+", Modifier.size(40.dp)) } }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /** The same as a chat has it on the phone: attaching, dictating and the voice conversation have a button each, of 46 dp. */
    @Test
    fun theHintBesideAllOfThem() {
        for ((phone, sizes) in listOf(320 to listOf(1f), 411 to listOf(1f, 1.5f, 2f))) for (size in sizes) runComposeUiTest {
            show(phone.dp, size) { Hint(voice = true) { repeat(2) { Box(Modifier.size(46.dp)) } } }
            val seen = words().single()
            assertTrue(seen.whole && !seen.broken, "$phone dp, text $size: ${seen.lines}")
        }
    }

    /** Where not even the shortest fits, nothing stands there: "L…" tells nobody anything. */
    @Test
    fun aHintIsNeverCut() {
        for (size in listOf(1f, 1.5f, 2f)) runComposeUiTest {
            show(320.dp, size) { Hint(voice = true) { repeat(2) { Box(Modifier.size(46.dp)) } } }
            for (seen in words()) assertTrue(seen.whole && !seen.broken, "320 dp, text $size: ${seen.lines}")
        }
    }

    @Composable
    private fun Hint(voice: Boolean = false, before: @Composable RowScope.() -> Unit) = Composer(
        value = "", onValueChange = {}, onSend = {}, placeholder = SENT_LATER.first(), placeholderShorter = SENT_LATER.drop(1), stopInstead = true,
        leading = before, trailing = { if (voice) Box(Modifier.size(46.dp)) },
    )
}
