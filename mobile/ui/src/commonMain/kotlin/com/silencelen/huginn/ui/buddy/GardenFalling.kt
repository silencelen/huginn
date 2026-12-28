package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenFalling
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.FallingStar
import com.silencelen.huginn.ui.FallingStars
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.random.Random

/**
 * Stars fall over this [land], one after the other: each of them once, somewhere in the sky that is in view just then, and behind all that stands there.
 * Where the sky is behind the land, in [back], they fall in that, and stay in the view with it.
 */
@Composable
internal fun GardenView.StarsFall(land: GardenPicture, falls: GardenFalling, sheet: BuddySheet, playing: StateFlow<Boolean>, back: Backdrop? = null) {
    var star by remember { mutableStateOf<FallingStar?>(null) }
    var step by remember { mutableIntStateOf(0) }
    // Each answer of the server says once more how many of them there are: that does not end the one that falls.
    LaunchedEffect(this, land.key, back, falls.every, sheet, playing) {
        playing.collectLatest { moves ->
            star = null
            while (moves) {
                delay(FallingStars.pause(falls.every, Random))
                val seen = looks()
                val next = FallingStars.next(sheet, seen, (land.line - down(land.line) / fit.pixel).toInt(), { skyEnds(land, back, it) }, Random)?.let { if (back == null) it else it.copy(x = it.x - seen.first + fit.from.toInt()) } ?: continue
                for ((i, it) in sheet.steps(next.clip).withIndex()) {
                    step = i
                    star = next
                    delay(it.ms)
                }
                star = null
            }
        }
    }
    val pictures = remember(sheet) { Pictures(sheet) }
    val falling = star ?: return
    Canvas(Behind.STARS_THAT_FALL.of(land).inSky(land, this).testTag("$GARDEN_TAG.falling")) {
        val at = sheet.steps(falling.clip).getOrNull(step) ?: return@Canvas
        behind(this@StarsFall, land, sheet, pictures[at.frame], falling.x + at.dx, falling.y + at.dy)
    }
}
