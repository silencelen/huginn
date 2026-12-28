package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.DoorWay
import com.silencelen.huginn.ui.place
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * The way into a house of the garden: whoever presses it comes closer and closer to its door, that opens, there is light behind
 * it, and they are inside.
 */

/** They are on their way in at the door of [house], from where they stand outside. */
@Stable
internal class WayIn(val house: String) {
    /** What is behind the door is here. */
    var ready by mutableStateOf(false)

    /** They are so close that they see that. */
    var there = false

    /** The door opens. */
    var opened by mutableStateOf(false)

    /** They want to be in there, and not to wait for it. */
    var hurries = false
}

/** How near they are to the door they go in at, and how far that is open: what is outside is drawn so. [view] is what they see of that. */
@Stable
internal class Nearer(private val view: () -> GardenView?) {
    /** Whose door that is. Null: they are on no such way. */
    var place: GardenPlace? by mutableStateOf(null)
        private set
    var near by mutableFloatStateOf(0f)
        private set
    var open by mutableFloatStateOf(0f)
        private set

    /** The column they had before them where they set off, once they have gone along the garden for this door. */
    private var before: Float? = null

    /** Where the middle of it is in what they see. */
    fun at(): Offset {
        val (x, y) = place?.door?.place() ?: return Offset.Zero
        return view()?.run { Offset(across(x) - gone + fit.pixel / 2, down(y - HALF_DOOR).toFloat()) } ?: Offset.Zero
    }

    /**
     * Along the [way] of this [visit], until they are in there and nothing of what is outside is to be seen any more. The door is not opened before there
     * is something behind it, and where that takes long they stand before it for a moment and go back: they wait outside then, and can do something else.
     * A house they do not see is not gone to in this way.
     */
    suspend fun goes(way: WayIn, visit: GardenVisit, land: GardenPicture?, still: Boolean) = coroutineScope {
        val view = view()
        val to = land?.places?.firstOrNull { it.of == GardenPlace.HOUSE && it.house == way.house || it.of == GardenPlace.SHELTER && it.shelter == way.house }
        val door = to?.door?.place()
        val seen = view?.looks() ?: IntRange.EMPTY
        if (still || view == null || to == null || door == null || to.x > seen.last || to.x + to.wide <= seen.first) return@coroutineScope visit.passes(way)
        place = to
        // It is at the edge of what they see, or a little further along: they go there on the way.
        val edge = (seen.last - seen.first) / EDGE_PART
        if (door.first !in seen.first + edge..seen.last - edge) { before = view.columnAt(view.wide / 2f); launch { view.goTo(door.first + 0.5f) } }
        var ms = 0L
        // How far they were beyond the moment it opens as there was still nothing behind it, for how long they have stood before it, and what is left until they are in there.
        var shut = 0L
        var stood = 0L
        var left = DoorWay.ROOM_MS + LONGEST_MS
        var last = withFrameMillis { it }
        while (left > 0) {
            withFrameMillis { now ->
                val passed = (now - last).coerceIn(0, LONGEST_MS)
                last = now
                val inside = visit.open == way.house
                if (ms >= DoorWay.NEAR_MS) if (inside) left -= passed else stood += passed
                ms += passed * if (way.hurries) DoorWay.HURRIES else 1
                if (!inside && !way.ready) shut = (ms - DoorWay.OPENS_MS).coerceAtLeast(0)
                near = DoorWay.near(ms)
                open = DoorWay.open(ms - shut)
            }
            if (open > 0) way.opened = true
            if (ms >= DoorWay.IN_MS && !way.there) visit.reaches(way)
            if (stood >= DoorWay.STANDS_MS) return@coroutineScope visit.passes(way)
        }
        ends()
        visit.passes(way)
    }

    /** They have turned round, or are somewhere else: [outside] they go back to where they were. */
    suspend fun back(outside: Boolean) = coroutineScope {
        if (outside && near > 0) {
            before?.let { was -> view()?.let { launch { it.goTo(was) } } }
            val open = open
            val from = near
            animate(1f, 0f, animationSpec = tween(DoorWay.BACK_MS)) { left, _ -> near = from * left; this@Nearer.open = open * left }
        }
        ends()
    }

    private fun ends() { near = 0f; open = 0f; place = null; before = null }

    private companion object {
        /** So many rows over its foot is about the middle of a door. */
        const val HALF_DOOR = 8

        /** Nearer to one of its ends than this part of what they see it is at the edge of that. */
        const val EDGE_PART = 6

        /** With a longer wait between two frames than this it stands still for the rest of that. */
        const val LONGEST_MS = 100L
    }
}

/** What is outside, as somebody sees it who is so [near] to one of its doors. */
internal fun Modifier.closer(near: Nearer): Modifier = clipToBounds().graphicsLayer {
    val part = near.near
    if (part <= 0f) return@graphicsLayer
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = DoorWay.times(part)
    scaleY = scaleX
    val at = near.at()
    translationX = DoorWay.moved(at.x, size.width, part)
    translationY = DoorWay.moved(at.y, size.height, part)
}

/** Behind the door there is light, and that is what is seen while the one goes and the other comes. */
internal fun Modifier.lightBehind(near: Nearer): Modifier = drawBehind { if (near.near > 0f) drawRect(LIGHT) }

/** The door they come to, as far as it is open: its leaf, as it is in the [picture] of the land, turns away to the left, and behind it there is light. */
@Composable
internal fun GardenView.Opens(near: Nearer, picture: () -> ImageBitmap?) {
    val place = near.place ?: return
    val (left, top, wide, tall) = place.opens.takeIf { it.size > 3 } ?: return
    val round = place.opens.getOrElse(4) { 0 }
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.opens")) {
        val open = near.open
        if (open <= 0f) return@Canvas
        val image = picture()
        // As much of it as is equally wide is one piece, and each reaches a little into the next: whoever is close sees no lines between them.
        val pieces = (0 until tall).groupBy { row ->
            // A round top is narrower the higher up it is.
            if (row >= round) 0 else (wide / 2f * (1 - sqrt(1 - ((round - row - 0.5f) / round).let { it * it }))).roundToInt()
        }.filterKeys { wide > 2 * it }.map { (cut, rows) -> Piece(left + cut, wide - 2 * cut, top + rows.first(), rows.size) }
        // All of the leaf turns about its left side, and what is narrower than the rest goes behind the frame with that.
        fun from(it: Piece) = across(left) + ((it.left - left) * (1 - open) * fit.pixel).roundToInt()
        fun leaf(it: Piece) = (it.wide * (1 - open) * fit.pixel).roundToInt().coerceAtLeast(long(1))
        // Light is where the leaf is not any more, and a little under its edge: anywhere else it would shine out along the sides of that.
        for (it in pieces) maxOf(across(it.left), from(it) + leaf(it) - long(1)).let { x ->
            drawRect(LIGHT, Offset(x.toFloat(), down(it.top).toFloat()), Size((across(it.left + it.wide) - x).toFloat(), (down(top + tall) - down(it.top)).toFloat()))
        }
        for ((n, it) in pieces.withIndex()) {
            val high = down(it.top + it.tall) - down(it.top)
            val (from, leaf) = from(it) to leaf(it)
            if (from + leaf > across(it.left)) clipRect(left = across(it.left).toFloat()) {
                if (image != null) drawImage(image, IntOffset(it.left, it.top), IntSize(it.wide, it.tall), IntOffset(from, down(it.top)), IntSize(leaf, high + if (n < pieces.lastIndex) 1 else 0), filterQuality = FilterQuality.None)
                // Its edge is in the shade.
                drawRect(EDGE, Offset((from + leaf - long(1)).toFloat(), down(it.top).toFloat()), Size(long(1).toFloat(), high.toFloat()))
            }
        }
    }
}

/** A part of a door that is equally wide all along: its first column, how wide it is, its first row and how many of those. */
private class Piece(val left: Int, val wide: Int, val top: Int, val tall: Int)

/** Nothing else happens to whoever is on the way in: one more press, wherever it is, and they are there at once. */
@Composable
internal fun OnTheWay(way: WayIn) = Box(
    Modifier.fillMaxSize().testTag("$GARDEN_TAG.way").pointerInput(way) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).let { event ->
                if (event.type == PointerEventType.Press) way.hurries = true
                event.changes.forEach { it.consume() }
            }
        }
    },
)

/** And so with any key. What goes back, and what is pressed together with another key, is not for this. */
internal fun WayIn.hears(event: KeyEvent): Boolean {
    if (event.withAnother || event.key == Key.Escape || event.key == Key.Back) return false
    if (event.type == KeyEventType.KeyDown) hurries = true
    return true
}

private val LIGHT = Color(0xFFFFE6A0)
private val EDGE = Color(0x59241810)
