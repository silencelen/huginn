package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

/** The small meadow while Huginn sits up on a roof there: a phone's page of the buddy has all of it in the picture. One dp is one pixel here, and one of the meadow's is three. */
@OptIn(ExperimentalTestApi::class)
class BuddyHuginnMeadowTest {
    /** Each of its rows is in a colour of its own. Huginn's head is in the first ones, and the buddy stands in row 138. */
    private val letters = List(164) { (0x100 + it).toChar().toString() }
    private val meadow = BuddyMeadow(
        key = "m", night = true, wide = 260, tall = 164, turf = 115, stand = 110, feet = 138, ground = "#203040", ink = "#ffffff",
        palette = letters.withIndex().associate { (row, letter) -> letter to "#40%02x80".format(row) }, rows = letters.map { it.repeat(260) },
    )
    private val its = "#cc2200"
    private val view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii", stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64)))
    private var state by mutableStateOf(
        BuddyState(available = true, view = view, meadow = meadow, sheet = BuddySheet("s", 32, mapOf("r" to its), listOf(List(32) { "r".repeat(32) }), mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0))))),
    )
    private var half by mutableStateOf(Dp.Infinity)
    private val still = MutableStateFlow(false)

    /** What they see of it: from this row to that one, and so many rows of the buddy. */
    private data class Seen(val rows: IntRange, val buddy: Int)

    /** On a page whose picture has [half] of the screen, while the two tell each other about the day or not. */
    private fun ComposeUiTest.seen(half: Dp, talks: Boolean, pixel: Int = 3): Seen {
        this@BuddyHuginnMeadowTest.half = half
        state = state.copy(view = view.copy(busy = BuddyBusy("talks", right = true).takeIf { talks }))
        repeat(2) { mainClock.advanceTimeByFrame() }
        val all = onRoot().captureToImage().toPixelMap()
        fun ink(hex: String) = Color(argbOf(hex))
        val rowOf = letters.withIndex().associate { (row, letter) -> ink(meadow.palette.getValue(letter)) to row }
        // Down its left edge nothing stands before it.
        val rows = (0 until all.height).mapNotNull { rowOf[all[1, it]] }
        assertEquals((rows.first()..rows.last()).flatMap { row -> List(pixel) { row } }, rows, "row by row")
        val middle = onNodeWithTag("$BUDDY_PAGE_TAG.it").getUnclippedBoundsInRoot().let { (it.left + it.right).value / 2 }.toInt()
        return Seen(rows.first()..rows.last(), (0 until all.height).count { all[middle, it] == ink(its) } / pixel)
    }

    @Test
    fun `all of Huginn is in it where there is room for that and the grass is left out first`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                Box { Box(Modifier.size(360.dp, 760.dp)) { BuddyPage(state, 1_800_000_000_000L, minutesLeftToday = 300, still, BuddyVerbs({}, {}, {}, {}, {}, {}), onPet = {}, onActed = {}, here = emptyList(), onNotNow = {}, tallest = half) } }
            }
        }
        // A screen of 800 dp: half of it is not enough for all of that, and a little more is.
        assertEquals(Seen(17..149, 32), seen(400.dp, talks = false))
        assertEquals(Seen(0..149, 32), seen(400.dp, talks = true))
        // One of 640 dp: it is never more than six tenths of that, and the buddy stands on the last row there is.
        assertEquals(Seen(44..149, 32), seen(320.dp, talks = false))
        assertEquals(Seen(11..138, 32), seen(320.dp, talks = true))
        // Where there is room for more than that anyhow nothing is another way, nor where there is none for both of them, nor where a picture may be as high as it likes.
        for (high in listOf(180.dp, Dp.Infinity)) assertEquals(seen(high, talks = false), seen(high, talks = true), "$high")
        assertEquals(Seen(0..159, 32), seen(480.dp, talks = true))
        // On any other evening it is seen from nearer there instead.
        assertEquals(Seen(30..149, 32), seen(480.dp, talks = false, pixel = 4))
        assertEquals(Seen(0..149, 32), seen(Dp.Infinity, talks = true))
    }
}
