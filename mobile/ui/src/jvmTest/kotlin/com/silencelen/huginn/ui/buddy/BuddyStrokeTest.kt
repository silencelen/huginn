package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a finger on the buddy is taken for: it strokes it, or is only on its way over it. */
@OptIn(ExperimentalTestApi::class)
class BuddyStrokeTest {
    private val did = mutableListOf<String>()
    private var strokes = 0
    private val passed = mutableListOf<Offset>()
    private var fast: Velocity? = null
    private var rests by mutableStateOf(false)
    private var late by mutableStateOf(true)
    private var there by mutableStateOf(true)
    private var over by mutableStateOf(true)
    private val purr = object : BuddyPurr {
        override fun begins() { did += "purrs" }
        override fun ends() { did += "is still" }
    }
    /** So far a finger goes before that counts as going anywhere. */
    private val SLOP = 18f
    private val passes get() = Passing(late, by = { passed += it }, ends = { fast = it })

    /** It is a hundred by a hundred, in the middle of four hundred. */
    private fun onIt(test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalBuddyPurr provides purr, LocalDensity provides Density(1f)) {
                Box(Modifier.size(400.dp).testTag("page")) {
                    if (there) Box(
                        Modifier.offset(150.dp, 150.dp).size(100.dp).pointerInput(Unit) { detectTapGestures { did += "tapped" } }
                            .strokable("it", passes, rests, over = { over }, onHold = { did += if (it) "held" else "let go" }, onLaid = { did += "laid" }) { strokes++ },
                    )
                }
            }
        }
        pass(50)
        test()
    }
    private fun ComposeUiTest.pass(ms: Long) { val end = mainClock.currentTime + ms; while (mainClock.currentTime < end) mainClock.advanceTimeByFrame() }
    private fun ComposeUiTest.puts(x: Float = 200f, y: Float = 200f) = onNodeWithTag("page").performTouchInput { down(Offset(x, y)) }

    /** The finger goes so far in so many steps, one a frame. */
    private fun ComposeUiTest.goes(x: Float, y: Float = 0f, steps: Int = 10) { onNodeWithTag("page").performTouchInput { repeat(steps) { moveBy(Offset(x / steps, y / steps), delayMillis = 16) } }; mainClock.advanceTimeByFrame() }
    private fun ComposeUiTest.lifts() { onNodeWithTag("page").performTouchInput { up() }; pass(50) }

    @Test
    fun `one that is quickly over it takes with it what is behind it`() = onIt {
        for ((x, y) in listOf(130f to 0f, -130f to 0f, 0f to 130f, 20f to -140f)) {
            passed.clear()
            fast = null
            puts()
            goes(x, y, steps = 8)
            lifts()
            val sum = passed.fold(Offset.Zero, Offset::plus)
            // All of its way but for the first of it, by which it is known that it goes anywhere, and only the one it set off on.
            val (right, down) = (if (y == 0f) x - sign(x) * SLOP else 0f) to (if (y == 0f) 0f else y - sign(y) * SLOP)
            assertTrue(abs(sum.x - right) < 1f && abs(sum.y - down) < 1f, "$x, $y: $passed")
            assertTrue(fast!!.let { if (y == 0f) it.x * x > 0 && it.y == 0f else it.y * y > 0 && it.x == 0f }, "$x, $y: $fast")
        }
        assertEquals(emptyList<String>() to 0, did.toList() to strokes)
    }

    @Test
    fun `one that is lifted at once on its way is not on it for its own sake`() = onIt {
        puts()
        goes(40f, steps = 4)
        lifts()
        assertEquals(40f - SLOP, passed.fold(0f) { all, it -> all + it.x }, 1f)
        assertTrue(fast!!.x > 100)
        assertEquals(emptyList<String>() to 0, did.toList() to strokes)
    }

    @Test
    fun `one that goes over it slowly strokes it for as long as it is there`() = onIt {
        puts(170f)
        goes(20f, steps = 10)
        assertEquals(0, strokes)
        goes(30f, steps = 20)
        assertEquals(listOf("purrs", "held") to 1, did.toList() to strokes)
        pass(3_000)
        assertEquals(2, did.size, "it need not go on: it is in its fur")
        lifts()
        assertEquals(listOf("is still", "let go"), did.drop(2).sorted())
        assertTrue(passed.isEmpty() && fast == null)
    }

    @Test
    fun `one that goes to and fro strokes it at once, up and down as well`() = onIt {
        for ((x, y) in listOf(36f to 0f, 0f to -36f)) {
            did.clear()
            puts()
            goes(x, y, steps = 3)
            goes(-x, -y, steps = 3)
            assertTrue("purrs" in did, "$x, $y")
            lifts()
            assertEquals(1, did.count { it == "is still" })
        }
        assertTrue(passed.isEmpty())
    }

    @Test
    fun `whoever turns round close beside it strokes it from there, and takes nothing along any more`() = onIt {
        for (steps in listOf(8, 40)) {
            passed.clear()
            did.clear()
            fast = null
            puts()
            goes(90f, steps = steps)
            assertTrue(passed.isNotEmpty())
            goes(-50f, steps = steps / 2)
            assertEquals(listOf("purrs", "held"), did.takeLast(2), "$did")
            assertEquals(Velocity.Zero, fast)
            passed.clear()
            repeat(3) { goes(-130f, steps = 20); goes(130f, steps = 20) }
            assertEquals("held", did.last())
            lifts()
            assertTrue(passed.isEmpty(), "$passed")
        }
    }

    @Test
    fun `whoever goes back a little on their way takes it along all the while`() = onIt {
        for ((x, y) in listOf(-90f to 0f, 0f to 90f)) {
            passed.clear()
            puts()
            goes(x, y, steps = 8)
            goes(-x / 3, -y / 3, steps = 4)
            goes(x, y, steps = 8)
            val sum = passed.fold(Offset.Zero, Offset::plus)
            assertEquals(x * 5 / 3 + y * 5 / 3 - sign(x + y) * SLOP, sum.x + sum.y, 1f, "$x, $y")
            lifts()
        }
        assertEquals(emptyList<String>() to 0, did.toList() to strokes)
    }

    @Test
    fun `a sheet that comes down with a finger goes up with it again`() = onIt {
        late = false
        pass(50)
        for (back in listOf(20f, 80f)) {
            passed.clear()
            fast = null
            puts()
            goes(0f, 90f, steps = 8)
            goes(0f, -back, steps = 8)
            assertEquals(null, fast, "nobody has let go of it")
            assertEquals(90f - SLOP - back, passed.fold(0f) { all, it -> all + it.y }, 1f)
            lifts()
            assertTrue(fast != null)
        }
        assertEquals(emptyList<String>() to 0, did.toList() to strokes)
    }

    @Test
    fun `whoever has gone further than that is on the way back when they turn round`() = onIt {
        puts()
        goes(130f, steps = 10)
        goes(-160f, steps = 12)
        lifts()
        assertEquals(emptyList<String>() to 0, did.toList() to strokes)
        assertEquals(-30f - SLOP, passed.fold(0f) { all, it -> all + it.x }, 1f)
    }

    @Test
    fun `a sheet does not come down with a hand that goes over its back`() = onIt {
        late = false
        pass(50)
        puts()
        goes(0f, 60f, steps = 40)
        assertEquals("held", did.last())
        goes(0f, 80f, steps = 30)
        assertEquals("is still", did.last { it != "let go" })
        lifts()
        assertTrue(passed.isEmpty() && fast == null)
        // One that is quickly over it was never there for its sake.
        puts()
        goes(0f, 130f, steps = 8)
        lifts()
        assertEquals(130f - SLOP, passed.fold(0f) { all, it -> all + it.y }, 1f)
    }

    @Test
    fun `it is stroked again each time its answer is over`() = onIt {
        over = false
        puts()
        goes(40f, steps = 40)
        assertEquals(1 to 0, did.count { it == "purrs" } to strokes)
        repeat(3) { n ->
            over = true
            pass(50)
            assertEquals(n + 1, strokes)
            over = false
            pass(1_300)
        }
        lifts()
        over = true
        pass(200)
        assertEquals(3, strokes)
    }

    @Test
    fun `where nothing moves and each answer is over at once it is stroked as often as elsewhere`() = onIt {
        puts()
        goes(40f, steps = 40)
        pass(3_000)
        assertTrue(strokes in 3..4, "$strokes")
    }

    @Test
    fun `beside it nothing is to be felt, and on it again there is`() = onIt {
        puts()
        goes(30f, steps = 10)
        goes(-30f, steps = 10)
        goes(80f, steps = 14)
        assertEquals("held", did.last(), "a hand is wider than its fur")
        goes(50f, steps = 8)
        assertEquals("is still", did.last { it != "let go" })
        goes(-110f, steps = 16)
        assertEquals("purrs", did.last { it != "held" })
        assertTrue(passed.isEmpty(), "whoever strokes it does not walk")
        lifts()
        assertEquals(2 to 2, did.count { it == "purrs" } to did.count { it == "is still" })
    }

    @Test
    fun `one that only lies on it strokes it where nothing else comes of that`() = onIt {
        puts()
        pass(1_500)
        assertEquals(emptyList(), did.toList(), "here it is picked up")
        lifts()
        did.clear()
        rests = true
        pass(50)
        puts()
        pass(300)
        assertEquals(emptyList(), did.toList())
        pass(400)
        assertTrue("purrs" in did && strokes == 1)
        lifts()
        assertEquals(1, did.count { it == "laid" }, "whoever presses long has pressed it as well")
        assertTrue("tapped" !in did, "but it is petted already: $did")
        did.clear()
        puts()
        pass(700)
        goes(30f)
        lifts()
        assertTrue("purrs" in did && "tapped" !in did && "laid" !in did && passed.isEmpty(), "$did")
    }

    @Test
    fun `one that rests on it before it goes along is on its way all the same`() = onIt {
        puts()
        pass(300)
        goes(-130f, steps = 8)
        assertEquals(SLOP - 130, passed.fold(0f) { all, it -> all + it.x }, 1f)
        lifts()
        assertEquals(emptyList<String>() to 0, did.toList() to strokes)
        assertTrue(fast!!.x < 0)
    }

    @Test
    fun `one that slowly goes on past it takes along what is behind it from there`() = onIt {
        for (rested in listOf(false, true)) {
            rests = rested
            passed.clear()
            did.clear()
            pass(50)
            puts()
            if (rested) pass(500)
            goes(-60f, steps = 40)
            assertTrue("purrs" in did && passed.isEmpty())
            goes(-100f, steps = 50)
            assertEquals("is still", did.last { it != "let go" })
            // It is off it twelve beside it: what it goes from there is what that goes.
            assertEquals(-98f, passed.fold(0f) { all, it -> all + it.x }, 3f)
            goes(150f, steps = 50)
            assertEquals(1, did.count { it == "purrs" }, "that goes along as it comes back over it")
            assertEquals(52f, passed.fold(0f) { all, it -> all + it.x }, 3f)
            lifts()
        }
    }

    @Test
    fun `a tap is a tap, and a cursor strokes nobody`() = onIt {
        rests = true
        pass(50)
        puts()
        pass(80)
        lifts()
        assertEquals(listOf("tapped"), did.toList())
        did.clear()
        onNodeWithTag("page").performMouseInput { moveTo(Offset(180f, 200f)); press(); repeat(30) { moveBy(Offset(if (it % 10 < 5) 5f else -5f, 0f), delayMillis = 16) }; release() }
        pass(100)
        assertEquals(emptyList<String>() to 0, did.filter { it != "tapped" } to strokes)
    }

    @Test
    fun `with a second finger they come closer, and whoever has gone meanwhile purrs no more`() = onIt {
        puts()
        goes(40f, steps = 40)
        assertEquals("held", did.last())
        onNodeWithTag("page").performTouchInput { down(1, Offset(210f, 160f)) }
        pass(50)
        assertTrue("is still" in did)
        onNodeWithTag("page").performTouchInput { up(1); up(0) }
        pass(50)
        did.clear()
        // One that was only on its way stops where it is.
        puts()
        goes(-130f, steps = 8)
        fast = null
        onNodeWithTag("page").performTouchInput { down(1, Offset(210f, 160f)) }
        pass(50)
        assertEquals(Velocity.Zero, fast)
        onNodeWithTag("page").performTouchInput { up(1); up(0) }
        pass(50)
        did.clear()
        puts()
        goes(40f, steps = 40)
        there = false
        pass(50)
        assertEquals(listOf("purrs", "held", "is still", "let go"), did.take(2) + did.drop(2).sorted())
    }
}
