package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** While somebody looks the buddy has thought of another place for what it does by itself: it walks there, and does not jump. */
@OptIn(ExperimentalTestApi::class)
class GardenNewPlaceTest : GardenRig() {
    private fun ComposeUiTest.paints() {
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "painting", mood = "content", energy = 64, settled = true, stroll = true))))
        show()
        until("it") { there("it") }
        assertEquals(150f, column("it"), 1f)
    }

    /** The garden hears that its place is there now, and not a frame has gone by since. */
    private fun thinksOf(x: Int, y: Int) {
        stand = listOf(x, y)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.land!!.stand != stand) { check(System.nanoTime() < end) { "nobody has heard of it" }; Thread.sleep(3) }
    }

    /** Frame by frame until it is there, each of its steps no longer than one of its own. */
    private fun ComposeUiTest.walksTo(x: Int, most: Long = 20_000, meanwhile: () -> Unit = {}) {
        var last = column("it")
        watch(most, "at column $x", look = { val now = column("it"); assertTrue(abs(now - last) < 2.6f, "from $last to $now"); last = now; meanwhile() }) { abs(column("it") - x) < 0.6f }
    }

    @Test
    fun `it walks to another place that they see`() = runComposeUiTest {
        paints()
        val silo = left("silo")
        thinksOf(112, 156)
        walksTo(112) { assertEquals(silo, left("silo"), "the garden stays") }
        pass(1_000)
        assertEquals(spot(0, 157).y, feet("it") - 1f, 3f * PX)
        repeat(30) { pass(500); assertEquals(112f, column("it"), 0.6f) }
    }

    @Test
    fun `it walks to one that is further away as well, and whoever looks goes along`() = runComposeUiTest {
        paints()
        thinksOf(262, 156)
        walksTo(262) { assertTrue(inView("it"), "they see all of its way") }
        settle()
        assertTrue(inView("it"))
        repeat(30) { pass(500); assertTrue(abs(column("it") - 262) < 0.6f && inView("it")) }
        // They are free to go: it comes along with them again.
        press(Key.MoveHome)
        watch(12_000, "it is with them") { inView("it") && column("it") < 110 }
    }

    @Test
    fun `whoever goes somewhere else meanwhile is not taken along`() = runComposeUiTest {
        paints()
        thinksOf(262, 156)
        watch(6_000, "on its way") { column("it") > 165 }
        press(Key.MoveHome)
        val silo = left("silo")
        watch(12_000, "it is with them") { inView("it") && column("it") < 110 }
        repeat(20) { pass(500); assertEquals(silo, left("silo")); assertTrue(inView("it")) }
    }

    @Test
    fun `in a window of another size it goes on there, and they with it`() = runComposeUiTest {
        paints()
        thinksOf(262, 156)
        watch(6_000, "on its way") { column("it") > 175 }
        size = DpSize(420.dp, TALL.dp)
        pass(50)
        walksTo(262) { assertTrue(inView("it")) }
        repeat(10) { pass(500); assertTrue(abs(column("it") - 262) < 0.6f && inView("it")) }
    }

    @Test
    fun `on its way it thinks again, and goes to that place`() = runComposeUiTest {
        far = true
        roams = listOf(0, 420)
        paints()
        thinksOf(262, 156)
        watch(6_000, "on its way") { column("it") > 175 }
        thinksOf(330, 156)
        walksTo(330) { assertTrue(inView("it")) }
        // The first one is in view as it sets off, and the next is not.
        thinksOf(300, 156)
        watch(6_000, "on its way") { column("it") < 315 }
        thinksOf(200, 156)
        walksTo(200) { assertTrue(inView("it")) }
        repeat(10) { pass(500); assertTrue(abs(column("it") - 200) < 0.6f && inView("it")) }
    }

    @Test
    fun `through the rain it goes under its umbrella, and shuts that where it is dry`() = runComposeUiTest {
        weather = GardenPicture.RAIN
        over = umbrella
        paints()
        until("its umbrella") { there("over") }
        // Beneath the branches it needs none.
        over = null
        thinksOf(112, 156)
        walksTo(112) { if (abs(column("it") - 112) > 1.5f) assertTrue(there("over"), "in the rain at ${column("it")}") }
        pass(50)
        assertFalse(there("over"))
        repeat(10) { pass(300); assertFalse(there("over")) }
    }

    @Test
    fun `whoever reads something there stays with that`() = runComposeUiTest {
        paints()
        tap("elder2")
        assertTrue(visit.card is GardenCard.Elder)
        val silo = left("silo")
        thinksOf(262, 156)
        repeat(20) { pass(400); assertEquals(silo, left("silo")) }
        assertTrue(there("it") && inView("it"), "and it stays with them")
    }

    @Test
    fun `whoever comes back hours later does not see it leave for where it has been for long`() = runComposeUiTest {
        paints()
        open = false
        settle()
        passed += 3 * 60 * 60_000L
        stand = listOf(262, 156)
        open = true
        until("the picture") { there("silo") }
        until("how it is now") { keeper.state.value.land!!.stand == stand }
        val silo = left("silo")
        repeat(20) { pass(400); assertEquals(silo, left("silo")) }
        assertTrue(inView("it"), "it is with them")
    }

    // ------------------------------------------------------------ and its ball

    /** Its foot is half a pixel to the left of the middle of it. */
    private fun ComposeUiTest.lies() = column("ball.it") - 0.5f

    @Test
    fun `its ball does not jump there before it`() = runComposeUiTest {
        toys = true
        paints()
        until("its ball") { there("ball.it") }
        assertEquals(ball.first.toFloat(), lies(), 0.4f)
        laid = 138 to 164
        thinksOf(112, 156)
        walksTo(112) { assertEquals(ball.first.toFloat(), lies(), 0.4f) }
        repeat(10) { pass(500); assertEquals(ball.first.toFloat(), lies(), 0.4f) }
        // It is there the next time they come.
        open = false
        settle()
        open = true
        until("its ball") { there("ball.it") }
        assertEquals(138f, lies(), 0.4f)
        assertFalse(there("playing"))
    }

    @Test
    fun `where nobody looks it is beside it again`() = runComposeUiTest {
        toys = true
        far = true
        paints()
        until("its ball") { there("ball.it") }
        press(Key.MoveEnd)
        laid = 138 to 164
        thinksOf(112, 156)
        until("the ball beside it") { abs(lies() - 138) < 0.4f }
        // Out of their view, and to where they look: that is before their eyes as well.
        laid = 850 to 160
        thinksOf(820, 154)
        repeat(20) { pass(200); assertEquals(138f, lies(), 0.4f) }
    }
}
