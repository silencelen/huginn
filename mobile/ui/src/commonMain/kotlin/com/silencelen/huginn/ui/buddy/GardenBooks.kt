package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.BookOut
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.eased
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.delay

/*
 * The library's books: on their shelves they are only thin backs. One that somebody points at comes out of its shelf, large, and
 * its title is over it.
 */

/** A book of this [view] that is out of its shelf, or on its way: [words] are what is in it, and [spine] is its place there, in the pixels of what they see. */
@Stable
internal class BookUp(val id: String, val title: String, val words: String?, val view: GardenView, val spine: () -> BubbleBox, val cover: GardenPicture, val onOpen: () -> Unit) {
    val out = Animatable(0f)

    /** It is painted as it first comes out: most of them never do. */
    val image: ImageBitmap by lazy(LazyThreadSafetyMode.NONE) { bitmapOf(cover.pixels(), cover.wide, cover.tall) }

    /** Where its title is, in the pixels of what they see. Null: that is not there. */
    var said by mutableStateOf<BubbleBox?>(null)
}

/**
 * Which book is out: the one a cursor is on, or the one that somebody has tapped, or the one that has the keyboard. Of a cursor and the
 * keyboard it is the one that has moved last.
 */
@Stable
internal class BooksOut {
    var pointed by mutableStateOf<String?>(null)

    /** A cursor is on one that is out already, and not on its place in the shelf. */
    var held by mutableStateOf<String?>(null)
    var tapped by mutableStateOf<String?>(null)
    var focused by mutableStateOf<String?>(null)
    val which: String? get() = (pointed ?: held).takeIf { moved } ?: tapped ?: focused

    /** A cursor has moved, and since then no room has come up or gone along under it and no key has gone from one thing to the next. One that only lies there brings nothing out. */
    private var moved by mutableStateOf(false)
    private var at: Offset? = null

    /** A cursor is [at] this place now. That is said also when something else comes under it: then it has not moved. [lies]: nor has it when this is the first that is known of it. */
    fun cursor(at: Offset, lies: Boolean) {
        if (at == this.at) return
        this.at = at
        if (!lies) moved = true
    }

    /** Whatever a cursor is on, it only lies there from now on. */
    fun rests() { moved = false }

    /** A finger takes [id] out. */
    fun takes(id: String) { tapped = id; rests() }

    /** What a finger has taken out goes back. False: that is nothing. */
    fun putsBack(): Boolean = (tapped != null).also { tapped = null }

    /** All that are not back in their places yet, the last to come out at the end. */
    val all = mutableStateListOf<BookUp>()

    /** How large what they see is, and how high the words over a book can be. */
    var room by mutableStateOf(BubbleBox(0, 0, 0, 0))

    /** Where a book is that is wholly out. */
    fun large(book: BookUp): BubbleBox = book.view.run { BookOut.large(book.spine(), long(book.cover.wide), long(book.cover.tall), long(BookOut.LOWER), room) }
}

/**
 * [id] is what is pointed at for as long as a cursor is there: not when it only comes by, and a moment longer, on its way from the shelf to
 * the book that is out. [now] is what is by now: whoever goes on to the next one leaves this one and comes to that in the same moment.
 */
@Composable
private fun Points(hand: InteractionSource, id: String, now: () -> String?, soon: Boolean, says: (String?) -> Unit) {
    val on by hand.collectIsHoveredAsState()
    LaunchedEffect(on) { if (on || now() == id) { if (!on || soon) delay(POINTS_MS); if (on) says(id) else if (now() == id) says(null) } }
    DisposableEffect(Unit) { onDispose { if (now() == id) says(null) } }
}

/**
 * The book at [work] on the shelf of this [part]. Whoever points at it has it come out, and a press opens it, however soon that is; with a
 * finger, which points at nothing before it presses, the first one brings it out. A screen reader, and the keyboard, open it at once.
 *
 * @param cover what it looks like large
 * @param name what a screen reader calls it, and [words] what is in it
 * @param free nothing else is before them
 * @param picture the part, as it is painted
 */
@Composable
internal fun GardenView.Book(
    work: GardenPlace, at: Int, part: GardenPicture, cover: GardenPicture, name: String, words: String?, chosen: Boolean, free: Boolean, still: Boolean, books: BooksOut, picture: () -> ImageBitmap?, onOpen: () -> Unit,
) {
    val hand = remember { MutableInteractionSource() }
    val focused by hand.collectIsFocusedAsState()
    Points(hand, work.id, { books.pointed }, soon = true) { books.pointed = it }
    LaunchedEffect(focused) { if (focused) { books.focused = work.id; books.rests() } else if (books.focused == work.id) books.focused = null }
    // Whoever goes along takes it with them no further than they see its place.
    LaunchedEffect(this, at, work) { snapshotFlow { books.tapped == work.id && at + work.x + work.wide / 2 !in looks() }.collect { if (it) books.tapped = null } }
    DisposableEffect(books, work.id) { onDispose { if (books.tapped == work.id) books.tapped = null; if (books.focused == work.id) books.focused = null } }
    val open by rememberUpdatedState(onOpen)
    val (x, y, wide, tall) = work.book
    val book = remember(this, at, work, cover, words) { BookUp(work.id, work.title, words, this, { seenAt(at + x, y, at + x + wide, y + tall) }, cover) { open() } }
    val on = free && books.which == work.id
    LaunchedEffect(book, on) {
        val to = if (on) 1f else 0f
        if (still) book.out.snapTo(to) else if (book.out.value != to) book.out.animateTo(to, tween(if (on) BookOut.OUT_MS else BookOut.BACK_MS, easing = SOFT))
    }
    val isOut by remember(book, on) { derivedStateOf { on || book.out.value > 0f } }
    if (isOut) {
        Among(books.all, book)
        // Its place is empty: there is what is over it, in the shade.
        if (points()) Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.gap.${work.id}")) {
            val to = IntOffset(across(at + x), down(y))
            val size = IntSize(across(at + x + wide) - to.x, down(y + tall) - to.y)
            picture()?.let { drawImage(it, IntOffset(x, (y - 1).coerceAtLeast(0)), IntSize(wide, 1), to, size, filterQuality = FilterQuality.None) }
            drawRect(GAP, Offset(to.x.toFloat(), to.y.toFloat()), Size(size.width.toFloat(), size.height.toFloat()))
        }
    }
    val byCursor = remember { booleanArrayOf(false) }
    Touch(
        work, name, "Read it", "$GARDEN_TAG.work.${work.id}", at, chosen = chosen, sign = false, picture = part, hand = hand,
        hold = Modifier.pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).let { if (it.type == PointerEventType.Press) byCursor[0] = it.changes.first().type == PointerType.Mouse } }
        },
        onTap = { if (byCursor[0] || books.which == work.id) onOpen() else books.takes(work.id) }, onPress = onOpen,
    )
}

/**
 * What a cursor is on once it has left the shelf for the book that is out, and what a finger presses then. It is in the room and goes along with that:
 * a finger that begins on it can walk on.
 *
 * What somebody sees under the cursor is what that is on. A book that is wholly out has it wherever it is painted, and where its title is, whatever is
 * behind that; what looks out of the shelf over it can still be pointed at. On its way it is under all that stands in the room.
 */
@Composable
internal fun GardenView.Holds(books: BooksOut) {
    val book = books.all.lastOrNull { it.id == books.which && it.view === this } ?: return
    key(book) {
        val hand = remember { MutableInteractionSource() }
        Points(hand, book.id, { books.held }, soon = false) { books.held = it }
        val front by remember { derivedStateOf { book.out.value >= 1f } }
        Holds(book, hand, front) { books.large(book) }
        if (front && book.said != null) Holds(book, hand, front = true) { book.said ?: BubbleBox(0, 0, 0, 0) }
    }
}

@Composable
private fun GardenView.Holds(book: BookUp, hand: MutableInteractionSource, front: Boolean, box: () -> BubbleBox) = Box(
    Modifier.zIndex(if (front) 1f else 0f).over({ box().let { IntOffset(it.left + gone, it.top) } }) { box().let { IntSize(it.wide, it.tall) } }
        .hoverable(hand).pointerHoverIcon(PointerIcon.Hand).pointerInput(book) { detectTapGestures { book.onOpen() } },
)

/** The books that are out, before all that is in the room, and the title over the one they point at. */
@Composable
internal fun Books(books: BooksOut, still: Boolean, modifier: Modifier = Modifier) = BoxWithConstraints(modifier) {
    val density = LocalDensity.current
    val room = with(density) { val edge = Scale.s8.roundToPx(); BubbleBox(edge, (TITLE * density.fontScale).roundToPx(), constraints.maxWidth - edge, constraints.maxHeight - edge) }
    if (books.room != room) books.room = room
    for (book in books.all) key(book.id) {
        Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.book.${book.id}")) {
            val out = book.out.value
            if (out <= 0f) return@Canvas
            val box = BookOut.at(book.spine(), books.large(book), out)
            val pixel = book.view.long(1)
            drawRect(SHADE, Offset((box.left + pixel).toFloat(), (box.top + 2 * pixel).toFloat()), Size((box.wide + pixel).toFloat(), (box.tall - pixel).toFloat()))
            drawImage(book.image, dstOffset = IntOffset(box.left, box.top), dstSize = IntSize(box.wide.coerceAtLeast(1), box.tall.coerceAtLeast(1)), filterQuality = FilterQuality.None)
        }
    }
    val top = books.all.lastOrNull { it.id == books.which } ?: return@BoxWithConstraints
    val titled by remember(top) { derivedStateOf { top.out.value > BookOut.TITLED } }
    if (titled) key(top) {
        DisposableEffect(Unit) { onDispose { top.said = null } }
        // Whatever is done to it is done to the book in the room: that is there as well.
        Speech({ books.large(top) }, still, Modifier.fillMaxSize(), through = true, onPlace = { top.said = it }) {
            // The place on the shelf says all of this to whoever cannot see it.
            Text(top.title, Modifier.align(Alignment.CenterHorizontally).padding(start = Scale.s16, end = Scale.s16, top = Scale.s12, bottom = if (top.words == null) Scale.s12 else 0.dp).clearAndSetSemantics { testTag = "$GARDEN_TAG.title.${top.title}" }, SAID_INK, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            top.words?.let { Text(it, Modifier.align(Alignment.CenterHorizontally).padding(start = Scale.s16, end = Scale.s16, bottom = Scale.s12).clearAndSetSemantics { testTag = "$GARDEN_TAG.form.$it" }, SAID_FAINT, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

private val SOFT = Easing(::eased)

/** A cursor is on one for so long before that comes out, and has left it for so long before it goes back. */
private const val POINTS_MS = 80L

/** So much is left free over a book for the words over it. */
private val TITLE = 76.dp
private val GAP = Color(0x2E24182C)
private val SHADE = Color(0x4024182C)
