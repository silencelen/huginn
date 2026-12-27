package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Stable
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenSound
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneSound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What is to be heard in the garden: where somebody is in it, and what the buddy does there. The garden's page says how it is
 * there now ([here]), and each small thing at the moment it is seen. The app keeps this, and has it [follow] that for as long as
 * the garden is on the screen: whoever cancels that has ended all of it, and nothing of it is left.
 *
 * @param all what this device plays that with which has no end, and [once] what is over at once
 */
@Stable
class GardenSounds(private val all: EndlessPlayer, private val once: TunePlayer) {
    private val _around = MutableStateFlow<GardenAround?>(null)

    /** How it is where they are. Null: nobody sees it. */
    val around: StateFlow<GardenAround?> = _around.asStateFlow()

    /** What nobody listens to is gone, and so is what comes too fast. */
    private val small = MutableSharedFlow<Lazy<ShortArray>>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val hops = List(HOPS) { lazy { GardenSound.hop(it) } }
    private val sinks = lazy(GardenSound::sinks)
    private val steps = List(STEPS) { lazy { GardenSound.step(it) } }
    private val croak = lazy(GardenSound::croak)
    private var foot = 0

    /** How it is where they are in the garden now. It may be said as often as the picture is drawn. Null: they do not see it. */
    fun here(now: GardenAround?) { _around.value = now }

    /** A stone hops over the water, for the [n]th time, counted from 0. */
    fun hop(n: Int) { small.tryEmit(hops[n.coerceIn(0, HOPS - 1)]) }

    /** It touches the water for the last time. */
    fun sinks() { small.tryEmit(sinks) }

    /** Huginn has sat down. */
    fun croak() { small.tryEmit(croak) }

    /** The buddy sets down a foot in the snow. */
    fun step() {
        foot = 1 - foot
        small.tryEmit(steps[2 * Random.nextInt(STEPS / 2) + foot])
    }

    /** Has it heard until cancelled, whenever it [may] be: not while a tune is played, nor where somebody has turned the buddy's sounds off. */
    suspend fun follow(may: Flow<Boolean>): Unit = may.distinctUntilChanged().collectLatest { if (it) hears() }

    private suspend fun hears(): Unit = coroutineScope {
        launch(Dispatchers.Default) { small.collect { launch { rings(it.value) } } }
        around.map { it != null && !it.silent }.distinctUntilChanged().collectLatest { some ->
            // Where nothing can be heard just now it is tried again: a phone may not be muted for long, nor a call.
            while (some) {
                all.play(GardenSound(Random.nextInt()) { around.value })
                delay(AGAIN_MS)
            }
        }
    }

    /** One of those that are over at once. What has begun rings out: that is no longer than a moment, and cut off it would crack. */
    private suspend fun rings(samples: ShortArray) = withContext(NonCancellable) {
        val run = once.play(samples) ?: return@withContext
        delay(samples.size * 1_000L / TuneSound.RATE + LATE_MS)
        run.stop()
    }

    private companion object {
        const val HOPS = 8
        const val STEPS = 8
        const val AGAIN_MS = 3_000L

        /** A device may begin a little later than it was told to. */
        const val LATE_MS = 250L
    }
}
