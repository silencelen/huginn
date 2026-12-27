package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import com.silencelen.huginn.ui.GardenFit
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The view goes along with who walks to the tree, step by step. A finger that takes hold of the garden just then has it
 * to itself, and whoever goes along hears of that only a moment later: a step in between is refused.
 */
class GardenFollowTest {
    private val scroll = ScrollState(0)
    private val view = GardenView(GardenFit(pixel = 3, from = 0, across = 1000, crown = 0, top = 0, rows = 100), scroll, wide = 360, still = false)

    @Test
    fun `a step that a finger refuses is not the end of going along`() = runBlocking {
        var steps = 0
        val along = launch { while (true) { view.follow(300); steps++; yield() } }
        withTimeout(5_000) { while (steps == 0) yield() }

        val at = scroll.value
        assertTrue(at > 0, "it goes along: $at")
        val finger = launch { scroll.scroll(MutatePriority.UserInput) { awaitCancellation() } }
        withTimeout(5_000) { while (!scroll.isScrollInProgress) yield() }
        val held = scroll.value
        repeat(20) { yield() }
        assertEquals(held, scroll.value, "nobody pulls it out of their hand")
        assertTrue(along.isActive, "and it is not over with that")

        finger.cancelAndJoin()
        withTimeout(5_000) { while (scroll.value < view.centred(300.5f)) yield() }
        along.ends()
    }

    @Test
    fun `but whoever is to end does, also while it is held`() = runBlocking {
        val finger = launch { scroll.scroll(MutatePriority.UserInput) { awaitCancellation() } }
        withTimeout(5_000) { while (!scroll.isScrollInProgress) yield() }
        val along = launch { while (true) { view.follow(300); yield() } }
        yield()
        along.ends()
        finger.ends()
        assertEquals(0, scroll.value)
    }

    private suspend fun Job.ends() = withTimeout(5_000) { cancelAndJoin() }
}
