package com.silencelen.huginn.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Who of the small sounds is heard where there is too much of it. No more than [MOST] of them are at once: for another one the one gives way
 * that has gone on for longest, of those whose turn is last ([SoundTurn]). None is heard twice in a moment, while something big is heard
 * nothing begins by itself, and of two that are a whole tune the second one waits for the end of the first ([waits]). Anybody may ask from any thread.
 *
 * @param now a clock in milliseconds that only goes forward
 */
class SoundOrder(private val now: () -> Long) {
    /** The place of one that is heard, and which is [what]. [tune]: there is never more than one of those. */
    class Place internal constructor(internal val what: Any, val turn: SoundTurn, internal val tune: Boolean) {
        private val way = MutableStateFlow<(() -> Unit)?>(null)

        /** Somebody else has it by now. */
        val gone: Boolean get() = way.value === GONE

        /** What it does as somebody else needs its place: at once, where that has been so already. */
        fun gives(way: () -> Unit) { if (!this.way.compareAndSet(null, way)) way() }
        internal fun goes() { way.getAndUpdate { GONE }?.invoke() }

        private companion object { val GONE: () -> Unit = {} }
    }

    /** One that waits for the end of another one. */
    private class Waiting(val what: Any)

    /** Those that are heard, in the order in which they have come, those of them something steps back for, when each was asked for last, and who comes next. */
    private data class All(val on: List<Place> = emptyList(), val fills: Set<Place> = emptySet(), val last: Map<Any, Long> = emptyMap(), val next: Waiting? = null) {
        operator fun minus(place: Place?) = if (place == null) this else copy(on = on - place, fills = fills - place)
    }
    private val all = MutableStateFlow(All())

    /** Something is heard that somebody has done or waited for: what goes on behind it steps back. */
    val fills: Flow<Boolean> = all.map { it.fills.isNotEmpty() }.distinctUntilChanged()

    /** So many are heard now. */
    val many: Int get() = all.value.on.size

    /**
     * A place for one whose [turn] it is, and which is [what]. Null: there is none for it now.
     *
     * @param fills what goes on behind it steps back at once. If not, it does once somebody says so ([fills])
     * @param instead the place it is to have where that is its own already: whoever has it knows that it is to go
     */
    fun comes(what: Any, turn: SoundTurn, fills: Boolean = turn != SoundTurn.ITSELF, instead: Place? = null): Place? = tries(Place(what, turn, tune = false), fills, instead)

    private fun tries(place: Place, fills: Boolean, instead: Place? = null): Place? {
        while (true) {
            val (all, t) = this.all.value to now()
            val was = all - instead
            if (was.last[place.what]?.let { t - it in 0 until AGAIN_MS } == true) return null
            if (place.turn == SoundTurn.ITSELF && was.on.any { it.turn == SoundTurn.BIG }) return null
            if (place.tune && was.on.any { it.tune }) return null
            val gives = if (was.on.size < MOST) null else was.on.minBy { it.turn }.also { if (it.turn > place.turn) return null }
            val new = (was - gives).let { it.copy(on = it.on + place, fills = if (fills) it.fills + place else it.fills, last = it.last.filterValues { at -> t - at in 0 until AGAIN_MS } + (place.what to t)) }
            if (!this.all.compareAndSet(all, new)) continue
            gives?.goes()
            return place
        }
    }

    /**
     * A place for a whole tune, which is [what]. As long as another one is heard it waits for the end of that, but for no longer than [WAITS_MS]: then it
     * has been too long ago. Null: that is so, or somebody has come later, who is heard instead.
     */
    suspend fun waits(what: Any): Place? {
        val me = Waiting(what)
        all.update { it.copy(next = me) }
        try {
            while (true) {
                val free = withTimeoutOrNull(WAITS_MS) { all.first { it.next !== me || it.on.none { one -> one.tune } } } ?: return null
                if (free.next !== me) return null
                tries(Place(what, SoundTurn.BIG, tune = true), fills = false)?.let { return it }
                // It has only just been heard, and nobody else was in its way.
                if (all.value.on.none { it.tune }) return null
            }
        } finally { all.update { if (it.next === me) it.copy(next = null) else it } }
    }

    /** From now on until it is over what goes on behind [place] steps back. */
    fun fills(place: Place) = all.update { if (place in it.on) it.copy(fills = it.fills + place) else it }

    /** That one is not heard any more. */
    fun ends(place: Place) = all.update { it - place }

    /** Whatever is heard of [what] goes, and none that waits as that comes any more. */
    fun goes(what: Any) {
        all.update { if (it.next?.what == what) it.copy(next = null) else it }
        all.value.on.filter { it.what == what }.forEach { it.goes() }
    }

    companion object {
        const val MOST = 3
        const val AGAIN_MS = 80L
        const val WAITS_MS = 3_000L
    }
}
