package com.silencelen.huginn.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.time.Clock

/**
 * The one clock of all the ages on the screen: "2m" becomes "3m" by itself.
 *
 * It knows of each age that is shown when that says something else, sleeps until the first of them does, and has only that one drawn
 * anew. So with a list of days it wakes once a day, with no age on the screen it does not wake at all, and nothing is drawn because a
 * second is over.
 *
 * The program runs it once ([runs]), where it draws, and gives it to everything in it ([LocalAgeClock]).
 */
class AgeClock(private val wall: () -> Long = { Clock.System.now().toEpochMilliseconds() }) {
    /** What is drawn with an age in it, one row for the most part. */
    internal class Shown {
        /** Composition reads this: counted up, it draws the row again, and nothing beside it. */
        val again = mutableIntStateOf(0)
        var due = NEVER
        var next: (Long) -> Long? = { null }

        fun dueFrom(now: Long) { due = next(now)?.let { now + it.coerceAtLeast(1) } ?: NEVER }
    }

    private val shown = LinkedHashSet<Shown>()
    private val sooner = Channel<Unit>(Channel.CONFLATED)
    private var until = NEVER

    /** How often it has looked, for the tests. */
    var looked: Int = 0
        private set

    fun nowMs(): Long = wall()

    /** Has it look now: the computer slept, and the time it slept was not counted. */
    fun look() { sooner.trySend(Unit) }

    internal fun shows(age: Shown, now: Long, next: (Long) -> Long?) {
        age.next = next
        age.dueFrom(now)
        shown += age
        if (age.due < until) look()
    }

    internal fun leaves(age: Shown) { shown -= age }

    /** Goes on for as long as the program draws, and rests while nobody can [see] it. */
    suspend fun runs(see: StateFlow<Boolean> = ALWAYS): Nothing {
        while (true) {
            see.first { it }
            sooner.tryReceive()
            looked++
            val now = wall()
            for (age in shown) if (age.due <= now) {
                age.again.intValue++
                age.dueFrom(now)
            }
            until = shown.minOfOrNull { it.due } ?: NEVER
            val told = merge(sooner.receiveAsFlow(), see.filter { !it }.map { }).map { true }
            // A list that comes up says so row by row: one look is enough for all of them.
            if ((if (until == NEVER) told else merge(told, flow { delay((until - wall()).coerceAtLeast(1)); emit(false) })).first()) delay(TOGETHER_MS)
        }
    }

    private companion object {
        const val NEVER = Long.MAX_VALUE
        const val TOGETHER_MS = 50L
        val ALWAYS: StateFlow<Boolean> = MutableStateFlow(true)
    }
}

/** The clock of the ages, or none: then each is said once, for the time it is given, as in a picture or a test of one list. */
val LocalAgeClock = staticCompositionLocalOf<AgeClock?> { null }

/**
 * The time to say the ages of [atMs] with. It is another one as soon as one of them says something else, and what called this is drawn
 * anew then: so call it in the one row that shows them, not around a list.
 *
 * @param nowMs the time where no clock runs
 */
@Composable
fun ageNow(nowMs: Long, vararg atMs: Long?): Long = ageNow(nowMs) { now -> atMs.mapNotNull { TimeWords.nextIn(it, now) }.minOrNull() }

/** The same for words of another kind: after [next] milliseconds they are no longer the same, null for never. */
@Composable
fun ageNow(nowMs: Long, next: (now: Long) -> Long?): Long {
    val clock = LocalAgeClock.current ?: return nowMs
    val age = remember(clock) { AgeClock.Shown() }
    age.again.intValue
    val now = clock.nowMs()
    SideEffect { clock.shows(age, now, next) }
    DisposableEffect(clock, age) { onDispose { clock.leaves(age) } }
    return now
}
