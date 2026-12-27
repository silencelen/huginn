package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Its bundle is packed, and there is something new to take to its house: both fall due while they look on. */
@OptIn(ExperimentalTestApi::class)
class GardenBothDueTest : GardenRig() {
    private fun order() = asked.filter { it.endsWith("/carried") || it.endsWith("/left") }.map { it.substringAfterLast('/') }

    /** The client asks again until all of that is here, before another frame of the page. */
    private fun has(what: String, there: () -> Boolean) {
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (!there()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3) }
    }

    /** Now both are due, and first it takes what is new to its house, before their eyes. Then it leaves, and they see that as well. */
    private fun ComposeUiTest.takesThatFirst() {
        news = mapOf("w9" to false)
        trip = packs
        has("both") { keeper.state.value.run { going() != null && errand() != null } }
        var carried = false
        watch(40_000, "that is in there") { carried = carried || there("held") && inView("held"); order().isNotEmpty() }
        assertEquals(listOf("carried"), order())
        assertTrue(carried, "in its hands, and seen")
        var packs = 0
        var unseen = 0
        watch(40_000, "it is on its way", { if (there("pack")) { packs++; if (there("it") && !inView("it")) unseen++ } }) { order().size == 2 }
        assertEquals(listOf("carried", "left"), order())
        assertTrue(packs > 60, "it packs, and waves: $packs frames")
        assertEquals(0, unseen, "of $packs frames with its bundle they do not see it in so many")
    }

    @Test
    fun `it takes what is new to its house first and sets out then`() = runComposeUiTest {
        far = true
        show()
        until("it") { there("it") && keeper.state.value.garden != null }
        pass(1_500)
        takesThatFirst()
    }

    @Test
    fun `it does so from where they are with it as well`() = runComposeUiTest {
        far = true
        show()
        until("it") { there("it") && keeper.state.value.garden != null }
        pass(1_500)
        // They have gone along, and it has come after them.
        pull(100)
        settle()
        watch(20_000, "it has come after them") { column("it") > stand[0] + 60 }
        pass(4_000)
        takesThatFirst()
    }

    @Test
    fun `it does not set out while the picture of what is new is on its way`() = runComposeUiTest {
        far = true
        show()
        until("it") { there("it") && keeper.state.value.garden != null }
        pass(1_500)
        // Its bundle has been there since the evening before. What it is to take to its house has only just been made.
        lacks = setOf("work")
        news = mapOf("w9" to false)
        trip = packs
        has("its bundle, and the news") { keeper.state.value.run { going() != null && news.any { it.id == "w9" } } }
        repeat(300) { mainClock.advanceTimeByFrame(); assertFalse(there("pack"), "it takes up its bundle, in frame $it") }
        assertEquals(emptyList(), order())
        lacks = emptySet()
        takesThatFirst()
    }
}
