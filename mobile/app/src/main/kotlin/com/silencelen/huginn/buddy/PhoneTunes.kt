package com.silencelen.huginn.buddy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.os.Process
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.first
import com.silencelen.huginn.ui.onOwnThread
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Plays a tune at the phone's media volume. Whatever else is playing is turned down for as long as it lasts. A call ends
 * it, and so does whoever pulls the headphones out: nobody else has asked to hear it.
 */
class PhoneTunes(private val context: Context) : TunePlayer {
    private val audio = context.getSystemService(AudioManager::class.java)

    override fun play(samples: ShortArray): TuneRun? {
        val run = Run(samples.size)
        if (audio.requestAudioFocus(run.focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return null
        try {
            // Only the system sends that one, so it needs no word on who may.
            context.registerReceiver(run.unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            run.begin(trackFor(samples, MUSIC), samples)
        } catch (_: RuntimeException) {
            // There is no output for it, or it was taken away meanwhile.
            run.stop()
        }
        return run.takeIf { it.heard() != null }
    }

    private inner class Run(private val many: Int) : TuneRun {
        val focus: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(MUSIC)
            .setOnAudioFocusChangeListener { if (it < 0) stop() }.build()
        val unplugged = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = stop() }
        private var track: AudioTrack? = null
        private var over = false
        private var furthest = 0

        @Synchronized fun begin(on: AudioTrack, samples: ShortArray) {
            if (over) return on.release()
            track = on
            on.plays(samples)
        }

        @Synchronized override fun heard(): Int? {
            // Where it is once it has ended is not promised: it never goes back.
            furthest = maxOf(furthest, track?.playbackHeadPosition ?: return null)
            return furthest.takeIf { it < many }
        }

        @Synchronized override fun stop() {
            if (over) return
            over = true
            track?.release()
            track = null
            audio.abandonAudioFocusRequest(focus)
            try { context.unregisterReceiver(unplugged) } catch (_: IllegalArgumentException) { /* it was over before there was one */ }
        }
    }

    private companion object {
        val MUSIC: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}

/** A track that is given all of [samples] at once. */
private fun trackFor(samples: ShortArray, use: AudioAttributes): AudioTrack = track(use, AudioTrack.MODE_STATIC, samples.size * Short.SIZE_BYTES)

private fun track(use: AudioAttributes, mode: Int, bytes: Int): AudioTrack = AudioTrack.Builder()
    .setAudioAttributes(use)
    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(TuneSound.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
    .setTransferMode(mode).setBufferSizeInBytes(bytes).build()

private fun AudioTrack.plays(samples: ShortArray) {
    check(write(samples, 0, samples.size) == samples.size)
    play()
}

/** What the phone's own small sounds are to it: as loud as its ringing. */
private val SMALL: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

/** What the garden's sounds are to it: as loud as its media, which is what the volume keys are for. */
private val GARDEN: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

/**
 * Whether the buddy may be heard now that nobody has asked for it: the phone is not muted, nor only to shake, however loud its media are. One that is
 * not to disturb says that it is muted. There is no call and no alarm, no screen reader speaks, and nobody else plays anything.
 *
 * @param long what is to begin goes on for long: somebody who has only just begun counts as well, though nothing is heard of them yet
 */
private fun AudioManager.isFree(long: Boolean = false): Boolean {
    if (ringerMode != AudioManager.RINGER_MODE_NORMAL || mode != AudioManager.MODE_NORMAL) return false
    val all = activePlaybackConfigurations
    return all.none { it.audioAttributes.goesFirst() } && !Garden.othersPlay(this, all, long)
}

/** Whoever plays something as one of these goes first. */
private val FIRST = setOf(AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_NOTIFICATION_RINGTONE, AudioAttributes.USAGE_VOICE_COMMUNICATION, AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)

/** A screen reader goes first with what it says, and not with its small sounds: those are in a pool, which counts as playing from the first of them on, for good. */
private fun AudioAttributes.goesFirst(): Boolean = usage in FIRST && !(usage == AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY && contentType == AudioAttributes.CONTENT_TYPE_SONIFICATION)

/** Whoever plays something as one of these does it with the phone's media, as the garden does. The phone has a table of its own for that, in which an assistant may stand by itself. */
private val MEDIA = setOf(
    AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.USAGE_ASSISTANT, AudioAttributes.USAGE_UNKNOWN,
)

/** Somebody is in the garden. Once they have pulled the headphones out it is [quiet] there until they have gone and come back: they have not asked to hear it from the phone itself. */
private class Stay(@Volatile var quiet: Boolean)

/** Who is in the garden on this phone, and what of it is played. */
private object Garden {
    val stays = CopyOnWriteArrayList<Stay>()
    private var plays = 0

    /** When somebody who had it quiet was gone last, by a clock that nobody sets. */
    private var quiet: Long? = null

    /**
     * Somebody is there. Who had it quiet just before that has it quiet still: they have not gone. They have turned the phone, or unfolded it, and their
     * page is made anew for that.
     */
    @Synchronized fun comes(): Stay = Stay(quiet?.let { System.nanoTime() - it < ANEW_NS } == true).also { stays += it }
    @Synchronized fun goes(stay: Stay) { stays -= stay; if (stay.quiet) quiet = System.nanoTime() }
    private var silent = emptySet<AudioPlaybackConfiguration>()

    /** One of its sounds begins. Once it has been put away it [ends]. */
    @Synchronized fun begins() { plays++ }
    @Synchronized fun ends() { plays-- }

    /**
     * Whether somebody else plays something with the phone's media, of [all] who play.
     *
     * ⚠ THE PHONE DOES NOT SAY WHOSE ANY OF THOSE IS, and that something is to be heard ([AudioManager.isMusicActive]) can be so because of the garden. For as
     * long as nothing of that is played it is the answer, and whoever is there without being heard is remembered: a pool of small sounds counts as playing
     * for good. Before anything that goes on for [long] they are looked at twice: a player is there a moment before it is heard, and only such a look
     * remembers them. While something of the garden is played whoever is new is somebody else, unless it is a sound like the garden's own.
     */
    @Synchronized fun othersPlay(audio: AudioManager, all: List<AudioPlaybackConfiguration>, long: Boolean): Boolean {
        val there = all.filter { it.audioAttributes.run { usage in MEDIA && !(usage == GARDEN.usage && contentType == GARDEN.contentType) } }.toSet()
        val new = (there - silent).isNotEmpty()
        if (plays > 0) return new
        if (audio.isMusicActive) return true
        if (long) silent = there
        return long && new
    }

    private const val ANEW_NS = 3_000_000_000L
}

/**
 * Plays what the buddy does when it is petted, as the phone plays the small sounds of its own: never on one that is muted or
 * only to shake, nor during a call. Music goes on, and nothing is heard over that. While somebody is in the garden that belongs to
 * what is heard there, as do the steps and the stones, which this plays as well: all of it goes by the volume keys.
 */
class PhoneVoice(context: Context) : TunePlayer {
    private val audio = context.getSystemService(AudioManager::class.java)

    override fun play(samples: ShortArray): TuneRun? {
        val along = Garden.stays.isNotEmpty()
        if (Garden.stays.any { it.quiet } || !audio.isFree()) return null
        val track = try { trackFor(samples, if (along) GARDEN else SMALL) } catch (_: RuntimeException) { return null }
        try { track.plays(samples) } catch (_: RuntimeException) { track.release(); return null }
        if (along) Garden.begins()
        return object : TuneRun {
            private var over = false
            @Synchronized override fun heard(): Int? = if (over) null else track.playbackHeadPosition.takeIf { it < samples.size }
            @Synchronized override fun stop() { if (!over) { over = true; track.release(); if (along) Garden.ends() } }
        }
    }
}

/**
 * Plays what has no end by the same rules. It does not ask to be heard, so nobody is turned down for it, and nobody tells it to be quiet
 * either: it looks for itself, is quiet as soon as somebody else is to be heard, and is there again once they are not. While it is not to
 * be heard there is neither a track nor a thread for it.
 */
class PhoneAir(private val context: Context) : EndlessPlayer {
    private val audio = context.getSystemService(AudioManager::class.java)

    /** It does not come back before it is cancelled: until then somebody is in the garden, also while nothing is to be heard there, and may pull the headphones out. */
    override suspend fun play(sound: EndlessSound): Unit = withContext(Dispatchers.Default) {
        val stay = Garden.comes()
        val unplugged = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) { stay.quiet = true } }
        // Only the system sends that one, so it needs no word on who may. Where it cannot be had nothing is played.
        try { context.registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) } catch (_: RuntimeException) { Garden.goes(stay); return@withContext }
        try {
            while (!stay.quiet) {
                if (isFree()) onOwnThread("garden-sounds") { goesOn -> plays(sound) { goesOn() && !stay.quiet } }
                delay(AGAIN_MS)
            }
            awaitCancellation()
        } finally {
            Garden.goes(stay)
            context.unregisterReceiver(unplugged)
        }
    }

    /** Where the media are turned down altogether nothing of it would be heard. */
    private fun isFree(): Boolean = audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0 && audio.isFree(long = true)

    private fun plays(sound: EndlessSound, goesOn: () -> Boolean) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val least = AudioTrack.getMinBufferSize(TuneSound.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = track(GARDEN, AudioTrack.MODE_STREAM, maxOf(least, AHEAD * Short.SIZE_BYTES))
        Garden.begins()
        try {
            val some = ShortArray(SOME)
            var given = 0
            var begun = false
            var n = 0
            while (goesOn() && (++n % LOOKS != 0 || isFree())) {
                // At the beginning, and once all it had has been heard, on a phone that had no time for this, it comes softly. The phone does not count that itself while nobody else plays.
                if (given - track.playbackHeadPosition <= 0) sound.first(some) else sound.next(some)
                if (track.write(some, 0, some.size) != some.size) return
                given += some.size
                // Not before it has as much as it can hold: it would run dry at once.
                if (!begun && given + some.size > track.bufferSizeInFrames) { track.play(); begun = true }
            }
            // What it has been given is not heard to its end: it goes at once, and softly.
            for (i in SOFT - 1 downTo 0) { track.setVolume(i / SOFT.toFloat()); Thread.sleep(SOFT_MS) }
            track.pause()
        } finally {
            track.release()
            Garden.ends()
        }
    }

    private companion object {
        /** So many samples it has at most that have not been heard yet, and so many it is given at once. Every [LOOKS]th time it looks who else is to be heard. */
        const val AHEAD = TuneSound.RATE * 2 / 5
        const val SOME = TuneSound.RATE / 10
        const val LOOKS = 2

        /** So often it looks whether it may be heard while it is not. */
        const val AGAIN_MS = 3_000L

        /** It goes in so many steps, each so long. */
        const val SOFT = 6
        const val SOFT_MS = 12L
    }
}
