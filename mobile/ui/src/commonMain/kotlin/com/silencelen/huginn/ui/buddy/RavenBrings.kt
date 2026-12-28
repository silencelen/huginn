package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BuddyBrings
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.RavenComes
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.on
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/** A picture that was late by more than this has not taken so long: the window was hidden, or the machine stood still. */
internal const val FRAME_MOST_MS = 100L

/** Further than any window is large. */
private const val BEYOND = 100_000f

/**
 * Huginn as it brings the first egg ([RavenComes]) to the lower edge of this, where the egg will stand, and as it leaves
 * again over whatever is above: it is painted beyond this on all sides, and takes no touch from what is there.
 *
 * It comes in by the edge that is the nearer one, and there it is on the page of somebody who reads from the left the
 * other way round than its pictures are.
 *
 * @param egg the egg's own pictures, and [size] about how wide it is
 * @param at how far from where one begins to read the egg will stand
 * @param playing false while nobody can see it: it waits where it is
 * @param attended false while nobody sits at this screen. It sets off once somebody does, and then goes on whatever they do.
 * @param onDown the egg is down: whoever looked has seen it come
 * @param onEnd it is out of sight, or whoever saw the egg set down has gone somewhere else
 */
@Composable
internal fun RavenBrings(brings: BuddyBrings, egg: BuddySheet, size: Dp, at: Dp, playing: StateFlow<Boolean>, onDown: () -> Unit, onEnd: () -> Unit, modifier: Modifier = Modifier, attended: Boolean = true) {
    val begun = remember(brings) { booleanArrayOf(false) }
    if (attended) begun[0] = true
    if (!begun[0]) return
    var ms by remember(brings) { mutableLongStateOf(0L) }
    val told = remember(brings) { booleanArrayOf(false, false) }
    val down by rememberUpdatedState { if (!told[0]) { told[0] = true; onDown() } }
    val end by rememberUpdatedState { if (!told[1]) { told[1] = true; onEnd() } }
    val ends = remember(brings) { brings.way(0, 0).ends }
    DisposableEffect(brings) { onDispose { if (told[0]) end() } }
    val sounds = LocalGardenSounds.current
    val fromLeft = remember(brings) { booleanArrayOf(false) }
    LaunchedEffect(brings, playing) {
        var last = -1L
        while (ms < ends) {
            if (!playing.value) { last = -1; playing.first { it } }
            val was = ms
            withFrameMillis { now -> if (last >= 0) ms += (now - last).coerceIn(0, FRAME_MOST_MS); last = now }
            sounds?.brings(was, ms, fromLeft[0])
            if (ms >= RavenComes.DOWN_MS) down()
        }
        end()
    }
    val pictures = remember(brings, egg) { Triple(Pictures(brings.raven), Pictures(brings.cloth), Pictures(egg)) }
    Canvas(modifier.semantics { contentDescription = BuddyWords.BRINGS; liveRegion = LiveRegionMode.Polite }) {
        val pixel = buddyPixel(size.toPx(), egg.size)
        val left = if (layoutDirection == LayoutDirection.Ltr) at.toPx() else this.size.width - at.toPx()
        val right = this.size.width - left
        val now = brings.way((minOf(left, right) / pixel).toInt(), (maxOf(left, right) / pixel).toInt()).at(ms)
        val foot = Offset(left, this.size.height)
        val back = left < right
        fromLeft[0] = back
        // Beyond this on all sides but the lower one: what hangs from its claws as it leaves comes up from behind that.
        clipRect(-BEYOND, -BEYOND, this.size.width + BEYOND, foot.y) {
            paint(egg, pictures.third, now.egg, foot, pixel, back)
            now.cloth?.let { paint(brings.cloth, pictures.second, it, foot, pixel, back) }
            now.raven?.let { paint(brings.raven, pictures.first, it, foot, pixel, back, mirrored = it.turned != back) }
        }
    }
}

/**
 * What there is of [sheet] at that moment: its foot is the last row over the line [to] is on, by [on]'s pixels from that,
 * the other way along where all of it goes [back].
 */
private fun DrawScope.paint(sheet: BuddySheet, pictures: Pictures, on: RavenComes.On, to: Offset, pixel: Int, back: Boolean, mirrored: Boolean = false) {
    val steps = sheet.steps(on.clip)
    val step = steps.getOrNull(steps.on(on.since).first) ?: return
    val (across, over) = sheet.foot.takeIf { it.size == 2 }?.let { (x, y) -> x to y + 1 } ?: (sheet.size / 2 to sheet.ground())
    val x = to.x.roundToInt() + ((if (back) -on.x else on.x) * pixel).roundToInt()
    scale(if (mirrored) -1f else 1f, 1f, pivot = Offset(x + pixel / 2f, 0f)) {
        drawImage(
            image = pictures[step.frame],
            dstOffset = IntOffset(x + (step.dx - across) * pixel, (to.y + (on.y + step.dy) * pixel).roundToInt() - over * pixel),
            dstSize = IntSize(sheet.size * pixel, sheet.size * pixel),
            filterQuality = FilterQuality.None,
        )
    }
}
