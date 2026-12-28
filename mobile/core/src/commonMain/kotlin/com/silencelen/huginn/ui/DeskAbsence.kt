package com.silencelen.huginn.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the buddy's person has only just come back to this computer, after so long that they are told of all there is at once. It
 * hears of that from each look round ([saw]), and notices by itself that the computer has slept ([watch]): then all that came meanwhile comes
 * only once somebody is there again.
 *
 * @param now in milliseconds of a clock that only goes forward, and may stand still while the computer sleeps
 * @param wall by the clock on the wall, which does not
 */
class DeskAbsence(private val now: () -> Long, private val wall: () -> Long = now) {
    private val _gone = MutableStateFlow(false)

    /** Nobody was there at the last look. */
    val gone: StateFlow<Boolean> = _gone.asStateFlow()

    /** When somebody was last there, and until when it is known that nobody was. */
    private var leftAt: Long? = null
    private var knownAt = 0L

    /** When somebody was last seen to be at something that is not to be disturbed. Whoever sees a film touches nothing for hours. */
    private var filmAt = Long.MIN_VALUE

    /** When they had gone who are back with the last look, if that was for some minutes or more. */
    var wentAt: Long? = null
        private set

    /** When they came back, if that was after a long time. */
    private var backAt: Long? = null
    private var ticked = wall()
    private var tickedAt = now()

    /**
     * @param nobody as [DeskSight.nobody] has it
     * @param film somebody is there, and at something that is not to be disturbed
     * @return whether somebody is back with this look, after a long time
     */
    fun saw(nobody: Long?, film: Boolean = false): Boolean {
        slept()
        if (film) filmAt = now()
        _gone.value = nobody != null
        wentAt = null
        if (nobody != null) { left(nobody); return false }
        // Hours after that somebody may have been there for as long.
        wentAt = leftAt?.takeIf { now() - knownAt <= JUST_MS && now() - it >= SOME_MS }
        leftAt = null
        val long = wentAt?.let { now() - it >= LONG_MS } == true
        if (long) backAt = now()
        return long
    }

    /** Nobody can say how it looks there. If that goes on, nothing is kept back for whoever comes: nobody would notice that. */
    fun blind() { if (now() - knownAt > JUST_MS) _gone.value = false }

    /** They were away for long, and are back since a moment ago. */
    val back: Boolean get() = backAt?.let { now() - it <= JUST_MS } == true

    /** Whoever has come back has been told. */
    fun told() { backAt = null }

    /** Has it noticed that this computer slept, for as long as this goes on. */
    suspend fun watch() { while (true) { slept(); delay(TICK_MS) } }

    private fun slept() {
        val gap = wall() - ticked
        val before = tickedAt
        ticked += gap
        tickedAt = now()
        if (gap >= TICK_MS + LONG_MS) { filmAt = Long.MIN_VALUE; left(gap) }
        // They had gone before that, and nobody was there meanwhile either.
        else if (gap >= 2 * TICK_MS && before - knownAt <= JUST_MS) knownAt = now()
    }

    private fun left(ago: Long) {
        // Nobody has looked for a while, and somebody has been there since then: that was another time.
        if (now() - knownAt > JUST_MS && now() - ago > knownAt) leftAt = null
        leftAt = minOf(leftAt ?: Long.MAX_VALUE, maxOf(now() - ago, filmAt))
        knownAt = now()
    }

    companion object {
        /** So long is long. */
        const val LONG_MS = 10 * 60_000L

        /** And so long are some minutes: whoever has touched nothing since then is taken for gone. */
        const val SOME_MS = 5 * 60_000L

        /** And so long somebody has only just come back. */
        const val JUST_MS = 2 * 60_000L
        const val TICK_MS = 30_000L
    }
}
