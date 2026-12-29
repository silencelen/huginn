package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.MockTransport
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenKin
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.common.IsOpen
import com.silencelen.huginn.desktop.ui.common.SeesWhatOpens
import com.silencelen.huginn.ui.buddy.BIRTH_TAG
import com.silencelen.huginn.ui.buddy.BirthPapers
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenVisit
import com.silencelen.huginn.ui.buddy.LocalBirthPapers
import com.silencelen.huginn.ui.buddy.isFree
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** The birth certificates in the desktop's window: when that of one that has hatched there comes by itself, and what opens them. */
@OptIn(ExperimentalTestApi::class)
class BirthOnDesktopTest {
    private val dir: File = Files.createTempDirectory("huginn-birth").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val store = AppStore(DesktopSettings(File(dir, "settings.json")), presence, scope)

    @AfterTest
    fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Volatile private var generation = 1
    @Volatile private var egg = true
    private fun picture(name: String) = javaClass.getResource("/buddy/$name.json")!!.readText()
    private fun view() = """{"family":"f1","hatched":true,"canHatch":$egg,"egg":${if (egg) """{"laidAt":5}""" else "null"},"buddy":{"name":"Skaii","generation":$generation,"bornAt":$bornAt,"stage":"grown",
        "mood":{"pose":"idle","mood":"content","energy":64}},"sheets":{"buddy":"idle$generation","egg":${if (egg) "\"egg\"" else "null"}},"warnings":{"feast":"This feast uses Opus time."}}"""
    /** False: a server that writes none. */
    @Volatile private var certificates = true
    @Volatile private var bornAt = System.currentTimeMillis()
    /** The buddy as this app has it once it has been started, with what this computer keeps for it. */
    private fun starts() = BuddyKeeper(
        HuginnClient({ "http://appd.test" }, { "test-token" }, transport = MockTransport("test-token") { r ->
            val n = r.url.parameters["generation"]?.toInt() ?: 0
            when {
                r.url.encodedPath == "/v1/garden/birth" ->
                    if (certificates && n in 1..generation) respond("""{"generation":$n,"name":"N$n","day":"2026-12-27","rarity":"rare"}""") else respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                r.url.encodedPath == "/v1/buddy/sheet" -> respond(picture(if (r.url.parameters["of"] == "egg") "egg" else "idle"))
                r.url.encodedPath == "/v1/buddy/hatch" -> { generation++; egg = false; respond(view()) }
                else -> respond(view())
            }
        }),
        "desktop", note = DesktopSettings(File(dir, "kept.json")).buddyNewborn, now = System::currentTimeMillis,
    )
    private var keeper = starts()
    private var papers = BirthPapers(keeper, scope)
    /** Something else in the window, over all of it. */
    private var over by mutableStateOf<(@Composable () -> Unit)?>(null)

    private fun window(test: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(1000f, 800f), Density(1f)) {
        store.openView(View.SESSIONS)
        store.noteFrameWidth(1400f)
        presence.setVisible(true)
        presence.setFocused(true)
        runBlocking { keeper.refresh() }
        mainClock.autoAdvance = false
        setContent {
            SeesWhatOpens(store.open)
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) {
                CompositionLocalProvider(LocalBirthPapers provides papers) {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.width(320.dp).align(Alignment.BottomStart)) { BuddyHome(store, keeper = keeper) }
                        BuddyBirths(store, papers)
                    }
                    over?.invoke()
                }
            }
        }
        until("the buddy to be on the screen") { store.buddyMoves.value }
        test()
    }

    private fun ComposeUiTest.pass(ms: Long) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    /** Waits in real time for something done on the app's own threads. */
    private fun ComposeUiTest.until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "waited 10 s for $what" }
            Thread.sleep(2)
            mainClock.advanceTimeByFrame()
        }
        pass(100)
    }

    private fun ComposeUiTest.there() = onAllNodesWithTag("$BIRTH_TAG.name", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    /** The egg opens in its place under the list, to the end. */
    private fun ComposeUiTest.hatches() {
        runBlocking { keeper.hatch() }
        assertNotNull(keeper.state.value.opening)
        until("the egg to have opened") { keeper.state.value.opening == null }
        assertEquals(2, keeper.state.value.born)
    }

    @Test
    fun `it comes once the egg has opened under the list, over the whole window`() = window {
        pass(5_000)
        assertFalse(there(), "nobody has hatched")
        hatches()
        until("it comes") { there() }
        // It grows to its size as it comes, and where it is would be measured on the way.
        pass(1_000)
        onNodeWithTag(BIRTH_TAG, useUnmergedTree = true).fetchSemanticsNode().let { assertEquals(500f, it.positionInWindow.x + it.size.width / 2f, 2f) }
        assertNull(keeper.state.value.born)
    }

    @Test
    fun `whoever goes to another session has it out of the way`() = window {
        store.openSession("one")
        hatches()
        until("it comes") { there() }
        store.openSession("two")
        until("it to go") { !there() }
    }

    @Test
    fun `not over anything that is open, whatever that is`() = window {
        val shut = { over = null }
        val things: List<Pair<String, @Composable () -> Unit>> = listOf(
            "a dialog" to { AlertDialog(shut, confirmButton = {}, text = { Text("A name for it") }) },
            "a menu" to { DropdownMenu(true, shut) { Text("Rename") } },
            "the palette" to { IsOpen(store.open) },
        )
        hatches()
        for ((what, thing) in things) {
            over = thing
            pass(6_000)
            assertFalse(there(), "over $what")
        }
        over = null
        pass(50)
        // The buddy's own bubbles, and then what one of those asks.
        runOnUiThread { store.buddyRise.open(byKey = false) }
        pass(6_000)
        assertFalse(there(), "over its bubbles")
        bubbles("treat", "feast")
        onNodeWithText("This feast uses Opus time.", useUnmergedTree = true).assertExists()
        pass(6_000)
        assertFalse(there(), "it is asked about a treat")
        assertEquals(2, keeper.state.value.born, "it waits")
        runOnUiThread { store.buddyRise.close() }
        until("it comes") { there() }
    }

    @Test
    fun `whoever has another window before them, or has put this one away, meets it as they come back`() = window {
        hatches()
        presence.setFocused(false)
        pass(6_000)
        assertFalse(there(), "another window is in front")
        presence.setVisible(false)
        pass(6_000)
        assertFalse(there(), "this one is nowhere to be seen")
        presence.setVisible(true)
        presence.setFocused(true)
        until("it comes") { there() }
    }

    @Test
    fun `an app that was closed in between has it as it is started again, once, and not a day later`() {
        fun again() { papers.close(); keeper = starts(); papers = BirthPapers(keeper, scope) }
        window { hatches() }
        again()
        window {
            until("it comes") { there() }
            until("that is kept") { keeper.state.value.newborn == null }
        }
        again()
        window { pass(6_000); assertFalse(there(), "it was here") }
        generation = 1
        egg = true
        again()
        window { hatches() }
        bornAt -= 25 * 60 * 60_000L
        again()
        window { pass(6_000); assertFalse(there(), "that is no news any more") }
    }

    @Test
    fun `one that somebody else has pressed open is not introduced here`() = window {
        // On a phone, say: here its egg is gone, and it is there.
        generation = 2
        egg = false
        runBlocking { keeper.refresh() }
        until("the egg to have opened") { keeper.state.value.view?.buddy?.generation == 2 && keeper.state.value.opening == null }
        pass(6_000)
        assertFalse(there())
        assertNotNull(papers.press(keeper.state.value), "it can be found")
    }

    @Test
    fun `it is among the buddy's things where there is one, and not on an older server`() {
        window {
            runOnUiThread { store.buddyRise.open(byKey = false) }
            bubbles("things", "birth")
            until("it is open") { there() }
            assertEquals(1, papers.open)
            assertFalse(store.buddyRise.up, "its bubbles are gone")
        }
        papers.close()
        certificates = false
        keeper = starts()
        papers = BirthPapers(keeper, scope)
        window {
            runOnUiThread { store.buddyRise.open(byKey = false) }
            until("the server has said that it has none") { keeper.state.value.certifies == false }
            pass(900)
            assertTrue(store.buddyRise.up)
            // There is no garden here either, so nothing is behind that bubble, which says so.
            onNodeWithTag("bubble.things", useUnmergedTree = true).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "It has nothing to show yet."))
            bubbles("things")
            onNodeWithTag("bubble.things", useUnmergedTree = true).assertExists()
            onAllNodesWithTag("bubble.birth", useUnmergedTree = true).assertCountEquals(0)
        }
    }

    /** One bubble after the other. */
    private fun ComposeUiTest.bubbles(vararg ids: String) { for (id in ids) { pass(900); onNodeWithTag("bubble.$id", useUnmergedTree = true).performClick() }; pass(900) }

    @Test
    fun `in the garden it waits for the goodbye to an old one, and for a card to be closed`() {
        val visit = GardenVisit({ 0 })
        val family = listOf(GardenKin(generation = 1, name = "Tisail"), GardenKin(generation = 2, name = "Skaii", living = true))
        fun free(garden: Garden?, still: Boolean = false) = visit.isFree(GardenState(garden = garden), born = 2, still = still)
        assertFalse(free(null))
        assertFalse(free(Garden(family = family.take(1))), "the garden has not heard of it yet")
        assertFalse(free(Garden(family = family, handover = 1)))
        assertTrue(free(Garden(family = family, handover = 1), still = true), "where nothing moves nobody waits for that")
        assertTrue(free(Garden(family = family)))
        visit.show(GardenCard.Elder(1))
        assertFalse(free(Garden(family = family)))
        visit.close()
        assertTrue(free(Garden(family = family)))
    }
}
