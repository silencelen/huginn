package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenKind
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What somebody plays with the buddy in its garden, by hand, by key and from its menu. */
@OptIn(ExperimentalTestApi::class)
class GardenToysTest : GardenRig() {
    private val yellow = Color(0xFFE0E020)

    /** All there is in these pictures besides the buddy. */
    private val land = setOf(0xFF102030, 0xFF208040, 0xFFC06030, 0xFF7020C0, 0xFFE0E020).map(::Color).toSet()
    private fun ComposeUiTest.focused(what: String) = there(what) && node(what).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
    private fun ComposeUiTest.aloft() = there("it") && colour(middle("it")) == yellow
    /** Something of the buddy is to be seen on the grass, or over it. */
    private fun ComposeUiTest.seen(): Boolean {
        val rows = spot(0, 115).y.toInt()..spot(0, 165).y.toInt()
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        return rows.any { y -> (0 until WIDE).any { x -> all[x, y] !in land } }
    }
    private fun ComposeUiTest.lies() = column("ball.it")
    /** Somebody can throw it. */
    private fun ComposeUiTest.can() = there("ball") && !node("ball").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)
    /** So far from where it lay. */
    private fun ComposeUiTest.gone() = abs(lies() - ball.first)
    private fun ComposeUiTest.ends(most: Long = 20_000) { watch(most, "the end of it") { played.isNotEmpty() }; pass(4_000) }
    private fun BuddyState.poses(pose: String) = copy(view = view!!.copy(buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64))))
    private fun ComposeUiTest.toy() { toys = true; show(); until("its ball") { there("ball.it") && keeper.state.value.run { bush != null && lifted != null } } }

    // ------------------------------------------------------------ the ball

    @Test
    fun `a press throws its ball, and it brings that back`() = runComposeUiTest {
        toy()
        val lay = lies()
        assertEquals(ball.first.toFloat(), lay, 1f)
        val was = column("it")
        assertTrue(can())
        tap("ball")
        watch(3_000, "it flies") { gone() > 30 }
        assertFalse(can(), "nobody catches it on its way")
        watch(6_000, "it runs after that") { abs(column("it") - was) > 15 }
        assertTrue(inView("ball.it"))
        ends()
        assertEquals(listOf(GardenGame.Kind.BALL), played)
        assertEquals(lay, lies(), 0.4f)
        assertTrue(can(), "and once more")
        assertEquals(0, pets, "that is no petting")
    }

    @Test
    fun `thrown by hand it goes where the hand sends it`() = runComposeUiTest {
        toy()
        val lay = lies()
        val from = middle("ball")
        onNodeWithTag(GARDEN_TAG).performTouchInput {
            down(from)
            // To the left and up, quickly.
            repeat(6) { moveBy(Offset(-14f, -10f), delayMillis = 12) }
        }
        pass(50)
        assertTrue(lies() < lay - 15, "it is in their hand: ${lies()}")
        assertNull(played.firstOrNull())
        // And let go of while the hand still goes on.
        onNodeWithTag(GARDEN_TAG).performTouchInput { repeat(4) { moveBy(Offset(-14f, -10f), delayMillis = 12) }; up() }
        watch(3_000, "it flies on") { lies() < lay - 40 }
        ends()
        assertEquals(1, played.size)
        assertEquals(lay, lies(), 0.4f)
    }

    @Test
    fun `whoever only lets it fall has not thrown it, and the garden stays where it is`() = runComposeUiTest {
        toy()
        val (lay, silo) = lies() to left("silo")
        val from = middle("ball")
        onNodeWithTag(GARDEN_TAG).performTouchInput {
            down(from)
            repeat(8) { moveBy(Offset(-3f, -2f), delayMillis = 16) }
            advanceEventTime(400)
            up()
        }
        pass(600)
        assertEquals(lay, lies(), 0.4f)
        assertEquals(silo, left("silo"))
        assertTrue(played.isEmpty() && can())
    }

    @Test
    fun `by key it is thrown as well, and asleep nobody throws it`() = runComposeUiTest {
        toy()
        var tabs = 0
        while (!focused("ball")) { press(Key.Tab); check(++tabs < 12) { "no way to the ball by key" } }
        press(Key.Enter)
        watch(3_000, "it flies") { gone() > 30 }
        ends()
        // Whoever has thrown it by key can do so again.
        assertTrue(focused("ball"))
        played.clear()
        press(Key.Enter)
        ends()
        buddy.value = there.poses("asleep")
        settle()
        assertTrue(there("ball.it") && !there("ball"), "it lies there and nobody can throw it")
        buddy.value = there.poses("away")
        settle()
        assertFalse(there("ball"))
    }

    @Test
    fun `where nothing moves its ball lies there, and that is all`() = runComposeUiTest {
        toys = true
        show(moves = false)
        until("its ball") { there("ball.it") }
        assertFalse(there("ball"))
        visit.play(GardenGame.Kind.BALL)
        pass(8_000)
        assertTrue(played.isEmpty() && !visit.goesBack)
    }

    @Test
    fun `it stays under the cursor that has it when the garden goes along`() = runComposeUiTest {
        toy()
        val (from, silo) = middle("ball") to left("silo")
        val to = from + Offset(-60f, -40f)
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(-30f, -20f)); moveTo(to) }
        pass(100)
        val was = middle("ball.it")
        onNodeWithTag(GARDEN_TAG).performMouseInput { scroll(1f) }
        settle()
        assertTrue(left("silo") < silo - 60, "${left("silo")} $silo")
        assertEquals(was.x, middle("ball.it").x, 3f)
    }

    @Test
    fun `a tap on the ball on its way is for nothing behind it`() = runComposeUiTest {
        // There is no room for it to the right, and one of these stands where it comes to rest.
        days = List(7) { GardenDay("2025-12-1$it", "calm", turns = 1.0) }
        toy()
        tap("ball")
        watch(6_000, "it is there") { lies() < 103 }
        val flower = spot(100, 157)
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(flower); up() }
        pass(100)
        assertNull(visit.card)
        ends()
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(flower); up() }
        pass(100)
        assertEquals(GardenCard.Day("2025-12-13"), visit.card)
    }

    @Test
    fun `one that is late is thrown when it is there`() = runComposeUiTest {
        toys = true
        lacks = setOf("ball")
        show()
        visit.play(GardenGame.Kind.BALL)
        pass(20_000)
        assertFalse(there("ball.it"))
        lacks = emptySet()
        keeper.look()
        until("it flies") { there("ball.it") && gone() > 20 }
        ends()
        assertEquals(listOf(GardenGame.Kind.BALL), played)
    }

    // ------------------------------------------------------------ hide and seek

    private fun ComposeUiTest.hides() { visit.play(GardenGame.Kind.HIDE); watch(4_000, "it is gone behind something") { there("bush0") } }

    @Test
    fun `it hides behind a bush, and whoever looks behind the right one finds it`() = runComposeUiTest {
        toy()
        hides()
        assertTrue(there("bush1") && !there("bush2"), "as many as there is room for")
        pass(200)
        assertNull(node("it").fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick), "nobody is told where it is")
        assertNull(node("it").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription))
        var looks = 0
        var wrong = ""
        while (there("bush0")) {
            tap("bush$looks")
            if (there("bush0")) wrong = node("seek").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
            check(++looks <= 2) { "it is behind neither of them" }
        }
        if (looks == 2) assertEquals("It is not behind the first bush", wrong)
        assertEquals("There it is", node("seek").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        assertTrue(canBeHeard("seek"))
        ends(5_000)
        assertEquals(listOf(GardenGame.Kind.HIDE), played)
        assertFalse(there("bushes") || there("seek"))
        assertTrue(inView("it"))
        assertEquals(0, pets)
    }

    @Test
    fun `no two bushes side by side are the same, where the server has more of them`() = runComposeUiTest {
        val colours = listOf(BUSH, "#c07020", "#20c070")
        bushes = colours.drop(1).map { GardenKind(mapOf("h" to it), List(20) { "h".repeat(30) }, listOf(it, it)) }
        toy()
        hides()
        pass(200)
        val seen = listOf("bush0", "bush1").map { colour(middle(it)) }
        assertEquals(2, seen.distinct().size)
        assertTrue(colours.map { Color(0xFF000000 or it.drop(1).toLong(16)) }.containsAll(seen), "$seen")
    }

    @Test
    fun `none of it is seen while it hides`() = runComposeUiTest {
        toy()
        assertTrue(seen())
        hides()
        // It does not look out before that.
        pass(300)
        assertFalse(seen())
        watch(6_000, "it looks out") { seen() }
        watch(2_000, "and is gone again") { !seen() }
    }

    private fun ComposeUiTest.finds() { var n = 0; while (there("bush0")) { tap("bush$n"); check(++n <= 4) { "it is behind none of them" } } }

    @Test
    fun `by key it is found as well, and then the arrow keys go along again`() = runComposeUiTest {
        toy()
        hides()
        var tabs = 0
        while (there("bush0")) { press(Key.Tab); if ((0..3).any { focused("bush$it") }) press(Key.Enter); check(++tabs < 24) { "it is behind none of them" } }
        ends(5_000)
        val silo = left("silo")
        press(Key.DirectionRight)
        assertTrue(left("silo") < silo, "${left("silo")} $silo")
    }

    @Test
    fun `whoever wants to play something else does not have to find it first`() = runComposeUiTest {
        toy()
        hides()
        visit.play(GardenGame.Kind.BALL)
        watch(4_000, "it comes out") { !there("bush0") }
        watch(8_000, "the ball flies") { gone() > 20 }
        ends()
        assertEquals(listOf(GardenGame.Kind.BALL), played)
    }

    @Test
    fun `so is whoever takes its ball meanwhile, by hand or by key`() = runComposeUiTest {
        toy()
        for (takes in listOf({ tap("ball") }, { var tabs = 0; while (!focused("ball")) { press(Key.Tab); check(++tabs < 24) { "it is nowhere" } }; press(Key.Enter) })) {
            hides()
            pass(200)
            assertTrue(can())
            takes()
            watch(4_000, "it comes out") { !there("bush0") }
            watch(8_000, "the ball flies") { gone() > 20 }
            assertFalse(can(), "one game at a time")
            ends()
            assertEquals(listOf(GardenGame.Kind.BALL), played)
            played.clear()
        }
    }

    // ------------------------------------------------------------ and what is to be seen once

    @Test
    fun `a party waits until they have played`() = runComposeUiTest {
        toy()
        press(Key.MoveEnd)
        watch(20_000, "it comes along") { inView("it") }
        hides()
        val silo = left("silo")
        party = "grown"
        keeper.look()
        until("the party") { keeper.state.value.run { party() != null } }
        pass(6_000)
        assertTrue(there("bush0"))
        assertEquals(silo, left("silo"), "they look for it still")
        finds()
        ends(5_000)
        watch(12_000, "the party") { there("guest1") }
        assertEquals(listOf(GardenGame.Kind.HIDE), played)
    }

    @Test
    fun `whoever comes to play is at the party first, and then they play`() = runComposeUiTest {
        party = "grown"
        toys = true
        visit.play(GardenGame.Kind.BALL)
        show()
        watch(15_000, "the party") { there("guest1") }
        val silo = left("silo")
        watch(40_000, "the end of that") { !there("guest1") && !there("guest2") }
        assertTrue(played.isEmpty())
        assertEquals(silo, left("silo"))
        watch(15_000, "it flies") { there("ball.it") && gone() > 20 }
        ends()
        assertEquals(listOf(GardenGame.Kind.BALL), played)
    }

    // ------------------------------------------------------------ in somebody's hand

    @Test
    fun `a cursor picks it up, and it stays where that has put it`() = runComposeUiTest {
        toy()
        val from = middle("it")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(20f, -40f)); moveTo(from + Offset(-25f * PX, -20f * PX)) }
        pass(400)
        val at = column("it")
        assertEquals(150f - 25, at, 3f)
        assertTrue(aloft(), "as it looks when it is lifted")
        assertTrue(middle("it").y < from.y - 15 * PX, "up in the air: ${(from.y - middle("it").y) / PX}")
        onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
        ends()
        assertEquals(listOf(GardenGame.Kind.LIFT), played)
        assertEquals(0, pets)
        assertEquals(at, column("it"), 1f)
        // That is its place from then on, for as long as somebody is here: it goes about, as it likes, and comes back there.
        // Anywhere else it rests for 14 s at most.
        watch(60_000, "it goes about") { abs(column("it") - at) > 3 }
        var since = 0L
        watch(400_000, "it is there again, and has a rest") { if (abs(column("it") - at) > 1) since = mainClock.currentTime; mainClock.currentTime - since > 14_500 }
    }

    @Test
    fun `a finger that goes on is a walk, and one that stays on it picks it up`() = runComposeUiTest {
        toy()
        val (from, silo) = middle("it") to left("silo")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(from); repeat(6) { moveBy(Offset(-15f, 0f), delayMillis = 16) }; up() }
        settle()
        assertTrue(left("silo") < silo - 30, "the garden goes along")
        assertTrue(played.isEmpty() && !aloft())
        until("it is there again") { inView("it") && column("it") in 150f..200f }
        val now = middle("it")
        val before = left("silo")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(now) }
        pass(700)
        onNodeWithTag(GARDEN_TAG).performTouchInput { repeat(5) { moveBy(Offset(8f, -12f), delayMillis = 16) } }
        pass(100)
        assertTrue(aloft())
        assertEquals(before, left("silo"), "the garden stays")
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        ends()
        assertEquals(listOf(GardenGame.Kind.LIFT) to 0, played.toList() to pets)
    }

    @Test
    fun `whoever carries it to the edge goes along`() = runComposeUiTest {
        toy()
        val (from, silo) = middle("it") to left("silo")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(30f, 0f)); moveTo(Offset(WIDE - 8f, from.y)) }
        pass(1_500)
        assertTrue(left("silo") < silo - 20 * PX, "${left("silo")} $silo")
        assertTrue(inView("it"))
        onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
        ends()
        assertTrue(column("it") > 190)
    }

    @Test
    fun `it stays in the hand that has it when the garden goes along under that`() = runComposeUiTest {
        toy()
        val from = middle("it")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(from); press(); moveTo(from + Offset(20f, -40f)); moveTo(from + Offset(0f, -40f)) }
        pass(300)
        val (at, silo) = middle("it").x to left("silo")
        onNodeWithTag(GARDEN_TAG).performMouseInput { scroll(1f) }
        settle()
        val now = left("silo")
        assertTrue(now < silo - 60, "$now $silo")
        assertEquals(at, middle("it").x, 4f)
        pass(3_000)
        assertEquals(now, left("silo"), "it does not go on by itself")
        onNodeWithTag(GARDEN_TAG).performMouseInput { release() }
        ends()
        assertEquals(listOf(GardenGame.Kind.LIFT), played)
    }

    @Test
    fun `once nobody has seen the garden for a while it does not hang there any more`() = runComposeUiTest {
        toy()
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        playing.value = false
        settle()
        assertFalse(there("puts") || visit.goesBack)
        playing.value = true
        settle()
        assertFalse(there("puts") || aloft())
        assertTrue(can() && played.isEmpty())
    }

    @Test
    fun `whoever looks at something else has put it down`() = runComposeUiTest {
        toy()
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        tap("silo")
        assertFalse(there("puts"))
        assertEquals(GardenCard.Home, visit.card)
        ends()
        assertEquals(listOf(GardenGame.Kind.LIFT), played)
    }

    @Test
    fun `it is not put down in the garden of another server`() = runComposeUiTest {
        toy()
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        press(Key.MoveEnd)
        pass(1_000)
        assertTrue(column("it") > 200)
        buddy.value = there.copy(view = there.view!!.copy(family = "g"))
        until("the other garden") { there("it") && there("silo") }
        assertFalse(there("puts") || visit.goesBack || aloft())
        assertEquals(150f, column("it"), 2f)
    }

    @Test
    fun `from its menu it hangs in the air until it is put down, by a button or by going back`() = runComposeUiTest {
        toy()
        visit.show(GardenCard.Home)
        settle()
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        assertNull(visit.card)
        assertEquals(WIDE / 2f, middle("it").x, 8f, "before them")
        assertTrue(aloft() && visit.goesBack)
        pull(20)
        pass(1_200)
        assertEquals(WIDE / 2f, middle("it").x, 8f, "it goes along")
        val at = column("it")
        node("puts").performClick()
        settle()
        assertFalse(there("puts") || visit.goesBack)
        ends()
        assertEquals(at, column("it"), 1.5f)
        visit.play(GardenGame.Kind.LIFT)
        until("once more") { there("puts") }
        assertTrue(visit.back())
        assertFalse(visit.back(), "that was all there is to go back from")
        pass(4_000)
        assertEquals(2, played.size)
    }

    @Test
    fun `by key it is put down as well, and then the arrow keys go along again`() = runComposeUiTest {
        toy()
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        onNodeWithText("Put it down here")
        assertTrue(focused("puts"))
        node("puts").performClick()
        ends()
        val silo = left("silo")
        press(Key.DirectionRight)
        assertTrue(left("silo") < silo, "${left("silo")} $silo")
    }

    @Test
    fun `whoever is in a house, or waits for it to come home, plays as soon as they can`() = runComposeUiTest {
        works = 4
        toy()
        intoLibrary()
        visit.play(GardenGame.Kind.BALL)
        assertNull(visit.house)
        watch(8_000, "it flies") { there("ball.it") && gone() > 20 }
        ends()
        assertEquals(1, played.size)
        // What cannot be is not begun much later, when nobody thinks of it any more.
        buddy.value = there.poses("asleep")
        settle()
        visit.play(GardenGame.Kind.HIDE)
        pass(8_000)
        buddy.value = there
        pass(4_000)
        assertFalse(there("bushes"))
    }
}
