package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.system.Scale
import kotlin.math.abs

/*
 * Something from the garden, close: the garden goes dark, and there is nothing but that, with its name, and under it in bubbles what
 * can be done with it. And what is said of something out there, in the speech bubble at that.
 */

/**
 * What is held up before them, and all the rest is dark. A click beside it puts it away.
 *
 * @param of what it is about: each begins at its beginning, or where [down] says
 * @param paper it is something to read: all of it is on a sheet of paper, its [name] too, and goes up when it is longer than there is room.
 *   False: it lies there by itself, with its name under it
 * @param snug that paper is no wider than its longest line needs
 * @param words what stands under the name, and [said] what came of the last press
 * @param bubbles what can be done with it: that is always in view. The last of them puts it away, and is at the end for whoever reads that
 * @param onStep to the one before it (-1) and the one after it (1), by a finger that pushes it aside. Null: there are none.
 * @param figure somebody at the head of the paper, before the name
 * @param content is told how much room there is for it before it has to be scrolled
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Held(
    name: String, words: String, bubbles: List<Bubble>, onClose: () -> Unit, of: Any?, still: Boolean, paper: Boolean, snug: Boolean = false, late: Boolean = false, said: String? = null, onStep: ((Int) -> Unit)? = null,
    down: ScrollState = remember(of) { ScrollState(0) }, figure: @Composable () -> Unit = {}, content: @Composable ColumnScope.(room: DpSize) -> Unit,
) {
    val close by rememberUpdatedState(onClose)
    val step by rememberUpdatedState(onStep)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            // The garden behind it hears nothing of the mouse meanwhile, its wheel neither.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().let { if (it.type == PointerEventType.Scroll) it.changes.forEach { one -> one.consume() } } } }
            .pointerInput(Unit) { detectTapGestures { close() } }
            .then(if (onStep == null) Modifier else Modifier.pointerInput(Unit) {
                var gone = 0f
                detectHorizontalDragGestures(onDragStart = { gone = 0f }, onDragEnd = { if (abs(gone) >= PUSHED.toPx()) step?.invoke(if (gone > 0) -1 else 1) }) { change, by -> gone += by; change.consume() }
            }),
        contentAlignment = Alignment.Center,
    ) {
        val large = LocalDensity.current.fontScale.coerceAtLeast(1f)
        // What stands over it and under it, and between.
        val rest = BUBBLE_TALL + Scale.s16 * 2 + (if (paper) 0.dp else 56.dp * large) + (if (late || said != null) 24.dp * large else 0.dp)
        val high = (maxHeight - rest).coerceAtLeast(LEAST)
        Column(Modifier.padding(horizontal = Scale.s12, vertical = Scale.s8), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Scale.s8)) {
            if (late) Lit(LATE, "late")
            // A press on the work itself is not one beside it.
            Box(Modifier.weight(1f, fill = false).pointerInput(Unit) { detectTapGestures { } }) {
                if (paper) AsRead { Paper(name, words, down, snug, figure) { content(DpSize((this@BoxWithConstraints.maxWidth - Scale.s12 * 2).coerceAtMost(PAGE) - MARGIN * 2, high - HEAD * large)) } }
                else Column(horizontalAlignment = Alignment.CenterHorizontally) { content(DpSize(this@BoxWithConstraints.maxWidth - Scale.s12 * 2, high)) }
            }
            if (!paper) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    name, color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2,
                    modifier = Modifier.semantics { heading() }.testTag("$GARDEN_TAG.card.name"),
                )
                if (words.isNotEmpty()) Text(words, color = BY, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.testTag("$GARDEN_TAG.card.words"))
            }
            if (said != null) Lit(said, "said")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Scale.s8, Alignment.CenterHorizontally)) {
                val all = if (reading() == LayoutDirection.Rtl) bubbles.takeLast(1) + bubbles.dropLast(1) else bubbles
                all.forEachIndexed { n, it -> androidx.compose.runtime.key(it.id) { Box(Modifier.widthIn(min = BUBBLE_WIDE), contentAlignment = Alignment.TopCenter) { SoapBubble(it, nth = n, still = still, tag = "$GARDEN_TAG.card.${it.id}", dark = true) } } }
            }
        }
    }
}

/** A few words in the dark, that are heard as they come. */
@Composable
private fun Lit(words: String, tag: String) = Text(
    words, color = BY, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.card.$tag"),
)

/** A sheet of paper, as wide as is good to read. More than there is room for goes up under its edge, and fades out there. */
@Composable
private fun Paper(name: String, words: String, down: ScrollState, snug: Boolean, figure: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ReadByKey(down)
    val shape = RoundedCornerShape(10.dp)
    OnPaper {
        Column(
            (if (snug) Modifier.widthIn(SNUG, PAGE).width(IntrinsicSize.Max) else Modifier.widthIn(max = PAGE).fillMaxWidth()).shadow(10.dp, shape).background(SAID_PAPER, shape).testTag("$GARDEN_TAG.card.paper")
                .drawWithContent {
                    drawContent()
                    val high = FADES.toPx()
                    if (down.canScrollForward) drawRect(Brush.verticalGradient(listOf(SAID_PAPER.copy(alpha = 0f), SAID_PAPER), size.height - high, size.height), Offset(0f, size.height - high), Size(size.width, high))
                }
                .verticalScroll(down).padding(horizontal = MARGIN, vertical = Scale.s20),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                figure()
                Column(Modifier.weight(1f)) { Titled(name, words) }
            }
            Spacer(Modifier.height(Scale.s12))
            content()
        }
    }
}

/** What it is called, and what there is to say of it in a line. */
@Composable
internal fun Titled(name: String, words: String) {
    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() }.testTag("$GARDEN_TAG.card.name"))
    if (words.isNotEmpty()) Text(words, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Scale.s4).evenly().testTag("$GARDEN_TAG.card.words"))
}

/** Whatever is on paper is written in ink, in the dark theme too. */
@Composable
internal fun OnPaper(content: @Composable () -> Unit) = MaterialTheme(ON_PAPER, MaterialTheme.shapes, MaterialTheme.typography) { CompositionLocalProvider(LocalContentColor provides SAID_INK, content = content) }

private val ON_PAPER = lightColorScheme(
    primary = Color(0xFF2E6B45), surface = SAID_PAPER, background = SAID_PAPER, onSurface = SAID_INK, onBackground = SAID_INK, onSurfaceVariant = SAID_FAINT, surfaceContainer = SAID_PAPER, surfaceContainerHigh = Color(0xFFF6F0DD),
)

/** So dark is all the rest of it, and so are the words on that written. */
internal val DARK = Color(0xB30B1030)
private val BY = Color(0xFFDFE5FF)

/** A page is no wider than this, and has so much beside its words. */
private val PAGE = 580.dp
private val SNUG = 300.dp
private val MARGIN = 24.dp
private val HEAD = 72.dp
private val FADES = 28.dp

/** With less room than this nobody would know what they see: then it is scrolled. */
private val LEAST = 96.dp

/** Pushed aside so far, it is the next one that is wanted. */
private val PUSHED = 56.dp
