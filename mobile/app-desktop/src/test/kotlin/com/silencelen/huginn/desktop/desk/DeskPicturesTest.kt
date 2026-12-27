package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskOut
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.pixels
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Its pictures on the glass, and which of them is shown when. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskPicturesTest {
    private val real = Json { ignoreUnknownKeys = true }.decodeFromString(BuddySheet.serializer(), javaClass.getResource("/buddy/idle.json")!!.readText())

    @Test
    fun `a pixel of its picture is two of the desktop's units, in whole pixels of the glass`() {
        for ((scale, pixel) in listOf(1f to 2, 1.25f to 2, 1.5f to 3, 1.75f to 3, 2f to 4, 3f to 6)) assertEquals(pixel, DeskPictures(real, scale).pixel, "$scale")
    }

    @Test
    fun `its image is its picture, each pixel as large as the others, and the other way round when it turns`() {
        val p = DeskPictures(real, 1.5f)
        val art = real.pixels(3)
        val (image, turned) = p.image(3, false) to p.image(3, true)
        assertEquals(96, image.width)
        for (y in 0 until 96) for (x in 0 until 96) {
            assertEquals(art[y / 3 * 32 + x / 3], image.getRGB(x, y))
            assertEquals(art[y / 3 * 32 + 31 - x / 3], turned.getRGB(x, y))
        }
        assertTrue(p.image(3, false) === image, "made once")
    }

    @Test
    fun `what of it can be pressed is what is drawn of it, and nothing twice`() {
        val p = DeskPictures(real, 1f)
        for (frame in real.frames.indices) for (mirrored in listOf(false, true)) {
            val art = real.pixels(frame)
            val times = IntArray(32 * 32)
            for (r in p.body(frame, mirrored)) for (y in r.y until r.y + r.height) for (x in r.x until r.x + r.width) times[y * 32 + x]++
            for (i in times.indices) assertEquals(if (art[if (mirrored) i / 32 * 32 + 31 - i % 32 else i] == 0) 0 else 1, times[i], "$frame at ${i % 32}, ${i / 32}")
        }
        assertTrue(p.body(0, false).size < 120, "${p.body(0, false).size} rectangles")
    }

    @Test
    fun `it knows which colour most of it has`() {
        assertEquals(0xFF96BD8D.toInt(), DeskPictures(real, 1f).most)
        assertEquals(0, DeskPictures(real.copy(clips = emptyMap()), 1f).most)
    }

    private val screen = DeskScreen("a", DeskBox(0f, 0f, 100f, 100f))
    private val sheet = BuddySheet(
        key = "k", size = 4, palette = mapOf("b" to "#445566"), frames = List(4) { listOf("....", ".bb.", ".bb.", "....") },
        clips = mapOf(
            BuddyClips.NOW to listOf(listOf(0.0, 500.0), listOf(1.0, 300.0)), BuddyClips.WALK to listOf(listOf(2.0, 100.0), listOf(3.0, 100.0)),
            BuddyClips.PETTED to listOf(listOf(3.0, 200.0, 0.0, -2.0), listOf(0.0, 200.0)),
        ),
    )

    @Test
    fun `there is room round it for the steps that take it out of its picture`() {
        assertEquals(2, DeskPictures(sheet, 1f).margin)
        assertEquals(0, DeskPictures(sheet.copy(clips = sheet.clips - BuddyClips.PETTED), 1f).margin)
    }

    /** One that is out and stands, and the player that shows it. */
    private inner class Plays {
        val out = MutableStateFlow<DeskOut?>(DeskOut(BuddySpot(5f, 5f), BuddyClips.NOW, screen = screen))
        val state = MutableStateFlow(BuddyState(available = true, sheet = sheet, view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown"))))
        val still = MutableStateFlow(false)
        val shown = MutableStateFlow<Pair<DeskPictures, BuddyStep>?>(null)
        val acted = mutableListOf<Long>()
        val step get() = shown.value!!.second
        val player = DeskPlayer(out, state, still, 1f) { id -> acted += id; state.value = state.value.copy(act = null) }
    }

    private fun plays(test: suspend TestScope.(Plays) -> Unit) = runTest {
        val p = Plays()
        val going = launch { p.player.follow(p.shown) }
        runCurrent()
        test(p)
        going.cancel()
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test
    fun `it plays what it is at, over and over, and walks when it walks`() = plays { p ->
        assertEquals(0, p.step.frame)
        pass(500)
        assertEquals(1, p.step.frame)
        pass(300)
        assertEquals(0, p.step.frame)
        p.out.value = p.out.value!!.copy(clip = BuddyClips.WALK)
        pass(1)
        assertEquals(2, p.step.frame)
        pass(100)
        assertEquals(3, p.step.frame)
        // Its place changes with every step it takes. That begins nothing anew.
        p.out.value = p.out.value!!.copy(at = BuddySpot(7f, 5f))
        pass(50)
        assertEquals(3, p.step.frame)
        pass(50)
        assertEquals(2, p.step.frame)
        p.out.value = p.out.value!!.copy(runs = true)
        pass(60)
        assertEquals(3, p.step.frame, "its legs go twice as fast")
    }

    @Test
    fun `its answer to a touch comes first, once, and is said to be over`() = plays { p ->
        p.state.value = p.state.value.copy(act = BuddyAct(7, BuddyClips.PETTED, sheet))
        pass(1)
        assertEquals(BuddyStep(3, 200, 0, -2), p.step)
        pass(200)
        assertEquals(0, p.step.frame)
        assertEquals(emptyList(), p.acted)
        pass(200)
        assertEquals(listOf(7L), p.acted)
        assertEquals(0, p.step.frame, "and it goes on with what it was at")
        pass(500)
        assertEquals(1, p.step.frame)
    }

    @Test
    fun `where nothing moves it stands, and an answer to a touch is over at once`() = plays { p ->
        pass(500)
        p.still.value = true
        pass(1)
        assertEquals(0, p.step.frame)
        pass(5_000)
        assertEquals(0, p.step.frame)
        p.state.value = p.state.value.copy(act = BuddyAct(8, BuddyClips.PETTED, sheet))
        pass(1)
        assertEquals(listOf(8L), p.acted)
    }

    @Test
    fun `what the sheet does not have it does not show, and nobody waits for that`() = plays { p ->
        p.state.value = p.state.value.copy(act = BuddyAct(9, BuddyClips.POKED, sheet))
        pass(1)
        assertEquals(listOf(9L), p.acted)
        assertEquals(0, p.step.frame)
    }
}
