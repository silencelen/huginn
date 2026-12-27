package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenPicture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A trip falls due while they are in the garden: wherever they look just then, they see it pack, wave and go. */
@OptIn(ExperimentalTestApi::class)
class GardenLeavesSeenTest : GardenRig() {
    private fun BuddyState.stands() = copy(view = view!!.copy(buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = "idle", mood = "content", energy = 64))))
    private fun left() = asked.any { it.endsWith("/left") }

    /** The client asks again until that is here, before another frame of the page. */
    private fun has(what: String, there: () -> Boolean) {
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (!there()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3) }
    }

    private fun ComposeUiTest.begins() {
        far = true
        show()
        until("it") { there("it") && keeper.state.value.garden != null }
    }

    /** Every frame with its bundle, until it is on its way, or for so many of them. */
    private fun ComposeUiTest.isSeenLeaving(name: String, most: Int = Int.MAX_VALUE, look: (Long) -> Unit = {}) {
        val from = mainClock.currentTime
        var packs = 0
        var unseen = 0
        while (!left() && packs < most) {
            check(mainClock.currentTime - from < 60_000) { "$name: it has not left within a minute, after $packs frames with its bundle" }
            mainClock.advanceTimeByFrame()
            look(mainClock.currentTime - from)
            if (there("pack")) { packs++; if (there("it") && !inView("it")) unseen++ }
        }
        assertTrue(packs > 60, "$name: it packs, and waves: $packs frames")
        assertEquals(0, unseen, "$name: of $packs frames with its bundle they do not see it in so many")
    }

    /** It is in at its window for the rain, and they have been taken there. The server says of a trip and of where it is now one after the other. */
    private fun fromTheWindow(name: String, outAfter: Long, pulls: Int = 0) = runComposeUiTest {
        begins()
        // What the garden says from its second answer on has come to be while they were there.
        val reads = keeper.state.value.reads
        has("another answer") { keeper.state.value.reads > reads }
        pass(100)
        weather = GardenPicture.RAIN
        atHome = GardenBusy("watches", at = listOf(220, 154), inside = GardenInside("library", listOf(PART + 70, 154), "sun"))
        buddy.value = there.stands().let { it.copy(view = it.view!!.copy(busy = BuddyBusy("watches"))) }
        has("where it is") { keeper.state.value.garden?.busy?.inside != null }
        watch(40_000, "it is in there", look = { Thread.sleep(1) }) { !there("it") }
        if (pulls != 0) pull(pulls)
        pass(3_000)
        if (outAfter < 0) { buddy.value = there.stands(); pass(-outAfter) }
        atHome = null
        trip = packs
        has("its bundle") { keeper.state.value.going() != null }
        var out = outAfter < 0
        isSeenLeaving(name) { if (!out && it >= outAfter) { out = true; buddy.value = there.stands() } }
    }

    @Test fun `it comes out at the door and leaves from there`() = fromTheWindow("both at once", 0)
    @Test fun `it is known to be out before its trip is`() = fromTheWindow("out first", -300)
    @Test fun `its trip is known before it is out`() = fromTheWindow("the trip first", 300)
    @Test fun `they have walked past the window a little`() = fromTheWindow("a little further", 0, 30)
    @Test fun `they have walked past the window as far as the door is out of view`() = fromTheWindow("much further", 0, 70)
    @Test fun `they have walked back from the window`() = fromTheWindow("on the way home", 0, -30)

    /** They have walked on, it comes after them, and they are taken back to where it leaves from. The view goes past it on the way, and that is no time to begin. */
    private fun asTheViewGoesPast(ms: Long) = runComposeUiTest {
        begins()
        pass(1_500)
        repeat(3) { pull(100) }
        pass(ms)
        trip = packs
        has("its bundle") { keeper.state.value.going() != null }
        isSeenLeaving("after $ms ms", most = 150)
    }

    @Test fun `the view goes past it - 100 ms`() = asTheViewGoesPast(100)
    @Test fun `the view goes past it - 116 ms`() = asTheViewGoesPast(116)
    @Test fun `the view goes past it - 132 ms`() = asTheViewGoesPast(132)
    @Test fun `the view goes past it - 276 ms`() = asTheViewGoesPast(276)
    @Test fun `the view goes past it - 308 ms`() = asTheViewGoesPast(308)
    @Test fun `the view goes past it - 340 ms`() = asTheViewGoesPast(340)
}
