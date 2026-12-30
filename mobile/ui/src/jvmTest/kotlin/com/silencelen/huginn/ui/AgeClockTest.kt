package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The ages in the lists go on by themselves, from one clock that wakes only when one of them says something else. */
@OptIn(ExperimentalTestApi::class)
class AgeClockTest {
    private val start = 1_760_000_000_000L
    /** Each list this row is drawn, by its time. */
    private val drawn = mutableMapOf<Long, Int>()

    @Composable
    private fun Row(atMs: Long) {
        val now = ageNow(start, atMs)
        SideEffect { drawn[atMs] = (drawn[atMs] ?: 0) + 1 }
        Text(TimeWords.agoMs(atMs, now))
    }

    private var asleep = 0L
    private fun ComposeUiTest.clock() = AgeClock { start + mainClock.currentTime + asleep }
    private fun ComposeUiTest.count(words: String) = onAllNodesWithText(words).fetchSemanticsNodes().size
    /** In steps, as the time goes: the clock sets itself for the next age only once it has looked. */
    private fun ComposeUiTest.pass(ms: Long) { repeat((ms / 1_000).toInt()) { mainClock.advanceTimeBy(1_000) } }

    private fun shows(rows: List<Long>, see: MutableStateFlow<Boolean> = MutableStateFlow(true), test: ComposeUiTest.(AgeClock, androidx.compose.runtime.MutableState<List<Long>>) -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        val clock = clock()
        val all = mutableStateOf(rows)
        setContent {
            LaunchedEffect(clock) { clock.runs(see) }
            CompositionLocalProvider(LocalAgeClock provides clock) { Column { for (at in all.value) key(at) { Row(at) } } }
        }
        mainClock.advanceTimeBy(100)
        test(clock, all)
    }

    private val min = 60_000L

    @Test
    fun `an age goes on by itself and only its own row is drawn again`() {
        val two = start - 2 * min - 30_000
        val hours = start - 5 * 60 * min - min / 2
        shows(listOf(two, hours)) { clock, _ ->
            assertEquals(listOf(1, 1), listOf(count("2m ago"), count("5h ago")))
            val before = clock.looked
            pass(25_000)
            assertEquals(listOf(1, before), listOf(count("2m ago"), clock.looked), "nothing has changed yet, so nothing has woken")
            pass(10_000)
            assertEquals(listOf(1, before + 1), listOf(count("3m ago"), clock.looked))
            pass(3 * min)
            assertEquals(listOf(1, before + 4), listOf(count("6m ago"), clock.looked), "once for each minute that it says")
            assertEquals(mapOf(two to 5, hours to 1), drawn)
        }
    }

    @Test
    fun `a day does not wake it each minute and an empty screen never`() {
        shows(listOf(start - 50 * 60 * min)) { clock, all ->
            val before = clock.looked
            pass(60 * min)
            assertEquals(before, clock.looked)
            all.value = emptyList()
            mainClock.advanceTimeBy(100)
            pass(24 * 60 * min)
            assertTrue(clock.looked <= before + 1, "${clock.looked}")
        }
    }

    @Test
    fun `what comes later and what is sooner than all others is seen`() {
        shows(listOf(start - 50 * 60 * min)) { clock, all ->
            all.value += (1..200L).map { start - it * 1_000 }
            mainClock.advanceTimeBy(100)
            assertEquals(200 - 59, count("1m ago") + count("2m ago") + count("3m ago"))
            assertTrue(clock.looked <= 3, "two hundred rows at once are one look, not ${clock.looked}")
            pass(min)
            assertEquals(59, count("1m ago"))
            // Nobody is told of a row that has gone.
            all.value = all.value.take(1)
            mainClock.advanceTimeBy(100)
            val before = clock.looked
            pass(10 * min)
            assertTrue(clock.looked <= before + 1, "${clock.looked - before}")
        }
    }

    @Test
    fun `behind a screen that is off nothing goes on and it is right at once when that is on`() {
        val see = MutableStateFlow(true)
        shows(listOf(start - 10_000), see) { clock, _ ->
            see.value = false
            mainClock.advanceTimeBy(100)
            val before = clock.looked
            pass(20 * min)
            assertEquals(listOf(1, before), listOf(count("just now"), clock.looked))
            see.value = true
            mainClock.advanceTimeBy(100)
            assertEquals(1, count("20m ago"))
        }
    }

    @Test
    fun `a computer that slept is right as soon as it is looked at`() {
        shows(listOf(start - 10_000)) { clock, _ ->
            asleep = 3 * 60 * min
            mainClock.advanceTimeBy(100)
            assertEquals(1, count("just now"), "nobody has told it")
            clock.look()
            mainClock.advanceTimeBy(100)
            assertEquals(1, count("3h ago"))
        }
    }

    @Test
    fun `without a clock an age is said for the time it is given`() = runComposeUiTest {
        setContent { Row(start - 3 * min) }
        assertEquals(1, count("3m ago"))
    }
}
