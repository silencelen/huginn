package com.silencelen.huginn.desktop

import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import kotlin.concurrent.thread

/** Plays a tune through the computer's own sound output. */
class DeskTunes(private val clip: () -> Clip = { AudioSystem.getClip() }) : TunePlayer {
    override fun play(samples: ShortArray): TuneRun? {
        val bytes = ByteArray(samples.size * 2) { i -> (samples[i / 2].toInt() shr (8 * (i % 2))).toByte() }
        // A computer without any sound says so in more than one way.
        val on = try {
            clip().apply { open(AudioFormat(TuneSound.RATE.toFloat(), 16, 1, true, false), bytes, 0, bytes.size); start() }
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
