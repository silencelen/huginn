package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Its lookout, for whoever looks at its garden: it goes up the ladder to look at the stars, and comes down again for whatever comes. */
@OptIn(ExperimentalTestApi::class)
class GardenLadderTest : GardenRig() {
    private val rail = Color(0xFFE01020)
    private val shade = Color(0xFF104020)
    /** The column of its ladder, and the rows its feet are in at the foot of that and at the top. */
    private val at = 268
    private val foot = 152
    private val top = 90

    private fun ComposeUiTest.button() = if (!there("road")) null else node("road").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX
    /** So many rows are its feet over the foot of its ladder: 0 there, [HIGH] up on its lookout, and at most [GRASS] elsewhere on the grass. */
    private fun ComposeUiTest.high() = foot - (100 + (feet("it") - node("silo").fetchSemanticsNode().positionInRoot.y) / pixel())
    private fun ComposeUiTest.isUp() = there("it") && abs(column("it") - at) < 2 && abs(high() - HIGH) < 1

    private fun BuddyState.poses(pose: String, on: GardenBusy? = null) = copy(view = view!!.copy(
        busy = on?.let { BuddyBusy(it.does, it.right) }, buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64, settled = on != null, stroll = true)),
    ))
    private fun at(on: GardenBusy?, pose: String = "idle") { atHome = on; buddy.value = buddy.value.poses(pose, on) }

    /** They have come, and have heard since how it is now: what is new after that has happened while they were here. */
    private fun ComposeUiTest.here(on: GardenBusy? = stars, moves: Boolean = true) {
        builds = listOf(patch, tower)
        stand = listOf(230, 156)
        at(on)
        show(moves)
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        if (on != null) until("what it has with it") { on.things.all { it.id in keeper.state.value.things } }
    }
    private fun hears(on: GardenBusy?, pose: String = "idle") {
        at(on, pose)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.run { garden!!.busy != on || on?.things.orEmpty().any { it.id !in things } }) { check(System.nanoTime() < end) { "nobody has heard of $on" }; Thread.sleep(3) }
    }

    /** On its ladder it is over the column of that, and nowhere else is it over the grass, but for so high as it [hops]. */
    private fun ComposeUiTest.onTheWay(hops: Int = 0) { if (high() > GRASS + hops) assertEquals(at.toFloat(), column("it"), 2f, "${high()} over the grass") else assertTrue(high() > -10, "${high()}") }

    /** Up from the grass before their eyes. */
    private fun ComposeUiTest.climbs() { here(null); hears(stars) }

    @Test
    fun `whoever comes in finds it up there behind its rail`() = runComposeUiTest {
        here()
        assertTrue(isUp() && inView("it"), "${column("it")}, ${high()}")
        assertTrue(there("with.falling") && there("with.rail"))
        assertEquals(rail, colour(middle("with.rail")), "it is before that")
        repeat(40) { pass(500); assertTrue(isUp()) }
        // There is no grass under its feet, and none of its shade on the boards.
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val under = spot(at - 14, top)
        assertTrue((0 until 28 * PX).none { all[under.x.toInt() + it, under.y.toInt()] == shade || all[under.x.toInt() + it, under.y.toInt() + PX] == shade })
        node("it").performClick()
        pass(200)
        assertEquals(1, pets, "a tap pets it, and not its lookout")
        assertTrue(isUp() && visit.card == GardenCard.Home, "what can be done with it is round it, and nothing is said of the lookout")
        // They walk away, and one press leads to it again.
        press(Key.MoveHome)
        until("a way there") { button() == "To Skaii" }
        tap("road")
        watch(3_000, "they are there") { inView("it") }
        assertTrue(isUp())
    }

    @Test
    fun `whoever sees it begin sees it go to the foot of its ladder and climb`() = runComposeUiTest {
        climbs()
        val way = mutableListOf(high())
        watch(12_000, "it is up there", look = {
            onTheWay()
            assertTrue(abs(high() - way.last()) <= 2, "${high()} after ${way.last()}")
            way += high()
            assertEquals(isUp(), there("with.rail"), "the rail is before it only up there")
            assertTrue(inView("it"))
        }) { isUp() }
        assertTrue(way.any { it in 20f..40f })
        // It has come down again once that is over.
        hears(null)
        watch(4_000, "it is on the grass", look = { onTheWay(); if (high() < HIGH - 1) assertFalse(there("with.rail")) }) { high() < 1 }
        watch(60_000, "and goes about", look = { assertTrue(high() <= GRASS, "${high()}") }) { abs(column("it") - at) > 5 }
    }

    @Test
    fun `the ball flies at once and it climbs down and brings it`() = runComposeUiTest {
        toys = true
        size = DpSize(600.dp, TALL.dp)
        here()
        until("its toys") { keeper.state.value.run { bush != null && ball != null && lifted != null } && there("ball.it") }
        assertTrue(inView("it") && inView("ball.it"))
        tap("ball")
        assertTrue(abs(column("ball.it") - ball.first) > 10 && high() > 30, "${high()}")
        watch(20_000, "it has brought it", look = { onTheWay(HOPS) }) { played.isNotEmpty() }
        assertEquals(ball.first.toFloat(), column("ball.it"), 1f)
        assertTrue(high() <= GRASS + HOPS, "it is on the grass")
        watch(30_000, "and it looks at the stars again", look = { onTheWay(HOPS) }) { isUp() && there("with.rail") }
        // The bushes come up once it is down.
        visit.play(GardenGame.Kind.HIDE)
        watch(3_000, "it climbs down") { high() < 50 }
        assertFalse(there("bush0") || there("bushes") && colour(spot(at, foot + 4)) == Color(0xFF7020C0))
        until("the bushes") { there("bush0") }
        var n = 0
        while (there("bush0")) { tap("bush$n"); check(++n <= 5) { "it is behind none of them" } }
        watch(9_000, "it is found") { played.size == 2 }
        watch(30_000, "and up it goes") { isUp() }
    }

    @Test
    fun `a hand takes it from up there and it falls to the grass`() = runComposeUiTest {
        toys = true
        here()
        until("its toys") { keeper.state.value.lifted != null }
        val from = middle("it")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(-20f, 10f)); moveTo(from + Offset(-30f * PX, 20f)) }
        pass(300)
        assertTrue(high() > 40, "${high()}")
        assertFalse(there("with.rail"))
        onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
        watch(9_000, "it is down") { played.isNotEmpty() }
        pass(4_000)
        assertEquals(listOf(GardenGame.Kind.LIFT), played)
        val put = column("it")
        assertEquals(at - 30f, put, 6f)
        repeat(20) { pass(500); assertTrue(high() <= GRASS && abs(column("it") - put) < 2, "it stays there: ${column("it")}, ${high()}") }
    }

    @Test
    fun `it takes what is new to its house once it is down`() = runComposeUiTest {
        here()
        news = mapOf("w9" to false)
        keeper.look()
        watchReally("it climbs down", look = { onTheWay(); if (high() > GRASS) assertFalse(there("held")) }) { there("held") }
        until("it is in there") { keeper.state.value.news.all { it.carried } }
        watch(30_000, "it is up there again", look = { if (abs(column("it") - at) < 10) onTheWay() }) { isUp() }
    }

    @Test
    fun `it goes to bed on the ground`() = runComposeUiTest {
        here()
        hears(null, pose = "asleep")
        watch(4_000, "it is down", look = { onTheWay() }) { high() < 1 }
        pass(3_000)
        assertEquals(at.toFloat(), column("it"), 2f, "before their eyes it stays where it has come down")
        press(Key.MoveHome)
        pass(1_000)
        assertEquals(stand[0].toFloat(), column("it"), 2f)
    }

    @Test
    fun `with something else on its mind it comes down to them with its sign`() = runComposeUiTest {
        here()
        assertTrue(isUp())
        atHome = null
        buddy.value = buddy.value.poses("waiting").let { it.copy(view = it.view!!.copy(buddy = it.view!!.buddy!!.run { copy(mood = mood!!.copy(sign = 2)) })) }
        keeper.look()
        watchReally("it is down", look = { onTheWay() }) { high() < 1 }
    }

    @Test
    fun `whoever turns their phone finds it up there at once`() = runComposeUiTest {
        here()
        turns(DpSize(420.dp, 360.dp))
        assertTrue(isUp() && inView("it"))
        // And while it is on its way.
        hears(null)
        watch(4_000, "it is down") { high() < 1 }
        hears(stars)
        watch(6_000, "it climbs") { high() in 10f..50f }
        turned = true
        open = false
        pass(100)
        turned = false
        size = DpSize(WIDE.dp, TALL.dp)
        open = true
        var seen = 0
        watchReally("the page again", look = { if (there("it")) { seen++; assertTrue(isUp(), "${high()}") } }) { seen > 30 }
    }

    @Test
    fun `in a window of another size it goes on from where it is`() = runComposeUiTest {
        climbs()
        watch(9_000, "it climbs") { high() in 15f..50f }
        val was = high()
        size = DpSize(420.dp, TALL.dp)
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        assertTrue(high() in was - 1..was + 6, "${high()} after $was")
        watch(4_000, "it is up there", look = { onTheWay() }) { isUp() }
    }

    @Test
    fun `where nothing moves it is up there or down here at once`() = runComposeUiTest {
        here(stars, moves = false)
        assertTrue(isUp() && there("with.rail") && inView("it"))
        hears(digs)
        settle()
        assertTrue(high() < 1 && abs(column("it") - 34) < 2, "${column("it")}, ${high()}")
        hears(stars)
        settle()
        assertTrue(isUp() && there("with.rail"))
        hears(null)
        settle()
        assertTrue(high() < 1, "${high()}")
    }

    @Test
    fun `whoever looks away for a while finds it where it is by then`() = runComposeUiTest {
        climbs()
        watch(9_000, "it climbs") { high() in 15f..50f }
        playing.value = false
        pass(500)
        playing.value = true
        pass(50)
        assertTrue(isUp(), "${high()}")
        playing.value = false
        pass(500)
        hears(null)
        pass(500)
        playing.value = true
        pass(50)
        assertTrue(high() < 1, "${high()}")
    }

    @Test
    fun `by the pictures of its climb where the server has drawn them`() = runComposeUiTest {
        val own = there.sheet!!.let { it.copy(palette = it.palette + ("h" to HELD), frames = it.frames + listOf(List(it.size) { _ -> "h".repeat(it.size) }), clips = it.clips + ("climb" to listOf(listOf(it.frames.size.toDouble(), 200.0)))) }
        buddy.value = there.copy(sheet = own)
        climbs()
        val held = Color(0xFF20E0E0)
        watch(12_000, "it is up there", look = { if (high() in 4f..HIGH - 4f) assertEquals(held, colour(middle("it"))) else if (abs(column("it") - at) > 4) assertTrue(colour(middle("it")) != held) }) { isUp() }
        // Once the last of its pulls is over.
        pass(400)
        assertTrue(colour(middle("it")) != held)
    }

    @Test
    fun `up there it has no clouds over its head and what it asks is seen over the card`() = runComposeUiTest {
        thoughts = listOf("moon")
        here()
        repeat(500) { Thread.sleep(1); mainClock.advanceTimeByFrame(); assertFalse(there("tale")) }
        buddy.value = buddy.value.let { it.copy(view = it.view!!.copy(idea = BuddyIdea(7, 1_766_500_000_000, "I would like to paint the stars.", "snack"))) }
        until("its card") { visit.card == GardenCard.Idea(7) }
        assertTrue(inView("it") && whole("it"), "${feet("it")}")
        isSaidAt("it")
    }

    /** As [watch], where the server's answer is on its way as well: given up after fifteen seconds and a minute in the garden, as [until] is. */
    private fun ComposeUiTest.watchReally(what: String, look: () -> Unit = {}, done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        val dusk = mainClock.currentTime + 60_000
        while (!done()) { check(System.nanoTime() < end || mainClock.currentTime < dusk) { "waited 15 s and a minute in the garden for $what" }; Thread.sleep(1); mainClock.advanceTimeByFrame(); look() }
    }

    private companion object {
        const val HIGH = 62f
        const val GRASS = 2.5f
        const val HOPS = 6
    }
}
