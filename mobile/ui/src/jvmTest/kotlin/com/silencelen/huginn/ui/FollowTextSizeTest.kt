package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.use
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Every row gets higher at once when the text gets larger. Nobody has opened a card: whoever was at the newest stays there. */
@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class)
class FollowTextSizeTest {
    private var scale by mutableStateOf(1f)
    private var follow = Follow.State()
    private var list = LazyListState()

    private fun ComposeUiTest.conversation() {
        setContent {
            HuginnTheme(darkTheme = true, textScale = scale) {
                Box(Modifier.size(400.dp, 500.dp)) {
                    follow = FollowNewest(list, itemCount = 40, revision = 0, key = 0)
                    LazyColumn(Modifier.fillMaxSize().testTag("list"), list) { items(40, key = { it }) { Text("The pears get twelve litres twice a week, the apples eighteen, and number $it none at all") } }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.sizes() {
        conversation()
        assertFalse(list.canScrollForward, "opened at the newest")
        for (to in listOf(1.05f, 1.1f, 1.5f, 1f, .85f, 1.5f)) {
            scale = to
            waitForIdle()
            assertFalse(list.canScrollForward, "at $to")
            assertTrue(follow.following, "at $to")
        }
    }

    @Test
    fun `whoever reads the newest still does`() = runComposeUiTest { sizes() }

    /** As the desktop runs it: an effect waits for its turn, and that can be after the next frame has been measured. */
    @Test
    fun `also where an effect comes late`() = runInternalSkikoComposeUiTest(1024, 768, Density(1f), EmptyCoroutineContext, null, StandardTestDispatcher()) { sizes() }

    /**
     * ⚠ As it goes in the app's own window: the list was measured for another reason just before, so whoever compares the rows has its turn already, and
     * gets it before the effect that knows of the new size. That was taken for a card somebody opens: one Ctrl and + at the end of a conversation, and
     * the newest was out of sight and stayed there.
     */
    @Test
    fun `and in a window, with a message box that grows along`() = inWindow {
        for (to in listOf(1.05f, 1.1f, 1.5f, 1f, .85f, 1.5f)) {
            room = if (room == 16.dp) 17.dp else 16.dp
            drawn()
            scale = to
            drawn()
            frames(500)
            assertTrue(newest(), "at $to")
            assertTrue(follow.following, "at $to")
        }
    }

    /**
     * Ctrl and + again and again: the next size is there before the list is back at its end. The last row is a short one, and out of sight at once: that
     * was taken for a reader who is no longer at the newest, and the line at the top was kept instead. Large steps, as the rows are few here: up to 48
     * pixels away still counts as the end.
     */
    @Test
    fun `and when the next size comes at once`() {
        for ((between, times) in listOf(1 to 2, 1 to 5, 2 to 5, 3 to 5)) inWindow {
            for (to in listOf(1.25f, 1.5f, 1.75f, 2f, 2.25f).take(times)) {
                scale = to
                repeat(between) { drawn(); turns.all() }
            }
            frames(500)
            assertTrue(newest(), "$times times, $between frames between them")
            assertTrue(follow.following, "$times times, $between frames between them")
        }
    }

    /** Page up scrolls without a finger or a wheel, and nothing that has just become larger takes its reader back. */
    @Test
    fun `whoever pages up right after it stays there`() = inWindow {
        scale = 1.05f
        repeat(4) { drawn(); turns.all() }
        assertTrue(newest(), "back at the newest")
        list.dispatchRawDelta(-400f)
        frames(500)
        assertFalse(newest(), "taken back")
    }

    private inner class Window(private val scene: ImageComposeScene, val turns: Turns) {
        private var frame = 0L

        /** Nobody has had their turn after it: that comes with the next one, or later. */
        fun drawn() { Snapshot.sendApplyNotifications(); frame += 16_000_000L; scene.render(frame) }
        fun frames(ms: Long) {
            val end = System.nanoTime() + ms * 1_000_000
            while (System.nanoTime() < end) { turns.all(); drawn(); turns.all(); Thread.sleep(4) }
        }
    }
    private var room by mutableStateOf(16.dp)

    /** The last row is there as a whole. Rounded heights leave a pixel now and then, and nobody is taken along for that. */
    private fun newest() = list.layoutInfo.run { visibleItemsInfo.last().let { it.index == totalItemsCount - 1 && it.offset + it.size <= viewportEndOffset + 1 } }

    private fun inWindow(does: Window.() -> Unit) {
        scale = 1f
        list = LazyListState()
        val turns = Turns()
        ImageComposeScene(400, 600, Density(1f), coroutineContext = turns).use { scene ->
            scene.setContent {
                HuginnTheme(darkTheme = true, textScale = scale) {
                    Column(Modifier.fillMaxSize()) {
                        follow = FollowNewest(list, itemCount = 13, revision = 0, key = 0)
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list) { items(13, key = { it }) { Text(if (it == 12) "Done." else "The pears get twelve litres twice a week, the apples eighteen, and number $it none at all") } }
                        Text("Write to this session", Modifier.padding(16.dp).padding(bottom = room))
                    }
                }
            }
            Window(scene, turns).run {
                frames(2_500)
                assertTrue(newest(), "opened at the newest")
                does()
            }
        }
    }

    private class Turns : CoroutineDispatcher() {
        private val todo = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { todo += block }
        fun all() { while (true) (todo.poll() ?: return).run() }
    }

    @Test
    fun `whoever reads further up stays there`() = runComposeUiTest {
        conversation()
        onNodeWithTag("list").performTouchInput { swipe(Offset(200f, 60f), Offset(200f, 440f), 300) }
        waitForIdle()
        assertFalse(follow.following)
        val there = list.firstVisibleItemIndex
        for (to in listOf(1.5f, .85f, 1f)) {
            scale = to
            waitForIdle()
            // That row, or the one under it: it goes out of sight when it has become lower than what of it was above the edge.
            assertTrue(list.firstVisibleItemIndex - there in 0..1, "at $to: ${list.firstVisibleItemIndex}, not $there")
        }
    }
}
