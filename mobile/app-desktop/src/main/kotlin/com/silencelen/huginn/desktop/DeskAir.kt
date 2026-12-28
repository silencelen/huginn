package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.first
import com.silencelen.huginn.ui.last
import com.silencelen.huginn.ui.onOwnThread
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.roundToInt

/**
 * Plays what has no end through the computer's own sound output, a little ahead of what is heard.
 *
 * ⚠ WHAT THE OUTPUT HAS BEEN GIVEN IS HEARD: nothing takes that back without a crack, and it steps [back] as late as that. So it has little more
 * than a tenth of a second at most, or a fifth on a computer that has no time for it so often.
 */
class DeskAir(private val line: () -> SourceDataLine = { AudioSystem.getSourceDataLine(formatOf(2)) }) : EndlessPlayer {
    @Volatile private var less = 1f
    override fun back(less: Float) { this.less = less }

    override suspend fun play(sound: EndlessSound) = onOwnThread(NAME) { goesOn -> if (plays(sound, AHEAD, goesOn)) plays(sound, AT_MOST, goesOn) }

    /** Plays it with so much [ahead], until it is over. True: it has run dry, and wants more. */
    private fun plays(sound: EndlessSound, ahead: Int, goesOn: () -> Boolean): Boolean {
        val ears = sound.channels
        val format = formatOf(ears)
        val out = line()
        try {
            out.open(format, ahead * 2 * ears)
            out.start()
            // An output may have less room than it was asked for.
            val some = ShortArray(minOf(SOME, out.bufferSize / (4 * ears)) * ears)
            var begins = true
            var loud = less
            while (out.hasRoom(some)) {
                // There is nothing in it at the beginning, and once it has run dry, on a computer that had no time for this. Not every output says so.
                val silent = begins || out.available() >= out.bufferSize
                if (!goesOn()) {
                    if (!silent) { sound.last(some); some.goes(loud, loud); if (out.takes(some)) out.drain() }
                    break
                }
                if (silent && !begins && ahead < AT_MOST) return true
                if (silent) sound.first(some) else sound.next(some)
                val to = less
                some.goes(loud, to)
                loud = to
                if (!out.takes(some)) break
                begins = false
            }
            return false
        } finally {
            out.close()
        }
    }

    /** All of these are so much less: [from] this at the first of them [to] that at the last. */
    private fun ShortArray.goes(from: Float, to: Float) { if (from != 1f || to != 1f) for (i in indices) this[i] = (this[i] * (from + (to - from) * i / size)).roundToInt().toShort() }

    /** Waits until there is room for [samples]. False: it takes nothing any more. */
    private fun SourceDataLine.hasRoom(samples: ShortArray): Boolean {
        repeat(PATIENCE) { if (available() >= samples.size * 2) return true; Thread.sleep(LOOKS_MS) }
        return false
    }

    /** Gives it [samples]. False: it has not taken them, somebody has pulled it out. */
    private fun SourceDataLine.takes(samples: ShortArray): Boolean = samples.bytes().let { write(it, 0, it.size) == it.size }

    private companion object {
        const val NAME = "garden-sounds"

        /**
         * So many samples for each ear it has at most that have not been heard yet, once it has run dry with that, and so many it is given at once. The first
         * are two of these and a little more: some outputs keep that for themselves.
         */
        const val AHEAD = TuneSound.RATE * 12 / 100
        const val AT_MOST = TuneSound.RATE / 5
        const val SOME = TuneSound.RATE / 20
        const val LOOKS_MS = 5L

        /** So often it looks whether there is room: about a second. */
        const val PATIENCE = 200
    }
}
