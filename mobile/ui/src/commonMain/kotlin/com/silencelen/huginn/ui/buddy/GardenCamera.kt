package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as Paper
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.ui.GardenShot
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * A picture of the garden, as it is in that moment, for somebody to keep or to show. Its button is in the corner; the
 * picture comes out under that, and is large on a card of its own, with what can be done with it.
 */

/** One that has been taken, printed on its paper: of whom, and on what [day]. */
@Stable
class GardenPrint internal constructor(internal val name: String, internal val day: String, internal val image: ImageBitmap) {
    internal val file: SentFile get() = "$name, $day.png".let { SentFile(id = it, name = it, mime = "image/png", image = true) }
}

/** What takes one: it sees what the view of the garden sees, and knows where the buddy is in that, and who else is there. */
@Stable
internal class GardenLens {
    /** The views that are there just now, where the buddy is in each that has it, and where somebody else is. */
    val views = mutableListOf<GardenView>()
    val spots = mutableListOf<() -> GardenSpot?>()
    val others = mutableListOf<() -> GardenPlace?>()
    val view: GardenView? get() = views.lastOrNull()
    private fun at(): GardenSpot? = spots.lastOrNull()?.invoke()

    /** Where in this view the other one is, if all of that is in it. */
    private fun GardenView.other(): GardenShot.With? = others.lastOrNull()?.invoke()?.takeIf { shows(it.x until it.x + it.wide) }?.let {
        GardenShot.With(across(it.x) - scroll.value, down(it.y), across(it.x + it.wide) - scroll.value, down(it.y + it.tall))
    }

    /** All that is drawn is to be kept as well, and that has been done. */
    var looks by mutableStateOf(false)
        private set
    var seen = false

    /** What is on the one that is being taken. */
    var shot by mutableStateOf<GardenShot?>(null)

    /** Null: there is nothing to be seen here yet. */
    suspend fun takes(layer: GraphicsLayer): ImageBitmap? {
        val view = view ?: return null
        seen = false
        looks = true
        try {
            var left = FRAMES
            while (!seen && left-- > 0) withFrameNanos { }
            if (!seen) return null
            // What is not to be on it ([points]) may go only with the next one.
            withFrameNanos { }
            val feet = at()?.takeIf { !it.inside && it.x in view.looks() }?.let { view.across(it.x) - view.scroll.value + view.fit.pixel / 2 to view.down(it.y) }
            shot = GardenShot.of(layer.size.width, layer.size.height, view.fit.pixel, (-view.scroll.value).mod(view.fit.pixel), feet, view.other()) ?: return null
            return readable(layer.toImageBitmap())
        } finally { looks = false }
    }

    private companion object { const val FRAMES = 10 }
}

internal val LocalGardenLens = staticCompositionLocalOf<GardenLens?> { null }

/** Whether something is to say what the keyboard or the cursor is at: a frame, or a name. Not while a picture is taken, which would have it on it. */
@Composable
internal fun points(): Boolean = LocalGardenLens.current?.looks != true

/** Whatever is drawn here goes to [layer] as well, for as long as [lens] looks. */
internal fun Modifier.seenBy(lens: GardenLens, layer: GraphicsLayer): Modifier = drawWithContent {
    if (!lens.looks) { drawContent(); return@drawWithContent }
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
    lens.seen = true
}

/**
 * The button that takes a picture, and under it the one that has just come out of it: that is there for a while, and
 * opens where somebody presses it.
 *
 * @param name whose garden it is, and [day] what day it is there
 */
@Composable
internal fun GardenCamera(visit: GardenVisit, lens: GardenLens, layer: GraphicsLayer, name: String, day: String, still: Boolean, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val measurer = rememberTextMeasurer()
    val letters = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
    val busy = remember { booleanArrayOf(false) }
    val take: () -> Unit = {
        if (!busy[0]) {
            busy[0] = true
            scope.launch {
                try {
                    val whole = lens.takes(layer) ?: return@launch
                    val shot = lens.shot ?: return@launch
                    val words = Words(measurer, letters, name, day, shot.wide * shot.times)
                    val image = withContext(Dispatchers.Default) { printed(whole, shot, words) }
                    visit.print = GardenPrint(name, day, image)
                } finally { busy[0] = false }
            }
        }
    }
    Column(modifier, horizontalAlignment = Alignment.End) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface, shape = CircleShape,
            border = BorderStroke(1.dp, LocalHuginnColors.current.outlineHairline), modifier = Modifier.padding(Scale.s12),
        ) { IconButton(take, Modifier.size(48.dp).testTag("$GARDEN_TAG.camera")) { Icon(Icons.Outlined.PhotoCamera, contentDescription = GardenWords.TAKE, modifier = Modifier.size(Scale.iconLarge)) } }
        val print = visit.print
        // On the card there is all of it.
        val out = print != null && visit.card == null
        val last = remember { arrayOfNulls<GardenPrint>(1) }
        if (print != null) last[0] = print
        val waits = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(OUT_MS, containsText = true, containsControls = true) ?: OUT_MS
        val on = remember { mutableStateOf(false) }
        LaunchedEffect(print, out) {
            if (!out) return@LaunchedEffect
            delay(waits)
            // Whoever is at it with the keyboard has it for as long as they like.
            snapshotFlow { on.value }.first { !it }
            if (visit.print === print) visit.print = null
        }
        Box(Modifier.clipToBounds()) {
            androidx.compose.animation.AnimatedVisibility(
                out,
                enter = if (still) fadeIn(snap()) else slideInVertically(tween(COMES_OUT_MS, easing = LinearOutSlowInEasing)) { -it },
                exit = if (still) fadeOut(snap()) else fadeOut(tween(CARD_MS)),
            ) {
                last[0]?.let {
                    Image(
                        it.image, contentDescription = GardenWords.PRINT, contentScale = ContentScale.FillWidth, filterQuality = FilterQuality.Medium,
                        modifier = Modifier.padding(start = Scale.s12, end = Scale.s12, bottom = Scale.s12).width(PRINT_WIDE).shadow(3.dp).onFocusChanged { on.value = it.hasFocus }
                            .clickable(onClickLabel = "Open it") { visit.show(GardenCard.Print) }
                            .semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.print"),
                    )
                }
            }
        }
    }
}

/** What has been taken is seen for a moment: the corners of it, and a flash. */
@Composable
internal fun GardenFlash(lens: GardenLens, still: Boolean) {
    val shot = lens.shot ?: return
    val gone = remember(shot) { Animatable(0f) }
    LaunchedEffect(shot) {
        if (still) delay(FLASH_MS.toLong()) else gone.animateTo(1f, tween(FLASH_MS))
        lens.shot = null
    }
    val pixel = lens.view?.fit?.pixel ?: return
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.flash")) {
        val at = Offset(shot.left.toFloat(), shot.top.toFloat())
        val size = Size(shot.wide.toFloat(), shot.tall.toFloat())
        if (!still) drawRect(Color.White, at, size, alpha = FLASH * (1 - gone.value * 2).coerceAtLeast(0f))
        // A shade of their own behind them: on snow they would not be seen.
        corners(at + Offset(pixel.toFloat(), pixel.toFloat()), size, pixel, Color.Black.copy(alpha = 0.35f))
        corners(at, size, pixel, Color.White)
    }
}

private fun DrawScope.corners(at: Offset, size: Size, pixel: Int, colour: Color) {
    val (long, thick) = size.width / CORNER to 2f * pixel
    for (right in listOf(false, true)) for (low in listOf(false, true)) {
        val (x, y) = (if (right) at.x + size.width - long else at.x) to (if (low) at.y + size.height - thick else at.y)
        drawRect(colour, Offset(x, y), Size(long, thick))
        drawRect(colour, Offset(if (right) at.x + size.width - thick else at.x, if (low) at.y + size.height - long else at.y), Size(thick, long))
    }
}

/** What is written under a picture as [wide] as that, as large as there is room for both. */
private class Words(measurer: TextMeasurer, letters: TextStyle, name: String, day: String, wide: Int) {
    private val one = Density(1f)
    private val laid = wide.toFloat().let { room ->
        fun laid(size: Float) = listOf(name to INK, day to FAINT).map { (words, ink) ->
            measurer.measure(words, letters.copy(color = ink, fontSize = size.sp, lineHeight = (size * 1.3f).sp, letterSpacing = 0.sp), maxLines = 1, softWrap = false, constraints = Constraints(), layoutDirection = LayoutDirection.Ltr, density = one)
        }
        val all = laid(room * LETTERS)
        val need = all.sumOf { it.size.width } + room * APART
        if (need <= room) all else laid(room * LETTERS * room / need)
    }
    val name: TextLayoutResult get() = laid[0]
    val day: TextLayoutResult get() = laid[1]
}

/** What is on [shot] of [whole], on paper, with [words] under it. */
private fun printed(whole: ImageBitmap, shot: GardenShot, words: Words): ImageBitmap {
    val (wide, tall) = shot.wide * shot.times to shot.tall * shot.times
    // One of the paper's own pixels: that much is its thickness, and the line around the picture.
    val dot = wide / DOTS
    val (edge, foot) = 6 * dot to 16 * dot
    val image = ImageBitmap(wide + 2 * edge, edge + tall + foot)
    val size = Size(image.width.toFloat(), image.height.toFloat())
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Paper(image), size) {
        drawRect(FRAME)
        drawRect(FRAME_SHADE, Offset(size.width - dot, 0f), Size(dot.toFloat(), size.height))
        drawRect(FRAME_SHADE, Offset(0f, size.height - 2 * dot), Size(size.width, 2f * dot))
        drawRect(LINE, Offset((edge - dot).toFloat(), (edge - dot).toFloat()), Size((wide + 2 * dot).toFloat(), (tall + 2 * dot).toFloat()))
        drawImage(whole, IntOffset(shot.left, shot.top), IntSize(shot.wide, shot.tall), IntOffset(edge, edge), IntSize(wide, tall), filterQuality = FilterQuality.None)
        // Between the picture and the lower edge of the paper, both on one line.
        val line = edge + tall + dot + (foot - 3 * dot + words.name.firstBaseline * 0.72f) / 2
        drawText(words.name, topLeft = Offset(edge.toFloat(), line - words.name.firstBaseline))
        drawText(words.day, topLeft = Offset((edge + wide - words.day.size.width).toFloat(), line - words.day.firstBaseline))
    }
    return image
}

/** So many of the paper's own pixels are across the picture, as on every one of these. */
private const val DOTS = 72
private val FRAME = Color(0xFFFFFDF4)
private val FRAME_SHADE = Color(0xFFD8D3C4)
private val LINE = Color(0xFFCFC8B6)
private val INK = Color(0xFF4A4358)
private val FAINT = Color(0xFF857A67)

/** Its letters are so large, and there is so much between who it is and when it was at the least: parts of how wide it is. */
private const val LETTERS = 0.075f
private const val APART = 0.06f

/** How long the corners are there, the flash at its brightest, and how long each of them is: a part of the picture's width. */
private const val FLASH_MS = 600
private const val FLASH = 0.9f
private const val CORNER = 10

/** A picture comes out so fast, and is there for so long; and so wide it is there. */
private const val COMES_OUT_MS = 700
private const val OUT_MS = 8_000L
private val PRINT_WIDE = 120.dp
