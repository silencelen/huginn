package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.MockTransport
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionProject
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddyStance
import com.silencelen.huginn.ui.BuddyStirs
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskInside
import com.silencelen.huginn.ui.buddy.BUDDY_SECTION_TAG
import com.silencelen.huginn.ui.buddy.beside
import com.silencelen.huginn.ui.system.lightsUp
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

private const val PET = "$BUDDY_SECTION_TAG.pet"
private const val NOTICE = "$BUDDY_SECTION_TAG.notice"
private const val WIDE = 320

/** What the buddy tells in huginn's own window, for whoever has that before them: what it says there, what a press on that does, and that it runs up to them for it. */
@OptIn(ExperimentalTestApi::class)
class StirsInWindowTest {
    private val dir: File = Files.createTempDirectory("huginn-buddy-stirs").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val store = AppStore(DesktopSettings(File(dir, "settings.json")), presence, scope)

    @AfterTest
    fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private val asks = DeskCall("sess:photos", "photos needs you", "Shall I sort them by year?", asks = true, name = "photos", session = "photos")
    private val news = DeskCall("chat:garden", "Chat finished", "The plums go to the wall.", asks = false, chat = "garden")
    private val opened = CopyOnWriteArrayList<String>()
    private var egg = false
    private var waits: String? = null
    private var list: @Composable BoxScope.() -> Unit = {}
    /** Whether a page with a list is open. */
    private var open by mutableStateOf(true)
    private val keeper = BuddyKeeper(
        HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
            transport = MockTransport("test-token") { r ->
                respond(
                    if (r.url.encodedPath == "/v1/buddy/sheet") javaClass.getResource(if ("of=egg" in r.url.encodedQuery) "/buddy/egg.json" else "/buddy/idle.json")!!.readText()
                    else """{"family":"f1","hatched":true,"canHatch":$egg,"waits":${waits?.let { "\"$it\"" }},"egg":${if (egg) """{"laidAt":5}""" else "null"},"buddy":{"name":"Skaii","generation":1,"stage":"grown",
                        "mood":{"pose":"idle","mood":"content","energy":64,"popOut":false,"wander":false}},"sheets":{"buddy":"idle","egg":${if (egg) "\"egg\"" else "null"}}}""",
                )
            },
        ),
        "desktop", now = System::currentTimeMillis,
    )

    private fun Any.of(name: String) = javaClass.getDeclaredField(name).apply { isAccessible = true }

    /** What it tells there. Its own walk says that, which needs a desktop to look at. */
    @Suppress("UNCHECKED_CAST")
    private val inside = store.deskBuddy.walk.let { it.of("_inside").get(it) } as MutableStateFlow<DeskInside?>
    private var rang = 0
    private fun tells(call: DeskCall?) { inside.value = call?.let { DeskInside(it, emptyList(), ++rang) } }

    private fun window(still: Boolean = false, test: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(1000f, 700f), Density(1f)) {
        val walk = BuddyWalk(now = { mainClock.currentTime }, chance = { 0f }, clock = BuddyClock())
        store.of("buddyWalk").set(store, walk); store.deskBuddy.of("inside").set(store.deskBuddy, walk)
        store.of("buddyStirs").set(store, BuddyStirs(now = { mainClock.currentTime }, home = walk.home))
        @Suppress("UNCHECKED_CAST")
        (store.of("_still").get(store) as MutableStateFlow<Boolean>).value = still
        store.deskBuddy.onAnswer = { call, answer -> opened += call.key + (answer ?: "") }
        store.openView(View.SESSIONS)
        store.noteFrameWidth(1400f)
        presence.setVisible(true)
        runBlocking { keeper.refresh() }
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) {
                Box(Modifier.size(1000.dp, 700.dp).background(Color.Black).beside(store.buddyRise).buddyWatches(store.buddyWalk)) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(WIDE.dp).fillMaxHeight().clipToBounds()) {
                            Column(Modifier.requiredWidth(WIDE.dp).fillMaxHeight(), verticalArrangement = Arrangement.Bottom) { if (open) BuddyHome(store, Modifier.fillMaxSize(), keeper, list) }
                        }
                    }
                    BuddyOutside(store, keeper)
                }
            }
        }
        until("its place") { onAllNodesWithTag(PET).fetchSemanticsNodes().isNotEmpty() && store.buddyMoves.value != still }
        goOn(300)
        test()
    }

    /** Waits in real time for something done on the app's own threads, a frame at a time. */
    private fun ComposeUiTest.until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "waited 5 s for $what" }
            Thread.sleep(2)
            mainClock.advanceTimeByFrame()
        }
        mainClock.advanceTimeByFrame()
    }

    /** Lets up to [ms] of the window's own time pass, until [done], looking at each frame with [watch]. */
    private fun ComposeUiTest.goOn(ms: Long, watch: () -> Unit = {}, done: () -> Boolean = { false }) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) {
            mainClock.advanceTimeByFrame()
            watch()
            if (done()) return
        }
    }

    private fun ComposeUiTest.there(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.out() = there(BUDDY_OUT_TAG)

    /** It tells [call], and is looked at in every frame for as long as it does something for that. */
    private fun ComposeUiTest.stirs(call: DeskCall, look: () -> Unit = {}): List<Pair<BuddyStance, Rect>> {
        val seen = mutableListOf<Pair<BuddyStance, Rect>>()
        tells(call)
        goOn(10_000, watch = { store.buddyStirs.at.value?.let { at -> if (out()) { seen += at to bounds(BUDDY_OUT_TAG); look() } } }) { seen.isNotEmpty() && store.buddyStirs.at.value == null && !out() }
        assertFalse(out(), "it does not come to an end")
        return seen
    }

    @Test
    fun `it runs up to whoever reads there, leans over to them and goes home`() = window {
        val own = bounds(PET)
        val seen = stirs(asks)
        val xs = seen.map { it.second.center.x }
        assertEquals(own.center.x, xs.first(), 10f); assertEquals(own.center.x, xs.last(), 10f)
        assertEquals(WIDE - 40f, xs.max(), 4f, "the end of its floor")
        assertTrue(seen.any { (at) -> at.along == 1f && at.lean > 0.18f }, "it does not lean over")
        assertTrue(seen.size in 280..440, "${seen.size} frames")
        // Whoever has not been there meanwhile finds it at its place.
        assertTrue(there(NOTICE)); assertEquals(own, bounds(PET))
        goOn(1_000); assertFalse(out(), "once for each time that it calls")
        tells(asks); goOn(300); assertTrue(out(), "it calls once more")
        tells(null); goOn(1_500); assertFalse(out(), "somebody has answered: it goes home"); assertFalse(there(NOTICE))
    }

    @Test
    fun `there is one of it in every frame of that, and nothing under its feet`() = window {
        val own = keeper.state.value.sheet!!.palette.values.map { Color(("ff" + it.drop(1)).toLong(16).toInt()) }.filter { it != Color.Black && it != Color.White }.toSet()
        fun of(part: Rect) = onRoot().captureToImage().toPixelMap().let { map -> (part.top.toInt() until part.bottom.toInt()).sumOf { y -> (part.left.toInt() until part.right.toInt()).count { x -> map[x, y] in own } } }
        val whole = Rect(0f, 0f, 1000f, 700f)
        val one = of(whole); assertTrue(one > 300, "$one")
        val wrong = mutableListOf<String>()
        var frames = 0
        stirs(asks) { if (frames++ % 4 == 0) of(whole).let { if (it < one * 0.6 || it > one * 1.4) wrong += "frame $frames: $it of $one px at ${store.buddyStirs.at.value}" } }
        assertTrue(frames > 200, "$frames"); assertEquals(emptyList(), wrong)
        goOn(100); assertTrue(of(whole) in (one * 0.6).toInt()..(one * 1.4).toInt(), "at home again")
    }

    @Test
    fun `for news it hops where it is`() = window {
        val own = bounds(PET)
        val seen = stirs(news)
        assertTrue(seen.all { (at, where) -> at.along == 0f && at.lean == 0f && kotlin.math.abs(where.center.x - own.center.x) < 4 }, "${seen.map { it.second }.distinct()}")
        assertTrue(seen.map { it.first.at.y }.distinct().size > 2, "it does not hop")
        assertTrue(onAllNodesWithText("The plums go to the wall.", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "what it has to tell")
    }

    @Test
    fun `beside its egg, or where nothing is to move, it runs nowhere`() {
        egg = true
        window { assertTrue(stirs(asks).all { (at) -> at.along == 0f }); tells(null); goOn(100) }
        window(still = true) { tells(asks); goOn(3_000, watch = { assertFalse(out()) }); assertTrue(there(NOTICE)) }
    }

    @Test
    fun `with something to see in its garden it runs as well, and a press in its way does not go there`() {
        waits = BuddyView.PARTY
        store.of("gardenOffered").set(store, MutableStateFlow(true))
        window {
            val way = bounds("$BUDDY_SECTION_TAG.garden").let { Offset(it.left + 20, it.center.y) }
            tells(asks); goOn(2_000) { store.buddyStirs.at.value?.along == 1f }
            assertTrue(bounds(BUDDY_OUT_TAG).left > way.x + 20, "it stands there itself: ${bounds(BUDDY_OUT_TAG)} $way")
            fun enter() { onNodeWithTag("$BUDDY_SECTION_TAG.garden").requestFocus(); goOn(50); onNodeWithTag("$BUDDY_SECTION_TAG.garden").assertIsFocused().performKeyInput { pressKey(Key.Enter) }; goOn(100) }
            onRoot().performMouseInput { click(way) }; goOn(100); enter(); assertEquals(View.SESSIONS, store.view.value); assertEquals(emptyList(), opened.toList())
            goOn(8_000) { !out() }
            onRoot().performMouseInput { click(way) }; goOn(100); assertEquals(View.GARDEN, store.view.value, "once it is home again")
            store.openView(View.SESSIONS); goOn(300); enter(); assertEquals(View.GARDEN, store.view.value)
        }
    }

    @Test
    fun `a press on what it tells, and on itself, brings that up`() = window {
        tells(asks); goOn(200); assertTrue(out())
        onNodeWithTag(BUDDY_OUT_TAG).performMouseInput { click() }; goOn(100); assertEquals(listOf("sess:photos"), opened.toList(), "on its way")
        goOn(8_000) { !out() }
        onNodeWithTag(NOTICE).performMouseInput { click() }; goOn(100); assertEquals(2, opened.size, "on the bubble")
        onNodeWithTag(PET).performMouseInput { click() }; goOn(100); assertEquals(3, opened.size, "at its place"); assertFalse(store.buddyRise.up, "and that is all it does")
        // What can be done with it is there as always with the other button.
        onNodeWithTag(PET).performMouseInput { rightClick() }; goOn(400); assertTrue(store.buddyRise.up); assertEquals(3, opened.size)
        store.buddyRise.leaves(); tells(null); goOn(600)
        onNodeWithTag(PET).performMouseInput { click() }; goOn(100); assertEquals(3, opened.size, "it has nothing to tell"); assertTrue(store.buddyRise.up, "a press on it is a pet, as always")
    }

    @Test
    fun `who else waits stands there as well, and a press is called what it does`() = window {
        fun label(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick].label
        assertEquals("Pet Skaii", label(PET))
        tells(asks); goOn(600); val one = bounds(NOTICE)
        inside.value = DeskInside(asks, listOf(asks.copy(key = "sess:garden", title = "garden needs you", name = "garden")), rang); goOn(100)
        assertTrue(onAllNodesWithText("garden is waiting too", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals("photos needs you", label(PET)); assertEquals("photos needs you", label(NOTICE)); assertTrue(bounds(NOTICE).let { it.top < one.top && it.bottom == one.bottom }, "$one ${bounds(NOTICE)}")
        tells(null); goOn(1_500); assertEquals("Pet Skaii", label(PET))
    }

    @Test
    fun `what can be done with it is not run away from`() = window {
        onNodeWithTag(PET).performMouseInput { rightClick() }; goOn(600); assertTrue(store.buddyRise.up)
        tells(asks); goOn(3_000, watch = { assertTrue((store.buddyStirs.at.value?.along ?: 0f) == 0f, "${store.buddyStirs.at.value}") })
        assertTrue(there(NOTICE) || store.buddyRise.up)
    }

    @Test
    fun `the row of whoever it runs for lights up with that, and none for news`() {
        @Suppress("UNCHECKED_CAST")
        (store.of("_sessions").get(store) as MutableStateFlow<List<Session>>).value = listOf(Session(name = "photos", project = SessionProject(id = "p1")), Session(name = "garden"))
        list = {
            Column {
                Box(Modifier.size(100.dp, 40.dp).lightsUp { session == "photos" })
                Box(Modifier.size(100.dp, 40.dp).lightsUp { project == "p1" })
                Box(Modifier.size(100.dp, 40.dp).lightsUp { session == "garden" || chat == "garden" })
            }
        }
        window {
            fun lit() = onRoot().captureToImage().toPixelMap().let { map -> (0 until 3).filter { n -> (0 until 100).any { x -> map[x, n * 40 + 20] != map[900, 20] } } }
            assertEquals(emptyList(), lit()); tells(asks); goOn(200); assertEquals(1, lit().size, "one for one call"); goOn(5_000); assertEquals(emptyList(), lit())
            tells(news); goOn(200); assertEquals(emptyList(), lit())
        }
    }

    @Test
    fun `a page without a list in between is no new call for that row`() {
        list = { Box(Modifier.size(100.dp, 40.dp).lightsUp { session == "photos" }) }
        window {
            fun lit() = onRoot().captureToImage().toPixelMap().let { map -> map[50, 20] != map[900, 20] }
            tells(asks); goOn(200); assertTrue(lit())
            open = false; goOn(300); assertFalse(there(PET)); open = true
            goOn(1_500, watch = { assertFalse(lit()) }); assertTrue(there(NOTICE))
            tells(asks); goOn(200); assertTrue(lit(), "it calls once more")
        }
    }

    @Test
    fun `its place is one to tell anything at only while that can be seen`() = window {
        fun place() = store.deskBuddy.place()
        assertTrue(place() != null)
        // Under a list that is folded away, by hand or for want of room, it goes on being drawn.
        store.settings.setListCollapsed(true); until("the list to be folded") { place() == null }; assertTrue(there(PET) && store.buddyWalk.home.value != null)
        store.settings.setListCollapsed(false); until("it to be back") { place() != null }
        store.noteFrameWidth(500f); until("a narrow window") { place() == null }
    }

    @Test
    fun `it is told when somebody reads that`() = window {
        tells(news); goOn(200)
        val on = bounds(NOTICE).center
        onRoot().performMouseInput { moveTo(on) }; goOn(100); assertTrue(store.deskBuddy.walk.reads)
        onRoot().performMouseInput { moveTo(Offset(800f, 100f)) }; goOn(100); assertFalse(store.deskBuddy.walk.reads)
    }
}
