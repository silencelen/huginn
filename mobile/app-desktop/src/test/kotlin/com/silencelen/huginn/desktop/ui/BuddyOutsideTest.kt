package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.MockTransport
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.MotionSetting
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.FollowNewest
import com.silencelen.huginn.ui.buddy.BUBBLE_TAG
import com.silencelen.huginn.ui.buddy.BUDDY_SECTION_TAG
import com.silencelen.huginn.ui.buddy.beside
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private const val TALK = "talk"
private const val BOX = "box"
private const val ROWS = 40

/** The buddy out of its place, in a window with a list, a conversation and a message box, over a stand-in for the server. */
@OptIn(ExperimentalTestApi::class)
class BuddyOutsideTest {
    private val dir: File = Files.createTempDirectory("huginn-buddy-out").toFile()
    private val file = File(dir, "settings.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val store = AppStore(DesktopSettings(file), presence, scope)

    @AfterTest
    fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private val sent = CopyOnWriteArrayList<String>()
    private var waitsLong = true
    /** An egg lies beside it, and has hatched into the next one. */
    private var egg = false
    private var born = false
    private val keeper = BuddyKeeper(
        HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
            transport = MockTransport("test-token") { r ->
                // In which zone its person is, it is told once, and that is no part of this.
                if (r.method.value == "POST" && r.url.encodedPath != "/v1/buddy/settings") sent += r.url.encodedPath
                if (r.url.encodedPath == "/v1/buddy/hatch") { egg = false; born = true }
                respond(
                    if (r.url.encodedPath == "/v1/buddy/sheet") javaClass.getResource(if ("of=egg" in r.url.encodedQuery) "/buddy/egg.json" else "/buddy/idle.json")!!.readText()
                    else """{"family":"f1","hatched":true,"canHatch":$egg,"egg":${if (egg) """{"laidAt":5}""" else "null"},"buddy":{"name":"Skaii","generation":${if (born) 2 else 1},"stage":"grown",
                        "mood":{"pose":"idle","mood":"content","energy":64,"popOut":$waitsLong,"wander":$waitsLong}},"sheets":{"buddy":"idle","egg":${if (egg) "\"egg\"" else "null"}},"warnings":{"feast":"This feast uses Opus time."}}""",
                )
            },
        ),
        "desktop", now = System::currentTimeMillis,
    )

    /** The conversation's list. It is told when its room takes some of its height, unless a test wants to see what comes of that. */
    private val list = LazyListState()
    private var told = true
    private val drawn = mutableListOf<Boolean>()
    /** Its rows say something. Without words all that is drawn there would be the buddy. */
    private var words = true
    private var wheels = 0
    private var conversation by mutableStateOf(true)
    private var height by mutableStateOf(700)
    private val pressed = mutableListOf<Int>()
    private val round get() = store.buddyRound
    private var typed by mutableStateOf("")
    private val walk get() = store.buddyWalk
    private val clock = BuddyClock()

    private fun window(test: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(1000f, 700f), Density(1f)) {
        AppStore::class.java.getDeclaredField("buddyWalk").apply { isAccessible = true }.set(store, BuddyWalk(now = { mainClock.currentTime }, chance = { 0f }, clock = clock))
        store.openView(View.SESSIONS)
        store.noteFrameWidth(1400f)
        presence.setVisible(true)
        runBlocking { keeper.refresh() }
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) {
                Box(Modifier.size(1000.dp, height.dp).background(Color.Black).beside(store.buddyRise).beside(round).buddyWatches(walk)) {
                    Row(Modifier.fillMaxSize()) {
                        // Folded, the list has no width, and all that is in it is there still.
                        val folded by store.settings.listCollapsed.collectAsState()
                        Box(Modifier.width(if (folded) 0.dp else 320.dp).fillMaxHeight().clipToBounds()) {
                            Column(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).requiredWidth(320.dp).fillMaxHeight(), verticalArrangement = Arrangement.Bottom) { BuddyHome(store, Modifier.fillMaxSize(), keeper) { } }
                        }
                        Column(Modifier.fillMaxSize()) {
                            val talk = @Composable { modifier: Modifier ->
                                Box(modifier.testTag(TALK)) {
                                    FollowNewest(list, itemCount = ROWS + 1, revision = 0, key = 0)
                                    val whole = { list.layoutInfo.run { visibleItemsInfo.any { it.index == ROWS - 1 && it.offset + it.size <= viewportEndOffset } } }
                                    LazyColumn(Modifier.fillMaxSize().drawBehind { drawn += whole() }, list) {
                                        items(ROWS) { Text(if (words) "Row $it" else "", Modifier.fillMaxWidth().height(30.dp).clickable { pressed += it }.testTag("row$it")) }
                                        // A real one ends on a row for notes, which is mostly empty.
                                        item { Box(Modifier) }
                                    }
                                }
                            }
                            if (conversation) ConversationOverBuddy(store, list.takeIf { told }, Modifier.weight(1f).fillMaxWidth(), onScroll = { wheels++ }, keeper) { talk(Modifier.fillMaxSize()) } else talk(Modifier.weight(1f).fillMaxWidth())
                            BasicTextField(typed, { typed = it }, Modifier.fillMaxWidth().height(60.dp).testTag(BOX))
                        }
                    }
                    BuddyOutside(store, keeper)
                }
            }
        }
        until("the buddy to move") { store.buddyMoves.value }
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

    private fun ComposeUiTest.bounds(tag: String): Rect = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.isOut() = onAllNodesWithTag(BUDDY_OUT_TAG).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.onTheBox() = isOut() && walk.out.value?.on == BuddyGround.LEDGE

    /** How many pixels of [colours], or of any that is not black, are drawn in [part] of the window. */
    private fun ComposeUiTest.drawnIn(part: Rect, colours: Set<Color>? = null): Int {
        val map = onRoot().captureToImage().toPixelMap()
        var n = 0
        for (y in part.top.toInt() until part.bottom.toInt()) for (x in part.left.toInt() until part.right.toInt()) {
            val c = map[x, y]
            if (if (colours == null) c.red + c.green + c.blue > 0.02f else c in colours) n++
        }
        return n
    }

    /** It has come out and stands beside the cursor. */
    private fun ComposeUiTest.comeOut(cursor: Float = 800f) {
        onNodeWithTag(BOX).performMouseInput { moveTo(Offset(cursor - 320f, 30f)) }
        goOn(20_000) { onTheBox() && abs(bounds(BUDDY_OUT_TAG).center.x - cursor) < 80 }
        assertTrue(onTheBox(), "it did not come out: ${walk.out.value}")
    }

    @Test
    fun `it walks right above the message box, and the conversation ends above it all the while`() = window {
        val before = bounds(TALK)
        val box = bounds(BOX)
        val own = bounds("$BUDDY_SECTION_TAG.pet")
        val seen = mutableListOf<Rect>()
        onNodeWithTag(BOX).performMouseInput { moveTo(Offset(600f, 30f)) }
        goOn(20_000, watch = {
            if (onTheBox()) {
                val at = bounds(BUDDY_OUT_TAG)
                seen += at
                assertTrue(at.top >= bounds(TALK).bottom - 1, "it covers the conversation: $at over ${bounds(TALK)}")
                assertEquals(box.top, at.bottom, "its feet are on the box")
            }
        }) { seen.size > 400 }
        assertTrue(seen.first().center.x < 420 && seen.last().center.x > 800, "${seen.first()} to ${seen.last()}")
        assertEquals(box, bounds(BOX), "the message box stays where it is")
        assertTrue(before.height - bounds(TALK).height in 40f..110f, "$before, now ${bounds(TALK)}")
        // At home its words go on beside a place that is kept.
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertExists()
        assertEquals(own, bounds("$BUDDY_SECTION_TAG.pet"))
        walk.call()
        goOn(20_000) { !isOut() }
        goOn(1_000)
        assertFalse(isOut())
        assertEquals(before, bounds(TALK), "the conversation has its room back")
    }

    @Test
    fun `not a pixel of it is over the conversation, on its way out, touched or on its way home`() {
        words = false
        window {
            val over = mutableListOf<String>()
            fun look(when_: String): () -> Unit = { drawnIn(bounds(TALK)).let { if (it > 0) over += "$when_: $it px at ${walk.out.value?.on} ${walk.out.value?.at}" } }
            onNodeWithTag(BOX).performMouseInput { moveTo(Offset(100f, 30f)) }
            goOn(10_000, look("out")) { onTheBox() }
            goOn(500, look("there"))
            for (touch in listOf(keeper::pet, keeper::poke)) {
                scope.launch { touch() }
                until("its answer") { keeper.state.value.act != null }
                goOn(1_300, look("touched"))
            }
            walk.call()
            goOn(20_000, look("home")) { !isOut() }
            assertFalse(isOut())
            assertEquals(emptyList(), over)
        }
    }

    @Test
    fun `there is one of it in every frame, wherever it is drawn`() = window {
        // What only the buddy is made of.
        val own = keeper.state.value.sheet!!.palette.values.map { Color(("ff" + it.drop(1)).toLong(16).toInt()) }.filter { it != Color.Black && it != Color.White }.toSet()
        val whole = Rect(0f, 0f, 1000f, 700f)
        goOn(100)
        val one = drawnIn(whole, own)
        assertTrue(one > 300, "$one")
        val wrong = mutableListOf<String>()
        var frames = 0
        val look = { frames++; drawnIn(whole, own).let { if (it < one * 0.6 || it > one * 1.4) wrong += "frame $frames: $it of $one px at ${walk.out.value}" } }
        onNodeWithTag(BOX).performMouseInput { moveTo(Offset(100f, 30f)) }
        goOn(10_000, look) { onTheBox() }
        goOn(100, look)
        walk.call()
        goOn(20_000, look) { !isOut() }
        goOn(100, look)
        assertTrue(frames > 100, "$frames")
        assertEquals(emptyList(), wrong)
    }

    /**
     * How often the conversation was drawn, and how often without the whole of its last row, while the
     * buddy comes out and goes home. Seen where it is drawn: by the end of a test's frame the list has
     * caught up, and nobody would know.
     */
    private fun ComposeUiTest.drawnAndCut(): Pair<Int, Int> {
        goOn(300)
        drawn.clear()
        onNodeWithTag(BOX).performMouseInput { moveTo(Offset(100f, 30f)) }
        goOn(10_000) { onTheBox() }
        goOn(1_000)
        assertTrue(bounds(BOX).top - bounds(TALK).bottom > 40, "its room did not open")
        walk.call()
        goOn(20_000) { !isOut() }
        goOn(1_000)
        return drawn.size to drawn.count { !it }
    }

    @Test
    fun `at the end of a conversation the last line is whole in every frame while the room opens and closes`() = window {
        val (frames, cut) = drawnAndCut()
        assertTrue(frames > 20, "$frames")
        assertEquals(0, cut, "of $frames")
    }

    @Test
    fun `and it would not be without a word to the list`() {
        told = false
        window {
            val (frames, cut) = drawnAndCut()
            assertTrue(cut > 3, "$cut of $frames")
        }
    }

    @Test
    fun `a pet sends it home, and leaves the keyboard in the message`() = window {
        onNodeWithTag(BOX).requestFocus()
        comeOut()
        onNodeWithTag(BUDDY_OUT_TAG).performMouseInput { click() }
        until("the pet to be sent") { sent.isNotEmpty() }
        assertEquals(listOf("/v1/buddy/pet"), sent.toList())
        onNodeWithTag(BOX).assertIsFocused()
        goOn(300)
        assertTrue(isOut(), "its answer comes before it goes")
        goOn(30_000) { !isOut() }
        assertFalse(isOut())
        assertEquals(1, sent.size)
    }

    @Test
    fun `a press on it while it walks is a pet, wherever it is when the button comes up`() {
        for (part in listOf(0.1f, 0.5f, 0.9f)) window {
            onNodeWithTag(BOX).performMouseInput { moveTo(Offset(600f, 30f)) }
            goOn(20_000) { onTheBox() && bounds(BUDDY_OUT_TAG).center.x > 520 }
            val body = bounds(BUDDY_OUT_TAG)
            val before = keeper.state.value.acts
            onRoot().performMouseInput { moveTo(Offset(body.left + body.width * part, body.center.y)) }
            goOn(100)
            onRoot().performMouseInput { press() }
            until("the pet, pressed at $part") { keeper.state.value.acts > before }
            goOn(130)
            onRoot().performMouseInput { release() }
            goOn(200)
            assertEquals(before + 1, keeper.state.value.acts, "pressed at $part")
        }
        assertEquals("/v1/buddy/pet", sent.distinct().single())
    }

    @Test
    fun `a press on its empty place calls it home, and is no pet`() = window {
        comeOut()
        onNodeWithTag("$BUDDY_SECTION_TAG.pet").performMouseInput { click() }
        goOn(30_000) { !isOut() }
        assertFalse(isOut())
        assertEquals(emptyList(), sent.toList())
        // Home again, the same press is one.
        onNodeWithTag("$BUDDY_SECTION_TAG.pet").performMouseInput { click() }
        until("the pet to be sent") { sent.isNotEmpty() }
    }

    // ------------------------------------------------------------ its bubbles

    private fun ComposeUiTest.bubbles(): List<String> = onAllNodes(SemanticsMatcher("a bubble") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("$BUBBLE_TAG.") == true }, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("$BUBBLE_TAG.") }
    private fun ComposeUiTest.bubble(id: String) { onNodeWithTag("$BUBBLE_TAG.$id", useUnmergedTree = true).performClick(); goOn(500) }
    private fun ComposeUiTest.call() { onNodeWithTag(BUDDY_OUT_TAG).performMouseInput { rightClick() }; goOn(700) }
    /** A click at [at] in the window, some time after the last one. */
    private fun ComposeUiTest.click(at: Offset) {
        goOn(400)
        onRoot().performMouseInput { moveTo(at); press() }
        goOn(48)
        onRoot().performMouseInput { release() }
        goOn(400)
    }
    @Test
    fun `with the other button what can be done with it is round it where it stands, and it goes nowhere meanwhile`() = window {
        comeOut()
        val at = bounds(BUDDY_OUT_TAG).center
        call()
        val all = bubbles()
        assertTrue(all.size >= 5 && "play" in all && "treat" in all, "$all")
        val pane = bounds(TALK).let { Rect(it.left, it.top, it.right, bounds(BOX).top) }
        for (id in all) {
            val its = bounds("$BUBBLE_TAG.$id")
            assertTrue(its.left >= pane.left && its.right <= pane.right && its.top >= pane.top - 3 && its.bottom <= pane.bottom + 3, "$id: $its in $pane")
            assertTrue(abs(its.center.x - at.x) < 230 && at.y - its.center.y < 330, "$id: $its round $at")
            assertFalse(its.deflate(4f).overlaps(bounds(BUDDY_OUT_TAG).deflate(16f)), "$id: $its is over it")
        }
        // What it came for is over, and still they are not done with it.
        waitsLong = false
        runBlocking { keeper.refresh() }
        goOn(15_000) { !isOut() }
        assertTrue(onTheBox() && abs(bounds(BUDDY_OUT_TAG).center.x - at.x) < 1, "it has gone")
        assertEquals(emptyList(), sent.toList(), "a right click is no pet")
        bubble("more")
        bubble("poke")
        until("the poke to be sent") { sent.isNotEmpty() }
        assertEquals(listOf("/v1/buddy/poke"), sent.toList())
        assertTrue(isOut(), "nothing of that sends it home")
        // Afterwards it goes where it was about to.
        round.leaves()
        goOn(20_000) { !isOut() }
        assertFalse(isOut())
    }

    @Test
    fun `however low the window is they are all in it, over the message box and not over each other`() = window {
        comeOut()
        for (high in listOf(700, 520, 420, 360, 320)) {
            height = high
            goOn(500)
            if (!onTheBox()) { goOn(8_000) { onTheBox() } }
            if (!onTheBox()) continue
            call()
            val all = bubbles().associateWith { bounds("$BUBBLE_TAG.$it") }
            assertTrue(all.size >= 5, "$high: $all")
            for ((id, its) in all) {
                assertTrue(its.left >= 320 && its.right <= 1000 && its.top >= -3 && its.bottom <= high - 60 + 3, "$high: $id $its")
                for ((other, box) in all) if (other != id) assertFalse(its.deflate(3f).overlaps(box.deflate(3f)), "$high: $id $its is over $other $box")
            }
            round.leaves()
            goOn(300)
        }
    }

    @Test
    fun `the conversation steps back for them, and a press on it puts them away and does nothing else`() = window {
        comeOut()
        // Far from where they are.
        val row = Offset(bounds(TALK).center.x, bounds(TALK).top + 40)
        click(row)
        assertEquals(1, pressed.size)
        call()
        click(row)
        assertEquals(emptyList(), bubbles())
        assertEquals(1, pressed.size)
        assertTrue(isOut())
        // Escape, which the app gives to them.
        call()
        assertTrue(bubbles().isNotEmpty())
        bubble("more")
        assertTrue("back" in bubbles())
        store.back()
        goOn(500)
        assertTrue("play" in bubbles())
        store.back()
        goOn(500)
        assertEquals(emptyList(), bubbles())
        // A press somewhere else in the window does there what it does.
        call()
        onNodeWithTag(BOX).performMouseInput { click() }
        goOn(500)
        assertEquals(emptyList(), bubbles())
        onNodeWithTag(BOX).assertIsFocused()
    }

    @Test
    fun `they take the keyboard from no message, and a pet sends it home with them`() = window {
        comeOut()
        onNodeWithTag(BOX).requestFocus()
        call()
        onNodeWithTag(BOX).assertIsFocused()
        assertTrue(bubbles().isNotEmpty())
        onNodeWithTag(BUDDY_OUT_TAG).performMouseInput { click() }
        until("the pet to be sent") { sent.isNotEmpty() }
        goOn(300)
        assertEquals(emptyList(), bubbles())
        goOn(20_000) { !isOut() }
        assertFalse(isOut())
        assertEquals(listOf("/v1/buddy/pet"), sent.toList())
        onNodeWithTag(BOX).assertIsFocused()
    }

    @Test
    fun `on its way out they come as soon as it stands there, and on its way home there`() = window {
        onNodeWithTag(BOX).performMouseInput { moveTo(Offset(480f, 30f)) }
        goOn(20_000) { isOut() && !onTheBox() && bounds(BUDDY_OUT_TAG).width > 0 }
        assertTrue(isOut() && !onTheBox(), "${walk.out.value}")
        onNodeWithTag(BUDDY_OUT_TAG).performMouseInput { rightClick() }
        goOn(20_000) { bubbles().isNotEmpty() }
        assertTrue(onTheBox() && round.up && !store.buddyRise.up)
        assertEquals(emptyList(), sent.toList())
        round.leaves()
        goOn(300)
        walk.call()
        goOn(20_000) { isOut() && !onTheBox() }
        assertTrue(isOut() && !onTheBox(), "${walk.out.value}")
        onNodeWithTag(BUDDY_OUT_TAG).performMouseInput { rightClick() }
        goOn(20_000) { !isOut() }
        assertTrue(store.buddyRise.up && !round.up)
    }

    /** The other button on it while it leaps out: they are to come up as soon as it stands there. */
    private fun ComposeUiTest.callOnItsWay() {
        onNodeWithTag(BOX).performMouseInput { moveTo(Offset(480f, 30f)) }
        goOn(20_000) { isOut() && !onTheBox() && bounds(BUDDY_OUT_TAG).width > 0 }
        assertTrue(isOut() && !onTheBox(), "${walk.out.value}")
        onNodeWithTag(BUDDY_OUT_TAG).performMouseInput { rightClick() }
    }

    @Test
    fun `whoever calls for them on its way out and turns to something else has them not the next time`() {
        for ((name, away) in listOf<Pair<String, () -> Unit>>("another view" to { store.openView(View.SETTINGS); conversation = false }, "no conversation" to { conversation = false })) window {
            callOnItsWay()
            away()
            goOn(2_000) { !isOut() }
            assertFalse(isOut(), name)
            store.openView(View.SESSIONS)
            conversation = true
            goOn(200)
            clock.nextAt = mainClock.currentTime
            var came = 0
            goOn(20_000, watch = { if (bubbles().isNotEmpty()) came++ }) { onTheBox() && abs(bounds(BUDDY_OUT_TAG).center.x - 800) < 80 }
            assertTrue(onTheBox(), "$name: it did not come out: ${walk.out.value}")
            assertEquals(0, came, "$name: nobody has called for them")
            assertFalse(round.up || walk.held, name)
        }
    }

    @Test
    fun `whoever calls for them on its way out and then pets it, or calls it home, wants it to go home`() {
        for ((name, home) in listOf<Pair<String, ComposeUiTest.() -> Unit>>(
            "a pet" to { onNodeWithTag(BUDDY_OUT_TAG).performClick() }, "its empty place" to { onNodeWithTag("$BUDDY_SECTION_TAG.pet").performClick() },
        )) window {
            callOnItsWay()
            home()
            var came = 0
            goOn(20_000, watch = { if (bubbles().isNotEmpty()) came++ }) { !isOut() }
            assertFalse(isOut(), name)
            assertEquals(0, came, "$name: no bubbles come up on the way")
        }
    }

    @Test
    fun `what costs much is asked over its head there, and whoever turns to something else has said no`() {
        for (away in listOf<() -> Unit>({ store.openView(View.SETTINGS) }, { conversation = false }, { store.toggleList() })) window {
            comeOut()
            call()
            bubble("treat")
            bubble("feast")
            val asked = bounds("$BUDDY_SECTION_TAG.asked")
            assertTrue(asked.left >= 320 && asked.bottom <= bounds(BUDDY_OUT_TAG).bottom, "$asked")
            assertTrue(round.goesBack && walk.held)
            away()
            goOn(500)
            assertFalse(round.goesBack || walk.held)
            onAllNodesWithTag("$BUDDY_SECTION_TAG.asked").assertCountEquals(0)
            conversation = true
            store.settings.setListCollapsed(false)
        }
        assertEquals(emptyList(), sent.toList())
    }

    @Test
    fun `whoever folds the list has it home at once with all that was round it`() = window {
        comeOut()
        call()
        store.toggleList()
        until("it to be home") { !isOut() }
        goOn(500)
        assertEquals(emptyList(), bubbles())
        assertFalse(round.up || walk.held)
        store.toggleList()
        goOn(1_000)
        assertEquals(emptyList(), bubbles(), "nobody has called for them there")
    }

    @Test
    fun `kept at home by the settings it comes back, and stays there`() = window {
        comeOut()
        runBlocking { store.settings.setBuddyWalks(false) }
        until("it to be told") { !store.settings.buddyWalks.value }
        until("it to be home") { !isOut() }
        until("the settings file") { !DesktopSettings(file).buddyWalks.value }
        goOn(5_000)
        assertFalse(isOut())
        assertEquals(emptyList(), sent.toList())
    }

    @Test
    fun `an egg that hatches while it is out opens at its place, and is seen to the end`() {
        // As long as it takes with nobody out, and with the old one out.
        val took = listOf(false, true).map { out ->
            egg = true; born = false; waitsLong = out
            var ms = 0L
            window {
                if (out) comeOut() else goOn(3_000)
                scope.launch { keeper.hatch() }
                until("the egg to open") { keeper.state.value.opening != null }
                val from = mainClock.currentTime
                goOn(20_000, watch = { if (keeper.state.value.opening != null) assertFalse(isOut(), "the old one is out while the egg opens") }) { keeper.state.value.opening == null }
                ms = mainClock.currentTime - from
            }
            ms
        }
        assertTrue(took[0] > 3_000, "$took")
        assertTrue(abs(took[1] - took[0]) < 100, "$took")
    }

    @Test
    fun `the wheel turns the conversation over its room, and over itself, as far as anywhere else, and counts as its reader's`() = window {
        comeOut()
        val room = Rect(400f, bounds(TALK).bottom, 640f, bounds(BOX).top)
        assertTrue(room.height > 40, "$room")
        fun scrolled() = list.firstVisibleItemIndex * 30 + list.firstVisibleItemScrollOffset
        val went = listOf(bounds(TALK).center, room.center, bounds(BUDDY_OUT_TAG).center).map { over ->
            val before = scrolled()
            onRoot().performMouseInput { moveTo(over); scroll(-3f) }
            goOn(1_000)
            before - scrolled()
        }
        assertTrue(went[0] > 30 && went.all { abs(it - went[0]) <= 1 }, "$went")
        assertEquals(2, wheels, "the list counts its own")
        assertTrue(onTheBox())
    }

    @Test
    fun `beside what is drawn of it a press goes to the window`() = window {
        comeOut()
        val body = bounds(BUDDY_OUT_TAG)
        assertTrue(body.width < 96 && body.height < 96, "$body")
        onNodeWithTag(BOX).performMouseInput { click(Offset(body.center.x - 320f, 4f)) }
        goOn(200)
        onNodeWithTag(BOX).assertIsFocused()
        assertEquals(emptyList(), sent.toList())
    }

    @Test
    fun `it is home at once when the conversation goes, and does not come where there is no room to read`() = window {
        comeOut()
        conversation = false
        goOn(BuddyWalk.LOST_MS + 100)
        assertFalse(isOut())
        // A window that is not much more than a message box.
        height = 300
        conversation = true
        goOn(30 * 60_000L / 60) { isOut() }
        assertEquals(null, walk.ledge.value)
    }

    @Test
    fun `out when the window opens another conversation, it has its room there from the start`() = window {
        comeOut()
        val room = bounds(BOX).top - bounds(TALK).bottom
        conversation = false
        mainClock.advanceTimeByFrame()
        conversation = true
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        assertEquals(room, bounds(BOX).top - bounds(TALK).bottom)
        assertTrue(onTheBox())
    }

    @Test
    fun `when its person has turned to something else its room is gone in the first frame they see again`() = window {
        val whole = bounds(TALK)
        comeOut()
        assertTrue(bounds(TALK).height < whole.height)
        presence.setVisible(false)
        until("it to be called in") { !store.buddyMoves.value && walk.out.value == null }
        // The window draws nothing meanwhile, and these are the first frames after it.
        assertEquals(whole, bounds(TALK))
        presence.setVisible(true)
        goOn(200, watch = { assertEquals(whole, bounds(TALK)) })
    }

    @Test
    fun `on a computer that is to keep still it stays at home`() {
        fun off(windows: Boolean, animates: Boolean? = null, gtk: Any? = null) = MotionSetting.isOff(windows, { animates }, { gtk })
        assertTrue(off(windows = true, animates = false))
        assertFalse(off(windows = true, animates = true))
        assertFalse(off(windows = true, animates = null), "it would not say")
        assertTrue(off(windows = false, gtk = 0))
        assertFalse(off(windows = false, gtk = 1))
        assertFalse(off(windows = false, gtk = null), "a desktop that says nothing about it")
        assertFalse(MotionSetting.isOff(windows = true, windowsAnimates = { throw UnsatisfiedLinkError("no such library") }))
        window {
            AppStore::class.java.getDeclaredField("_still").apply { isAccessible = true }.get(store)
                .let { @Suppress("UNCHECKED_CAST") (it as kotlinx.coroutines.flow.MutableStateFlow<Boolean>).value = true }
            until("it to keep still") { !store.buddyMoves.value }
            goOn(10_000) { isOut() }
            assertFalse(isOut())
        }
    }
}
