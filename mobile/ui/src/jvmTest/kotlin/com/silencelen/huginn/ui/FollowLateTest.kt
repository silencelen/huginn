package com.silencelen.huginn.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runInternalSkikoComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val ROWS = 40

/**
 * What gets taller long after it arrived: a picture that was slow, and a card somebody opens. The first is followed,
 * as its message was; the second is read from its head, also when a bar is moving under the list just then.
 */
@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class)
class FollowLateTest {
    private var list = LazyListState()
    private var high by mutableStateOf(400)
    /** How high a card further up is. */
    private var card by mutableStateOf(60)
    /** The row that ends on a picture; the last one is the newest message. */
    private var withPicture = ROWS - 1
    /** What the pill reads. */
    private var follow = Follow.State()
    private var revision by mutableStateOf(0)
    private var newest by mutableStateOf(30)
    private lateinit var scope: CoroutineScope
    /** The room the list keeps under its last row, and whether that is an empty one, as at the end of a session. */
    private var room = 0
    private var endsEmpty = true
    private var bytes = CompletableDeferred<ByteArray?>()
    private var pictures = loader()
    private fun loader() = CompletableDeferred<ByteArray?>().also { bytes = it }.let { answer ->
        AttachmentImageLoader(
            fetch = { error("no upload here") }, decoder = { ImageBitmap(200, 200) },
            fetchPath = { _, _ -> answer.await() ?: error("no such file") }, retryDelaysMs = emptyList(),
        )
    }

    /**
     * @param queued as a phone and a desktop run it: an effect that is told of something waits for its turn, and
     *   that can be after the next frame has been measured
     */
    private fun conversation(queued: Boolean = false, test: ComposeUiTest.() -> Unit) {
        list = LazyListState()
        pictures = loader()
        if (!queued) return runComposeUiTest { scene(test) }
        runInternalSkikoComposeUiTest(1024, 768, Density(1f), EmptyCoroutineContext, null, StandardTestDispatcher()) { scene(test) }
    }

    private fun ComposeUiTest.scene(test: ComposeUiTest.() -> Unit) {
        mainClock.autoAdvance = false
        setContent {
            scope = rememberCoroutineScope()
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalAttachmentImages provides pictures) {
                    Column(Modifier.size(411.dp, 500.dp)) {
                        Box(Modifier.height(high.dp).fillMaxWidth()) {
                            follow = FollowNewest(list, itemCount = ROWS, revision = revision, key = 0)
                            LazyColumn(Modifier.fillMaxSize().testTag("list"), list, contentPadding = PaddingValues(bottom = room.dp)) {
                                items(ROWS, key = { it }) {
                                    if (it == withPicture) MarkdownText("Here it is.\n\n![the pears](/tmp/pears.png)\n\nThat is all of them.")
                                    else Box(Modifier.fillMaxWidth().height((if (it == CARD) card else if (it == ROWS - 1) newest else 30).dp))
                                }
                                if (endsEmpty) item { Box(Modifier) }
                            }
                        }
                    }
                }
            }
        }
        // Long after it was opened: nothing is settling any more.
        frames(200)
        assertEquals(0, under(ROWS - 1), "it opens at the newest")
        test()
    }

    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }
    /** How far the end of [row] is under the list's lower edge; null: it is not on screen. */
    private fun under(row: Int): Int? = list.layoutInfo.run { visibleItemsInfo.firstOrNull { it.index == row }?.let { (it.offset + it.size - viewportEndOffset + afterContentPadding).coerceAtLeast(0) } }
    private fun head(row: Int): Int? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == row }?.offset

    /** The server answers, on a thread of its own. */
    private fun ComposeUiTest.answers(with: ByteArray?) {
        bytes.complete(with)
        val end = System.currentTimeMillis() + 10_000
        // What waits for it goes on on the thread of the window, which is this one.
        fun turn() { Thread.sleep(2); mainClock.advanceTimeByFrame() }
        while (pictures.landed.value == 0) { check(System.currentTimeMillis() < end) { "no answer" }; turn() }
        repeat(20) { turn() }
    }

    @Test
    fun `a picture that comes seconds after its message takes nobody from the newest line`() {
        for (queued in listOf(false, true)) conversation(queued) {
            val before = list.layoutInfo.visibleItemsInfo.first { it.index == ROWS - 1 }.size
            answers(ByteArray(8))
            val now = list.layoutInfo.visibleItemsInfo.first { it.index == ROWS - 1 }.size
            assertTrue(now >= before + 200, "it is drawn: $before, $now, queued $queued")
            assertEquals(0, under(ROWS - 1), "and the text under it is where it was, queued $queued")
            // The keyboard comes after it, as it did before.
            repeat(16) { high -= 15; frames(1) }
            frames(10)
            assertEquals(0, under(ROWS - 1), "queued $queued")
            high = 400
        }
    }

    @Test
    fun `nor does the word that there is none, or one further up`() {
        conversation {
            answers(null)
            assertEquals(0, under(ROWS - 1))
        }
    }

    @Test
    fun `one in a message further up leaves the newest where it is`() {
        withPicture = ROWS - 3
        conversation {
            answers(ByteArray(8))
            assertEquals(0, under(ROWS - 1))
        }
    }

    @Test
    fun `somebody who has paged up stays there when one comes in`() {
        withPicture = 12
        conversation {
            // By the keyboard: no scroll of theirs that the list is told of.
            runOnUiThread { runBlocking { list.scrollToItem(11, 5) } }
            frames(100)
            val at = head(11)
            answers(ByteArray(8))
            assertTrue(list.layoutInfo.visibleItemsInfo.first { it.index == 12 }.size > 200, "it is drawn")
            assertEquals(at, head(11))
            high = 340
            frames(20)
            assertEquals(at, head(11), "also when a bar comes")
        }
    }

    @Test
    fun `a card that is opened while a bar comes or goes is read from its head`() {
        val moved = mutableListOf<String>()
        // The bar takes twenty frames. The card is opened in one of them, or right before the first, at once or a little
        // with every frame.
        for (queued in listOf(false, true)) for (space in listOf(12, 0)) for (empty in listOf(true, false))
            for (bar in Bar.entries) for (step in listOf(640, 32, 8)) for (n in listOf(-1, 0, 9, 18)) {
            high = if (bar == Bar.GOES) 320 else 400
            card = 60
            room = space
            endsEmpty = empty
            conversation(queued) {
                val glide = NewestInGlide(list)
                fun move(i: Int) {
                    if (i in 0..19 && bar == Bar.GLIDES) glide.step(4)
                    if (i in 0..19) high += if (bar == Bar.GOES) 4 else -4
                    if (i >= n && card < 700) card += step
                }
                for (i in 0 until n) { move(i); frames(1) }
                val at = checkNotNull(head(CARD))
                for (i in n..n + 100) { move(i); frames(1) }
                val now = head(CARD)
                // It goes with an edge that takes it along, and else two frames of the bar at most.
                val with = if (bar == Bar.GLIDES) 4 * (20 - n.coerceAtLeast(0)) else 0
                if (now == null || abs(now - (at - with)) > 8) moved += "$bar, room $space${if (empty) " and an empty row" else ""}, opened $step a frame from frame $n${if (queued) ", queued" else ""}: its head went from $at to $now, and not to ${at - with}"
            }
        }
        assertEquals(emptyList(), moved)
    }

    @Test
    fun `nor does a card go to its end because a picture came in shortly before it was opened`() {
        withPicture = ROWS - 4
        for (queued in listOf(false, true)) conversation(queued) {
            card = 60
            answers(ByteArray(8))
            val at = checkNotNull(head(CARD))
            card = 700
            frames(60)
            assertEquals(at, head(CARD), "queued $queued")
        }
    }

    @Test
    fun `somebody a bar has brought back to the newest is taken along by the next one`() {
        for (queued in listOf(false, true)) for (empty in listOf(true, false)) for (up in listOf(70, 180)) {
            high = 300
            endsEmpty = empty
            conversation(queued) {
                val case = "up by $up${if (queued) ", queued" else ""}${if (empty) ", and an empty row" else ""}"
                onNodeWithTag("list").performTouchInput { swipe(center, Offset(center.x, center.y + up), durationMillis = 700) }
                frames(120)
                assertTrue(under(ROWS - 1) != 0, "they went up: $case")
                repeat(20) { high += 10; frames(1) }
                frames(10)
                assertEquals(0, under(ROWS - 1), "the keyboard goes away, and there it is: $case")
                repeat(20) { high -= 10; frames(1) }
                frames(10)
                assertEquals(0, under(ROWS - 1), "it comes back: $case")
            }
        }
    }

    @Test
    fun `whoever leaves the newest while it is taken along stays where they go`() {
        // ⚠ Not with an empty row at the end: there the follower waits for a frame at every step, and does not hear
        // of a page up with the keyboard meanwhile.
        endsEmpty = false
        conversation {
            val glide = NewestInGlide(list)
            fun glides(n: Int) = repeat(n) { glide.step(4); high -= 4; frames(1) }
            glides(6)
            assertEquals(0, under(ROWS - 1), "with every frame of it")
            // By the keyboard again, and it is heard of before the next frame, as in a window.
            runOnUiThread { runBlocking { list.scrollToItem(12, 5) } }
            Snapshot.sendApplyNotifications()
            val at = head(12)
            glides(6)
            assertEquals(at, head(12))
        }
    }

    @Test
    fun `a card that is open no longer counts as opening`() {
        endsEmpty = false
        conversation {
            // By half a line: its reader has the newest on screen still, and a bar takes them along as it did before.
            card += 20
            frames(40)
            assertEquals(20, under(ROWS - 1))
            repeat(10) { high -= 6; frames(1) }
            frames(4)
            assertEquals(0, under(ROWS - 1))
        }
    }

    @Test
    fun `whoever has the newest under a card they opened, and then under the keyboard, is shown the way back`() {
        withPicture = 0
        for (queued in listOf(false, true)) for (empty in listOf(true, false)) for (space in listOf(12, 0)) {
            high = 400
            card = 60
            room = space
            endsEmpty = empty
            conversation(queued) {
                val case = "room $space${if (empty) ", an empty row" else ""}${if (queued) ", queued" else ""}"
                assertFalse(follow.away, case)
                repeat(20) { card += 15; frames(1) }
                frames(60)
                assertTrue(follow.away, "the newest is under the edge: $case")
                assertTrue(follow.following, case)
                repeat(16) { high -= 12; frames(1); assertTrue(follow.away, case) }
                val head = head(CARD)
                frames(60)
                assertEquals(head, head(CARD), "nobody is taken from its head: $case")
                runOnUiThread { runBlocking { list.scrollToNewest(ROWS, animate = false) } }
                frames(4)
                assertEquals(0, under(ROWS - 1), case)
                assertFalse(follow.away, case)
            }
        }
    }

    @Test
    fun `the way back stays while the app scrolls a little, and goes with a scroll that ends there`() {
        withPicture = 0
        for (queued in listOf(false, true)) for (empty in listOf(true, false)) {
            high = 400
            card = 60
            endsEmpty = empty
            conversation(queued) {
                val case = "${if (empty) "an empty row" else "none"}${if (queued) ", queued" else ""}"
                repeat(20) { card += 15; frames(1) }
                frames(60)
                assertTrue(follow.away, case)
                // As for a line that is being written: up and down again, and the newest stays under the edge.
                for (by in listOf(-60f, 60f)) {
                    runOnUiThread { scope.launch { list.animateScrollBy(by, tween(300)) } }
                    repeat(30) { frames(1); assertTrue(follow.away, "frame $it of $by: $case") }
                }
                runOnUiThread { scope.launch { list.animateScrollBy(1_000f, tween(300)) } }
                frames(30)
                assertEquals(0, under(ROWS - 1), case)
                assertFalse(follow.away, case)
            }
        }
    }

    @Test
    fun `whoever is taken along sees no pill`() {
        withPicture = 0
        for (queued in listOf(false, true)) for (empty in listOf(true, false)) {
            high = 400
            endsEmpty = empty
            newest = 30
            conversation(queued) {
                // An answer that is being written, more than a page of it, and meanwhile the keyboard comes and goes.
                repeat(360) { i ->
                    if (i % 6 == 0) { newest += 40; revision++ }
                    if (i in 100..119) high -= 10
                    if (i in 220..239) high += 10
                    frames(1)
                    assertFalse(follow.away, "frame $i${if (queued) ", queued" else ""}")
                }
                frames(120)
                assertFalse(follow.away)
                assertEquals(0, under(ROWS - 1))
            }
        }
    }

    /** What moves under the list: it takes height from that, takes the newest along by itself, or gives it back. */
    private enum class Bar { COMES, GLIDES, GOES }

    private companion object { const val CARD = ROWS - 2 }
}
