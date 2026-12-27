package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

/** Stars fall over this [land], one after the other: each of them once, somewhere in the sky that is in view just then, and behind all that stands there. */
@Composable
internal fun GardenView.StarsFall(land: GardenPicture, falls: GardenFalling, sheet: BuddySheet, playing: StateFlow<Boolean>) {
    var star by remember { mutableStateOf<FallingStar?>(null) }
    var step by remember { mutableIntStateOf(0) }
    // Each answer of the server says once more how many of them there are: that does not end the one that falls.
    LaunchedEffect(this, land.key, falls.every, sheet, playing) {
        playing.collectLatest { moves ->
            star = null
            while (moves) {
                delay(FallingStars.pause(falls.every, Random))
                val next = FallingStars.next(sheet, looks(), land.line - down(land.line) / fit.pixel, land::skyEnds, Random) ?: continue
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
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.falling")) {
        val at = sheet.steps(falling.clip).getOrNull(step) ?: return@Canvas
        behind(this@StarsFall, land, sheet, pictures[at.frame], falling.x + at.dx, falling.y + at.dy)
    }
}
