package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenSaid
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/**
 * What Huginn and the buddy tell each other about the day, sign by sign: each of them is there for a while, with a moment between
 * two, and after the last there is nothing for longer, and then all of it once more.
 */
object HuginnTalk {
    /** So long after both are there they begin. */
    const val FIRST_MS = 1_200L
    const val EACH_MS = 1_800L
    const val BETWEEN_MS = 700L
    const val AGAIN_MS = 14_000L

    /**
     * Goes on until it is cancelled. What is said just as there is something else to tell is said to its end, and then they begin with that.
     *
     * @param all what there is to tell by now, and whatever takes its place
     * @param has whether a sign can be shown: one that cannot is left out
     * @param says hears of each as it is there, and null once it is over
     * @param over hears that all of it has been said, or that there is nothing of it that could be shown
     */
    suspend fun goOn(all: Flow<List<GardenSaid>>, has: suspend (GardenSaid) -> Boolean, over: () -> Unit = {}, says: (GardenSaid?) -> Unit) {
        delay(FIRST_MS)
        while (true) {
            val told = all.first { it.isNotEmpty() }
            val some = told.filter { has(it) }
            var new = false
            for ((n, one) in some.withIndex()) {
                says(one)
                try { delay(EACH_MS) } finally { says(null) }
                if (n == some.lastIndex) over()
                new = all.changes(told, if (n < some.lastIndex) BETWEEN_MS else AGAIN_MS)
                if (new) break
            }
            if (some.isEmpty()) {
                over()
                new = all.changes(told, AGAIN_MS)
            }
            if (new) delay(BETWEEN_MS)
        }
    }

    /** Whether there is something else than [told] to tell within so many milliseconds, by the same clock as all the rest. */
    private suspend fun Flow<List<GardenSaid>>.changes(told: List<GardenSaid>, ms: Long): Boolean = merge(filter { it != told }.map { true }, flow { delay(ms); emit(false) }).first()
}
