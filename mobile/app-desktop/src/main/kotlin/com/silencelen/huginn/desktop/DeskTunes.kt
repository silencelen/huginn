package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import kotlin.concurrent.thread

/** As an output takes them: two bytes for each, the lower one first. */
internal fun ShortArray.bytes(): ByteArray = ByteArray(size * 2) { i -> (this[i / 2].toInt() shr (8 * (i % 2))).toByte() }

/** What it is told of them: how many there are to a second, and for so many [ears] in turn. */
internal fun formatOf(ears: Int) = AudioFormat(TuneSound.RATE.toFloat(), 16, ears, true, false)

/** Plays a tune through the computer's own sound output. */
class DeskTunes(private val clip: () -> Clip = { AudioSystem.getClip() }) : TunePlayer {
    override fun play(samples: ShortArray): TuneRun? {
        val bytes = samples.bytes()
        // A computer without any sound says so in more than one way.
        val on = try {
            clip().apply { open(formatOf(1), bytes, 0, bytes.size); start() }
        } catch (_: Exception) {
            return null
        }
        return object : TuneRun {
            @Volatile private var over = false
            override fun heard(): Int? = if (over) null else on.framePosition.takeIf { it < samples.size }
            override fun stop() {
                over = true
                // It waits for the device, and the window waits for nothing.
                thread(isDaemon = true, name = "tune-ends") { on.close() }
            }
        }
    }
}
