package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.SmallSound
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Plays small sounds through the computer's own sound output, each as soon as it is asked for: opening an output takes long, so a few
 * of them stay open. They do for as long as something small may be wanted at any moment ([ready]), and for a while after the last one.
 *
 * ⚠ WHAT AN OUTPUT HAS BEEN GIVEN IS HEARD. So it never has more than [AHEAD] of a sound, or that could not go softly in time.
 *
 * ⚠ ONE THAT IS OPEN MAY BE DEAD: somebody has taken it away. It says so by taking nothing, or it says nothing and never comes back. Such a one is
 * given up, and what it was to play is heard out of another one, if that has not begun yet: what has is over, and does not go on out of a loudspeaker.
 *
 * @param line an output for two ears that is not open yet
 * @param keeps so many milliseconds one stays open that nothing is heard from
 */
class DeskSmall(private val keeps: Long = KEEPS_MS, private val line: () -> SourceDataLine = { AudioSystem.getSourceDataLine(formatOf(2)) }) : TunePlayer {
    private val outputs = ArrayList<Output>()
    @Volatile private var soon = false

    /** Here it is looked after those that play. Closing one can take as long as it likes. */
    private val looks = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun play(samples: ShortArray): TuneRun? = play(SmallSound(samples))
    override fun play(sound: SmallSound, loud: Float): TuneRun? = play(sound, loud, Long.MAX_VALUE)
    override fun play(sound: SmallSound, loud: Float, within: Long): TuneRun? = if (sound.samples.isEmpty()) null else Run(sound, loud, within).takeIf { gives(it) }

    /** Has [run] played by one of them, or by a [new] one. False: there are too many. */
    private fun gives(run: Run, new: Boolean = false): Boolean {
        val out = synchronized(outputs) {
            // One that is open already goes first, and where all of them are at something there may be one more.
            (outputs.filter { it.free && !new }.maxByOrNull { it.open } ?: if (outputs.size < MOST) Output().also(outputs::add) else null)?.also { it.free = false }
        } ?: return false
        out.plays.put(run)
        return true
    }

    override fun ready(soon: Boolean) {
        this.soon = soon
        // The others are opened once more than these are wanted at once.
        if (soon) synchronized(outputs) { while (outputs.size < READY) outputs += Output() }
    }

    /** One output, and the thread that gives it what it plays. Where there is none, or it is taken away, what it was to play is not heard. */
    private inner class Output {
        val plays = LinkedBlockingQueue<Run>()

        /** It is at nothing, and open. Both are looked at by whoever holds [outputs]. */
        var free = true
        var open = false

        /** By the clock: when it has taken something last. */
        @Volatile private var took = 0L

        init { thread(isDaemon = true, name = "small-sounds", priority = Thread.MAX_PRIORITY) { lives() } }

        private fun lives() {
            var on: SourceDataLine? = null
            try {
                on = line().apply { open(formatOf(2), AHEAD * FRAME) }
                synchronized(outputs) { open = true }
                while (true) {
                    val run = plays.poll(keeps, TimeUnit.MILLISECONDS)
                    if (run == null) {
                        // Nobody gives it another one once it is not among them any more.
                        if (soon || !synchronized(outputs) { free.also { if (it) outputs.remove(this) } }) continue
                        return
                    }
                    if (run.waits() && !on.watched(run) { plays(run) }) {
                        synchronized(outputs) { outputs.remove(this) }
                        if (!run.anew() || !gives(run, new = true)) run.ends()
                        return
                    }
                    run.ends()
                    synchronized(outputs) { free = true }
                }
            } catch (_: Exception) {
                // A computer without any sound says so in more than one way.
                synchronized(outputs) { outputs.remove(this) }
                generateSequence { plays.poll() }.forEach { it.ends() }
            } finally {
                on?.close()
            }
        }

        /** Does [what] with [run]. An output that takes nothing for so long is closed meanwhile: whoever is waiting for it comes back then. */
        private fun SourceDataLine.watched(run: Run, what: SourceDataLine.() -> Boolean): Boolean {
            took = System.nanoTime()
            val watch = looks.launch {
                while (System.nanoTime() - took < STUCK_MS * 1_000_000) delay(STUCK_MS / 5)
                run.ends()
                synchronized(outputs) { outputs.remove(this@Output) }
                close()
            }
            return try { what() } catch (_: Exception) { false } finally { watch.cancel() }
        }

        /** False: it has not taken it, somebody has pulled it out. */
        private fun SourceDataLine.plays(run: Run): Boolean {
            start()
            // As much as it is to have at once: it would run dry at the beginning.
            var some = ByteArray(minOf(AHEAD * FRAME, bufferSize))
            var says = true
            while (true) {
                val many = run.next(some)
                if (many > 0 && write(some, 0, many) != many) return false
                took = System.nanoTime()
                run.begins()
                if (many < some.size) break
                some = if (some.size == SOME * FRAME) some else ByteArray(SOME * FRAME)
                says = says && hasRoom()
            }
            drain()
            stop()
            flush()
            return true
        }
    }

    /**
     * Waits until what it has is little enough. One that holds more than it was asked to would go on for too long. False: it does not say how
     * much it has. It takes as much as it can hold then.
     */
    private fun SourceDataLine.hasRoom(): Boolean { repeat(PATIENCE) { if (bufferSize - available() <= (AHEAD - SOME) * FRAME) return true; Thread.sleep(LOOKS_MS) }; return false }

    /** One sound on its way. Its samples are taken by the output's thread, and anybody may say that it is over. */
    private class Run(private val sound: SmallSound, private val loud: Float, private val within: Long) : TuneRun {
        private val frames = sound.samples.size / sound.channels
        private var at = 0
        @Volatile private var over = false

        /** From the moment it is to go, so many frames are left of it. */
        @Volatile private var left = Int.MAX_VALUE
        private var goes = 0

        /** By the clock: when it was asked for, and when it has begun. */
        private val asked = System.nanoTime()
        @Volatile private var began = 0L
        private var again = false

        /** Somebody still waits for it: nobody has said that it is over, and it is not too late for it. */
        fun waits(): Boolean = !over && (System.nanoTime() - asked) / 1_000_000 <= within

        /** An output has not taken it. It may be tried once more where nothing of it has been heard. */
        fun anew(): Boolean = (!again && began == 0L && waits()).also { again = true; at = 0 }

        fun begins() { if (began == 0L) began = System.nanoTime() }
        fun ends() { over = true }
        override fun heard(): Int? = if (over) null else began.let { if (it == 0L) 0 else ((System.nanoTime() - it) * TuneSound.RATE / 1_000_000_000).toInt() }.takeIf { it < frames }
        override fun stop() = fades(0)
        override fun fades(ms: Int) {
            // Nothing of it has been heard, and nothing of it will be.
            if (began == 0L) over = true
            if (left == Int.MAX_VALUE) left = (ms * TuneSound.RATE / 1_000 - AHEAD).coerceAtLeast(LEAST)
        }

        /** Fills [out] with what comes next, for both ears. How many bytes that were: with less than all of them it is over. */
        fun next(out: ByteArray): Int {
            var n = 0
            while (n < out.size && at < frames) {
                var now = loud
                if (left != Int.MAX_VALUE) {
                    if (goes == 0) goes = left
                    if (left <= 0) break
                    now *= (0.5 - 0.5 * cos(PI * left / goes)).toFloat()
                    left--
                }
                for (ear in 0..1) {
                    val x = (sound.samples[at * sound.channels + if (sound.channels == 2) ear else 0] * now).roundToInt()
                    out[n++] = x.toByte()
                    out[n++] = (x shr 8).toByte()
                }
                at++
            }
            return n
        }
    }

    private companion object {
        /** The bytes of one sample for each ear. */
        const val FRAME = 4

        /** So many frames it has at most that have not been heard yet: about sixty milliseconds. So many it is given at once, and in no less does a sound go. */
        const val AHEAD = TuneSound.RATE * 6 / 100
        const val SOME = TuneSound.RATE / 200
        const val LEAST = TuneSound.RATE * 15 / 1_000

        /** So many are open for what may come, and so many there can be: some that go are heard beside those that have come for them. */
        const val READY = 2
        const val MOST = 6
        const val KEEPS_MS = 30_000L
        const val LOOKS_MS = 2L
        const val PATIENCE = 40

        /** An output that has not taken anything for so long takes nothing any more. */
        const val STUCK_MS = 1_000L
    }
}
