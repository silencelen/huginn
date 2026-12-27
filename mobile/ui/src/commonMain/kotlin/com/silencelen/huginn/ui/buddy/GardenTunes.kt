package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.TuneVoice
import com.silencelen.huginn.ui.bars
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The tune somebody listens to in the music hall, one at a time. It goes on while they look at something else in the
 * hall, and ends with it: whoever leaves the hall, or the garden, has left the tune as well.
 */
@Stable
class GardenTunes(private val player: TunePlayer) {
    /** The work it is. Null: it is quiet. */
    var on: String? by mutableStateOf(null)
        private set

    /** The sixteenth that is heard, counted from 0. Before the first of them: -1. */
    var beat: Int by mutableIntStateOf(-1)
        private set

    /** Its notes that sound. */
    internal var bars: List<TuneBar> = emptyList()
        private set

    /** The work that nothing was heard of here, until they go on or try again. */
    var silent: String? by mutableStateOf(null)
        private set

    private var job: Job? = null
    private var run: TuneRun? = null

    /** Plays [work] from its beginning, for as long as [scope] is there, on what it was made for or by another [voice]. */
    fun play(work: GardenWork, scope: CoroutineScope, voice: TuneVoice = TuneVoice.of(work.instrument)) {
        stop()
        on = work.id
        val notes = work.bars()
        bars = notes
        job = scope.launch {
            val turn = coroutineContext[Job]
            var mine: TuneRun? = null
            try {
                val samples = withContext(Dispatchers.Default) { TuneSound.samples(notes, voice) }
                // Whoever has had enough meanwhile hears nothing of it: what has begun is ended below.
                withContext(Dispatchers.Default + NonCancellable) { mine = player.play(samples) }
                val now = mine
                if (now == null) silent = work.id
                run = now
                // A device may stop counting a little before the end. ⚠ By the clock that the looks go by as well: withTimeout has one of its own here.
                val late = launch { delay(samples.size * 1_000L / TuneSound.RATE + LATE_MS) }
                while (late.isActive) {
                    val heard = now?.heard() ?: break
                    beat = (heard / TuneSound.RATE.toDouble() / TuneSound.STEP).toInt()
                    delay(LOOK_MS)
                }
                late.cancel()
            } finally {
                mine?.stop()
                // Another one may be on already, or this one once more.
                if (job === turn) { job = null; run = null; on = null; beat = -1 }
            }
        }
    }

    fun stop() {
        run?.stop()
        run = null
        job?.cancel()
        job = null
        on = null
        beat = -1
        silent = null
    }

    private companion object {
        const val LOOK_MS = 25L
        const val LATE_MS = 1_500L
    }
}
