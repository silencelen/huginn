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
import com.silencelen.huginn.ui.SoundLevels
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.VoiceSound
import com.silencelen.huginn.ui.WorldPiece
import com.silencelen.huginn.ui.WorldSound
import com.silencelen.huginn.ui.hummed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What it does when somebody pets it on this device: it purrs, and the next time it hums, once there is a tune of its own to
 * hum. Each touch is answered at once: whoever goes on petting it hears it purr anew, each time in another way, and what it was at is
 * gone softly as that begins. Touched twice in a moment it goes on with the first of these. The app keeps it and has it [follow] the buddy.
 *
 * @param player what this device plays that with
 * @param pieces what is heard at all ([SoundLevels.HEARD]). One that never hums purrs each time
 * @param may whether it may be heard here just now. It is seen all the same.
 */
@Stable
class BuddyVoice(private val player: TunePlayer, private val pieces: Set<WorldPiece> = SoundLevels.HEARD, private val may: suspend () -> Boolean) {
    /** What it does now: the notes it [hums], or none while it purrs, and for how [long] in milliseconds. */
    internal class Sound(val hums: List<TuneBar>, val long: Long)

    internal var sound: Sound? by mutableStateOf(null)
        private set
    private var purred = false

    /** What is heard of that, if anything is, and how much of it is still to come. */
    private var run: TuneRun? = null
    private var left = 0L

    /** It is at one of these, or was only stopped in it by the next touch. */
    private var busy = false

    /** Whose touch that was. */
    private var family: String? = null

    /** The last touch it has answered. */
    private var last: Long? = null
    private val purrs = List(WorldPiece.PET.versions) { lazy { WorldSound.of(WorldPiece.PET, it) } }

    /** So often it has purred: each time in another way than the last. */
    private var times = 0

    /** Listens for whoever pets the buddy of [state], until cancelled. For whoever has just come it purrs first. */
    suspend fun follow(state: StateFlow<BuddyState>): Unit = coroutineScope {
        purred = false
        busy = false
        // The first touch is to be answered as soon as the others are. Whoever has only just opened this has something else to wait for.
        if (WorldPiece.PET in pieces) launch(Dispatchers.Default) { delay(SETTLES_MS); for (one in purrs) { ensureActive(); one.value } }
        try {
            state.map { it.act }.distinctUntilChanged().filter { it != null && it.clip == BuddyClips.PETTED && it.id != last }.collectLatest { act ->
                last = act?.id
                val now = state.value
                // There is only a sign.
                if (now.travels) { hushes(); return@collectLatest }
                val whose = now.view?.family
                if (whose != family) { hushes(); family = whose; purred = false }
                // Asleep it only purrs, and so it does for whoever goes on petting it.
                begins(now.view?.buddy?.hummed().orEmpty().takeIf { WorldPiece.HUM in pieces && purred && !now.asleep && !busy }.orEmpty())
                lasts { state.value.view?.family == whose }
                busy = false
                hushes()
            }
        } finally { hushes() }
    }

    /** It hums [tune], or purrs. What it is at goes softly for that, or goes on where it has only just begun. */
    private suspend fun begins(tune: List<TuneBar>) {
        busy = true
        val made = withContext(Dispatchers.Default) { if (tune.isNotEmpty()) WorldSound.hum(tune) else if (WorldPiece.PET in pieces) purrs[times % purrs.size].value else null }
        // Whoever stops this meanwhile stops it once what is heard and what is seen are one again.
        withContext(NonCancellable) {
            val was = run
            if (made != null && may()) withContext(Dispatchers.Default) { run = player.instead(was, made) } else { was?.fades(FADES_MS); run = null }
            if (was != null && run === was) return@withContext
            if (tune.isEmpty()) times++
            purred = tune.isEmpty()
            left = made?.ms ?: SILENT_MS
            sound = Sound(tune, left)
        }
    }

    /** Until that is over, or [here] says that this one is not there any more. It is not heard any longer once it may not be. */
    private suspend fun lasts(here: () -> Boolean) {
        while (left > 0 && here()) {
            if (run != null && !may()) { run?.fades(FADES_MS); run = null }
            delay(minOf(left, LOOKS_MS))
            left -= LOOKS_MS
        }
    }

    private fun hushes() {
        sound = null
        run?.fades(FADES_MS)
        run = null
    }
}

/** So often it looks whether it may still be heard. */
private const val LOOKS_MS = 100L

/** What is not heard to its end is gone within this. */
private const val FADES_MS = TuneRun.GIVES_MS

/** So long it is seen to purr where none of that is ever heard. */
private const val SILENT_MS = 3_000L

/** Its purrs are made so long after somebody has first seen it, unless they are wanted before that. */
private const val SETTLES_MS = 4_000L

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
internal fun Sounding(voice: BuddyVoice, pixel: Float, feet: Pair<Int, Int>, air: Color, mirrored: Boolean) {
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

private fun DrawScope.box(x: Int, y: Int, wide: Int, tall: Int, colour: Color, alpha: Float, pixel: Float) =
    drawRect(colour, Offset(x * pixel, y * pixel), Size(wide * pixel, tall * pixel), alpha)

/** A note with its head at ([x], [y]). */
private fun DrawScope.note(x: Int, y: Int, colour: Color, alpha: Float, pixel: Float) {
    box(x - 3, y - 2, 7, 5, EDGE, alpha, pixel); box(x + 1, y - 10, 3, 10, EDGE, alpha, pixel)
    box(x - 2, y - 1, 5, 3, colour, alpha, pixel); box(x + 2, y - 9, 1, 9, colour, alpha, pixel); box(x + 3, y - 9, 2, 2, colour, alpha, pixel)
}

/** Three on each side of whoever stands at ([x], [y]), on their way out from it. */
private fun DrawScope.waves(x: Int, y: Int, ms: Long, long: Long, pixel: Float, air: Color) {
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
