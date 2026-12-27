package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The buddy takes a nap and does not feel like playing: it looks at a ball that comes, and lies down again. */
@OptIn(ExperimentalTestApi::class)
class GardenNapTest : GardenRig() {
    private companion object {
        /** Its face as it lies there, as it looks, as it walks and as it is petted, and the other half of it. */
        const val SHUT = "#3050a0"
        const val LOOKS = "#f040f0"
        const val WALKS = "#40a0a0"
        const val GLAD = "#a0f0a0"
        const val TAIL = "#101010"
        const val PEEKS_MS = 2_720L
        const val WORDS = "Skaii looks at the ball, and lies down again."
    }

    /** It heads to the left, as all of its pictures do. */
    private val naps = BuddySheet(
        "naps", 32, listOf(SHUT, LOOKS, WALKS, GLAD).withIndex().associate { (i, c) -> "${'a' + i}" to c } + ("t" to TAIL),
        (0..3).map { i -> List(32) { if (it in 10..30) ".".repeat(8) + "${'a' + i}".repeat(8) + "t".repeat(8) + ".".repeat(8) else ".".repeat(32) } },
        mapOf(
            "now" to listOf(listOf(0.0, 400.0)), "peeks" to listOf(260.0, 1_100.0, 140.0, 900.0, 320.0).map { listOf(1.0, it) }, "walk" to listOf(130.0, 110.0, 130.0, 110.0).map { listOf(2.0, it) },
            "petted" to listOf(listOf(3.0, 600.0)),
        ), foot = listOf(16, 30),
    )
    private val napping = there.copy(sheet = naps, view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "napping", mood = "content", energy = 64, settled = true, keen = false))))
    private val toLeft = 100
    private val feet = stand[0]

    private fun ComposeUiTest.naps(moves: Boolean = true) {
        toys = true
        buddy.value = napping
        show(moves)
        until("its ball") { there("ball.it") && keeper.state.value.run { bush != null && lifted != null } }
    }
    private fun ComposeUiTest.face(right: Boolean): Color = colour(middle("it") + Offset((if (right) 4f else -4f) * PX, 0f))
    private fun colourOf(hex: String) = Color(0xFF000000 or hex.drop(1).toLong(16))
    private fun ComposeUiTest.isShut() = colourOf(SHUT).let { face(false) == it || face(true) == it }
    private fun ComposeUiTest.looksTo(right: Boolean) = face(right) == colourOf(LOOKS) && face(!right) == colourOf(TAIL)
    private fun ComposeUiTest.looks() = looksTo(false) || looksTo(true)
    /** Its foot is half a pixel to the left of the middle of it. */
    private fun ComposeUiTest.lies() = column("ball.it") - 0.5f
    private fun ComposeUiTest.can() = there("ball") && !node("ball").fetchSemanticsNode().config.contains(SemanticsProperties.Disabled)
    private fun ComposeUiTest.focused(what: String) = there(what) && node(what).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
    private fun ComposeUiTest.told(): String? = if (there("glance")) node("glance").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single() else null

    /** The ball flies and rolls, and it looks at that once. Nothing else of it moves, nobody is glad, and nobody hears of it. */
    private fun ComposeUiTest.onlyLooks(to: Int) {
        val (was, right) = lies() to (to > feet)
        fun stays() { assertEquals(feet.toFloat(), column("it"), 0.6f, "it stays where it lies"); assertFalse(there("playing"), "nor is it glad") }
        watch(1_000, "it flies", ::stays) { abs(lies() - was) > 8 }
        assertFalse(can(), "nobody catches it on its way")
        // Where it flies over the buddy that is behind it.
        watch(4_000, "it is there", look = { stays(); if (abs(lies() - to) > 1.5f) { assertTrue(isShut() || !looks() && abs(lies() - feet) < 14, "it naps on"); assertNull(told()) } }) { looks() }
        assertEquals(to.toFloat(), lies(), 0.4f)
        assertTrue(looksTo(right), "it looks to where the ball is")
        val since = mainClock.currentTime
        watch(4_000, "and shuts its eyes again", look = { stays(); if (looks()) { assertTrue(looksTo(right)); assertEquals(WORDS, told()) } }) { isShut() }
        assertEquals(PEEKS_MS.toFloat(), (mainClock.currentTime - since).toFloat(), 60f)
        pass(50)
        assertNull(told())
        assertTrue(can(), "and once more")
        repeat(10) { pass(400); assertTrue(isShut() && abs(lies() - to) < 0.4f && abs(column("it") - feet) < 0.6f, "it naps, and the ball stays there") }
        assertTrue(played.isEmpty())
    }

    /** By hand, so many columns to the right, or to the left. */
    private fun ComposeUiTest.throwsIt(columns: Int) {
        val from = middle("ball")
        onNodeWithTag(GARDEN_TAG).performTouchInput {
            down(from)
            repeat(10) { moveBy(Offset(columns * PX / 10f, 0f), delayMillis = 30) }
            advanceEventTime(400)
            moveBy(Offset(if (columns > 0) 1f else -1f, 0f))
            up()
        }
    }

    // ------------------------------------------------------------ whoever throws it a ball

    @Test
    fun `it looks at the ball and lies down again, and the ball stays there and can be thrown from there`() = runComposeUiTest {
        naps()
        assertEquals(ball.first.toFloat(), lies(), 0.4f)
        node("ball").performClick()
        onlyLooks(toLeft)
        // From there it goes to the other side, and it looks there.
        node("ball").performClick()
        onlyLooks(ball.first)
        assertEquals(0, pets)
    }

    @Test
    fun `by hand it is the same`() = runComposeUiTest {
        naps()
        val from = middle("ball")
        onNodeWithTag(GARDEN_TAG).performTouchInput {
            down(from)
            repeat(8) { moveBy(Offset(-20f, 0f), delayMillis = 30) }
            advanceEventTime(400)
            moveBy(Offset(-1f, 0f))
            up()
        }
        watch(4_000, "it looks") { looks() }
        val to = lies()
        assertTrue(to < feet - 14, "where they have let go of it: $to")
        assertTrue(looksTo(false))
        pass(PEEKS_MS + 100)
        assertTrue(isShut() && lies() == to && played.isEmpty())
    }

    @Test
    fun `by key it is the same, and the keyboard goes along with the ball`() = runComposeUiTest {
        naps()
        var tabs = 0
        while (!focused("ball")) { press(Key.Tab); check(++tabs < 12) { "no way to the ball by key" } }
        var last = lies()
        repeat(2) {
            press(Key.Enter)
            watch(4_000, "it looks") { looks() }
            assertTrue(abs(lies() - last) > 14, "it has flown from $last to ${lies()}")
            last = lies()
            pass(PEEKS_MS + 100)
            assertTrue(focused("ball"))
            assertEquals(last, column("ball"), 1f)
        }
        assertTrue(played.isEmpty())
    }

    @Test
    fun `from its menu it is the same, and it does not hide`() = runComposeUiTest {
        naps()
        visit.play(GardenGame.Kind.BALL)
        watch(2_000, "it flies") { abs(lies() - ball.first) > 2 }
        onlyLooks(toLeft)
        visit.play(GardenGame.Kind.HIDE)
        repeat(80) { pass(100); assertFalse(there("bush0")) }
        assertTrue(isShut())
        // Nobody waits for that any more by the time it is up.
        buddy.value = there
        repeat(20) { pass(100); assertFalse(there("bush0")) }
    }

    @Test
    fun `whoever asks for that from far away sees both of them`() = runComposeUiTest {
        naps()
        press(Key.MoveHome)
        pass(4_000)
        visit.play(GardenGame.Kind.BALL)
        watch(9_000, "it looks") { there("it") && inView("it") && looks() }
        assertTrue(inView("ball.it"))
        assertTrue(played.isEmpty())
    }

    @Test
    fun `whoever asks for that while it goes somewhere is led to both of them, and not to and fro`() = runComposeUiTest {
        far = true
        roams = listOf(0, 420)
        naps()
        stand = listOf(262, 156)
        keeper.look()
        watch(20_000, "on its way", look = { Thread.sleep(2) }) { column("it") > 185 }
        visit.play(GardenGame.Kind.BALL)
        var (turns, last, way) = listOf(0f, left("silo"), 0f)
        watch(9_000, "it looks", look = {
            val by = left("silo") - last
            if (by * way < 0) turns++
            if (by != 0f) way = by
            last += by
        }) { looks() }
        assertTrue(turns <= 1, "$turns times to and fro")
        assertTrue(inView("it") && inView("ball.it"))
    }

    @Test
    fun `where it comes no nearer the ball flies all the same`() = runComposeUiTest {
        far = true
        // Its ground ends before what they see, and a ball goes further.
        roams = listOf(120, 420)
        naps()
        throwsIt(-70)
        pass(6_000)
        press(Key.MoveHome)
        throwsIt(-90)
        pass(9_000)
        val from = lies()
        assertTrue(inView("ball.it") && !inView("it"), "it lies at ${column("it")}, and the ball at $from")
        visit.play(GardenGame.Kind.BALL)
        watch(5_000, "it flies") { abs(lies() - from) > 14 }
        watch(5_000, "they are told") { told() == WORDS }
        assertTrue(played.isEmpty())
    }

    @Test
    fun `whoever cannot see it is told politely`() = runComposeUiTest {
        naps()
        node("ball").performClick()
        watch(4_000, "they are told") { told() != null }
        assertEquals(WORDS, told())
        assertEquals(LiveRegionMode.Polite, node("glance").fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        assertTrue(canBeHeard("glance"))
    }

    // ------------------------------------------------------------ where nothing moves

    @Test
    fun `where nothing moves the ball is there at once and they are told the same`() = runComposeUiTest {
        naps(moves = false)
        assertTrue(can())
        node("ball").performClick()
        pass(32)
        assertEquals(toLeft.toFloat(), lies(), 0.4f)
        assertEquals(WORDS, told())
        repeat(30) { pass(100); assertTrue(isShut() && abs(column("it") - feet) < 0.6f) }
        assertNull(told(), "that is said once")
        node("ball").performClick()
        pass(32)
        assertEquals(ball.first.toFloat(), lies(), 0.4f)
        assertEquals(WORDS, told(), "and again of the next")
        assertTrue(played.isEmpty())
        // Once it feels like playing nobody throws anything there, as ever.
        buddy.value = there
        settle()
        assertFalse(there("ball"))
    }

    // ------------------------------------------------------------ once it is awake

    @Test
    fun `once it feels like it it brings the ball back to where that lay`() = runComposeUiTest {
        naps()
        node("ball").performClick()
        onlyLooks(toLeft)
        buddy.value = there
        settle()
        assertEquals(toLeft.toFloat(), lies(), 0.4f, "until then it stays there")
        val from = middle("ball")
        onNodeWithTag(GARDEN_TAG).performTouchInput {
            down(from)
            repeat(6) { moveBy(Offset(12f, 0f), delayMillis = 30) }
            advanceEventTime(400)
            moveBy(Offset(1f, 0f))
            up()
        }
        watch(6_000, "it runs") { abs(column("it") - feet) > 12 }
        watch(20_000, "it is glad") { played.isNotEmpty() }
        pass(4_000)
        assertEquals(listOf(GardenGame.Kind.BALL), played)
        assertEquals(ball.first.toFloat(), lies(), 0.4f)
    }

    @Test
    fun `whoever has gone far along with the ball sees it brought back to them`() = runComposeUiTest {
        far = true
        roams = listOf(0, 600)
        naps()
        repeat(2) { throwsIt(60); pass(6_000); pull(60); pass(6_000) }
        val from = lies()
        assertTrue(from > ball.first + 60 && inView("ball.it") && inView("it"), "$from")
        assertTrue(left("silo") + (ball.first - 140) * PX < 0, "where it lay is out of view")
        buddy.value = there
        settle()
        throwsIt(-40)
        watch(20_000, "it is glad", look = { assertTrue(inView("ball.it")) }) { played.isNotEmpty() }
        assertTrue(inView("it"))
        pass(4_000)
        assertEquals(from, lies(), 0.4f)
        // The next time they come it lies beside its place again.
        open = false
        settle()
        open = true
        until("its ball") { there("ball.it") }
        assertEquals(ball.first.toFloat(), lies(), 0.4f)
    }

    @Test
    fun `awake in the middle of it that is over, and the next ball it fetches`() = runComposeUiTest {
        naps()
        node("ball").performClick()
        watch(4_000, "it looks") { looks() }
        pass(500)
        buddy.value = there
        // It is to be seen all the time, however it looks by then.
        val grass = colour(spot(130, 158))
        repeat(12) { pass(16); assertTrue(face(false) != grass || face(true) != grass, "it is gone after $it") }
        assertNull(told())
        assertEquals(toLeft.toFloat(), lies(), 0.4f)
        assertTrue(can())
        node("ball").performClick()
        watch(20_000, "it is glad") { played.isNotEmpty() }
        assertEquals(listOf(GardenGame.Kind.BALL), played)
    }

    @Test
    fun `awake while the ball flies it does not look at that, and the ball rolls on`() = runComposeUiTest {
        naps()
        node("ball").performClick()
        watch(2_000, "it flies") { abs(lies() - ball.first) > 20 }
        val was = lies()
        // It wakes, and what it looks like awake is on its way still.
        buddy.value = napping.copy(view = there.view)
        pass(32)
        assertEquals(was, lies(), 12f, "it is not there at once")
        watch(4_000, "it is there", look = { assertFalse(looks()) }) { abs(lies() - toLeft) < 0.4f }
        pass(100)
        assertTrue(can() && told() == null && !looks())
        assertTrue(played.isEmpty())
    }

    @Test
    fun `a hand is welcome all the same`() = runComposeUiTest {
        naps()
        node("it").performClick()
        pass(100)
        assertEquals(1, pets)
        visit.play(GardenGame.Kind.LIFT)
        until("it is in the air") { there("puts") }
        tap("puts")
        watch(9_000, "it is down again") { played.isNotEmpty() }
        assertEquals(listOf(GardenGame.Kind.LIFT), played)
    }

    // ------------------------------------------------------------ for as long as they are here

    @Test
    fun `whoever comes another time finds the ball where it lies`() = runComposeUiTest {
        naps()
        node("ball").performClick()
        onlyLooks(toLeft)
        // Their phone is turned: they are here still.
        turns(DpSize(TALL.dp, WIDE.dp))
        until("its ball") { there("ball.it") }
        assertEquals(toLeft.toFloat(), lies(), 0.4f)
        open = false
        settle()
        open = true
        until("its ball") { there("ball.it") }
        assertEquals(ball.first.toFloat(), lies(), 0.4f)
    }

    @Test
    fun `whoever has been in a house meanwhile finds it there still`() = runComposeUiTest {
        naps()
        node("ball").performClick()
        onlyLooks(toLeft)
        intoLibrary()
        visit.leave()
        until("outside") { there("ball.it") }
        assertEquals(toLeft.toFloat(), lies(), 0.4f)
    }

    @Test
    fun `in the garden of another server it is not where it was in this one`() = runComposeUiTest {
        naps()
        node("ball").performClick()
        onlyLooks(toLeft)
        buddy.value = napping.copy(view = napping.view!!.copy(family = "g"))
        until("its ball") { there("ball.it") }
        assertEquals(ball.first.toFloat(), lies(), 0.4f)
    }
}
