package com.silencelen.huginn.desktop.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as Paint
import androidx.compose.ui.input.pointer.PointerEventType
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskTells
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.buddy.BuddyPaper
import com.silencelen.huginn.ui.buddy.BuddyTells
import com.silencelen.huginn.ui.buddy.PAPER_TITLE
import com.silencelen.huginn.ui.buddy.TELL_GOES_MS
import com.silencelen.huginn.ui.buddy.TellAnswer
import com.silencelen.huginn.ui.buddy.TellPart
import com.silencelen.huginn.ui.buddy.paperLine
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.PaperLook
import com.silencelen.huginn.desktop.look.AppLook
import java.awt.Color
import java.awt.Cursor
import java.awt.GraphicsConfiguration
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Area
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JWindow
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The room there is for what the buddy tells while it stands at [at] of the [glass]: to that side of it on which there is more, and over
 * it. The window for that is at [box], in AWT's units, and the [body] of the buddy itself, which has a window of its own, in its pixels.
 */
internal class DeskRoom(private val glass: Glass, at: BuddySpot) {
    val box: Rectangle
    val body: BubbleBox

    init {
        fun px(units: Int) = (units * glass.scale).roundToInt()
        val (wide, tall) = glass.pane.right - glass.pane.left to glass.pane.bottom - glass.pane.top
        val (x, y) = glass.pixel(at).let { (x, y) -> x - glass.pane.left to y - glass.pane.top }
        val turned = x < wide - x
        box = glass.window(maxOf(0, x - px(if (turned) NEAR else FAR)), maxOf(0, y - px(OVER)), minOf(wide, x + px(if (turned) FAR else NEAR)), minOf(tall, y + px(UNDER)))
        body = BubbleBox(x - px(HALF), y - px(DeskWalk.HIGH.toInt()), x + px(HALF), y).by(-px(box.x - glass.box.left.toInt()), -px(box.y - glass.box.top.toInt()))
    }

    val scale: Float get() = glass.scale
    val wide: Int get() = (box.width * scale).roundToInt()
    val tall: Int get() = (box.height * scale).roundToInt()

    /** The window's shape in AWT's units, where it has to be told where there is something: all the [parts] with a little round them. */
    fun shape(parts: List<TellPart>): Path2D = Path2D.Float(Area().apply {
        for (it in parts) {
            val round = (it.round / scale + ROUND_THEM) * 2
            add(Area(RoundRectangle2D.Float(it.box.left / scale - ROUND_THEM, it.box.top / scale - ROUND_THEM, it.box.wide / scale + 2 * ROUND_THEM, it.box.tall / scale + 2 * ROUND_THEM, round, round)))
        }
    })

    private companion object {
        const val HALF = 34
        const val FAR = 380
        const val NEAR = 100
        const val OVER = 470
        const val UNDER = 8
        const val ROUND_THEM = 5f
    }
}

/**
 * What the buddy tells on the desktop, and what can be said to that: a window beside it that takes the keyboard from nobody, for one [call],
 * or for the paper with all of them on it where [onPick] is given. For the UI thread.
 *
 * ⚠ IT COMES WHERE SOMEBODY MAY BE CLICKING ANYWAY, and one of its answers may let a session do something. So a press counts only when it
 * has been on the screen for a moment, and the pointer has gone somewhere since then. Whoever has the screen read out presses what they
 * have been told of, at once.
 *
 * @param answers what can be said to it, and what where there is no room to show all of it (false). It is asked again whenever something else is on the paper
 * @param onPick which of those on the paper is to be told first, by its key
 * @param onDrawn is told which of them there is room for on that, by their keys, whenever that changes
 * @param clear where a window can be seen through ([DeskMenu.clearOn]). Null: not here, and then each of its bubbles stands on a dark ground
 * @param on ⚠ as with [DeskBubbles] one thread for all of it
 */
internal class DeskTell(
    private val call: DeskCall, private val tells: StateFlow<DeskTells?>, private val at: BuddySpot, private val answers: (whole: Boolean) -> List<TellAnswer>, glass: Glass, where: GraphicsConfiguration, private val clear: GraphicsConfiguration?, type: Window.Type,
    pictures: StateFlow<BubblePictures?>, still: Boolean, onOpen: () -> Unit, onFirst: (String) -> Unit, private val hand: () -> BuddySpot? = ::pointer, private val now: () -> Long = { System.nanoTime() / 1_000_000 }, on: CoroutineContext = WindowThread,
    private val onPick: ((String) -> Unit)? = null, private val onDrawn: (Set<String>) -> Unit = {},
) {
    private val room = DeskRoom(glass, at)

    /** On a ground of their own they are there at once and gone at once, as that is. */
    private val calm = still || clear == null
    private var parts: List<TellPart> = emptyList()
    private var cut: List<TellPart>? = null
    private var goes by mutableStateOf(false)

    /** When it was on the screen for the first time, where the pointer was then, and whether that has gone from there. */
    private var began: Long? = null
    private var pointed: BuddySpot? = null
    private var moved = false
    private var movedAt = 0L

    /** Whether there is room for all that it has to show. */
    private var whole by mutableStateOf(true)
    private var all by mutableStateOf(answers(true))
    private val part = answers(false)
    private val offered get() = if (whole) all else part

    /** What is on the paper, also while that goes. */
    private var shown = tells.value?.paper.orEmpty()
    private var said = shown

    /** What of that is where. */
    private var placed = emptyList<Any>()

    /** So much of that there is room for. */
    private var drawn = emptyList<DeskCall>()

    private val scene = DeskScene(room.wide, room.tall, room.scale, on) {
        HuginnTheme(darkTheme = AppLook.dark.collectAsState().value, light = PaperLook) {
            val inThem by pictures.collectAsState()
            val told by tells.collectAsState()
            Box(Modifier.fillMaxSize().then(if (clear == null) Modifier.background(Brush.verticalGradient(listOf(Paint(0xFF2A3A66), Paint(0xFF16203C)))) else Modifier.background(Paint.Transparent))) {
                if (onPick != null) BuddyPaper(told?.paper.orEmpty().ifEmpty { shown }.also { shown = it }, offered, room.body, calm, dark = clear == null, goes, onPick, onPlaced = { parts = it })
                else BuddyTells(call, offered, told?.takeIf { it.call.key == call.key }?.next.orEmpty(), room.body, inThem, calm, dark = clear == null, goes, onOpen, onFirst, onPlaced = { parts = it }, onCut = { whole = false })
            }
        }
    }

    /** For whoever has the screen read out: the answers, and what is said, each a button in its place. */
    private var told = emptyList<Told>()
    private var toldOf: Any? = null
    private val open = onOpen
    private val says = if (onPick != null) PAPER_TITLE else listOf(call.title, call.about, call.words).filter { it.isNotBlank() }.joinToString(". ")
    private val canvas = PicturePane(scene.picture) { if (began == null) { began = now(); pointed = hand() } }.apply { accessibleContext.accessibleName = says }

    private val window = JWindow(null, clear ?: where).apply {
        this.type = type
        focusableWindowState = false
        isAutoRequestFocus = !DeskBuddy.WINDOWS
        if (clear != null) background = Color(0, 0, 0, 0)
        contentPane = canvas
        accessibleContext.accessibleName = says
        bounds = room.box
        stayOnTop()
    }

    init {
        val hands = object : MouseAdapter() {
            private fun x(e: MouseEvent) = (e.x * room.scale).toInt()
            private fun y(e: MouseEvent) = (e.y * room.scale).toInt()
            private fun tell(what: PointerEventType, e: MouseEvent, pressed: Boolean = false) = scene.hand(what, x(e), y(e), pressed)
            private var down = false
            override fun mousePressed(e: MouseEvent) { if (SwingUtilities.isLeftMouseButton(e) && meant(e)) { down = true; tell(PointerEventType.Move, e); tell(PointerEventType.Press, e, pressed = true) } }
            override fun mouseReleased(e: MouseEvent) { if (SwingUtilities.isLeftMouseButton(e) && down) { down = false; tell(PointerEventType.Release, e) } }
            override fun mouseDragged(e: MouseEvent) { if (down) tell(PointerEventType.Move, e, pressed = true) }
            override fun mouseExited(e: MouseEvent) = tell(PointerEventType.Exit, e)
            override fun mouseMoved(e: MouseEvent) {
                tell(PointerEventType.Move, e)
                canvas.cursor = Cursor.getPredefinedCursor(if (parts.any { x(e) in it.box.left until it.box.right && y(e) in it.box.top until it.box.bottom }) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR)
            }
        }
        canvas.addMouseListener(hands)
        canvas.addMouseMotionListener(hands)
        draws(first = true)
        // Only now is it known whether there is room for all of it.
        if (!whole) draws(first = true)
        window.isVisible = true
    }

    /**
     * Whether a press is one for this, and not for what was there a moment ago.
     * ⚠ By when and where it was made. On a busy computer it is taken only later, and by then the time is over and the pointer has gone on.
     */
    private fun meant(e: MouseEvent): Boolean {
        val pressed = now() - (System.currentTimeMillis() - e.`when`).coerceAtLeast(0)
        val far = began != null && pointed.let { it == null || away(it, BuddySpot(e.xOnScreen.toFloat(), e.yOnScreen.toFloat())) }
        return !goes && (far || moved && movedAt <= pressed) && began.let { it != null && pressed - it >= MEANT_MS }
    }

    private fun away(was: BuddySpot, at: BuddySpot) = hypot(at.x - was.x, at.y - was.y) >= MOVED

    private fun goesFrom() {
        if (began == null || moved) return
        val (was, at) = pointed to (hand() ?: return)
        if (was == null || away(was, at)) { moved = true; movedAt = now() }
    }

    private fun draws(first: Boolean = false) {
        if (scene.draws(System.nanoTime(), first)) canvas.repaint()
        if (onPick != null) {
            if (said != shown) { said = shown; answers(true).let { if (it.map { a -> a.words } != all.map { a -> a.words }) all = it } }
            // Another one may be where one was a moment ago.
            listOf(shown.map { it.key to it.nth }, all.map { it.words }, parts).let { if (it != placed) { placed = it; began = began?.let { now() }; pointed = hand(); moved = false } }
        }
        if (onPick != null) shown.take((parts.size - offered.size - 1).coerceAtLeast(0)).let { if (it != drawn) { drawn = it; onDrawn(it.mapTo(HashSet()) { of -> of.key }) } }
        if (toldOf != (if (onPick != null) drawn to offered else offered)) offers()
        if (parts == cut) return
        cut = parts
        // They come in the order in which they are told, and what is said after them.
        for ((it, at) in told.zip(parts)) at.box.let { b -> it.setBounds((b.left / room.scale).toInt(), (b.top / room.scale).toInt(), (b.wide / room.scale).toInt(), (b.tall / room.scale).toInt()) }
        // Where a window can be seen through Windows gives a press beside all that to what is behind it. An X server has to be told where that is.
        if (clear == null || !DeskBuddy.WINDOWS) window.shape = room.shape(parts)
    }

    private fun offers() {
        toldOf = if (onPick != null) drawn to offered else offered
        told = offered.map { Told(it.words, it.press) } + when {
            // What there is no room for has no place either. It is told after this.
            onPick != null -> drawn.map { call -> Told(paperLine(call).let { (who, what) -> "$who. $what" }) { onPick.invoke(call.key) } }
            offered.any { it.words == DeskWords.SHOW } -> emptyList()
            else -> listOf(Told(DeskWords.SHOW, open))
        }
        canvas.removeAll()
        told.forEach(canvas::add)
        cut = null
    }

    /** Is there until it has been told, or that is over. [onHand]: whether the pointer is at it. */
    suspend fun shows(onHand: (Boolean) -> Unit): Unit = coroutineScope {
        val lives = launch {
            launch { while (true) { delay(FRAME_MS); draws() } }
            while (true) { goesFrom(); onHand(hand()?.let { h -> parts.any { room.box.let { b -> it.box.left / room.scale + b.x - 6 <= h.x && h.x <= it.box.right / room.scale + b.x + 6 && it.box.top / room.scale + b.y - 6 <= h.y && h.y <= it.box.bottom / room.scale + b.y + 6 } } } == true); delay(LOOK_MS) }
        }
        tells.first { it == null || it.at != at || if (onPick != null) it.paper.isEmpty() else it.call != call || it.paper.isNotEmpty() }
        goes = true
        if (!calm) delay(TELL_GOES_MS + 2 * FRAME_MS)
        lives.cancel()
    }

    fun close() { window.dispose(); scene.close() }

    companion object {
        /** So long it has to have been there before a press is one for it, and so far the pointer has to have gone, in AWT's units. */
        const val MEANT_MS = 600L
        private const val MOVED = 8f
        private const val FRAME_MS = 16L
        private const val LOOK_MS = 120L
    }
}
