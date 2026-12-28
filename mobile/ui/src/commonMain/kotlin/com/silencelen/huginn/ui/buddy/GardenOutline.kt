package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.GardenShape
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.shapeOf
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * How somebody sees which of the things out there they have picked, or are at with the keyboard: a line along the shape of that.
 */

/** A light line all along the edge of [shape], each of whose pixels is [large] of the screen's, and a dark one round that: one of the two is seen on anything. Without a shape it is a soft light round it. */
internal fun Modifier.outlined(shape: GardenShape?, large: () -> Float): Modifier = drawBehind {
    if (shape == null) return@drawBehind glow()
    val pixel = large()
    fun along(line: List<GardenShape.Run>, colour: Color) {
        for ((x, y, many) in line) drawRect(colour, Offset(x * pixel, y * pixel), Size(many * pixel, pixel))
    }
    along(shape.outer, NIGHT.copy(alpha = 0.5f))
    along(shape.line, Color.White)
}

/** Round somebody who moves: nothing of them is in it. */
private fun DrawScope.glow() {
    if (size.minDimension <= 0f) return
    // Round, and as wide and as high as they are.
    scale(size.width / size.minDimension, size.height / size.minDimension) {
        val r = size.minDimension * 0.74f
        drawCircle(Brush.radialGradient(0.6f to Color.Transparent, 0.78f to Color.White.copy(alpha = 0.85f), 0.86f to NIGHT.copy(alpha = 0.35f), 1f to Color.Transparent, center = center, radius = r), r)
    }
}

/**
 * What is at [place] in this picture, as it is there. Null: that is nothing. It is looked for once, only when it is [asked] for, and not
 * by whoever draws: until it is found there is no line in it.
 */
@Composable
internal fun GardenPicture?.shapeOf(place: GardenPlace, asked: Boolean): GardenShape? {
    if (!asked || this == null) return null
    var found by remember(key, place) { mutableStateOf<GardenShape?>(SOUGHT) }
    LaunchedEffect(key, place) { if (found === SOUGHT) found = withContext(Dispatchers.Default) { shapeOf(place) } }
    return found
}
private val SOUGHT = GardenShape(0, 0, BooleanArray(0))

/** Somebody who can be pressed: with the keyboard on them there is a line round their [shape], or a light. */
@Composable
internal fun Modifier.pressable(what: String, shape: GardenShape?, pixel: () -> Float, keyboard: MutableInteractionSource = remember { MutableInteractionSource() }, onPress: () -> Unit): Modifier {
    val focused by keyboard.collectIsFocusedAsState()
    return then(if (focused && points()) Modifier.outlined(shape, pixel) else Modifier).pressable(what, keyboard, onPress)
}

/** All that is seen of somebody while they do [clip] in one place. */
internal fun BuddySheet.shape(clip: String): GardenShape {
    val own = BooleanArray(size * size)
    for (step in steps(clip)) pixels(step.frame).forEachIndexed { n, colour ->
        val (x, y) = n % size + step.dx to n / size + step.dy
        if (colour ushr 24 != 0 && x in 0 until size && y in 0 until size) own[y * size + x] = true
    }
    return GardenShape(size, size, own)
}
