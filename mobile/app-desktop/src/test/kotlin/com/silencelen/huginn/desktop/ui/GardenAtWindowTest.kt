package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenSounds
import kotlinx.coroutines.awaitCancellation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** While it rains the buddy looks out of a window of its library: whoever comes finds it there, and nobody sees it anywhere else. */
@OptIn(ExperimentalTestApi::class)
class GardenAtWindowTest : GardenRig() {
    /** In the second part of the library, two works and more to the left of the newest. */
    private val column = PART + 70
    private val watches = GardenBusy("watches", at = listOf(220, 154), inside = GardenInside("library", listOf(column, 154), "sun"))

    private fun BuddyState.poses(pose: String, on: GardenBusy? = null) =
        copy(view = view!!.copy(busy = on?.let { BuddyBusy(it.does, it.right) }, buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64, settled = on != null, stroll = true))))
    private fun at(on: GardenBusy?) { atHome = on; weather = if (on?.inside != null) GardenPicture.RAIN else null; buddy.value = there.poses("idle", on) }

    /** The garden hears that it is at that now, and not a frame has gone by since. */
    private fun hears(on: GardenBusy?) {
        at(on)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.garden!!.busy != on) { check(System.nanoTime() < end) { "nobody has heard of $on" }; Thread.sleep(3) }
    }

    /** The column of the library in the middle of the buddy: the third work of it hangs from column 138 on, and the next one 64 further. */
    private fun ComposeUiTest.within(): Float = PART + 10 + 64 * (middle("it").x - left("work.w2")) / (left("work.w3") - left("work.w2"))
    private fun ComposeUiTest.isAtWindow() = !there("silo") && many("it") == 1 && there("work.w2") && within() in column - 1.5f..column + 1.5f
    /** As a door opens there are two of everything for a moment. */
    private fun ComposeUiTest.many(what: String) = onAllNodesWithTag("$GARDEN_TAG.$what", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.sees() = many("it") == 1 && inView("it")

    /** They are out there with it. What is heard first after they have come is what they have come to: this is something they have heard after that. */
    private fun ComposeUiTest.areOutside() {
        at(null)
        show()
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
    }

    /** They have come to it, and have heard since that it is there. */
    private fun ComposeUiTest.comes(moves: Boolean = true) {
        at(watches)
        show(moves)
        until("the room") { there("room") }
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        until("it") { isAtWindow() }
    }

    // ------------------------------------------------------------ whoever comes

    @Test
    fun `whoever opens the garden comes in where it is`() = runComposeUiTest {
        comes()
        assertTrue(inView("it") && middle("it").x in 150f..210f, "in the middle of what they see: ${middle("it")}")
        assertEquals("library", visit.house)
        repeat(20) { pass(500); assertTrue(isAtWindow(), "${within()}") }
        node("it").performClick()
        pass(200)
        assertEquals(1, pets, "a tap pets it there")
        assertTrue(isAtWindow())
    }

    @Test
    fun `what it thinks of is in a cloud over it now and then`() = runComposeUiTest {
        comes()
        watch(20_000, "a cloud") { there("tale") }
        assertTrue("thought sun" in asked)
        assertEquals(middle("it").x, middle("tale").x, 60f)
        watch(9_000, "it is gone") { !there("tale") }
    }

    @Test
    fun `it stays there wherever they go in the house`() = runComposeUiTest {
        comes()
        press(Key.MoveEnd)
        pass(9_000)
        assertTrue(there("work.w9") && !sees())
        press(Key.MoveHome)
        press(Key.DirectionRight)
        pass(3_000)
        until("it") { isAtWindow() }
    }

    @Test
    fun `out on the grass there is no buddy and the way to it leads into the house`() = runComposeUiTest {
        far = true
        comes()
        visit.leave()
        until("outside") { there("silo") }
        repeat(30) { pass(200); assertFalse(there("it"), "it is in there") }
        // From the other end of the land there is a button.
        press(Key.MoveEnd)
        until("a way there") { there("road") }
        tap("road")
        until("in the house with it") { isAtWindow() && inView("it") }
        assertFalse(there("silo"))
    }

    @Test
    fun `its door leads to it and to what is new where there is something`() = runComposeUiTest {
        comes()
        visit.leave()
        until("outside") { there("silo") }
        tap("library")
        until("in the house with it") { isAtWindow() && inView("it") }
        visit.leave()
        until("outside") { there("silo") }
        news = mapOf("w9" to true)
        keeper.look()
        until("a flag") { there("flag.library") }
        tap("library")
        until("what is new") { there("room") && there("work.w9") && inView("work.w9") }
    }

    @Test
    fun `it is in no other house`() = runComposeUiTest {
        comes()
        houses = listOf("library", "music-hall")
        keeper.look()
        until("the hall") { "music-hall" in keeper.state.value.garden!!.rooms }
        visit.goInto("music-hall")
        until("the hall") { there("room") && there("work.t0") }
        repeat(20) { pass(200); assertFalse(there("it")) }
    }

    @Test
    fun `whoever has gone somewhere by themselves is not taken there`() = runComposeUiTest {
        at(null)
        show()
        open = false
        settle()
        at(watches)
        learns("it rains") { keeper.state.value.garden!!.busy != null }
        // They come for its diary.
        visit.read()
        open = true
        until("the picture") { there("silo") }
        until("it is in there") { !there("it") }
        pass(1_000)
        assertNull(visit.house)
        assertEquals(GardenCard.Diary, visit.card)
        assertFalse(there("room") || there("it"))
    }

    @Test
    fun `they come in there the next time and where they have gone after that`() = runComposeUiTest {
        at(null)
        show()
        press(Key.MoveEnd)
        open = false
        settle()
        at(watches)
        learns("it rains") { keeper.state.value.garden!!.busy != null }
        open = true
        until("at the window with it") { isAtWindow() && inView("it") }
        // They leave the house, and are back a little later.
        visit.leave()
        until("outside") { there("silo") }
        open = false
        settle()
        open = true
        until("the picture") { there("silo") }
        pass(1_000)
        assertNull(visit.house)
        // It is somewhere else by then, and they had been taken in there: that is where they are taken then.
        tap("library")
        until("in the house with it") { isAtWindow() }
    }

    @Test
    fun `what is known at first may be over and a moment later they are where it is`() = runComposeUiTest {
        at(watches)
        show()
        until("the room") { isAtWindow() }
        open = false
        settle()
        // Nobody has read anything since, and it digs at the other end of the garden.
        builds = listOf(patch, tower)
        val on = digs
        atHome = on
        weather = null
        open = true
        settle()
        buddy.value = there.poses("idle", on)
        keeper.look()
        until("at its bed with it") { there("silo") && !there("room") && there("with.spade") && sees() }
        assertNull(visit.house)
    }

    // ------------------------------------------------------------ whoever is there as it begins, and as it ends

    @Test
    fun `whoever is outside sees it go in at the door and stays`() = runComposeUiTest {
        // On to the middle of the grass: the first row of that, where it goes now and then, is no lower than its door.
        chance = 0.5f
        areOutside()
        hears(watches)
        assertTrue(there("it"))
        var last = 0f to 0f
        watch(12_000, "it is in there", look = { if (many("it") == 1) last = column("it") to feet("it") }) { !there("it") }
        assertEquals(220f, last.first, 1.5f)
        assertTrue(last.second in spot(0, 140).y..spot(0, 144).y, "up to the door: ${last.second}, and that ends at ${spot(0, 141).y}")
        repeat(30) { pass(200); assertFalse(there("it") || there("room")) }
        assertNull(visit.house)
        // The rain is over: out it comes, at that door.
        hears(null)
        watch(1_500, "out again") { many("it") == 1 }
        assertEquals(220f, column("it"), 24f)
        pass(6_000)
        assertTrue(there("it") && feet("it") > spot(0, 150).y)
    }

    @Test
    fun `until its room can be seen it stands before the door`() = runComposeUiTest {
        areOutside()
        doors = false
        hears(watches)
        watch(12_000, "it is there") { many("it") == 1 && column("it") in 219f..221f && feet("it") > spot(0, 152).y }
        repeat(10) { pass(200); assertTrue(there("it") && column("it") in 219f..221f) }
        doors = true
        keeper.look()
        until("in it goes") { !there("it") }
    }

    @Test
    fun `whoever is in there with it goes along to the window`() = runComposeUiTest {
        at(null)
        show()
        intoLibrary()
        watch(9_000, "it is in there with them") { sees() }
        hears(watches)
        watch(12_000, "at the window with it") { isAtWindow() && sees() }
        // And as it is over it goes along with them again.
        hears(null)
        press(Key.MoveEnd)
        watch(12_000, "it comes along") { sees() && there("work.w9") && inView("work.w9") }
    }

    @Test
    fun `whoever reads there stays with that`() = runComposeUiTest {
        at(null)
        show()
        intoLibrary()
        tap("work.w9")
        until("its card") { there("card") }
        hears(watches)
        pass(6_000)
        assertTrue(inView("work.w9"))
        assertFalse(sees())
    }

    @Test
    fun `from the window it goes out to the puddles and is in no house then`() = runComposeUiTest {
        comes()
        val splashes = GardenBusy("splashes", at = listOf(100, 154), right = true, things = listOf(GardenWith("splash", listOf(0, 0), rides = listOf(1), sheet = "splash")), way = listOf(GardenLeg(listOf(100, 154), 1_500), GardenLeg(listOf(160, 154), 1_500, clip = "walk")))
        hears(splashes)
        watch(6_000, "it is gone from there") { !there("it") }
        visit.leave()
        until("outside") { there("silo") }
        press(Key.MoveHome)
        watch(12_000, "it jumps") { there("with.splash") && sees() }
    }

    @Test
    fun `it is out again as it goes to sleep whatever the garden says still`() = runComposeUiTest {
        comes()
        buddy.value = there.poses("asleep")
        pass(400)
        assertFalse(there("it"), "it does not sleep in there")
        visit.leave()
        until("outside") { there("silo") }
        press(Key.MoveHome)
        assertTrue(there("it") && column("it") in stand[0] - 1.5f..stand[0] + 1.5f)
    }

    // ------------------------------------------------------------ what goes on meanwhile

    @Test
    fun `by another light it is there all the time`() = runComposeUiTest {
        comes()
        light = " by night"
        night = true
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.garden!!.rooms.getValue("library").parts.none { "night" in it }) { check(System.nanoTime() < end); Thread.sleep(3) }
        while (keeper.state.value.parts.keys.none { it.startsWith("library 1 ") && "night" in it }) { check(System.nanoTime() < end); Thread.sleep(2); mainClock.advanceTimeByFrame(); assertTrue(isAtWindow(), "${there("it")}") }
        repeat(20) { pass(100); assertTrue(isAtWindow()) }
        // Out there as well: it does not come out for a moment.
        visit.leave()
        until("outside") { there("silo") }
        light = " by day"
        night = false
        keeper.look()
        val until = mainClock.currentTime + 3_000
        while (mainClock.currentTime < until) { Thread.sleep(2); mainClock.advanceTimeByFrame(); assertFalse(there("it")) }
    }

    @Test
    fun `what is new is in its house at once and nobody carries it in the rain`() = runComposeUiTest {
        comes()
        visit.leave()
        until("outside") { there("silo") }
        news = mapOf("w9" to false)
        keeper.look()
        watch(6_000, "a flag", look = { Thread.sleep(2); assertFalse(there("held") || there("it")) }) { there("flag.library") }
        until("the server has heard of that") { news["w9"] == true }
    }

    @Test
    fun `nobody can play with it out there meanwhile`() = runComposeUiTest {
        toys = true
        comes()
        visit.leave()
        until("outside") { there("silo") }
        until("its toys") { keeper.state.value.run { ball != null && bush != null && lifted != null } }
        for (game in listOf(GardenGame.Kind.BALL, GardenGame.Kind.HIDE, GardenGame.Kind.LIFT)) {
            visit.play(game)
            pass(1_500)
            assertFalse(there("puts") || there("bush0") || there("it"), "$game")
        }
        assertTrue(played.isEmpty())
    }

    @Test
    fun `whatever it is given to wear it has on in there`() = runComposeUiTest {
        line = listOf("hat")
        comes()
        visit.leave()
        until("outside") { there("silo") }
        until("its line") { keeper.state.value.hanging.isNotEmpty() }
        press(Key.MoveHome)
        tap("hangs.hat")
        pass(300)
        assertEquals(listOf<String?>("hat"), dressed, "nobody has to wait for it to come out")
    }

    @Test
    fun `where it was put down somewhere it goes in all the same`() = runComposeUiTest {
        toys = true
        areOutside()
        until("its toys") { keeper.state.value.lifted != null }
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        // It hangs in the air as the rain begins.
        hears(watches)
        pass(300)
        assertTrue(there("it"))
        if (there("puts")) tap("puts")
        watch(14_000, "in it goes") { !there("it") }
    }

    @Test
    fun `where nothing moves they are with it at once`() = runComposeUiTest {
        comes(moves = false)
        assertTrue(inView("it"))
        assertFalse(there("tale"))
        visit.leave()
        settle()
        assertTrue(there("silo") && !there("it"))
        hears(null)
        settle()
        assertTrue(there("it"))
        hears(watches)
        settle()
        assertFalse(there("it"))
    }

    @Test
    fun `whoever turns their phone is there with it still`() = runComposeUiTest {
        comes()
        turned = true
        open = false
        pass(100)
        turned = false
        size = DpSize(TALL.dp, WIDE.dp)
        open = true
        until("the page again") { isAtWindow() }
        assertTrue(inView("it"))
        assertEquals("library", visit.house)
    }

    @Test
    fun `an older server has no such room and it stands before the door`() = runComposeUiTest {
        at(watches.copy(inside = null))
        show()
        until("it") { there("silo") && there("it") }
        assertEquals(220f, column("it"), 1.5f)
        repeat(10) { pass(300); assertTrue(there("it")) }
    }

    // ------------------------------------------------------------ what is heard

    private val quiet = object : TunePlayer { override fun play(samples: ShortArray): TuneRun? = null }
    private val endless = object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }

    @Test
    fun `at the window the rain is heard and further into the house it is not`() = runComposeUiTest {
        sounds = GardenSounds(endless, quiet)
        comes()
        watch(3_000, "the rain") { sounds!!.around.value == GardenAround(weather = GardenPicture.RAIN, window = true) }
        press(Key.MoveEnd)
        watch(3_000, "nothing") { sounds!!.around.value == GardenAround() }
        assertTrue(sounds!!.around.value!!.silent)
    }

    @Test
    fun `a screen reader hears where it is`() = runComposeUiTest {
        comes()
        assertEquals("Skaii, at a window of its library, watching the rain", node("it").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
    }
}
