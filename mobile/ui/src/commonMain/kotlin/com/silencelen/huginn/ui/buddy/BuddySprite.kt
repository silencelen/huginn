package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.on
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** How big a buddy is drawn beside text: three screen pixels to one of its own. */
val BUDDY_SIZE: Dp = 96.dp

private val ALWAYS: StateFlow<Boolean> = MutableStateFlow(true)

/**
 * One clip of a buddy's sheet, playing.
 *
 * It wakes only when a step is over, a few times a second, and not for every frame
 * of the display: a creature that sits in a window all day must cost next to nothing.
 *
 * @param size about how wide; really a whole number of screen pixels per picture pixel ([buddyPixel])
 * @param playing false while nobody can see it: it stands where it is, and waits. Asked before
 *   every step and not only when this is drawn, as a hidden window may not draw again to say so.
 * @param run change it to start the same clip over
 * @param mirrored the other way round: its pictures head to the left
 * @param onEnd set, the clip plays once and this is called when its last step is over, or when
 *   this is taken off the screen before that: somebody who left the page has seen the end of it
 * @param since the clip has begun so many milliseconds ago, by the clock of what this goes along with: asked as it begins
 *   to play here, and again when it goes on after nobody could see it
 * @param pixel so many of the screen's pixels are one of its own, whatever [size] says: it goes along with what it stands in, at any scale
 * @param lean so many of its own pixels is each of its rows further to the right than the one under it. Asked as it is drawn
 */
@Composable
fun BuddySprite(
    sheet: BuddySheet,
    clip: String,
    modifier: Modifier = Modifier,
    size: Dp = BUDDY_SIZE,
    playing: StateFlow<Boolean> = ALWAYS,
    run: Long = 0,
    mirrored: Boolean = false,
    onEnd: (() -> Unit)? = null,
    since: (() -> Long)? = null,
    pixel: Float? = null,
    lean: (() -> Float)? = null,
) {
    val steps = remember(sheet, clip) { sheet.steps(clip) }
    val pictures = remember(sheet) { Pictures(sheet) }
    var at by remember(sheet, clip, run) { mutableIntStateOf(since?.let { steps.on(it()).first } ?: 0) }
    val clock by rememberUpdatedState(since)
    val ended by rememberUpdatedState(onEnd)
    val once = onEnd != null
    var over by remember(sheet, clip, run) { mutableStateOf(false) }
    val finish by rememberUpdatedState { if (!over) { over = true; ended?.invoke() } }
    DisposableEffect(Unit) { onDispose { finish() } }
    LaunchedEffect(sheet, clip, run, playing, once) {
        // What comes after a clip that plays once waits for its end, so it ends even when
        // there is nothing to show, or nobody to see it.
        var fresh = true
        while (steps.isNotEmpty() && !(once && !playing.value)) {
            val waits = !playing.value
            playing.first { it }
            // As far into its step as that is by the other clock. By its own it is at the beginning of each.
            val gone = clock?.takeIf { fresh || waits }?.let { steps.on(it()) }
            fresh = false
            if (gone != null) at = gone.first
            delay(steps[at].ms - (gone?.second ?: 0))
            if (at < steps.lastIndex) at++ else if (once) break else at = 0
        }
        finish()
    }
    val density = LocalDensity.current
    val large = pixel ?: with(density) { buddyPixel(size.toPx(), sheet.size).toFloat() }
    Canvas(modifier.size(with(density) { (large * sheet.size).toDp() })) {
        val step = steps.getOrNull(at) ?: return@Canvas
        val side = (large * sheet.size).roundToInt()
        val leans = lean?.invoke() ?: 0f
        if (leans != 0f) return@Canvas leaning(pictures[step.frame], step.dx, step.dy, sheet.ground(), large, leans)
        scale(if (mirrored) -1f else 1f, 1f) {
            drawImage(
                image = pictures[step.frame],
                dstOffset = IntOffset((step.dx * large).roundToInt(), (step.dy * large).roundToInt()),
                dstSize = IntSize(side, side),
                filterQuality = if (large < 1) FilterQuality.Medium else FilterQuality.None,
            )
        }
    }
}

/** The same [picture] row by row, as it leans over from its feet on row [ground]: each of them by whole pixels of its own. */
private fun DrawScope.leaning(picture: ImageBitmap, dx: Int, dy: Int, ground: Int, large: Float, leans: Float) {
    for (row in 0 until picture.height) {
        val top = ((dy + row) * large).roundToInt()
        drawImage(
            image = picture, srcOffset = IntOffset(0, row), srcSize = IntSize(picture.width, 1),
            dstOffset = IntOffset(((dx + ((ground - row) * leans).roundToInt()) * large).roundToInt(), top),
            dstSize = IntSize((large * picture.width).roundToInt(), ((dy + row + 1) * large).roundToInt() - top),
            filterQuality = FilterQuality.None,
        )
    }
}

/** How wide and high [sheet]'s pictures come out when they should be about [size]. */
@Composable
internal fun spriteSize(sheet: BuddySheet, size: Dp): Dp =
    with(LocalDensity.current) { (buddyPixel(size.toPx(), sheet.size) * sheet.size).toDp() }

/**
 * The buddy, or its egg, playing [clip], or first its answer to a touch, once. While it purrs or hums there is something of
 * that round it ([LocalBuddyVoice]).
 *
 * @param onActed that answer is over ([com.silencelen.huginn.data.BuddyKeeper.acted])
 * @param over it looks over an edge ([BuddyState.onEdge]): there nobody touches it, and only an egg can open
 * @param air a colour that can be seen on whatever it stands before
 */
@Composable
fun BuddyFigure(
    state: BuddyState,
    clip: String,
    playing: StateFlow<Boolean>,
    onActed: (Long) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = BUDDY_SIZE,
    mirrored: Boolean = false,
    over: Boolean = false,
    air: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    pixel: Float? = null,
    lean: (() -> Float)? = null,
) {
    val act = if (over) state.opening else state.act
    val sheet = act?.sheet ?: (if (over) state.onEdge else state.atHome) ?: return
    Box(modifier) {
        // Keyed by what plays, so that one act ending never reports the next one's end,
        // and a new pose that arrives meanwhile does not start the act over.
        key(act?.id, sheet.key) {
            BuddySprite(
                sheet, act?.clip ?: clip,
                size = size, playing = playing, mirrored = mirrored,
                onEnd = act?.let { a -> { onActed(a.id) } }, pixel = pixel, lean = lean,
            )
        }
        val voice = LocalBuddyVoice.current?.takeIf { !over && state.view?.buddy != null && state.opening == null } ?: return@Box
        val moves by playing.collectAsState()
        val large = pixel ?: with(LocalDensity.current) { buddyPixel(size.toPx(), sheet.size).toFloat() }
        if (moves) Sounding(voice, large, sheet.size / 2 to sheet.ground(), air, mirrored)
    }
}

/** A sheet's pictures as bitmaps, each made when it is first shown. */
internal class Pictures(private val sheet: BuddySheet) {
    private val made = arrayOfNulls<ImageBitmap>(sheet.frames.size)
    operator fun get(frame: Int): ImageBitmap = made[frame] ?: buddyBitmap(sheet, frame).also { made[frame] = it }
}

/** Picture [frame] of [sheet], one bitmap pixel to one of its own. */
internal fun buddyBitmap(sheet: BuddySheet, frame: Int): ImageBitmap = bitmapOf(sheet.pixels(frame), sheet.size, sheet.size)
