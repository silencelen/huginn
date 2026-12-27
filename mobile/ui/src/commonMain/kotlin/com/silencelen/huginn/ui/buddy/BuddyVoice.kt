package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.VoiceSound
import com.silencelen.huginn.ui.hummed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What it does when somebody pets it on this device: it purrs, and the next time it hums, once there is a tune of its own to
 * hum. The app keeps it and has it [follow] the buddy.
 *
 * @param player what this device plays that with
 * @param may whether it may be heard here just now. It is seen all the same.
 */
@Stable
class BuddyVoice(private val player: TunePlayer, private val may: suspend () -> Boolean) {
    /** What it does now: the notes it [hums], or none while it purrs, and for how [long] in milliseconds. */
    internal class Sound(val hums: List<TuneBar>, val long: Long)

    internal var sound: Sound? by mutableStateOf(null)
        private set
    private var purred = false

    /** Whose touch that was. */
    private var family: String? = null

    /** The last touch it has answered. */
    private var last: Long? = null
    private val purr by lazy(VoiceSound::purr)

    /** Listens for whoever pets the buddy of [state], until cancelled. While it is at one of these nothing begins anew. For whoever has just come it purrs first. */
    suspend fun follow(state: StateFlow<BuddyState>) {
        purred = false
        state.map { it.act }.distinctUntilChanged().collect { act ->
            // Whoever has petted it meanwhile, and is not at it any more, has done that for this one.
            if (act == null || act.clip != BuddyClips.PETTED || act.id == last) return@collect
            last = act.id
            val now = state.value
            // There is only a sign.
            if (now.travels) return@collect
            val whose = now.view?.family
            if (whose != family) { family = whose; purred = false }
            // Asleep it only purrs.
            val tune = now.view?.buddy?.hummed().orEmpty().takeIf { purred && !now.asleep }.orEmpty()
            purred = tune.isEmpty()
            sounds(tune) { state.value.view?.family == whose }
        }
    }

    /** It is over at once where [here] says that this one is not there any more, and not heard any longer once it may not be. */
    private suspend fun sounds(tune: List<TuneBar>, here: () -> Boolean) {
        var run: TuneRun? = null
        try {
            val samples = withContext(Dispatchers.Default) { if (tune.isEmpty()) purr else VoiceSound.hum(tune) }
            // Whoever stops this meanwhile has it stopped below.
            if (may()) withContext(Dispatchers.Default + NonCancellable) { run = player.play(samples) }
            val long = samples.size * 1_000L / TuneSound.RATE
            sound = Sound(tune, long)
            var left = long
            while (left > 0 && here()) {
                if (run != null && !may()) { run?.stop(); run = null }
                delay(minOf(left, LOOKS_MS))
                left -= LOOKS_MS
            }
        } finally {
            sound = null
            run?.stop()
        }
    }
}

/** So often it looks whether it may still be heard. */
private const val LOOKS_MS = 100L

/** What it does when it is petted, for whatever shows it. Null: nothing is to be seen of that. */
val LocalBuddyVoice = staticCompositionLocalOf<BuddyVoice?> { null }

/**
 * Over the picture of a buddy, which is [size] of its own pixels wide, each of them [pixel] on the glass: the notes that rise
 * from it while it hums, and small waves on both sides while it purrs.
 *
 * @param feet the column and row its feet are on
 * @param air the colour of the waves: they are over whatever it stands before
 * @param mirrored it looks to the right: the notes come from there
 */
@Composable
internal fun Sounding(voice: BuddyVoice, pixel: Int, feet: Pair<Int, Int>, air: Color, mirrored: Boolean) {
    val sound = voice.sound ?: return
    var ms by remember(sound) { mutableLongStateOf(0) }
    LaunchedEffect(sound) { val from = withFrameMillis { it }; while (true) withFrameMillis { ms = it - from } }
    val side = if (mirrored) 1 else -1
    Canvas(Modifier.testTag(if (sound.hums.isEmpty()) "buddy.purrs" else "buddy.hums")) {
        val (x, y) = feet
        if (sound.hums.isEmpty()) waves(x, y, ms, sound.long, pixel, air) else sound.hums.forEachIndexed { i, bar ->
            val k = (ms - (VoiceSound.FIRST + bar.from * VoiceSound.STEP) * 1_000).toFloat() / RISES_MS
            if (k > 0 && k < 1) note(x + side * (22 + (16 * k).roundToInt() - i % 2 * 7), y - 22 - (34 * k).roundToInt(), NOTES[i % NOTES.size], 1 - k * k * k, pixel)
        }
    }
}

private fun DrawScope.box(x: Int, y: Int, wide: Int, tall: Int, colour: Color, alpha: Float, pixel: Int) =
    drawRect(colour, Offset((x * pixel).toFloat(), (y * pixel).toFloat()), Size((wide * pixel).toFloat(), (tall * pixel).toFloat()), alpha)

/** A note with its head at ([x], [y]). */
private fun DrawScope.note(x: Int, y: Int, colour: Color, alpha: Float, pixel: Int) {
    box(x - 3, y - 2, 7, 5, EDGE, alpha, pixel); box(x + 1, y - 10, 3, 10, EDGE, alpha, pixel)
    box(x - 2, y - 1, 5, 3, colour, alpha, pixel); box(x + 2, y - 9, 1, 9, colour, alpha, pixel); box(x + 3, y - 9, 2, 2, colour, alpha, pixel)
}

/** Three on each side of whoever stands at ([x], [y]), on their way out from it. */
private fun DrawScope.waves(x: Int, y: Int, ms: Long, long: Long, pixel: Int, air: Color) {
    if (ms >= long) return
    for (side in listOf(-1, 1)) for (i in 0 until 3) {
        val out = (ms / 90f + i * 5) % 15
        for (j in -3..3) box(x + side * (17 + out.toInt() - if (abs(j) > 1) 1 else 0), y - 13 + j, 1, 1, air, 1 - out / 16, pixel)
    }
}

/** So long a note is on its way up. */
private const val RISES_MS = 1_500
private val EDGE = Color(0xFF1D2A2A)
private val NOTES = listOf(Color(0xFFE2544C), Color(0xFFF3C548), Color(0xFF45AB93), Color(0xFF4F8FBF), Color(0xFF9270CF))
