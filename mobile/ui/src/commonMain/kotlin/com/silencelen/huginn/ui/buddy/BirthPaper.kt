package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.silencelen.huginn.data.Birth
import com.silencelen.huginn.data.BirthCertificate
import com.silencelen.huginn.data.BirthPart
import com.silencelen.huginn.data.BirthTrait
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.ui.BirthWords
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.shadeUnder
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.floor

/*
 * A birth certificate: a sheet of cream paper with a photo of the day it hatched on it, who it is, how rare that is, what it is made
 * of and what of that it has from its parent, and what it is like, as lights on strings against the night sky.
 *
 * It is paper by day and by night, whatever the app looks like, so that a picture of it is the same wherever it was taken.
 */

const val BIRTH_TAG = "birth"

private val CREAM = Color(0xFFFFFDF4)
private val EDGE = Color(0xFFE6DAB8)
/** It is as thick as a card, and that is seen at its foot. */
private val LIP = Color(0xFFC9BFA4)
private val INK = Color(0xFF2A2F45)
private val SOFT = Color(0xFF5A5F78)
private val WARM = Color(0xFF865324)

/** How rare something is, in the colours of the garden's own lights. There is always a word beside them. */
private val TIERS = mapOf("common" to Color(0xFFC9CFDF), "uncommon" to Color(0xFF7FD08A), "rare" to Color(0xFF63B8FF), "epic" to Color(0xFFC790FF), "legendary" to Color(0xFFFFC54D))
private fun tierColour(tier: String): Color = TIERS[tier] ?: EDGE

/** So much of the window is left free round it, and so wide it is at the most, in letters of the usual size: with one column, and with two. */
private val AROUND = 12.dp
private val NARROW = 440.dp
private val WIDE = 800.dp

/** With so much room for each of them there are two. */
private val COLUMN = 300.dp
private val CORNER = 26.dp
private val SHEET = RoundedCornerShape(CORNER)

private const val COMES_MS = 320
private val POPS = CubicBezierEasing(0.2f, 1.25f, 0.4f, 1f)

/** What there is while it is not here yet, or cannot be had. [Here.whole]: there are no more pictures to come. */
private sealed interface BirthFetched {
    data object Not : BirthFetched
    data class Here(val it: BirthCertificate, val whole: Boolean) : BirthFetched
    data class Failed(val why: String) : BirthFetched
}

/**
 * The certificate that is [on], over everything: Escape, back and a press beside it put it away. It has a window of its own, unless
 * somebody has the keyboard in a text field: then it lies over that, and every other key goes on into the field.
 *
 * One that comes by itself nobody has asked for just now: in its first moment a press is not meant for it ([meant]).
 */
@Composable
internal fun BirthOpen(on: BirthPapers.Open, papers: BirthPapers, making: Making, playing: StateFlow<Boolean>, still: Boolean) {
    val (keeper, generation) = papers.keeper to on.generation
    var got by remember { mutableStateOf<BirthFetched>(keeper.state.value.births[generation]?.let { BirthFetched.Here(it, it.whole) } ?: BirthFetched.Not) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) {
        if ((got as? BirthFetched.Here)?.it?.whole == true) return@LaunchedEffect
        if (got is BirthFetched.Failed) got = BirthFetched.Not
        val (it, why) = keeper.birth(generation)
        if (it != null) got = BirthFetched.Here(it, whole = true) else if (got is BirthFetched.Not) if (why == null) papers.close() else got = BirthFetched.Failed(why)
    }
    val meant = meant(on)
    val close = { if (!on.byItself || meant()) papers.close() }
    val beside: @Composable () -> Unit = {
        // There is nothing to press beside it for whoever cannot see that: they have its button, and the way back.
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }.padding(AROUND).testTag("$BIRTH_TAG.beside"), contentAlignment = Alignment.Center) {
            PaperInk { Paper(got, papers, making, playing, still, close, reads = !on.over) { tries++ } }
        }
    }
    if (!on.over) return Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) { DisableSelection { beside() } }
    DisposableEffect(papers) {
        papers.escape = { meant().also { if (it) papers.close() } }
        onDispose { papers.escape = null }
    }
    // A press on one of its buttons does not take the keyboard from whoever is writing either.
    Box(Modifier.fillMaxSize().focusProperties { canFocus = false }.background(BEHIND)) { beside() }
}

/** Over what is behind one that is in no window of its own. */
private val BEHIND = Color.Black.copy(alpha = 0.6f)

/** What is written on paper is dark, in every theme, and so is what can be pressed there. */
@Composable
private fun PaperInk(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(primary = WARM, surface = CREAM, onSurface = INK, onSurfaceVariant = SOFT, outline = EDGE, outlineVariant = EDGE),
    shapes = MaterialTheme.shapes, typography = MaterialTheme.typography,
) { CompositionLocalProvider(LocalContentColor provides INK, content = content) }

/** @param reads whoever has a keyboard reads on with it, and nobody else has that */
@Composable
private fun Paper(got: BirthFetched, papers: BirthPapers, making: Making, playing: StateFlow<Boolean>, still: Boolean, onClose: () -> Unit, reads: Boolean, onAgain: () -> Unit) = BoxWithConstraints {
    // With large letters it is a larger sheet, as far as there is room for that.
    val density = LocalDensity.current
    val letters = density.fontScale.coerceAtLeast(1f)
    val larger = letters.coerceAtMost(1.5f)
    val two = got is BirthFetched.Here && minOf(maxWidth, WIDE * larger) - SIDE * 2 >= COLUMN * 2 * letters + BETWEEN
    val (layer, picture) = rememberGraphicsLayer() to rememberGraphicsLayer()
    val down = rememberScrollState()
    /** All of its lights are on: a picture of it is of how it is, and not of how that comes to be. */
    var lit by remember { mutableStateOf(still) }
    Box(
        Modifier.widthIn(max = (if (two) WIDE else NARROW) * larger).fillMaxWidth()
            .comesUp(still, CORNER)
            // A press on the paper is none beside it.
            .pointerInput(Unit) { detectTapGestures { } }
            .background(LIP, SHEET).padding(bottom = 4.dp).background(CREAM, SHEET).clip(SHEET)
            .then(if (reads) Modifier.turnedByKey(down, still) else Modifier)
            .semantics { paneTitle = BirthWords.TITLE }.testTag(BIRTH_TAG),
    ) {
        when (got) {
            is BirthFetched.Here -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val (birth, own, parent) = got.it
                Box(Modifier.weight(1f, fill = false), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.verticalScroll(down)) {
                        Box(Modifier.keptIn(layer).background(CREAM).padding(FRAME).border(1.5.dp, EDGE, RoundedCornerShape(20.dp)).padding(horizontal = SIDE - FRAME, vertical = SIDE)) {
                            val photo: (@Composable () -> Unit)? = if (own == null && parent == null && got.whole) null else ({ Photo(birth, own, parent, playing) })
                            if (two) InTwo(birth, photo, lit) else InOne(birth, photo, lit)
                        }
                    }
                    // It fades out where there is more of it, and at its head before it is under the button there.
                    if (down.canScrollForward) Box(Modifier.fillMaxWidth().height(36.dp).background(Brush.verticalGradient(listOf(CREAM.copy(alpha = 0f), CREAM))))
                    Box(
                        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(BUTTON + 20.dp).graphicsLayer { alpha = (down.value / 20.dp.toPx()).coerceAtMost(1f) }
                            .background(Brush.verticalGradient(0f to CREAM, BUTTON / (BUTTON + 20.dp) to CREAM, 1f to CREAM.copy(alpha = 0f))),
                    )
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = SIDE).heightIn(min = 52.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    val name = "${BirthWords.file(birth.name)}.png"
                    // Not before everybody is on its photo who is to be there.
                    if (got.whole) Keeps(keeping(SentFile(id = name, name = name, mime = "image/png", image = true), making, opens = false, done = BirthWords::saved) {
                        // ⚠ THE LAYER IS THE SCREEN'S OWN: it is read here, and only what is made of that goes on elsewhere.
                        val image = papers.holding {
                            lit = true
                            // One to hear of that, one to do it, and one in which it has been drawn.
                            repeat(3) { withFrameNanos { } }
                            readable(layer.within(PICTURE_MOST, picture, density).toImageBitmap())
                        }
                        withContext(Dispatchers.Default) { pngOf(image) }
                    })
                }
            }
            BirthFetched.Not -> Waits(BirthWords.COMES)
            is BirthFetched.Failed -> Waits(got.why) { SaidButton(BirthWords.AGAIN, "$BIRTH_TAG.again", first = true, onPress = onAgain) }
        }
        IconButton(onClose, Modifier.align(Alignment.TopEnd).padding(8.dp).testTag("$BIRTH_TAG.close")) {
            Box(Modifier.size(32.dp).background(CREAM, CircleShape).border(1.dp, EDGE, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Close, contentDescription = BirthWords.PUT_AWAY, tint = SOFT, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private const val POPS_FROM = 0.86f

/** What puts it away ends so far down in its corner. */
private val BUTTON = 52.dp

/** A sheet that lies over everything else comes up a little as it comes, with the shade under it. Its [corner] is so round. */
@Composable
internal fun Modifier.comesUp(still: Boolean, corner: Dp): Modifier {
    val pops = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (!still) pops.animateTo(1f, tween(COMES_MS, easing = POPS)) }
    return graphicsLayer { scaleX = POPS_FROM + (1 - POPS_FROM) * pops.value; scaleY = scaleX }
        // What is see-through as a whole ends at its own edge: the shade round it fades by itself.
        .floats(corner) { pops.value.coerceIn(0f, 1f) }.graphicsLayer { alpha = pops.value.coerceIn(0f, 1f) }
}

/** The soft shade under a sheet that lies over everything else, as much of it as [there] says. */
private fun Modifier.floats(corner: Dp, there: () -> Float): Modifier = drawBehind {
    for (i in 1..SHADES) {
        val by = 2.5.dp.toPx() * i
        drawRoundRect(Color.Black.copy(alpha = 0.035f * there()), Offset(-by, 7.dp.toPx() - by), Size(size.width + 2 * by, size.height + 2 * by), CornerRadius(corner.toPx() + by))
    }
}

private const val SHADES = 9

/** The line round what is written is so far in, and that so far, and so much there is between two columns. */
private val FRAME = 10.dp
private val SIDE = 22.dp
private val BETWEEN = 28.dp

/** All that is drawn here goes to [layer] as well, however much of it has been scrolled out of sight. */
private fun Modifier.keptIn(layer: GraphicsLayer): Modifier = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

/** No side of a picture is longer than so many pixels: with large letters it is a very long sheet, and a phone cannot hold any size of it. */
private const val PICTURE_MOST = 8_000

/** This one, or where it is larger than [most] the same smaller, in [other]. */
private fun GraphicsLayer.within(most: Int, other: GraphicsLayer, density: Density): GraphicsLayer {
    val by = most.toFloat() / maxOf(size.width, size.height)
    if (by >= 1f) return this
    other.record(density, LayoutDirection.Ltr, IntSize((size.width * by).toInt(), (size.height * by).toInt())) { scale(by, by, Offset.Zero) { drawLayer(this@within) } }
    return other
}

/** Whoever has a keyboard reads on with it. With [rows] to press, the arrows go from one of them to the next. */
@Composable
internal fun Modifier.turnedByKey(down: ScrollState, still: Boolean, rows: Boolean = false): Modifier {
    val at = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val line = with(LocalDensity.current) { 56.dp.toPx() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { runCatching { focus.requestFocus() } }
    fun by(event: KeyEvent): Float? = when (event.key) {
        Key.DirectionDown -> line
        Key.DirectionUp -> -line
        Key.PageDown, Key.Spacebar -> down.viewportSize * 0.85f
        Key.PageUp -> down.viewportSize * -0.85f
        Key.MoveHome -> -down.maxValue.toFloat()
        Key.MoveEnd -> down.maxValue.toFloat()
        else -> null
    }
    fun to(event: KeyEvent): FocusDirection? = when (event.key) {
        Key.DirectionDown -> FocusDirection.Next
        Key.DirectionUp -> FocusDirection.Previous
        else -> null
    }.takeIf { rows }
    return onKeyEvent { event ->
        to(event)?.let { if (event.type == KeyEventType.KeyDown) at.moveFocus(it); return@onKeyEvent true }
        val by = by(event)
        if (by != null && event.type == KeyEventType.KeyDown) scope.launch { if (still) down.scrollTo((down.value + by).toInt()) else down.animateScrollBy(by) }
        by != null
    }.focusRequester(focus).focusable()
}

/** What can be done with the picture of it, as [keeping] has it, at the foot of the paper. */
@Composable
private fun Keeps(what: Pair<List<Bubble>, String?>) {
    val (does, said) = what
    Row(horizontalArrangement = Arrangement.spacedBy(Scale.s8), verticalAlignment = Alignment.CenterVertically) {
        for (it in does) SaidButton(it.name, "$GARDEN_TAG.card.${it.id}", first = false, if (it.on) Modifier else Modifier.graphicsLayer { alpha = 0.5f }.semantics { disabled() }, onPress = it.press)
    }
    if (said != null) Text(
        said, style = MaterialTheme.typography.bodySmall, color = SAID_FAINT, textAlign = TextAlign.Center,
        modifier = Modifier.padding(bottom = Scale.s8).semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.card.said"),
    )
}

@Composable
private fun Waits(words: String, more: @Composable () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Text(words, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$BIRTH_TAG.waits"))
    more()
}

// ------------------------------------------------------------ all of it

@Composable
private fun InOne(birth: Birth, photo: (@Composable () -> Unit)?, lit: Boolean) =
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(APART)) {
        Head(birth, photo)
        MadeOf(birth)
        IsLike(birth, lit)
        Loves(birth)
    }

@Composable
private fun InTwo(birth: Birth, photo: (@Composable () -> Unit)?, lit: Boolean) =
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BETWEEN), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(APART)) {
            Head(birth, photo)
            Loves(birth)
        }
        // Its button is in the corner above this one.
        Column(Modifier.weight(1f).padding(top = 22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(APART)) {
            MadeOf(birth)
            IsLike(birth, lit)
        }
    }

private val APART = 18.dp

/** Who it is: the photo of its first day, its name, when that was, whose child it is, and how rare. */
@Composable
private fun Head(birth: Birth, photo: (@Composable () -> Unit)?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // Beside its button there is as much room for it as beside nothing on the other side.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 28.dp)) {
            Pixelled(STAR, 1.5.dp)
            Fitted(BirthWords.TITLE, MaterialTheme.typography.labelLarge.copy(letterSpacing = 0.06.em, color = SOFT), Modifier.testTag("$BIRTH_TAG.title"), Modifier.weight(1f, fill = false))
            Pixelled(STAR, 1.5.dp)
        }
        Fitted(birth.name, MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold), Modifier.semantics { heading() }.testTag("$BIRTH_TAG.name"), least = MaterialTheme.typography.titleMedium.fontSize)
    }
    photo?.invoke()
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BirthWords.hatched(birth)?.let { Text(it, style = MaterialTheme.typography.bodyLarge.evenly(), textAlign = TextAlign.Center, modifier = Modifier.testTag("$BIRTH_TAG.day")) }
        BirthWords.family(birth)?.let { Text(it, style = MaterialTheme.typography.bodyMedium.evenly(), color = SOFT, textAlign = TextAlign.Center, modifier = Modifier.testTag("$BIRTH_TAG.family")) }
    }
    if (birth.rarity.isNotEmpty()) Type(birth)
}

private const val TRIES = 5

/**
 * A few words that belong on one line, in the middle: where that is too narrow for them they are smaller, but never smaller than [least],
 * and then they take another one.
 *
 * @param room how much of what it is in it may have
 * @param apart they may take more lines, and only no word is ever broken in two
 */
@Composable
private fun Fitted(words: String, style: TextStyle, modifier: Modifier = Modifier, room: Modifier = Modifier, least: TextUnit = 0.sp, apart: Boolean = false) = BoxWithConstraints(room, contentAlignment = Alignment.TopCenter) {
    val measure = rememberTextMeasurer()
    val fits = remember(words, style, least, apart, constraints.maxWidth, LocalDensity.current) {
        var fits = style
        // More than once: where a phone makes letters larger it does that more with small ones than with large ones.
        for (again in 1..TRIES) {
            val widest = (if (apart) words.split(' ') else listOf(words)).maxOf { measure.measure(it, fits, softWrap = false, maxLines = 1).size.width }
            val by = constraints.maxWidth / widest.coerceAtLeast(1).toFloat()
            if (by >= 1f || fits.fontSize.value <= least.value) break
            // It is measured in whole pixels, and a line that is one of them too long would be two.
            fits = maxOf(fits.fontSize.value * by * 0.98f, least.value).let { style.copy(fontSize = it.sp, lineHeight = style.lineHeight * (it / style.fontSize.value)) }
        }
        fits
    }
    Text(words, style = fits, textAlign = TextAlign.Center, modifier = modifier)
}

/** What stands in the middle and takes two lines has two of about the same length, where the device can do that. */
private fun TextStyle.evenly() = copy(lineBreak = LineBreak.Heading)

/** How rare it is altogether: that is what it is. */
@Composable
private fun Type(birth: Birth) = Column(
    Modifier.semantics(mergeDescendants = true) {}.testTag("$BIRTH_TAG.type"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    val colour = tierColour(birth.rarity)
    Box(
        Modifier.shadow(3.dp, CircleShape, ambientColor = colour, spotColor = colour)
            .background(Brush.verticalGradient(listOf(lighter(colour, 0.45f), colour)), CircleShape).border(1.5.dp, darker(colour, 0.22f), CircleShape)
            .padding(horizontal = 24.dp, vertical = 7.dp),
    ) { Fitted(BirthWords.type(birth), MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, color = INK), Modifier.testTag("$BIRTH_TAG.rarity")) }
    BirthWords.remark(birth)?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium.evenly(), textAlign = TextAlign.Center, modifier = Modifier.testTag("$BIRTH_TAG.remark"))
    }
    if (birth.shimmer) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("$BIRTH_TAG.shimmers")) {
        Pixelled(STAR, 1.5.dp)
        Text(BirthWords.SHIMMERS, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
    }
}

private fun lighter(c: Color, by: Float) = Color(c.red + (1 - c.red) * by, c.green + (1 - c.green) * by, c.blue + (1 - c.blue) * by)
private fun darker(c: Color, by: Float) = Color(c.red * (1 - by), c.green * (1 - by), c.blue * (1 - by))

@Composable
private fun Heading(words: String, modifier: Modifier = Modifier, colour: Color = SOFT) =
    Text(words, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = colour, modifier = modifier.semantics { heading() })

/** What it is made of: of a first one all of it with the odds, of a child what is new in the family, what is back in it, and what it has from its parent. */
@Composable
private fun MadeOf(birth: Birth) {
    if (birth.parts.isEmpty()) return
    val (news, old) = BirthWords.news(birth) to BirthWords.handedDown(birth)
    val back = BirthWords.back(birth)
    val rest = birth.parts - news.toSet() - old.toSet() - back.flatMap { it.second }.toSet()
    val card = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (news.isNotEmpty()) Parts(BirthWords.NEW, news, "new", Modifier.background(NEWS, RoundedCornerShape(16.dp)).then(card), STAR)
        back.forEachIndexed { n, (words, parts) -> Parts(words, parts, "back.$n", Modifier.border(1.5.dp, NEWS, RoundedCornerShape(16.dp)).then(card), HEART) }
        if (old.isNotEmpty()) Parts(BirthWords.from(birth), old, "from", Modifier.padding(horizontal = 12.dp))
        if (rest.isNotEmpty()) Parts(BirthWords.MADE_OF, rest, "parts", Modifier.padding(horizontal = if (rest.size == birth.parts.size) 0.dp else 12.dp))
    }
}

/** Under what is new, like the light of a lamp. */
private val NEWS = Color(0xFFFFF0C4)

@Composable
private fun Parts(name: String, parts: List<BirthPart>, tag: String, modifier: Modifier, sign: BirthSign? = null) = Column(
    modifier.fillMaxWidth().testTag("$BIRTH_TAG.$tag"), verticalArrangement = Arrangement.spacedBy(5.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        sign?.let { Pixelled(it, 1.5.dp) }
        Heading(name, colour = if (sign != null) WARM else SOFT)
    }
    for (part in parts) Part(part)
}

/** One part: the dot has the colour of how rare it is, and the word for that is at the end of the line, or under it where there is no room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Part(part: BirthPart) = Row(Modifier.fillMaxWidth().testTag("$BIRTH_TAG.part.${part.slot}").clearAndSetSemantics { contentDescription = BirthWords.whole(part) }) {
    val style = MaterialTheme.typography.bodyMedium
    val high = with(LocalDensity.current) { style.lineHeight.toDp() }
    Box(Modifier.height(high), contentAlignment = Alignment.Center) { Box(Modifier.size(11.dp).background(tierColour(part.tier), CircleShape).border(1.5.dp, INK.copy(alpha = 0.4f), CircleShape)) }
    Spacer(Modifier.width(8.dp))
    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = SOFT)) { append("${BirthWords.slot(part.slot)}: ") }
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(BirthWords.part(part)) }
            },
            style = style, modifier = Modifier.padding(end = 6.dp),
        )
        Text(listOfNotNull(BirthWords.rarity(part.tier).ifEmpty { null }, BirthWords.odds(part)).joinToString(", "), style = MaterialTheme.typography.bodySmall.copy(lineHeight = style.lineHeight), color = SOFT)
    }
}

/** What it loves, what not, and what it is drawn to, each with its sign. */
@Composable
private fun Loves(birth: Birth) {
    val all = listOf(HEART to BirthWords.loves(birth), CLOUD to BirthWords.dislikes(birth), STAR to BirthWords.drawn(birth)).mapNotNull { (sign, words) -> words?.let { sign to it } }
    if (all.isNotEmpty()) Column(Modifier.fillMaxWidth().testTag("$BIRTH_TAG.loves"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val style = MaterialTheme.typography.bodyMedium
        val high = with(LocalDensity.current) { style.lineHeight.toDp() }
        for ((sign, words) in all) Row {
            Box(Modifier.size(width = 20.dp, height = high), contentAlignment = Alignment.Center) { Pixelled(sign, 2.dp) }
            Spacer(Modifier.width(8.dp))
            Text(words, style = style, modifier = Modifier.weight(1f))
        }
    }
}

// ------------------------------------------------------------ its character

private val EVENING = Brush.verticalGradient(listOf(Color(0xFF0D1330), Color(0xFF232B5C)))
private val MOONLIGHT = Color(0xFFEDF0FF)
private val STRING = Color(0x66FFFFFF)
private val OUT = Color(0xFFAEB9DE)
private val LAMP = Color(0xFFFFE9A8)
private val GLOW = Color(0xFFFFD273)

/** They come on one after the other, once the paper is there. */
private const val DARK_MS = 420
private const val EACH_MS = 170
private const val ON_MS = 420

/** With less than this between its words a string is under them. */
private val STRING_LEAST = 104.dp

/** What it is like: on each string one of five lights is on, nearer to the one word or to the other. [lit]: they do not come on, they are. */
@Composable
private fun IsLike(birth: Birth, lit: Boolean) {
    val traits = BirthWords.traits(birth)
    if (traits.isEmpty()) return
    val all = DARK_MS + EACH_MS * (traits.size - 1) + ON_MS
    val on = remember { Animatable(if (lit) all.toFloat() else 0f) }
    LaunchedEffect(all, lit) { if (lit) on.snapTo(all.toFloat()) else on.animateTo(all.toFloat(), tween((all - on.value).toInt().coerceAtLeast(0), easing = LinearEasing)) }
    val style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
    val measure = rememberTextMeasurer()
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(EVENING).drawBehindStars().padding(horizontal = 14.dp, vertical = 12.dp).testTag("$BIRTH_TAG.traits"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Heading(BirthWords.IS_LIKE, Modifier.padding(bottom = 2.dp), OUT)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val (one, other) = remember(traits, style, measure) {
                fun widest(of: (BirthTrait) -> String) = traits.maxOf { measure.measure(of(it), style, maxLines = 1).size.width + 1 }
                widest { BirthWords.ends(it).first } to widest { BirthWords.ends(it).second }
            }.let { (a, b) -> with(LocalDensity.current) { a.toDp() to b.toDp() } }
            val beside = one + other + STRING_LEAST <= maxWidth
            // A string is a picture: for somebody who reads from the right it is not the other way round.
            AsDrawn {
                Column {
                    traits.forEachIndexed { n, trait ->
                        val (first, second) = BirthWords.ends(trait)
                        val shines = { ((on.value - DARK_MS - EACH_MS * n) / ON_MS).coerceIn(0f, 1f) }
                        val row = Modifier.fillMaxWidth().testTag("$BIRTH_TAG.trait.${trait.axis}").clearAndSetSemantics { contentDescription = BirthWords.trait(trait) }
                        if (beside) Row(row, verticalAlignment = Alignment.CenterVertically) {
                            Word(first, style, Modifier.width(one), TextAlign.End)
                            Lights(BirthWords.lit(trait) ?: 0, shines, Modifier.weight(1f))
                            Word(second, style, Modifier.width(other), TextAlign.Start)
                        } else Column(row.padding(vertical = 2.dp)) {
                            Row(Modifier.fillMaxWidth()) {
                                Word(first, style, Modifier.weight(1f), TextAlign.Start)
                                Word(second, style, Modifier.weight(1f), TextAlign.End)
                            }
                            Lights(BirthWords.lit(trait) ?: 0, shines, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Word(words: String, style: TextStyle, modifier: Modifier, align: TextAlign) = Text(words, style = style, color = MOONLIGHT, textAlign = align, modifier = modifier)

/** A string with five lamps on it, the one at [lit] on, by as much as [on] says. */
@Composable
private fun Lights(lit: Int, on: () -> Float, modifier: Modifier) = Canvas(modifier.height(32.dp)) {
    val (left, right) = 10.dp.toPx() to size.width - 10.dp.toPx()
    val (high, sag) = 7.dp.toPx() to 6.dp.toPx()
    fun at(t: Float) = Offset(left + (right - left) * t, high + 4 * sag * t * (1 - t))
    drawPath(Path().apply { moveTo(left, high); quadraticTo((left + right) / 2, high + 2 * sag, right, high) }, STRING, style = Stroke(1.2.dp.toPx()))
    for (i in 0 until BirthWords.LIGHTS) {
        val hook = at(0.04f + 0.92f * i / (BirthWords.LIGHTS - 1))
        val by = if (i == lit) on() else 0f
        val lamp = hook + Offset(0f, 7.dp.toPx())
        drawLine(STRING, hook, lamp, 1.2.dp.toPx())
        val round = 3.4.dp.toPx() + 3.2.dp.toPx() * by
        if (by > 0f) {
            val far = 17.dp.toPx() * by
            drawCircle(Brush.radialGradient(listOf(GLOW.copy(alpha = 0.75f * by), GLOW.copy(alpha = 0.22f * by), Color.Transparent), lamp, far), far, lamp)
        }
        drawCircle(OUT.copy(alpha = 0.75f), 3.4.dp.toPx(), lamp)
        if (by > 0f) {
            drawCircle(LAMP.copy(alpha = by), round, lamp)
            drawCircle(Color.White.copy(alpha = 0.85f * by), round * 0.4f, lamp - Offset(round * 0.25f, round * 0.25f))
        }
    }
}

/** Some stars behind them, always the same. */
private fun Modifier.drawBehindStars(): Modifier = drawWithContent {
    val dot = 1.5.dp.toPx()
    for (i in 0 until STARS) {
        val (x, y) = floor(size.width * ((i * 61 + 17) % 97) / 97 / dot) * dot to floor(size.height * ((i * 37 + 11) % 89) / 89 / dot) * dot
        drawRect(Color.White.copy(alpha = 0.14f + 0.3f * ((i * 13) % 5) / 5), Offset(x, y), Size(dot, dot))
    }
    drawContent()
}

private const val STARS = 34

// ------------------------------------------------------------ its photo

/** A photo in its own pixels: so many across and down, with the grass from the row [turf] on and the feet on [feet]. One pixel is no larger than [most]. */
private class BirthShot(val across: Int, val tall: Int, val turf: Int, val feet: Int, val most: Dp, val flowers: List<Pair<Int, Int>>)

/** One of it alone is taken from nearer by than one of two. */
private val ALONE = BirthShot(across = 44, tall = 37, turf = 24, feet = 31, most = 5.dp, flowers = listOf(4 to 28, 39 to 27, 8 to 34, 35 to 34))
private val TWO = BirthShot(across = 86, tall = 44, turf = 30, feet = 37, most = 4.dp, flowers = listOf(3 to 34, 81 to 39, 27 to 35, 58 to 40, 11 to 36))
private const val FROM_THE_SIDE = 23

/**
 * It on the day it hatched, on the grass before the hills, and with its parent beside it, where it has one: a family photo. Under two of
 * them there is who is who.
 */
@Composable
private fun Photo(birth: Birth, own: BuddySheet?, parent: BuddySheet?, playing: StateFlow<Boolean>) = BoxWithConstraints(contentAlignment = Alignment.Center) {
    val shot = if (birth.parent != null) TWO else ALONE
    val across = shot.across
    val density = LocalDensity.current
    val pixel = with(density) { minOf(shot.most.toPx(), (maxWidth - MOUNT * 2).toPx() / across).toInt().coerceAtLeast(1) }
    fun dp(px: Int): Dp = with(density) { (px * pixel).toDp() }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        AsDrawn {
            val print = RoundedCornerShape(14.dp)
            Box(
                Modifier.shadow(4.dp, print).background(Color.White, print).border(1.dp, EDGE.copy(alpha = 0.6f), print).padding(MOUNT)
                    .clip(RoundedCornerShape(9.dp)).size(dp(across), dp(shot.tall)).testTag("$BIRTH_TAG.photo"),
            ) {
                val here = if (birth.parent != null) across - FROM_THE_SIDE else across / 2
                Canvas(Modifier.fillMaxSize()) { meadow(pixel, shot, listOfNotNull(own?.let { here }, parent?.let { FROM_THE_SIDE })) }
                if (parent != null) Figure(parent, BirthWords.parentPicture(birth), pixel, FROM_THE_SIDE, shot.feet, playing, mirrored = true, Modifier.testTag("$BIRTH_TAG.parent"))
                if (own != null) Figure(own, BirthWords.picture(birth), pixel, here, shot.feet, playing, mirrored = false, Modifier.testTag("$BIRTH_TAG.own"))
                if (own != null && birth.shimmer) Canvas(Modifier.fillMaxSize()) { for ((x, y) in GLINTS) glint(pixel, here + x, shot.feet + y) }
            }
        }
        if (birth.parent != null) AsDrawn {
            Row(Modifier.width(dp(across)).padding(top = 6.dp).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((name, colour) in listOf(BirthWords.itsParent(birth) to SOFT, birth.name to INK)) {
                    Fitted(name, MaterialTheme.typography.bodySmall.evenly().copy(color = colour), room = Modifier.weight(1f), apart = true)
                }
            }
        }
    }
}

private val MOUNT = 7.dp

@Composable
private fun Figure(sheet: BuddySheet, words: String, pixel: Int, x: Int, feet: Int, playing: StateFlow<Boolean>, mirrored: Boolean, modifier: Modifier) {
    val density = LocalDensity.current
    BuddySprite(
        sheet, BuddyClips.NOW, Modifier.offset { IntOffset((x - sheet.size / 2) * pixel, (feet - sheet.ground()) * pixel) }.then(modifier).semantics { contentDescription = words },
        size = with(density) { (pixel * sheet.size).toDp() }, playing = playing, mirrored = mirrored,
    )
}

private val SKY = listOf(0xFF9FD3EE, 0xFFB4DDF0, 0xFFCBE8F0, 0xFFE2F2E8).map(::Color)
private val HILL = Color(0xFFB5DDA4)
private val GRASS = Color(0xFF8ECB7F)
private val BLADES = Color(0xFF74B56C)
private val SHADE = Color(0xFF639F60)
private val PETALS = listOf(0xFFF59BB8, 0xFFFFFFFF, 0xFFFFD75E).map(::Color)
private val SUN = Color(0xFFFFF1B0)

/** What there is behind them, and a shade under whoever [stands] there. */
private fun DrawScope.meadow(pixel: Int, shot: BirthShot, stands: List<Int>) {
    val (across, turf, tall) = Triple(shot.across, shot.turf, shot.tall)
    fun box(x: Int, y: Int, wide: Int, tall: Int, colour: Color) = drawRect(colour, Offset((x * pixel).toFloat(), (y * pixel).toFloat()), Size((wide * pixel).toFloat(), (tall * pixel).toFloat()))
    val band = (turf + SKY.size - 1) / SKY.size
    SKY.forEachIndexed { i, colour -> box(0, i * band, across, band, colour) }
    // The sun, and a cloud.
    val sun = across - 9
    for ((dy, half) in listOf(-3 to 1, -2 to 2, -1 to 3, 0 to 3, 1 to 3, 2 to 2, 3 to 1)) box(sun - half, 7 + dy, 2 * half + 1, 1, SUN)
    for ((x, y, wide) in listOf(Triple(7, 6, 5), Triple(5, 7, 10), Triple(4, 8, 12))) box(x, y, wide, 1, Color.White.copy(alpha = 0.85f))
    // Hills, one behind the other.
    for (x in 0 until across) {
        val far = 5 - (x - across / 4) * (x - across / 4) / 60
        val near = 4 - (x - across * 4 / 5) * (x - across * 4 / 5) / 40
        maxOf(far, near).takeIf { it > 0 }?.let { box(x, turf - it, 1, it, HILL) }
    }
    box(0, turf, across, tall - turf, GRASS)
    // Blades of grass, as if by chance, and never two in one place.
    for (i in 1..across / 3) {
        val (x, y) = (i * 0.7549f % 1 * (across - 1)).toInt() to turf + 1 + (i * 0.5698f % 1 * (tall - turf - 2)).toInt()
        box(x, y, 1, 1, BLADES); box(x + 1, y + 1, 1, 1, BLADES)
    }
    for ((i, at) in shot.flowers.withIndex()) {
        val (x, y) = at
        val petal = PETALS[i % PETALS.size]
        box(x, y - 1, 1, 3, petal); box(x - 1, y, 3, 1, petal); box(x, y, 1, 1, if (i % 3 == 2) WARM else PETALS[2])
    }
    for (x in stands) for ((row, column, columns) in shadeUnder(x, shot.feet + 1)) box(column, row, columns, 1, SHADE)
}

/** So far from its feet there is something of its shimmer in the air. */
private val GLINTS = listOf(-13 to -20, 12 to -18, 15 to -9, -16 to -8)

private fun DrawScope.glint(pixel: Int, x: Int, y: Int) {
    fun box(x: Int, y: Int, wide: Int, tall: Int, colour: Color) = drawRect(colour, Offset((x * pixel).toFloat(), (y * pixel).toFloat()), Size((wide * pixel).toFloat(), (tall * pixel).toFloat()))
    box(x - 1, y, 3, 1, SUN); box(x, y - 1, 1, 3, SUN); box(x, y, 1, 1, Color.White)
}

// ------------------------------------------------------------ small signs

/** A small sign in pixels of its own: rows of letters, and a colour for each of those. */
private class BirthSign(val rows: List<String>, val inks: Map<Char, Color>)

private val HEART = BirthSign(listOf(".rr.rr.", "rwrrrrr", "rrrrrrr", ".rrrrr.", "..rrr..", "...r..."), mapOf('r' to Color(0xFFE8566F), 'w' to Color(0xFFFFC2C9)))
private val CLOUD = BirthSign(listOf("..ccc...", ".ccccccc", "cccccccc", ".b..b..b", "b..b..b."), mapOf('c' to Color(0xFF9AA5BF), 'b' to Color(0xFF63B8FF)))
private val STAR = BirthSign(listOf("...s...", "...s...", "..sls..", "sslllss", "..sls..", "...s...", "...s..."), mapOf('s' to Color(0xFFEBA92B), 'l' to Color(0xFFFFDC7A)))

/** One of them, each of its pixels about [pixel] large and a whole number of the screen's. It says nothing that is not in words beside it. */
@Composable
private fun Pixelled(sign: BirthSign, pixel: Dp) {
    val density = LocalDensity.current
    val px = with(density) { pixel.roundToPx() }.coerceAtLeast(1)
    val wide = sign.rows.maxOf { it.length }
    Canvas(Modifier.size(with(density) { (wide * px).toDp() }, with(density) { (sign.rows.size * px).toDp() })) {
        sign.rows.forEachIndexed { y, row -> row.forEachIndexed { x, c -> sign.inks[c]?.let { drawRect(it, Offset((x * px).toFloat(), (y * px).toFloat()), Size(px.toFloat(), px.toFloat())) } } }
    }
}
