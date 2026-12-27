package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.first
import com.silencelen.huginn.ui.last
import com.silencelen.huginn.ui.onOwnThread
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * Plays what has no end through the computer's own sound output, a little ahead of what is heard.
 *
 * ⚠ WHAT THE OUTPUT HAS BEEN GIVEN IS HEARD: nothing takes that back without a crack. So it never has more than a fifth of a second.
 */
class DeskAir(private val line: () -> SourceDataLine = { AudioSystem.getSourceDataLine(FORMAT) }) : EndlessPlayer {
    override suspend fun play(sound: EndlessSound) = onOwnThread(NAME) { goesOn ->
        val out = line()
        try {
            out.open(FORMAT, AHEAD * 2)
            out.start()
            // An output may have less room than it was asked for.
            val some = ShortArray(minOf(SOME, out.bufferSize / 4))
            var begins = true
            while (out.hasRoom(some)) {
                // There is nothing in it at the beginning, and once it has run dry, on a computer that had no time for this. Not every output says so.
                val silent = begins || out.available() >= out.bufferSize
                if (!goesOn()) {
                    if (!silent) { sound.last(some); if (out.takes(some)) out.drain() }
                    break
                }
                if (silent) sound.first(some) else sound.next(some)
                if (!out.takes(some)) break
                begins = false
            }
        } finally {
            out.close()
        }
    }

    /** Waits until there is room for [samples]. False: it takes nothing any more. */
    private fun SourceDataLine.hasRoom(samples: ShortArray): Boolean {
        repeat(PATIENCE) { if (available() >= samples.size * 2) return true; Thread.sleep(LOOKS_MS) }
        return false
    }

    /** Gives it [samples]. False: it has not taken them, somebody has pulled it out. */
    private fun SourceDataLine.takes(samples: ShortArray): Boolean {
        val bytes = ByteArray(samples.size * 2) { i -> (samples[i / 2].toInt() shr (8 * (i % 2))).toByte() }
        return write(bytes, 0, bytes.size) == bytes.size
    }

    private companion object {
        const val NAME = "garden-sounds"
        val FORMAT = AudioFormat(TuneSound.RATE.toFloat(), 16, 1, true, false)

        /** So many samples it has at most that have not been heard yet, and so many it is given at once. */
        const val AHEAD = TuneSound.RATE / 5
        const val SOME = TuneSound.RATE / 20
        const val LOOKS_MS = 20L

        /** So often it looks whether there is room: about a second. */
        const val PATIENCE = 50
    }
}
