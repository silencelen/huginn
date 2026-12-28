package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenProp
import com.silencelen.huginn.data.GardenScene
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenSounds
import kotlinx.coroutines.awaitCancellation
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The buddy does something of its own in one of its houses: it is in there on the rug, and nobody sees it anywhere else. And under its oak it waits for the rain to stop. */
@OptIn(ExperimentalTestApi::class)
class GardenInHouseTest : GardenRig() {
    /** Before the last two works of a room, and the door of the house that is there. */
    private val rug = 4 * PART + 64
    private fun inside(does: String, house: String = "art-museum", at: Int = rug) = GardenBusy(does, at = listOf(220, 154), inside = GardenInside(house, listOf(at, 154)))
    private val paints = inside("paints")
    private val shelters = GardenBusy("shelters", at = listOf(110, 154))

    private fun BuddyState.poses(pose: String, on: GardenBusy?) =
        copy(view = view!!.copy(busy = on?.let { BuddyBusy(it.does, it.right, it.inside?.room) }, buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64, settled = on != null, stroll = true))))
    private fun at(on: GardenBusy?, pose: String = "idle", rains: Boolean = false) { atHome = on; weather = if (rains) GardenPicture.RAIN else null; buddy.value = there.poses(pose, on) }

    /** The garden hears that it is at that now, and not a frame has gone by since. */
    private fun hears(on: GardenBusy?, pose: String = "idle", rains: Boolean = false) {
        at(on, pose, rains)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.garden!!.busy != on) { check(System.nanoTime() < end) { "nobody has heard of $on" }; Thread.sleep(3) }
    }

    /** What the first answer after this one has that was not there before happens before their eyes. */
    private fun ComposeUiTest.looksAgain() {
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
    }

    /** The column of the room in the middle of the buddy, by the two works that hang there. */
    private fun ComposeUiTest.within(): Float = 4 * PART + 10 + 64 * (middle("it").x - left("work.w8")) / (left("work.w9") - left("work.w8"))
    private fun ComposeUiTest.many(what: String) = onAllNodesWithTag("$GARDEN_TAG.$what", useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.isOnRug() = !there("silo") && many("it") == 1 && there("work.w9") && within() in rug - 1.5f..rug + 1.5f
    private fun ComposeUiTest.says() = node("it").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    private fun ComposeUiTest.reads(words: String) = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    /** By the bubbles round it, of which some are there in any case. */
    private fun ComposeUiTest.canPlay() = round().let { assertTrue("more" in it && "play" in it, "$it"); whyNot("play") == null }
    /** What keeps it from that, as a screen reader hears it. */
    private fun ComposeUiTest.whyNot(id: String): String? = bubble(id).fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null }

    private fun ComposeUiTest.comes(on: GardenBusy = paints, pose: String = "painting", moves: Boolean = true, rains: Boolean = false) {
        houses = listOf(on.inside!!.room)
        at(on, pose, rains)
        show(moves)
        until("the room") { there("room") }
        until("it") { isOnRug() }
    }

    @Test
    fun `whoever opens the garden comes in to it where it paints`() = runComposeUiTest {
        comes()
        assertTrue(inView("it") && middle("it").x in 150f..210f, "in the middle of what they see: ${middle("it")}")
        assertEquals("art-museum", visit.house)
        assertEquals("Skaii, in its art museum, painting", says())
        repeat(20) { pass(500); assertTrue(isOnRug(), "${within()}") }
        node("it").performClick()
        pass(200)
        assertEquals(1, pets, "a tap pets it there")
    }

    @Test
    fun `out on the grass there is none of it, and its door leads to it`() = runComposeUiTest {
        comes(inside("naps", "library"), "napping")
        visit.leave()
        until("outside") { there("silo") }
        repeat(30) { pass(200); assertFalse(there("it"), "it is in there") }
        tap("library")
        until("in the house with it") { isOnRug() && inView("it") }
        assertEquals("Skaii, in its library, taking a nap", says())
    }

    @Test
    fun `whoever is outside sees it go in at the door, and out again as that is over`() = runComposeUiTest {
        // On to the middle of the grass: the first row of that, where it goes now and then, is no lower than its door.
        chance = 0.5f
        houses = listOf("art-museum")
        at(null)
        show()
        looksAgain()
        hears(paints, "painting")
        var last = 0f to 0f
        watch(12_000, "it is in there", look = { if (many("it") == 1) last = column("it") to feet("it") }) { !there("it") }
        assertEquals(220f, last.first, 1.5f)
        assertTrue(last.second in spot(0, 140).y..spot(0, 144).y, "up to the door: ${last.second}, and that ends at ${spot(0, 141).y}")
        repeat(20) { pass(200); assertFalse(there("it") || there("room")) }
        assertNull(visit.house)
        hears(null)
        watch(1_500, "out again") { many("it") == 1 }
        assertEquals(220f, column("it"), 24f)
        pass(6_000)
        assertTrue(there("it") && feet("it") > spot(0, 150).y)
    }

    @Test
    fun `whoever is in there with it goes along to its rug`() = runComposeUiTest {
        houses = listOf("library")
        at(null)
        show()
        intoLibrary()
        watch(9_000, "it is in there with them") { many("it") == 1 && inView("it") }
        hears(inside("reads", "library", at = PART + 64), "reading")
        watch(12_000, "on the rug with it") { many("it") == 1 && inView("it") && there("work.w2") && there("work.w3") && middle("it").x in left("work.w2")..left("work.w3") }
        assertEquals("Skaii, in its library, reading", says())
    }

    @Test
    fun `under it is said where it is and what it does there, and its bubbles offer no game`() = runComposeUiTest {
        toys = true
        verbs = { BuddyVerbs({}, {}, {}, {}, {}, {}, play = { visit.play(it) }) }
        comes()
        visit.leave()
        until("outside") { there("silo") }
        until("its toys") { keeper.state.value.run { ball != null && bush != null && lifted != null } }
        tap("silo")
        assertTrue(reads("Skaii is in its art museum, painting") && reads("64% of the plan is left."))
        assertFalse(canPlay(), "nobody plays with it in there")
        assertEquals("It is busy indoors.", whyNot("play"))
        // Out of doors again it plays.
        hears(null)
        settle()
        assertTrue(canPlay())
        bubbles("play")
        assertEquals(listOf("back", "ball", "hide", "lift"), round())
        for (game in listOf("Throw it the ball", "Hide and seek", "Pick it up")) onNodeWithContentDescription(game, useUnmergedTree = true).assertExists()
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
        assertFalse(there("ball"), "its ball only lies there")
        assertTrue(played.isEmpty())
    }

    // ------------------------------------------------------------ what it gets up to by itself in there

    /** With its books on the rug. */
    private val setsUp = inside("books", "library").copy(scene = GardenScene(
        9, room = "library", way = listOf(GardenLeg(listOf(rug, 154), 2_000), GardenLeg(listOf(rug, 154), 2_000)), things = listOf(GardenProp("pile", listOf(rug + 20, 154), sheet = "pile")),
    ))
    private fun ComposeUiTest.hasItsToys() = until("its toys") { keeper.state.value.run { ball != null && bush != null && lifted != null } }

    @Test
    fun `from what it gets up to by itself in there it comes out for whoever would like to play, and goes back to that`() = runComposeUiTest {
        toys = true
        verbs = { BuddyVerbs({}, {}, {}, {}, {}, {}, play = { visit.play(it) }) }
        comes(setsUp, "idle")
        hasItsToys()
        visit.show(GardenCard.Home)
        settle()
        assertTrue(canPlay(), "${whyNot("play")}")
        bubbles("play", "ball")
        watch(20_000, "it has brought the ball back") { played.isNotEmpty() }
        assertTrue(there("silo") && many("it") == 1)
        watch(12_000, "it is in there again") { !there("it") }
        repeat(10) { pass(200); assertFalse(there("it")) }
        tap("library")
        until("in the house with it") { isOnRug() && there("with.pile") }
    }

    @Test
    fun `whoever presses its ball on the grass has it come out as well`() = runComposeUiTest {
        toys = true
        comes(setsUp, "idle")
        visit.leave()
        until("outside") { there("silo") }
        hasItsToys()
        settle()
        assertFalse(there("it"))
        assertTrue(there("ball"), "there is somebody to throw it for")
        tap("ball")
        watch(20_000, "it has brought the ball back") { played.isNotEmpty() }
        watch(12_000, "it is in there again") { !there("it") }
    }

    @Test
    fun `put down out there it stays there, for as long as it would have been at that`() = runComposeUiTest {
        toys = true
        comes(setsUp, "idle")
        hasItsToys()
        looksAgain()
        visit.play(GardenGame.Kind.LIFT)
        watch(9_000, "in nobody's hand") { there("puts") }
        // The room they come from is gone by then.
        settle()
        assertTrue(there("silo") && !there("room") && many("it") == 1, "${many("it")}")
        tap("puts")
        repeat(30) { pass(300); assertTrue(many("it") == 1) }
        // It is not in there for whoever is told of it.
        assertFalse("library" in says(), says())
        visit.show(GardenCard.Home)
        settle()
        assertTrue(onAllNodesWithText("its library", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        visit.close()
        // In there it is with them, and at nothing. Its things stand there.
        tap("library")
        until("in the house") { there("room") }
        watch(9_000, "it is in there with them") { many("it") == 1 && inView("it") }
        assertTrue(there("with.pile"))
        assertFalse("library" in says(), says())
        // Something else has it go in as ever.
        visit.leave()
        until("outside") { there("silo") }
        settle()
        hears(inside("reads", "library"), "reading")
        watch(12_000, "it is in there") { !there("it") }
        repeat(10) { pass(200); assertFalse(there("it")) }
    }

    @Test
    fun `it comes out into the rain under its umbrella, of which there is nothing before the door while it is in there`() = runComposeUiTest {
        toys = true
        over = umbrella
        comes(setsUp, "idle", rains = true)
        hasItsToys()
        looksAgain()
        visit.leave()
        until("outside") { there("silo") }
        settle()
        assertFalse(there("it") || there("over"))
        visit.play(GardenGame.Kind.LIFT)
        watch(9_000, "in nobody's hand") { there("puts") }
        settle()
        tap("puts")
        watch(9_000, "it stands there") { !there("puts") }
        repeat(10) { pass(300); assertTrue(many("it") == 1 && there("over")) }
    }

    @Test
    fun `whoever plays with it already as the garden hears that it is at that plays on`() = runComposeUiTest {
        toys = true
        houses = listOf("library")
        at(null)
        show()
        hasItsToys()
        visit.play(GardenGame.Kind.LIFT)
        watch(9_000, "in nobody's hand") { there("puts") }
        // The first the garden hears since they have come: they go in to it where it is at something, unless it has come out to them.
        hears(setsUp)
        repeat(20) { pass(200); assertTrue(there("puts") && there("silo") && many("it") == 1, "$it: ${visit.house}, ${many("it")}") }
        tap("puts")
        repeat(10) { pass(300); assertTrue(many("it") == 1) }
    }

    @Test
    fun `whoever comes to the garden to play with it finds it out there`() = runComposeUiTest {
        toys = true
        houses = listOf("library")
        at(setsUp)
        visit.play(GardenGame.Kind.LIFT)
        show()
        until("the garden") { there("silo") || there("room") }
        watch(12_000, "in nobody's hand") { there("puts") }
        assertTrue(there("silo") && many("it") == 1)
    }

    // ------------------------------------------------------------ what is heard

    private val quiet = object : TunePlayer { override fun play(samples: ShortArray): TuneRun? = null }
    private val endless = object : EndlessPlayer { override suspend fun play(sound: EndlessSound) { awaitCancellation() } }

    @Test
    fun `on its rug nobody hears the rain`() = runComposeUiTest {
        sounds = GardenSounds(endless, quiet)
        comes(rains = true)
        repeat(20) { pass(100); assertEquals(GardenAround(), sounds!!.around.value) }
        press(Key.MoveHome)
        press(Key.MoveEnd)
        repeat(20) { pass(100); assertEquals(GardenAround(), sounds!!.around.value) }
    }

    @Test
    fun `at a window with its spyglass they do`() = runComposeUiTest {
        sounds = GardenSounds(endless, quiet)
        comes(inside("looks", "travel-museum"), "spyglass", rains = true)
        watch(3_000, "the rain") { sounds!!.around.value == GardenAround(weather = GardenPicture.RAIN, window = true) }
        assertEquals("Skaii, in its travel museum, looking through its spyglass", says())
    }

    // ------------------------------------------------------------ under its oak

    @Test
    fun `under its oak it sits in the rain, and is out there for whoever comes`() = runComposeUiTest {
        toys = true
        verbs = { BuddyVerbs({}, {}, {}, {}, {}, {}, play = { visit.play(it) }) }
        at(shelters, rains = true)
        show()
        until("it") { there("silo") && there("it") }
        assertEquals(110f, column("it"), 1.5f)
        assertEquals("Skaii, under the oak, waiting for the rain to stop", says())
        repeat(20) { pass(500); assertEquals(110f, column("it"), 1.5f) }
        tap("silo")
        assertTrue(reads("Skaii is under the oak, waiting for the rain to stop") && reads("64% of the plan is left."))
        assertTrue(canPlay())
    }

    /** It is out in the rain under its umbrella, and has thought of something for which it needs none. */
    private fun ComposeUiTest.isInTheRain() {
        houses = listOf("art-museum")
        at(null, rains = true)
        over = umbrella
        show()
        until("its umbrella") { there("over") }
        looksAgain()
        over = null
    }

    @Test
    fun `under its oak or in at a door it shuts its umbrella, and not before that`() = runComposeUiTest {
        isInTheRain()
        fun inRain(from: Int) = { if (many("it") == 1 && abs(column("it") - from) > 1.5f) assertTrue(there("over"), "in the rain at ${column("it")}") }
        hears(shelters, rains = true)
        watch(9_000, "under its oak", inRain(110)) { abs(column("it") - 110) < 0.6f && !there("over") }
        repeat(10) { pass(300); assertFalse(there("over")) }
        // From there it goes in.
        hears(paints, "painting", rains = true)
        watch(1_000, "it sets off") { column("it") > 113 }
        watch(12_000, "it is in there", inRain(220)) { !there("it") }
        repeat(10) { pass(300); assertFalse(there("over") || there("it")) }
    }

    @Test
    fun `once the rain is over it shuts that wherever it is`() = runComposeUiTest {
        isInTheRain()
        hears(shelters, rains = true)
        watch(5_000, "on its way") { column("it") < 140 }
        assertTrue(there("over"))
        weather = null
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.land!!.weather != null) { check(System.nanoTime() < end) { "nobody has heard of it" }; Thread.sleep(3) }
        watch(300, "it is shut") { !there("over") }
        assertTrue(column("it") > 112)
    }

    @Test
    fun `at the puddles it has none, wherever it jumps`() = runComposeUiTest {
        isInTheRain()
        hears(GardenBusy("splashes", at = listOf(120, 154), way = listOf(GardenLeg(listOf(120, 154), 1_500, up = 12), GardenLeg(listOf(180, 154), 1_500), GardenLeg(listOf(180, 154), 1_500, up = 12), GardenLeg(listOf(120, 154), 1_500))), rains = true)
        watch(9_000, "it is there", look = { if (column("it") > 122) assertTrue(there("over"), "in the rain at ${column("it")}") }) { column("it") < 120.6f && !there("over") }
        var jumps = 0
        repeat(500) { pass(16); if (column("it") > 150) jumps++; assertFalse(there("over"), "at ${column("it")}") }
        assertTrue(jumps > 0, "it goes along them")
    }
}
