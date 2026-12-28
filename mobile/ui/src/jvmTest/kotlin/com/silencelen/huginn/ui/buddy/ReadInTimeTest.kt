package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyLine
import kotlin.test.Test
import kotlin.test.assertEquals

/** How long what it says beside a list has to be before somebody. */
@OptIn(ExperimentalTestApi::class)
class ReadInTimeTest {
    private val read = mutableListOf<Long>()
    private var line by mutableStateOf<BuddyLine?>(BuddyLine(3, 0, "All green."))
    private var attended by mutableStateOf(true)
    private var inFront by mutableStateOf(true)
    private val window = object : WindowInfo { override val isWindowFocused get() = inFront }
    private val takes = BESIDE_MS + 60 * "All green.".length

    private fun shown(test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent { CompositionLocalProvider(LocalWindowInfo provides window) { ReadInTime(line, attended) { read += it } } }
        mainClock.advanceTimeByFrame()
        test()
    }

    private fun ComposeUiTest.pass(ms: Long) { mainClock.advanceTimeBy(ms); waitForIdle() }

    /** Something changes, and that is on the screen before any more time passes: one long step of this clock is one picture. */
    private fun ComposeUiTest.now(change: () -> Unit) { change(); waitForIdle(); mainClock.advanceTimeByFrame(); waitForIdle() }

    @Test
    fun `it has been read when it was there for long enough, and once`() = shown {
        pass(takes - 500)
        assertEquals(listOf(), read)
        pass(1_000)
        assertEquals(listOf(3L), read)
        pass(5 * takes)
        assertEquals(listOf(3L), read)
    }

    @Test
    fun `the next one has a time of its own, and none has while nobody is there`() = shown {
        pass(takes - 500)
        now { line = BuddyLine(4, 0, "All green.") }
        pass(takes - 500)
        assertEquals(listOf(), read)
        now { attended = false }
        pass(5 * takes)
        assertEquals(listOf(), read)
        now { attended = true }
        pass(takes + 500)
        assertEquals(listOf(4L), read)
        now { line = null }
        pass(5 * takes)
        assertEquals(listOf(4L), read)
    }

    @Test
    fun `in a window in the back it waits, and has all its time again as that comes to the front`() = shown {
        pass(takes - 500)
        now { inFront = false }
        pass(5 * takes)
        assertEquals(listOf(), read)
        now { inFront = true }
        pass(takes - 500)
        assertEquals(listOf(), read)
        pass(1_000)
        assertEquals(listOf(3L), read)
    }
}
