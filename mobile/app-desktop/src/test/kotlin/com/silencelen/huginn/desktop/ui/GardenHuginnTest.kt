package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenLamp
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenSaid
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenSounds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Huginn, who looks into the garden on some evenings: who sees it come and who finds it there, what it and the buddy tell each other, and how it leaves. */
@OptIn(ExperimentalTestApi::class)
class GardenHuginnTest : GardenRig() {
    private val told get() = asked.count { it == "/v1/garden/huginn" }
    /** The column of the garden in the middle of what they see. */
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX
    private fun ComposeUiTest.sits() = there("huginn.sits") && there("huginn.lamp")
    private fun ComposeUiTest.flies() = there("huginn.flies") || there("huginn.far")
    private fun ComposeUiTest.says(who: String, what: String) = there("said.$who.$what")
    private fun ComposeUiTest.someSay() = listOf("rain", "book", "mill").any { says("huginn", it) || says("buddy", it) }

    private fun evening(comes: Boolean) {
        night = true
        huginn = if (comes) comesBy else comesBy.copy(now = false)
        if (!comes) atHome = tells
    }

    /** A tune is new, and the hall it belongs into is so far from the roof Huginn sits on that nothing of that is seen from there. */
    private fun farOff() {
        far = true
        roams = listOf(0, 600)
        houses = listOf("library", "music-hall")
        hallAt = 300
        news = mapOf("t1" to false)
    }
    private fun ComposeUiTest.isWithIt() = abs(column("it") - 178) < 1.5f

    /** The garden has heard of that, and not a frame has gone by since. */
    private fun hears(what: String, done: (GardenState) -> Boolean) {
        val reads = keeper.state.value.reads
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.let { it.reads <= reads || !done(it) }) { check(System.nanoTime() < end) { "nobody has heard of $what" }; Thread.sleep(3) }
    }
    private fun leaves() { huginn = null; atHome = null; hears("that") { it.garden!!.huginn == null } }

    /** What of the garden is all in this colour, from the first column and row to the last. Null: nothing that they see. */
    private fun ComposeUiTest.where(colour: String): Pair<IntRange, IntRange>? {
        val ink = Color(0xFF000000 or colour.drop(1).toLong(16))
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        var (x0, x1) = Int.MAX_VALUE to -1
        var (y0, y1) = Int.MAX_VALUE to -1
        for (y in 0 until all.height) for (x in 0 until all.width) if (all[x, y] == ink) { x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y) }
        if (x1 < 0) return null
        val zero = spot(0, 0)
        fun column(x: Int) = ((x - zero.x + 1) / PX).toInt()
        fun row(y: Int) = ((y - zero.y + 1) / PX).toInt()
        return (column(x0)..column(x1)) to (row(y0)..row(y1))
    }

    // ------------------------------------------------------------ it comes

    @Test
    fun `whoever comes in sees it come and sit down and the server hears of that once`() = runComposeUiTest {
        evening(comes = true)
        show()
        val from = looksAt()
        // Both of them have room in that, the one on the roof and the other before the house.
        assertTrue(from - 60 < 178 - 16 && from + 60 > 226 + 12, "they look at $from")
        assertEquals(178f, column("it"), 1.5f)
        val seen = ArrayList<String>()
        watch(20_000, "it sits there", look = {
            val now = if (there("huginn.flies")) "near" else if (there("huginn.far")) "far off" else "nowhere"
            if (seen.lastOrNull() != now) seen += now
            assertEquals(from, looksAt(), "nobody is taken anywhere")
        }) { there("huginn.sits") }
        assertEquals(listOf("near", "nowhere", "far off", "nowhere", "near", "nowhere"), seen)
        assertTrue(there("huginn.lamp") && !flies())
        until("the server is told") { told == 1 }
        assertEquals((214..237) to (67..90), where(SITS) ?: where(SAYS) ?: where(LISTENS))
        assertEquals((204..212) to (82..90), where(LAMP))
        pass(8_000)
        assertTrue(sits() && !flies())
        assertEquals(1, told)
    }

    @Test
    fun `whoever finds it there sees no way of it`() = runComposeUiTest {
        evening(comes = false)
        show()
        assertTrue(sits() && inView("huginn.sits") && inView("it"))
        repeat(40) { pass(100); assertTrue(sits() && !flies()) }
        assertEquals(226f, column("huginn.sits"), 1f)
        assertEquals(178f, column("it"), 1.5f)
        assertEquals(0, told)
    }

    @Test
    fun `it is seen from the first frame to the last with nothing between that jumps`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(9_000, "it is on its way in") { there("huginn.far") }
        watch(9_000, "it is on its way in") { there("huginn.flies") }
        var last: Pair<IntRange, IntRange>? = null
        var missing = 0
        watch(9_000, "it sits there", look = {
            val now = where(FLIES) ?: where(LANDS) ?: where(SITS)
            last?.let { was -> if (now == null) missing++ else assertTrue(abs(now.first.last - was.first.last) <= 14 && abs(now.second.first - was.second.first) <= 6, "from $was to $now") }
            if (now != null) last = now
        }) { there("huginn.sits") }
        assertEquals(0, missing, "it is there in every one of them")
        assertEquals((214..237) to (67..90), last)
        // And while the server hears of it and all of that is read again it is there as well.
        repeat(30) { mainClock.advanceTimeByFrame(); Thread.sleep(4); assertTrue(sits(), "$it") }
    }

    @Test
    fun `where nothing moves it is there and the server hears of that`() = runComposeUiTest {
        evening(comes = true)
        show(moves = false)
        until("the server is told") { told == 1 }
        assertTrue(sits())
        repeat(20) { pass(200); assertFalse(flies() || someSay()) }
        assertEquals(1, told)
    }

    @Test
    fun `whoever goes while it is on its way has seen it come`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(3_000, "it is on its way") { flies() }
        open = false
        settle()
        until("the server is told") { told == 1 }
        open = true
        until("the garden") { there("it") }
        assertTrue(sits() && !flies())
        pass(3_000)
        assertEquals(1, told)
        assertFalse(flies())
    }

    @Test
    fun `where nobody looks for a while it has come`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(3_000, "it is on its way") { flies() }
        playing.value = false
        until("the server is told") { told == 1 }
        assertTrue(sits() && !flies())
        playing.value = true
        pass(3_000)
        assertTrue(sits() && !flies())
        assertEquals(1, told)
    }

    @Test
    fun `it comes all the same while they read of something and when they pull the garden along`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(9_000, "it is far off") { there("huginn.far") }
        runOnUiThread { visit.show(GardenCard.Home) }
        pull(12)
        settle()
        val at = looksAt()
        watch(20_000, "it sits there") { there("huginn.sits") }
        assertEquals(at, looksAt(), "they stay where they have gone")
        assertEquals(226f, column("huginn.sits"), 1f)
        assertEquals(GardenCard.Home, visit.card)
        until("the server is told") { told == 1 }
    }

    @Test
    fun `whoever goes into a house meanwhile finds it there as they come out`() = runComposeUiTest {
        evening(comes = true)
        works = 4
        show()
        watch(3_000, "it is on its way") { flies() }
        runOnUiThread { visit.goInto("library") }
        until("the library") { there("room") }
        until("the server is told") { told == 1 }
        runOnUiThread { visit.back() }
        until("the garden") { there("it") }
        assertTrue(sits() && !flies())
    }

    @Test
    fun `on a phone that is turned it is where it was going`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(3_000, "it is on its way") { flies() }
        turns(DpSize(TALL.dp, WIDE.dp))
        assertTrue(sits() && !flies())
        until("the server is told") { told == 1 }
        pass(2_000)
        assertFalse(flies())
    }

    @Test
    fun `in a window of another size it goes on`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(9_000, "it is far off") { there("huginn.far") }
        size = DpSize(WIDE.dp + 60.dp, TALL.dp)
        pass(100)
        assertFalse(there("huginn.sits"))
        watch(20_000, "it sits there") { there("huginn.sits") }
        until("the server is told") { told == 1 }
    }

    @Test
    fun `it comes in a window without room for the two of them as well`() = runComposeUiTest {
        size = DpSize(210.dp, TALL.dp)
        evening(comes = true)
        show()
        watch(3_000, "it is on its way") { flies() }
        watch(20_000, "it sits there") { there("huginn.sits") }
        until("the server is told") { told == 1 }
        // They go along with the buddy to where it stands, and are at the middle between the two after that.
        pass(4_000)
        assertTrue(inView("huginn.sits") && inView("it"), "they look at ${looksAt()}")
    }

    @Test
    fun `whoever is there already is taken to it once and only then it comes`() = runComposeUiTest {
        night = true
        show()
        press(Key.MoveHome)
        pass(1_500)
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        settle()
        huginn = comesBy
        hears("it") { it.garden!!.huginn != null }
        repeat(30) { pass(100); assertFalse(flies() || sits()) }
        tap("card.close")
        watch(6_000, "it comes") { flies() }
        val from = looksAt()
        assertTrue(from - 60 < 178 - 16 && from + 60 > 226 + 12, "they look at $from")
        watch(20_000, "it sits there", look = { assertEquals(from, looksAt()) }) { there("huginn.sits") }
        until("the server is told") { told == 1 }
    }

    @Test
    fun `whoever sees only a part of that is taken to where all of it is in view`() = runComposeUiTest {
        night = true
        show()
        assertTrue(looksAt() + 60 < 226, "it would sit out of view at ${looksAt()}")
        huginn = comesBy
        hears("it") { it.garden!!.huginn != null }
        watch(6_000, "it comes") { flies() }
        assertTrue(looksAt() + 60 > 226 + 11 && looksAt() - 60 < 178 - 18, "they look at ${looksAt()}")
        watch(20_000, "it sits there") { there("huginn.sits") }
        assertTrue(inView("huginn.sits") && inView("it"))
    }

    @Test
    fun `what was there on another evening does not leave before their eyes`() = runComposeUiTest {
        evening(comes = false)
        show()
        assertTrue(sits())
        open = false
        settle()
        passed += 3 * 3_600_000
        huginn = null
        atHome = null
        open = true
        until("the garden as it is") { keeper.state.value.garden!!.huginn == null && there("it") }
        repeat(30) { pass(50); assertFalse(flies() || there("huginn.sits") || there("huginn.lamp")) }
    }

    @Test
    fun `nor does it when the garden says that it is gone just as they come in`() = runComposeUiTest {
        evening(comes = false)
        show()
        assertTrue(sits())
        open = false
        settle()
        passed += 3 * 3_600_000
        huginn = null
        atHome = null
        // What they see first is from before. As it is asked how old that is, there is something newer already.
        val came = CountDownLatch(1)
        asksTime = {
            if (!SwingUtilities.isEventDispatchThread()) came.await(10, TimeUnit.SECONDS)
            else if (came.count > 0) {
                assertNotNull(keeper.state.value.garden!!.huginn)
                came.countDown()
                val end = System.nanoTime() + 10_000_000_000
                while (keeper.state.value.garden!!.huginn != null) { check(System.nanoTime() < end) { "it has not said so" }; Thread.sleep(1) }
            }
        }
        open = true
        until("the garden as it is") { came.count == 0L && there("it") }
        repeat(30) { pass(50); assertFalse(flies() || there("huginn.sits") || there("huginn.lamp")) }
    }

    @Test
    fun `nor does it come before the garden has said that it does this evening`() = runComposeUiTest {
        evening(comes = true)
        open = false
        show()
        down = true
        passed += 3 * 3_600_000
        open = true
        until("the garden") { there("it") }
        repeat(30) { pass(100); assertFalse(flies() || sits()) }
        down = false
        keeper.look()
        watch(9_000, "it comes", look = { Thread.sleep(1) }) { flies() }
    }

    /** They look away, with the garden still there, and then again as all of this [has] become another way. The first moment they see it as it was. */
    private fun ComposeUiTest.looksAgain(has: () -> Unit) {
        playing.value = false
        pass(300)
        has()
        playing.value = true
        pass(200)
    }

    @Test
    fun `whoever looks again in the morning does not see it leave by day`() = runComposeUiTest {
        evening(comes = false)
        show()
        looksAgain { night = false }
        assertTrue(sits())
        leaves()
        repeat(60) { pass(50); assertFalse(flies() || there("huginn.sits") || there("huginn.lamp"), "$it") }
        assertFalse(keeper.state.value.land!!.night)
    }

    @Test
    fun `nor does whoever looks again hours after it has left`() = runComposeUiTest {
        evening(comes = false)
        show()
        looksAgain { passed += 3 * 3_600_000 }
        assertTrue(sits())
        leaves()
        repeat(60) { pass(50); assertFalse(flies() || there("huginn.sits") || there("huginn.lamp"), "$it") }
    }

    @Test
    fun `nor where that is said by the time they look again`() = runComposeUiTest {
        evening(comes = false)
        show()
        assertTrue(sits())
        looksAgain { passed += 3 * 3_600_000; leaves() }
        repeat(60) { pass(50); assertFalse(flies() || there("huginn.sits") || there("huginn.lamp"), "$it") }
    }

    @Test
    fun `and what was said hours before they look again has nobody come`() = runComposeUiTest {
        night = true
        show()
        looksAgain { huginn = comesBy; hears("it") { it.garden!!.huginn != null }; down = true; passed += 3 * 3_600_000 }
        repeat(30) { pass(100); assertFalse(flies() || sits()) }
        down = false
        keeper.look()
        watch(9_000, "it comes", look = { Thread.sleep(1) }) { flies() }
    }

    @Test
    fun `it does not come before it is dark in the picture as well`() = runComposeUiTest {
        huginn = comesBy
        show()
        repeat(30) { pass(100); assertFalse(flies() || sits()) }
        assertEquals(0, told)
        night = true
        hears("the night") { it.land?.night == true }
        watch(6_000, "it comes") { flies() }
    }

    @Test
    fun `what waits to be carried waits until it sits there and they have told each other all of it`() = runComposeUiTest {
        evening(comes = true)
        news = mapOf("w9" to false)
        show()
        until("what it is to carry") { keeper.state.value.errand() != null }
        watch(20_000, "it sits there", look = { assertFalse(there("held"), "it goes nowhere meanwhile") }) { there("huginn.sits") }
        assertTrue(inView("huginn.sits") && inView("it"))
        until("the server is told") { told == 1 }
        watch(20_000, "the last of what they say", look = { assertFalse(there("held")) }) { says("buddy", "book") }
        watch(8_000, "it sets off with that") { there("held") }
        watch(20_000, "it is in there") { !there("held") }
        until("the server is told of that") { "/v1/garden/works/w9/carried" in asked }
        watch(20_000, "it is with Huginn again") { someSay() }
        assertTrue(sits())
    }

    @Test
    fun `what it is on its way with it puts down first`() = runComposeUiTest {
        night = true
        news = mapOf("w9" to false)
        show()
        watch(10_000, "it sets off with that") { there("held") }
        huginn = comesBy
        hears("it") { it.garden!!.huginn != null }
        assertTrue(there("held"))
        watch(20_000, "it is in there", look = { assertFalse(there("held") && (flies() || sits())) }) { !there("held") }
        until("the server is told of that") { "/v1/garden/works/w9/carried" in asked }
        watch(10_000, "it comes") { flies() }
        watch(20_000, "it sits there") { there("huginn.sits") }
        assertTrue(inView("huginn.sits"))
    }

    @Test
    fun `far from there it puts that down first as well and then they are taken to where it comes`() = runComposeUiTest {
        farOff()
        night = true
        show()
        watch(10_000, "it sets off with that") { there("held") }
        watch(15_000, "that roof is out of view") { !inView("library") && !inView("silo") }
        huginn = comesBy
        hears("it") { it.garden!!.huginn != null }
        assertTrue(there("held"))
        watch(40_000, "it comes", look = { assertFalse(there("held") && flies()); assertEquals(0, told) }) { flies() || sits() }
        val from = looksAt()
        assertTrue(from - 60 < 178 - 16 && from + 60 > 226 + 12, "they look at $from")
        watch(20_000, "it sits there", look = { assertEquals(from, looksAt()) }) { there("huginn.sits") }
        assertTrue(whole("huginn.sits") && inView("it"))
        until("the server is told") { told == 1 }
    }

    @Test
    fun `whoever goes somewhere else as they are taken there sees it come once they look at that`() = runComposeUiTest {
        farOff()
        news = emptyMap()
        night = true
        show()
        repeat(4) { press(Key.DirectionRight) }
        pass(1_500)
        val was = looksAt()
        assertTrue(was - 60 > 237, "they look at $was")
        huginn = comesBy
        hears("it") { it.garden!!.huginn != null }
        watch(3_000, "they are taken there") { looksAt() < was - 6 }
        pull(4)
        settle()
        val here = looksAt()
        assertTrue(here - 60 > 226, "they look at $here")
        repeat(50) { pass(200); assertFalse(flies() || sits(), "nobody looks at that"); assertEquals(here, looksAt(), "they stay where they have gone") }
        // What is new does not wait for that meanwhile.
        news = mapOf("t1" to false)
        keeper.look()
        watch(40_000, "it is in its house", look = { assertFalse(flies() || sits()) }) { "/v1/garden/works/t1/carried" in asked }
        assertEquals(0, told)
        while (looksAt() > 225) press(Key.DirectionLeft)
        watch(8_000, "it comes", look = { assertFalse(there("held")) }) { flies() }
        watch(20_000, "it sits there") { there("huginn.sits") }
        until("the server is told") { told == 1 }
    }

    @Test
    fun `whoever goes along with what is carried far away is taken back with the buddy to the two of them`() = runComposeUiTest {
        farOff()
        evening(comes = true)
        show()
        until("what it is to carry") { keeper.state.value.errand() != null }
        watch(20_000, "it sits there") { there("huginn.sits") }
        until("the server is told") { told == 1 }
        watch(30_000, "it sets off with that") { there("held") }
        watch(15_000, "it is in there") { !there("held") }
        assertFalse(inView("library") || inView("huginn.sits"), "they have gone along, and look at ${looksAt()}")
        until("the server is told of that") { "/v1/garden/works/t1/carried" in asked }
        watch(40_000, "it is with Huginn again", look = { assertTrue(inView("it"), "it is at ${column("it")}, and they look at ${looksAt()}") }) { isWithIt() }
        pass(1_000)
        assertTrue(whole("huginn.sits") && whole("it"), "they look at ${looksAt()}")
        watch(20_000, "they tell each other about the day again") { someSay() }
    }

    @Test
    fun `whoever has gone on by themselves meanwhile stays where they are`() = runComposeUiTest {
        farOff()
        evening(comes = false)
        show()
        watch(10_000, "it sets off with that") { there("held") }
        watch(15_000, "the two are out of view") { !inView("huginn.sits") && !inView("library") }
        pull(20)
        settle()
        val here = looksAt()
        watch(60_000, "it is with Huginn again", look = { assertEquals(here, looksAt()) }) { "/v1/garden/works/t1/carried" in asked && isWithIt() }
        pass(2_000)
        assertEquals(here, looksAt())
    }

    @Test
    fun `what there is to be seen once comes before that and after it they are with the two again`() = runComposeUiTest {
        farOff()
        evening(comes = false)
        late = false
        show()
        watch(10_000, "it sets off with that") { there("held") }
        party = "grown"
        hears("that") { it.garden!!.party?.now == true }
        assertTrue(there("held"))
        watch(20_000, "it is in there") { !there("held") }
        watch(20_000, "they come down") { there("guest2") }
        watch(30_000, "it has grown") { "/v1/garden/party/grown/seen" in asked }
        watch(60_000, "it is with Huginn again") { !there("guest1") && !there("guest2") && isWithIt() }
        pass(1_000)
        assertTrue(whole("huginn.sits") && whole("it"), "they look at ${looksAt()}")
    }

    /** They turn their phone once it is [so] far. There is something new, and that waits until the two have told each other all of it all the same. */
    private fun turned(what: String, so: ComposeUiTest.() -> Boolean) = runComposeUiTest {
        evening(comes = true)
        news = mapOf("w9" to false)
        show()
        until("what it is to carry") { keeper.state.value.errand() != null }
        watch(20_000, what) { so() }
        turns(DpSize(TALL.dp, WIDE.dp))
        assertTrue(sits() && !flies())
        until("the server is told") { told == 1 }
        watch(20_000, "the last of what they say", look = { assertFalse(there("held")) }) { says("buddy", "book") }
        watch(8_000, "it sets off with that") { there("held") }
    }
    @Test fun `on a phone that is turned as it sits there what is new waits on`() = turned("it sits there") { there("huginn.sits") }
    @Test fun `and so it does on one that is turned while it is on its way`() = turned("it comes") { flies() }

    @Test
    fun `where the two do not come to talk it carries what is new all the same`() = runComposeUiTest {
        evening(comes = true)
        news = mapOf("w9" to false)
        show()
        until("what it is to carry") { keeper.state.value.errand() != null }
        watch(20_000, "it sits there") { there("huginn.sits") }
        until("the server is told") { told == 1 }
        // Something weighs on it, and it does not listen to anybody.
        atHome = null
        hears("that") { it.garden!!.busy == null }
        repeat(100) { pass(200); assertFalse(there("held") || someSay()) }
        watch(15_000, "it sets off with that") { there("held") }
    }

    @Test
    fun `before an empty desk it does not come`() = runComposeUiTest {
        attended = false
        evening(comes = true)
        show()
        repeat(100) { pass(200); assertFalse(flies() || sits()) }
        assertEquals(0, told)
        attended = true
        watch(6_000, "it comes") { flies() }
        watch(20_000, "it sits there") { there("huginn.sits") }
        assertTrue(inView("huginn.sits") && inView("it"))
        until("the server is told") { told == 1 }
    }

    @Test
    fun `where nothing moves it sits there before an empty desk and the server hears of that once somebody is back`() = runComposeUiTest {
        attended = false
        evening(comes = true)
        show(moves = false)
        repeat(20) { pass(100); assertTrue(sits() && !flies()) }
        assertEquals(0, told)
        attended = true
        until("the server is told") { told == 1 }
        assertTrue(sits())
    }

    @Test
    fun `whoever comes back to the card of a day reads that first`() = runComposeUiTest {
        evening(comes = true)
        days = listOf(GardenDay("2025-12-23", "calm", turns = 2.0))
        visit.show(GardenCard.Day("2025-12-23"))
        show()
        repeat(60) { pass(100); assertFalse(flies() || sits()) }
        assertEquals<GardenCard?>(GardenCard.Day("2025-12-23"), visit.card)
        tap("card.close")
        watch(6_000, "it comes") { flies() }
        val from = looksAt()
        assertTrue(from - 60 < 178 - 16 && from + 60 > 226 + 12, "they look at $from")
        watch(20_000, "it sits there") { there("huginn.sits") }
        until("the server is told") { told == 1 }
    }

    @Test
    fun `in a low window all of it is in view with what it says until it has gone`() = runComposeUiTest {
        // With few old ones in their tree there is less of the sky that has to be seen. At two pixels each, the columns of this garden
        // fill a window of this width still.
        sees = listOf(95, 170)
        size = DpSize(590.dp, 300.dp)
        evening(comes = false)
        show()
        assertEquals(2f, pixel())
        assertTrue(whole("huginn.sits") && whole("it"))
        watch(10_000, "it says something") { says("huginn", "rain") }
        pass(400)
        assertTrue(whole("said.huginn.rain") && whole("huginn.sits") && whole("it"))
        val near = pixel()
        leaves()
        watch(7_000, "it leaves", look = { assertEquals(near, pixel(), "the view is what it was as it sat there") }) { flies() }
        watch(20_000, "it is gone") { !flies() }
        pass(100)
        assertEquals(3f, pixel(), "all of it is as large as on any evening")
    }

    @Test
    fun `an idea they read of already stays where it is`() = runComposeUiTest {
        night = true
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        show()
        watch(6_000, "its idea") { visit.card == GardenCard.Idea(7) }
        huginn = comesBy
        hears("it") { it.garden!!.huginn != null }
        repeat(30) { pass(100); assertEquals<GardenCard?>(GardenCard.Idea(7), visit.card) }
        tap("card.close")
        watch(20_000, "it sits there") { there("huginn.sits") }
    }

    @Test
    fun `an idea waits until it is there`() = runComposeUiTest {
        evening(comes = true)
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        show()
        watch(20_000, "it sits there", look = { if (!there("huginn.sits")) assertNull(visit.card) }) { there("huginn.sits") }
        watch(6_000, "its idea") { visit.card == GardenCard.Idea(7) }
    }

    @Test
    fun `far off it is behind what stands there`() = runComposeUiTest {
        evening(comes = true)
        // From there on something high stands before the sky.
        ends = List(300) { if (it < 200) 140 else 60 }
        show()
        watch(9_000, "it is far off") { there("huginn.far") }
        val seen = ArrayList<IntRange?>()
        watch(9_000, "it is nowhere", look = { where(FAR)?.let { seen += it.first; assertTrue(it.first.last < 200, "$it") } }) { !there("huginn.far") }
        assertTrue(seen.size > 20 && seen.any { it!!.last == 199 && it.first > 191 }, "it goes behind that column by column: $seen")
        assertTrue(seen.zipWithNext().all { (a, b) -> b!!.last >= a!!.last }, "from the left to the right")
    }

    // ------------------------------------------------------------ it sits there

    @Test
    fun `it is before a flag that waves on that roof`() = runComposeUiTest {
        evening(comes = false)
        news = mapOf("w9" to true)
        works = 10
        show()
        until("the flag") { where(FLAG) != null }
        // The flag is in columns 218 to 235 there, and in rows 75 to 82.
        for (x in 219..234 step 5) assertTrue(colour(spot(x, 78)) in listOf(SITS, SAYS, LISTENS).map { Color(0xFF000000 or it.drop(1).toLong(16)) }, "column $x of its face")
        assertEquals((214..237) to (67..90), where(SITS) ?: where(SAYS) ?: where(LISTENS))
        assertEquals((204..212) to (82..90), where(LAMP))
    }

    @Test
    fun `it leaves with its lantern and nobody is taken along`() = runComposeUiTest {
        evening(comes = false)
        show()
        pass(500)
        val from = looksAt()
        leaves()
        var (gaps, lamps) = 0 to 0
        val ways = ArrayList<Pair<IntRange, IntRange>>()
        watch(7_000, "it is gone", look = {
            assertEquals(from, looksAt())
            if (there("huginn.lamp")) { lamps++; assertTrue(ways.isEmpty(), "it does not set that down again") }
            if (!there("huginn.sits") && !there("huginn.flies")) gaps++
            where(FLIES)?.let { ways += it }
        }) { !there("huginn.sits") && !flies() && !there("huginn.lamp") }
        assertTrue(gaps <= 1, "it is there until it is out of sight")
        assertTrue(lamps in 30..60, "its lantern stands there until it has that: $lamps")
        assertTrue(ways.size > 30 && ways.first().first.last > 205 && ways.last().first.last < from - 25, "to the left: $ways")
        assertTrue(ways.zipWithNext().all { (a, b) -> b.first.last <= a.first.last && b.second.last <= a.second.last }, "and up all the way: $ways")
        assertTrue(ways.last().run { first.count() < 12 || second.count() < 12 }, "it goes over the edge of what they see: ${ways.last()}")
        pass(3_000)
        assertFalse(sits() || flies())
        assertEquals(0, told)
    }

    @Test
    fun `where nothing moves it is not there any more`() = runComposeUiTest { goneAtOnce(moves = false) {} }

    @Test
    fun `nor where nobody looks`() = runComposeUiTest { goneAtOnce(moves = true) { playing.value = false } }

    private fun ComposeUiTest.goneAtOnce(moves: Boolean, first: () -> Unit) {
        evening(comes = false)
        show(moves)
        assertTrue(sits())
        first()
        pass(50)
        leaves()
        pass(50)
        repeat(10) { pass(50); assertFalse(there("huginn.sits") || flies() || there("huginn.lamp")) }
    }

    @Test
    fun `it leaves as a storm comes and is there again after that`() = runComposeUiTest {
        evening(comes = false)
        show()
        weather = GardenPicture.STORM
        leaves()
        watch(7_000, "it is gone") { !there("huginn.sits") && !flies() }
        weather = null
        evening(comes = false)
        hears("it") { it.garden!!.huginn != null }
        pass(50)
        repeat(20) { pass(100); assertTrue(sits() && !flies()) }
        assertEquals(0, told)
    }

    @Test
    fun `it turns round where it is wanted again before it is out of sight`() = runComposeUiTest {
        evening(comes = false)
        show()
        leaves()
        watch(3_000, "it is on its way") { flies() }
        evening(comes = false)
        hears("it") { it.garden!!.huginn != null }
        pass(50)
        repeat(20) { pass(100); assertTrue(sits() && !flies()) }
    }

    @Test
    fun `one that has to go before it is there comes first and then it goes`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(9_000, "it is far off") { there("huginn.far") }
        leaves()
        watch(20_000, "it sets its lantern down") { there("huginn.lamp") }
        watch(9_000, "it is gone") { !there("huginn.sits") && !flies() && !there("huginn.lamp") }
        pass(1_000)
        assertFalse(sits() || flies())
    }

    private val further = comesBy.copy(at = listOf(152, 100), lamp = GardenLamp(listOf(136, 100), "huginn-lamp"), now = false)

    @Test
    fun `on another roof it is there without a way to that`() = runComposeUiTest {
        evening(comes = false)
        show()
        huginn = further
        hears("that") { it.garden!!.huginn!!.at == further.at }
        repeat(20) { pass(50); assertFalse(flies()) }
        assertEquals(152f, column("huginn.sits"), 1f)
        assertEquals(136f, column("huginn.lamp"), 1f)
    }

    @Test
    fun `and so it is when it was on its way to the first one`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(9_000, "it is far off") { there("huginn.far") }
        huginn = further.copy(now = true)
        hears("that") { it.garden!!.huginn!!.at == further.at }
        pass(100)
        assertTrue(sits() && !flies())
        assertEquals(152f, column("huginn.sits"), 1f)
        until("the server is told") { told == 1 }
        pass(2_000)
        assertFalse(flies())
    }

    // ------------------------------------------------------------ they talk

    @Test
    fun `they tell each other about the day in turn and after that they are quiet for a while`() = runComposeUiTest {
        evening(comes = false)
        show()
        watch(4_000, "the first of it") { says("huginn", "rain") }
        pass(400)
        assertEquals((214..237) to (67..90), where(SAYS), "it opens its beak for that")
        // The paper is right over the head of whoever says it.
        assertEquals(66, where(PAPER)!!.second.last)
        assertTrue(abs(where(PAPER)!!.first.run { (first + last) / 2 } - 226) <= 1)
        watch(3_000, "what the buddy says") { says("buddy", "book") }
        assertFalse(says("huginn", "rain"))
        pass(400)
        assertEquals((214..237) to (67..90), where(LISTENS), "it looks down at who says that")
        assertEquals(178, where(PAPER)!!.first.run { (first + last) / 2 }, "over the buddy")
        assertTrue(where(PAPER)!!.second.last < 154 - 20)
        watch(3_000, "nothing") { !someSay() }
        assertEquals((214..237) to (67..90), where(SITS))
        // Seven frames each time, which are 112 ms.
        repeat(110) { pass(100); assertFalse(someSay()) }
        watch(2_000, "and again") { says("huginn", "rain") }
    }

    @Test
    fun `right after it has come they begin`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(20_000, "it sits there", look = { assertFalse(someSay()) }) { there("huginn.sits") }
        until("the server is told") { told == 1 && keeper.state.value.garden!!.busy != null }
        watch(9_000, "the first of it") { says("huginn", "rain") }
        assertEquals(178f, column("it"), 1f)
        assertTrue(inView("it") && inView("huginn.sits"))
    }

    /** They are in the middle of it, and something comes between that is [over] again: they begin anew after that. */
    private fun ComposeUiTest.stops(what: () -> Unit, over: () -> Unit) {
        evening(comes = false)
        toys = true
        show()
        watch(9_000, "what the buddy says") { says("buddy", "book") }
        what()
        watch(1_500, "they stop") { !someSay() }
        repeat(30) { pass(100); assertFalse(someSay()); assertTrue(there("huginn.sits")) }
        over()
        watch(20_000, "from the beginning", look = { assertFalse(says("buddy", "book")) }) { says("huginn", "rain") }
    }

    @Test
    fun `whoever pets the buddy has all of it for that and then they begin anew`() = runComposeUiTest {
        evening(comes = false)
        show()
        watch(9_000, "what the buddy says") { says("buddy", "book") }
        buddy.value = buddy.value.copy(act = BuddyAct(id = 1, clip = BuddyClips.PETTED, sheet = there.sheet!!))
        watch(600, "they stop") { !someSay() }
        watch(9_000, "from the beginning", look = { assertFalse(says("buddy", "book") || buddy.value.act != null && someSay()) }) { says("huginn", "rain") }
    }

    @Test
    fun `and so has whoever throws its ball`() = runComposeUiTest { stops({ visit.play(GardenGame.Kind.BALL) }) {} }

    @Test
    fun `somebody has picked it up and put it down somewhere else and there it is not with Huginn`() = runComposeUiTest {
        evening(comes = false)
        toys = true
        show()
        watch(4_000, "the first of it") { says("huginn", "rain") }
        visit.play(GardenGame.Kind.LIFT)
        until("it is in their hand") { there("puts") }
        assertFalse(someSay())
        tap("puts")
        repeat(80) { pass(100); assertFalse(someSay()); assertTrue(there("huginn.sits")) }
    }

    @Test
    fun `called away by something it is quiet and they begin anew when it is back`() = runComposeUiTest {
        stops({ atHome = null; hears("that") { it.garden!!.busy == null } }) { atHome = tells; hears("that") { it.garden!!.busy != null } }
    }

    @Test
    fun `nor do they talk while nobody looks`() = runComposeUiTest { stops({ playing.value = false }) { playing.value = true } }

    @Test
    fun `nor while a prompt waits`() = runComposeUiTest {
        stops({ buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "waiting", mood = "waiting", energy = 64, sign = 1)))) }) { buddy.value = there }
    }

    @Test
    fun `what is said just as there is more to tell is said to its end`() = runComposeUiTest {
        evening(comes = false)
        show()
        watch(4_000, "the first of it") { says("huginn", "rain") }
        val from = mainClock.currentTime
        huginn = huginn!!.copy(talk = listOf(GardenSaid(GardenSaid.HUGINN, "mill"), GardenSaid(GardenSaid.BUDDY, "book")))
        hears("that") { it.garden!!.huginn!!.talk.first().id == "mill" }
        watch(3_000, "that is over") { !says("huginn", "rain") }
        assertTrue(mainClock.currentTime - from >= 1_800, "${mainClock.currentTime - from}")
        watch(2_000, "the new one", look = { assertFalse(says("buddy", "book")) }) { says("huginn", "mill") }
    }

    @Test
    fun `one that does something else there does not talk`() = runComposeUiTest {
        evening(comes = false)
        atHome = tells.copy(does = "digs")
        show()
        assertTrue(sits())
        repeat(60) { pass(100); assertFalse(someSay()) }
    }

    @Test
    fun `while they talk nothing else is on the mind of the buddy`() = runComposeUiTest {
        evening(comes = false)
        thoughts = listOf("sun")
        show()
        repeat(150) { pass(100); assertFalse(there("tale")) }
        atHome = null
        hears("that") { it.garden!!.busy == null }
        watch(20_000, "what it thinks of") { there("tale") }
    }

    // ------------------------------------------------------------ whoever goes to it

    @Test
    fun `a press on it opens a card with what they have said and it says something for that`() = runComposeUiTest {
        evening(comes = false)
        show()
        watch(9_000, "what the buddy says") { says("buddy", "book") }
        watch(3_000, "nothing") { !someSay() }
        tap("huginn")
        assertEquals("Huginn", node("card.name").fetchSemanticsNode().config[SemanticsProperties.Text].single().text)
        assertEquals("Huginn", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
        node("card.text").assertTextEquals("It says that it rained in the hills. Skaii tells it about a book.")
        assertTrue(there("card.said.rain") && there("card.said.book"))
        assertTrue(where(SAYS) != null)
        // It is over the card, not behind it.
        assertTrue(feet("huginn.sits") <= node("card").fetchSemanticsNode().positionInRoot.y, "${feet("huginn.sits")}")
        watch(3_000, "it has said that") { where(SAYS) == null && where(SITS) != null }
        // There is more to tell by now, and a card has that as well.
        huginn = huginn!!.copy(says = "It says that a mill turns there.", talk = listOf(GardenSaid(GardenSaid.HUGINN, "mill")))
        hears("that") { it.garden!!.huginn!!.talk.size == 1 }
        until("that") { there("card.said.mill") }
        node("card.text").assertTextEquals("It says that a mill turns there.")
        assertFalse(there("card.said.book"))
        tap("card.close")
        assertNull(visit.card)
    }

    @Test
    fun `its card goes with it`() = runComposeUiTest {
        evening(comes = false)
        show()
        tap("huginn")
        assertTrue(there("card"))
        leaves()
        watch(3_000, "the card is gone") { visit.card == null }
        watch(7_000, "and so is it") { !there("huginn.sits") && !flies() }
        assertFalse(there("huginn"))
    }

    @Test
    fun `with the keyboard it comes after the house it sits on`() = runComposeUiTest {
        evening(comes = false)
        show()
        fun focused(what: String) = there(what) && node(what).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
        var tabs = 0
        while (!focused("library")) { check(tabs++ < 30) { "nobody comes to the library" }; press(Key.Tab) }
        assertTrue(feet("sign." + GardenWords.inside("library", false)) <= node("huginn.sits").fetchSemanticsNode().positionInRoot.y, "the name of the house is over it, not behind it")
        press(Key.Tab)
        assertTrue(focused("huginn"))
        assertTrue(there("sign.Huginn, on the roof of the library"), "its name stands over it")
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Enter) }
        settle()
        assertTrue(there("card.name"))
        // It goes, and the arrow keys are heard still.
        leaves()
        watch(9_000, "it is gone") { !there("huginn") && !there("huginn.sits") }
        settle()
        val from = looksAt()
        press(Key.MoveHome)
        assertTrue(looksAt() < from - 20, "$from, and now ${looksAt()}")
    }

    @Test
    fun `whoever cannot see it hears where it sits and none of their signs`() = runComposeUiTest {
        evening(comes = false)
        show()
        node("huginn").assertContentDescriptionEquals("Huginn, on the roof of the library")
        assertEquals("Listen to Huginn", node("huginn").fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        watch(4_000, "the first of it") { says("huginn", "rain") }
        val sign = node("said.huginn.rain").fetchSemanticsNode().config
        assertNull(sign.getOrNull(SemanticsProperties.ContentDescription))
        assertNull(sign.getOrNull(SemanticsProperties.LiveRegion))
        node("huginn").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertEquals("Huginn", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
    }

    @Test
    fun `without a house it sits on the fence`() = runComposeUiTest {
        evening(comes = false)
        houses = emptyList()
        huginn = huginn!!.copy(at = listOf(226, 135), lamp = GardenLamp(listOf(208, 140), "huginn-lamp"))
        show()
        assertTrue(sits())
        node("huginn").assertContentDescriptionEquals("Huginn, on the fence")
    }

    @Test
    fun `while it is on its way there is nothing to press`() = runComposeUiTest {
        evening(comes = true)
        show()
        watch(20_000, "it sits there", look = { if (flies()) assertFalse(there("huginn")) }) { there("huginn.sits") }
        settle()
        assertTrue(there("huginn"))
    }

    @Test
    fun `a server that has no word of it has none in its garden`() = runComposeUiTest {
        night = true
        show()
        repeat(20) { pass(100); assertFalse(sits() || flies() || there("huginn")) }
        assertEquals(0, asked.count { "huginn" in it })
    }

    // ------------------------------------------------------------ what is heard

    private val heard = CopyOnWriteArrayList<String>()
    private fun ComposeUiTest.listens(moves: Boolean = true) {
        val croak = GardenSound.croak()
        val small = object : TunePlayer {
            override fun play(samples: ShortArray): TuneRun? { heard += if (samples contentEquals croak) "croak" else "step"; return null }
        }
        sounds = GardenSounds(object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }, small)
        scope.launch { sounds!!.follow(flowOf(true)) }
        show(moves)
    }

    @Test
    fun `it croaks as it sits down and only then`() = runComposeUiTest {
        evening(comes = true)
        listens()
        // The sound is played on a thread of its own, and may be heard in the very frame in which it sits down.
        watch(20_000, "it sits there", look = { assertTrue("croak" !in heard || there("huginn.sits")) }) { there("huginn.sits") }
        until("that is heard") { "croak" in heard }
        pass(9_000)
        assertEquals(1, heard.count { it == "croak" })
    }

    @Test
    fun `whoever finds it there or sees nothing move hears nothing of that`() = runComposeUiTest {
        evening(comes = true)
        listens(moves = false)
        until("the server is told") { told == 1 }
        pass(3_000)
        Thread.sleep(50)
        assertEquals(emptyList(), heard.filter { it == "croak" })
    }
}
