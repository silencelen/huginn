package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenSun
import com.silencelen.huginn.data.GardenSunset
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.down
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.next
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/**
 * The sun as it goes down, in each of the places where it does; or, where the sky is behind the land, the one there is, wherever they are in the
 * garden. Once it is dark it is gone, whether the server has said so by then or not.
 *
 * @param since when the server has said all of this, by the clock [now]
 */
@Composable
internal fun GardenView.Suns(land: GardenPicture, evening: GardenSunset, sheet: BuddySheet, since: Long, now: () -> Long, playing: StateFlow<Boolean>) {
    val suns = if (land.behind == null) evening.suns else evening.suns.take(1)
    for ((n, sun) in suns.withIndex()) key(n) { Sun(land, evening, sun, sheet, since, now, playing, "$GARDEN_TAG.sun.$n") }
}

@Composable
private fun GardenView.Sun(land: GardenPicture, evening: GardenSunset, sun: GardenSun, sheet: BuddySheet, since: Long, now: () -> Long, playing: StateFlow<Boolean>, tag: String) {
    val (x, y) = sun.at.place() ?: return
    // It goes on by a row about three times a minute, and between two of those there is nothing to be done.
    var row by remember(evening, sun, since) { mutableStateOf(evening.down(sun, now() - since)) }
    LaunchedEffect(evening, sun, since, playing, still) {
        playing.collectLatest { moves ->
            do {
                val ms = now() - since
                row = evening.down(sun, ms)
                if (row != null) delay(evening.next(sun, ms))
            } while (row != null && (moves || still))
        }
    }
    val down = row ?: return
    val image = remember(sheet) { sheet.steps(BuddyClips.NOW).firstOrNull()?.let { buddyBitmap(sheet, it.frame) } } ?: return
    Canvas(Behind.SUN.of(land).inSky(land, this).testTag(tag)) {
        if (land.behind == null) return@Canvas behind(this@Sun, land, sheet, image, x, y + down)
        stamp(Stamp(image, sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())), orbs().x.roundToInt(), skyRow(land, y + down), skies())
    }
}

/** So far down the view row [y] of this [land] is, also where that is left out there: whatever crosses the sky goes by the ground. */
internal fun GardenView.row(land: GardenPicture, y: Int): Int = down(land.line) + long(y - land.line)

/**
 * [image], one of those in [sheet], with its foot at column [x] and row [y], and behind all that stands in this [land]: in each column there is
 * only so much of it as is over the row in which the sky ends there. Where the sky is behind the land this is painted before that, and all of it.
 * [turned] it heads the other way.
 */
internal fun DrawScope.behind(view: GardenView, land: GardenPicture, sheet: BuddySheet, image: ImageBitmap, x: Int, y: Int, turned: Boolean = false) = with(view) {
    val (footX, footY) = sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())
    val top = y - footY
    for (c in 0 until sheet.size) {
        val column = if (turned) x + footX - c else x - footX + c
        val rows = if (land.behind != null) sheet.size else (land.skyEnds(column) - top).coerceAtMost(sheet.size)
        if (rows > 0) drawImage(
            image, srcOffset = IntOffset(c, 0), srcSize = IntSize(1, rows),
            dstOffset = IntOffset(across(column), row(land, top)), dstSize = IntSize(across(column + 1) - across(column), long(rows)), filterQuality = softly,
        )
    }
}
