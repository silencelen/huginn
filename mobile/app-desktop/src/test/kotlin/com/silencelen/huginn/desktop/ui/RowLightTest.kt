package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskInside
import com.silencelen.huginn.ui.ProjectsListView
import com.silencelen.huginn.ui.system.CalledFor
import com.silencelen.huginn.ui.system.LocalRowLights
import com.silencelen.huginn.ui.system.RowLights
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow

/** The light on the row of whoever somebody is called for: on that row alone, once for what they ask, and nothing moves by it. */
@OptIn(ExperimentalTestApi::class)
class RowLightTest {
    private val called = mutableStateOf<CalledFor?>(null)
    private val still = mutableStateOf(false)
    private var page by mutableStateOf("sessions")
    private var unfolded by mutableStateOf(emptySet<String>())
    private var names by mutableStateOf(listOf("orchard", "photos", "meadow"))
    private val scroll = ScrollState(0)
    private val verbs = SessionVerbs({}, {}, {}, {}, {}, {}, {}, {})
    private var loaded by mutableStateOf(setOf("p1"))
    private val members = listOf("plum-walls", "plum-paths").map { ProjectLive(name = it, role = it, present = true, alive = true, state = "attention") }

    private fun lists(test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        val lights = RowLights(called, still)
        setContent {
            HuginnTheme(darkTheme = true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CompositionLocalProvider(LocalRowLights provides lights) {
                        Box(Modifier.width(280.dp).height(420.dp)) {
                            when (page) {
                                "sessions" -> SessionsList(names.map { Session(name = it, state = "attention") }, true, null, Selection(), {}, {}, {}, verbs)
                                "chats" -> ChatsList(listOf("c1" to "Seeds", "c2" to "Herbs").map { (id, title) -> Chat(id = id, title = title) }, true, null, Selection(), {}, {}, {}, verbs = ChatVerbs({}, {}, {}, {}, {}))
                                "long" -> Column(Modifier.verticalScroll(scroll)) {
                                    ProjectsListView((1..30).map { ProjectRow(id = "p$it", name = "Bed $it", status = "active", alive = 1) }, 0, emptySet(), emptyMap(), {}, {}, { _, _ -> })
                                }
                                "projects" -> ProjectsListView(
                                    listOf(ProjectRow(id = "p1", name = "Plums", status = "active", alive = 2), ProjectRow(id = "p2", name = "Pears", status = "active", alive = 1)),
                                    0, unfolded, loaded.associateWith { members }, {}, {}, { _, _ -> },
                                )
                            }
                        }
                    }
                }
            }
        }
        goOn(1_000)
        test()
    }

    private fun ComposeUiTest.goOn(ms: Long) = goOnTo(mainClock.currentTime + ms)
    private fun ComposeUiTest.goOnTo(end: Long) { while (mainClock.currentTime < end) mainClock.advanceTimeByFrame() }
    private fun ComposeUiTest.picture(): PixelMap = onRoot().captureToImage().toPixelMap()

    /** The rows that look otherwise than [before], of these, and how much so at most. */
    private fun ComposeUiTest.lit(before: PixelMap, vararg of: String): Map<String, Float> {
        val now = picture()
        val rows = of.associateWith { onNodeWithText(it).fetchSemanticsNode().boundsInRoot }
        val by = mutableMapOf<String, Float>()
        for (y in 0 until now.height) for (x in 0 until now.width) {
            val (a, b) = before[x, y] to now[x, y]
            if (a == b) continue
            val row = rows.entries.firstOrNull { (_, at) -> x + 0.5f > at.left && x + 0.5f < at.right && y + 0.5f > at.top && y + 0.5f < at.bottom }?.key ?: "nobody's"
            by[row] = maxOf(by[row] ?: 0f, abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
        }
        return by
    }

    /** Ten times a second for so long: which rows look otherwise than [before]. */
    private fun ComposeUiTest.watch(ms: Long, before: PixelMap, vararg of: String): List<Map<String, Float>> = mainClock.currentTime.let { from -> (1..ms / 100).map { goOnTo(from + it * 100); lit(before, *of) } }

    private val three = arrayOf("orchard", "photos", "meadow")

    @Test
    fun `light runs over the row of whoever asks, and over no other`() = lists {
        val dark = picture()
        called.value = CalledFor(session = "photos", nth = 1)
        val seen = watch(6_000, dark, *three)
        assertEquals(setOf("photos"), seen.flatMap { it.keys }.toSet())
        // It can be seen well each time that it begins, and is over after five of them.
        val bright = seen.map { it["photos"] ?: 0f }
        assertTrue((0 until 5).all { n -> bright.subList(n * 9, n * 9 + 9).max() > 0.4f }, "$bright")
        assertTrue(bright.drop(48).all { it == 0f }, "$bright")
        called.value = CalledFor(session = "photos", nth = 2); goOn(300); assertEquals(setOf("photos"), lit(dark, *three).keys, "it calls once more")
    }

    @Test
    fun `once for each call, and also on a list that is there only later`() = lists {
        val dark = picture()
        page = "chats"; goOn(300)
        called.value = CalledFor(session = "photos", nth = 1); goOn(8_000)
        page = "sessions"; goOn(300); assertEquals(setOf("photos"), lit(dark, *three).keys)
        // Its project is known a moment later: that is the same call.
        called.value = CalledFor(session = "photos", project = "p1", nth = 1)
        goOn(4_600); assertEquals(emptyMap(), lit(dark, *three))
        page = "chats"; goOn(300); page = "sessions"
        assertEquals(emptyList(), watch(1_000, dark, *three).filter { it.isNotEmpty() })
        // Somebody else has asked meanwhile, and has been answered: who is named after that asks nothing new.
        called.value = CalledFor(session = "meadow", nth = 2); goOn(300); assertEquals(setOf("meadow"), lit(dark, *three).keys)
        called.value = CalledFor(session = "photos", nth = 1); goOn(300); assertEquals(emptyMap(), lit(dark, *three))
    }

    @Test
    fun `a row that is scrolled away and back does not begin again`() {
        names = (1..40).map { "s$it" } + "photos"
        lists {
            called.value = CalledFor(session = "s2", nth = 1); goOn(5_000)
            val dark = picture()
            onNode(hasScrollToIndexAction()).performScrollToIndex(39); goOn(300); onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            assertEquals(emptyList(), watch(1_000, dark, "s2").filter { it.isNotEmpty() })
        }
    }

    @Test
    fun `a row further down than one can see has its light when somebody gets there`() {
        page = "long"
        lists {
            val top = picture()
            fun to(at: Int) { runOnUiThread { scroll.dispatchRawDelta((at - scroll.value).toFloat()) }; goOn(100) }
            to(scroll.maxValue); val bottom = picture(); to(0)
            called.value = CalledFor(session = "s", project = "p30", nth = 1)
            assertEquals(emptyList(), watch(5_000, top, "Bed 1").filter { it.isNotEmpty() })
            to(scroll.maxValue); goOn(200); assertEquals(setOf("Bed 30"), lit(bottom, "Bed 29", "Bed 30").keys)
            goOn(5_000); to(0); to(scroll.maxValue); goOn(200); assertEquals(emptyMap(), lit(bottom, "Bed 29", "Bed 30"))
        }
    }

    @Test
    fun `a light that is scrolled nearly out of sight does not stand still there when its row is called for again`() {
        page = "long"
        lists {
            fun to(at: Int) { runOnUiThread { scroll.dispatchRawDelta((at - scroll.value).toFloat()) }; goOn(100) }
            val row = onNodeWithText("Bed 1").fetchSemanticsNode().boundsInRoot
            val edge = (row.top + row.height * 0.7f).toInt(); to(edge); val dark = picture(); to(0)
            called.value = CalledFor(session = "s", project = "p1", nth = 1); goOn(300); to(edge); assertTrue(lit(dark).isNotEmpty())
            called.value = CalledFor(session = "s", project = "p1", nth = 2); goOn(600)
            assertEquals(emptyList(), watch(1_000, dark).filter { it.isNotEmpty() })
            to(0); goOn(300); val lit = picture(); goOn(6_000); assertTrue(lit(lit).isNotEmpty(), "it has its light once it can be seen")
        }
    }

    @Test
    fun `it goes out when that is over, and on to the next one`() = lists {
        val dark = picture()
        called.value = CalledFor(session = "photos", nth = 1); goOn(300); assertEquals(setOf("photos"), lit(dark, *three).keys)
        called.value = CalledFor(session = "meadow", nth = 1); goOn(300); assertEquals(setOf("meadow"), lit(dark, *three).keys)
        called.value = null; goOn(300); assertEquals(emptyMap(), lit(dark, *three))
    }

    @Test
    fun `of a project it is the member's row, or where that is folded the project's`() {
        page = "projects"
        lists {
            val folded = picture()
            called.value = CalledFor(session = "plum-walls", project = "p1", nth = 1); goOn(300)
            assertEquals(setOf("Plums"), lit(folded, "Plums", "Pears").keys)
            called.value = null; unfolded = setOf("p1"); goOn(1_500)
            val open = picture()
            called.value = CalledFor(session = "plum-walls", project = "p1", nth = 2)
            assertEquals(setOf("plum-walls"), watch(1_000, open, "Plums", "Pears", "plum-walls", "plum-paths").flatMap { it.keys }.toSet())
        }
    }

    @Test
    fun `where the members of a project are still to come the light waits for the row of that one`() {
        page = "projects"; unfolded = setOf("p1")
        lists {
            goOn(1_000); val open = picture(); loaded = emptySet(); goOn(1_500)
            val before = picture()
            called.value = CalledFor(session = "plum-walls", project = "p1", nth = 1)
            assertEquals(emptyList(), watch(1_000, before, "Plums", "Pears").filter { it.isNotEmpty() })
            loaded = setOf("p1"); goOn(1_500); assertEquals(setOf("plum-walls"), lit(open, "Plums", "Pears", "plum-walls", "plum-paths").keys)
        }
    }

    @Test
    fun `a chat that asks has it as well`() {
        page = "chats"
        lists {
            val dark = picture()
            called.value = CalledFor(chat = "c2", nth = 1); goOn(300); assertEquals(setOf("Herbs"), lit(dark, "Seeds", "Herbs").keys)
        }
    }

    @Test
    fun `where nothing is to move it is lit for that time, and stands still`() {
        still.value = true
        lists {
            val dark = picture()
            called.value = CalledFor(session = "photos", nth = 1); goOn(200)
            val first = picture(); assertTrue(lit(dark, *three).getValue("photos") > 0.4f)
            assertEquals(emptyList(), watch(4_000, first, *three).filter { it.isNotEmpty() }); goOn(700); assertEquals(emptyMap(), lit(dark, *three))
        }
    }

    /** What lies round the lists there is more than round the ones above, and nobody looks at it picture by picture, which has it laid out anew. */
    @Test
    fun `in huginn's whole window as well`() = ServedWindow().run {
        sessions = three.map { ServedWindow.Row(it, state = "attention") }
        open {
            fun picture() = test.onRoot().captureToImage().toPixelMap()
            @Suppress("UNCHECKED_CAST")
            val inside = store.deskBuddy.walk.let { it.javaClass.getDeclaredField("_inside").apply { isAccessible = true }.get(it) } as MutableStateFlow<DeskInside?>
            val dark = picture(); val row = test.onAllNodes(hasText("photos") and hasClickAction()).onFirst().fetchSemanticsNode().boundsInRoot
            inside.value = DeskInside(DeskCall("sess:photos", "photos needs you", "Shall I?", asks = true, name = "photos", session = "photos"), emptyList(), 1)
            frames(12)
            val lit = picture(); val at = IntOffset(row.left.toInt() + 2, row.center.y.toInt())
            assertTrue(abs(dark[at.x, at.y].red - lit[at.x, at.y].red) > 0.05f, "$row ${dark[at.x, at.y]} ${lit[at.x, at.y]}")
        }
    }
}
