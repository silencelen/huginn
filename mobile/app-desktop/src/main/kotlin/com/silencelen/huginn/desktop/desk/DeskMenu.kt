package com.silencelen.huginn.desktop.desk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color as Paint
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.buddy.Bubble
import com.silencelen.huginn.ui.buddy.BubblesAlone
import com.silencelen.huginn.ui.buddy.BuddyOwn
import com.silencelen.huginn.ui.buddy.placesRound
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.PaperLook
import com.silencelen.huginn.desktop.look.AppLook
import java.awt.Color
import java.awt.Cursor
import java.awt.GraphicsConfiguration
import java.awt.GraphicsDevice.WindowTranslucency
import java.awt.Rectangle
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import javax.swing.JWindow
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.skia.PathDirection
import org.jetbrains.skia.RRect

/**
 * Where so many bubbles go round the buddy that stands at [at] of the [glass]: never over the edge of that, and over its feet, as what is
 * under those belongs to somebody else. Their window is at [box], in AWT's units, and all else is in the pixels of that.
 */
internal class DeskRing(private val glass: Glass, at: BuddySpot, count: Int) {
    val box: Rectangle
    val places: List<BubbleBox>

    /** The buddy itself, which has a window of its own. */
    val body: BubbleBox

    init {
        val scale = glass.scale
        fun px(units: Int) = (units * scale).roundToInt()
        val screen = BubbleBox(0, 0, glass.pane.right - glass.pane.left, glass.pane.bottom - glass.pane.top)
        val (x, y) = glass.pixel(at).let { (x, y) -> x - glass.pane.left to y - glass.pane.top }
        val it = BubbleBox(x - px(HALF), y - px(DeskWalk.TALL.toInt()), x + px(HALF), y)
        val room = BubbleBox(x - px(ASIDE), y - px(OVER), x + px(ASIDE), y).within(screen).let { r -> BubbleBox(maxOf(r.left, 0), maxOf(r.top, 0), minOf(r.right, screen.right), minOf(r.bottom, screen.bottom)) }
        val all = Density(scale).placesRound(it.within(screen), count, room)
        // They float, and one that is pointed at is a little larger.
        val more = px(ROUND_THEM)
        val left = maxOf(0, minOf(all.minOf { it.left }, it.left) - more)
        val top = maxOf(0, minOf(all.minOf { it.top }, it.top) - more)
        val right = minOf(screen.right, maxOf(all.maxOf { it.right }, it.right) + more)
        val bottom = minOf(screen.bottom, maxOf(all.maxOf { it.bottom }, it.bottom) + px(UNDER))
        box = glass.window(left, top, right, bottom)
        val (l, t) = box.x - glass.box.left.toInt() to box.y - glass.box.top.toInt()
        places = all.map { it.by(-px(l), -px(t)) }
        body = it.by(-px(l), -px(t))
    }

    val scale: Float get() = glass.scale
    val wide: Int get() = (box.width * scale).roundToInt()
    val tall: Int get() = (box.height * scale).roundToInt()

    /** What is to be on the ground of all that: the round of each, and its name. */
    private val parts: List<BubbleBox> = places.flatMap { listOf(BubbleBox(it.x - (BALL * scale / 2).toInt(), it.top, it.x + (BALL * scale / 2).toInt(), it.top + (BALL * scale).toInt()), it.copy(top = it.top + (BALL * scale).toInt())) } + body

    /** How round that ground is at its head, and at its foot: as round as it can be with all of them on it. */
    val rounds: Pair<Float, Float> = run {
        val most = minOf(wide / 2f, tall * 0.8f)
        fun round(foot: Boolean): Float = generateSequence(most) { it - 1 }.first { r ->
            r <= 1 || parts.all { p ->
                val (x, y) = minOf(p.left, wide - p.right) to if (foot) tall - p.bottom else p.top
                x >= r || y >= r || hypot(r - x, r - y) <= r
            }
        }
        round(foot = false).let { it to minOf(round(foot = true), tall - it) }
    }

    /** The window's shape in AWT's units: that ground, or where that is not to be seen, no more than there is to press. */
    fun shape(ground: Boolean): Path2D {
        val (head, foot) = rounds.let { (a, b) -> a / scale to b / scale }
        val (w, h) = box.width.toFloat() to box.height.toFloat()
        val all = if (ground) Area(RoundRectangle2D.Float(0f, 0f, w, h + head * 2, head * 2, head * 2)).apply { intersect(Area(RoundRectangle2D.Float(0f, -foot * 2, w, h + foot * 2, foot * 2, foot * 2))) }
        else Area().apply {
            val more = ROUND_THEM / 2f
            for (it in places) {
                val ball = BALL + 2 * more
                add(Area(Ellipse2D.Float(it.x / scale - ball / 2, it.top / scale - more, ball, ball)))
                add(Area(Rectangle2D.Float(it.left / scale, it.top / scale + BALL - more, it.wide / scale, (it.tall / scale) - BALL + 2 * more)))
            }
        }
        return Path2D.Float(all)
    }

    private companion object {
        const val HALF = 30
        const val ASIDE = 172
        const val OVER = 216
        const val UNDER = 8
        const val ROUND_THEM = 12
        const val BALL = 60
    }
}

/**
 * What is in that window: bubbles as those in huginn's own, drawn into a [picture] that can be seen through, and pressed by a [hand] of
 * whoever has the window. For the UI thread.
 *
 * @param ground they stand on a dark one, as nobody can see through their window
 * @param on ⚠ this has to be one thread, and the one that also draws them: with two of them each can wait for the other for ever
 * @param onPick hears what the one that was pressed does
 */
internal class DeskBubbles(rows: List<BuddyOwn>, private val ring: DeskRing, pictures: StateFlow<BubblePictures?>, still: Boolean, ground: Boolean, on: CoroutineContext = WindowThread, onPick: (() -> Unit) -> Unit) {
    private val scene = DeskScene(ring.wide, ring.tall, ring.scale, on) {
        HuginnTheme(darkTheme = AppLook.dark.collectAsState().value, light = PaperLook) {
            val inThem by pictures.collectAsState()
            Box(Modifier.fillMaxSize().then(if (ground) Modifier.drawBehind {
                drawRect(Brush.verticalGradient(listOf(Paint(0xFF2A3A66), Paint(0xFF16203C))))
                val (head, foot) = ring.rounds
                val rim = org.jetbrains.skia.Path().addRRect(RRect.makeComplexLTRB(0f, 0f, size.width, size.height, floatArrayOf(head, head, foot, foot)), PathDirection.CLOCKWISE)
                drawPath(rim.asComposePath(), Paint(0xFF5B6EA6), style = Stroke(4.dp.toPx()))
            } else Modifier.background(Paint.Transparent))) {
                BubblesAlone(rows.mapIndexed { n, row -> Bubble("desk.$n", row.name, row.picture, row.words) { onPick(row.press) } }, ring.places, inThem, still, dark = ground)
            }
        }
    }

    val picture: BufferedImage get() = scene.picture

    /** Draws them as they are [now]. False: that is as they were. */
    fun draws(now: Long, first: Boolean = false): Boolean = scene.draws(now, first)

    /** Whether there is one of them at that pixel. */
    fun at(x: Int, y: Int): Boolean = ring.places.any { x in it.left until it.right && y in it.top until it.bottom }

    fun hand(what: PointerEventType, x: Int, y: Int, pressed: Boolean = false) = scene.hand(what, x, y, pressed)

    fun close() = scene.close()
}

/**
 * What that window holds: their [picture], and for whoever has the screen read out each of [rows] as a button in its place. Those are not
 * drawn, and nobody finds them with the mouse, which goes through them.
 */
internal class DeskPane(rows: List<BuddyOwn>, ring: DeskRing, picture: BufferedImage, onPick: (() -> Unit) -> Unit) : PicturePane(picture) {
    init {
        // By name this would be the field, which is empty until somebody asks for it.
        getAccessibleContext().accessibleName = DeskWords.BUBBLES
        for ((row, at) in rows.zip(ring.places)) add(Told(row.words) { onPick(row.press) }.apply { setBounds((at.left / ring.scale).toInt(), (at.top / ring.scale).toInt(), (at.wide / ring.scale).toInt(), (at.tall / ring.scale).toInt()) })
    }
}

/**
 * What can be done with the buddy on the desktop, in bubbles round it: a window of their own that takes the keyboard from nobody. That
 * is why nothing tells it that somebody has pressed elsewhere: it goes when the pointer has left it, or has not come to it. For the UI
 * thread.
 *
 * @param clear where a window can be seen through ([clearOn]). Null: not here, and then they stand on a round dark ground.
 */
internal class DeskMenu(
    rows: List<BuddyOwn>, at: BuddySpot, glass: Glass, where: GraphicsConfiguration, clear: GraphicsConfiguration?, type: Window.Type, pictures: StateFlow<BubblePictures?>, still: Boolean, onPick: (() -> Unit) -> Unit,
) {
    private val ring = DeskRing(glass, at, rows.size)
    private val bubbles = DeskBubbles(rows, ring, pictures, still, ground = clear == null, onPick = onPick)

    private val canvas = DeskPane(rows, ring, bubbles.picture, onPick)

    private val window = JWindow(null, clear ?: where).apply {
        this.type = type
        focusableWindowState = false
        // ⚠ Of a window that is not to ask for the keyboard Java's X11 side puts itself on top once more, a moment after it has come up, and so over
        // the buddy that stands on it. This one cannot have the keyboard anyway.
        isAutoRequestFocus = !DeskBuddy.WINDOWS
        if (clear != null) background = Color(0, 0, 0, 0)
        contentPane = canvas
        accessibleContext.accessibleName = DeskWords.BUBBLES
        bounds = ring.box
        // Where a window can be seen through Windows gives a press beside them to what is behind it. An X server has to be told where that is.
        if (clear == null || !DeskBuddy.WINDOWS) shape = ring.shape(ground = clear == null)
        stayOnTop()
    }

    init {
        val hands = object : MouseAdapter() {
            private fun tell(what: PointerEventType, e: MouseEvent, pressed: Boolean = false) = bubbles.hand(what, (e.x * ring.scale).toInt(), (e.y * ring.scale).toInt(), pressed)
            override fun mousePressed(e: MouseEvent) { if (SwingUtilities.isLeftMouseButton(e)) { tell(PointerEventType.Move, e); tell(PointerEventType.Press, e, pressed = true) } }
            override fun mouseReleased(e: MouseEvent) { if (SwingUtilities.isLeftMouseButton(e)) tell(PointerEventType.Release, e) }
            override fun mouseDragged(e: MouseEvent) { if (SwingUtilities.isLeftMouseButton(e)) tell(PointerEventType.Move, e, pressed = true) }
            override fun mouseExited(e: MouseEvent) = tell(PointerEventType.Exit, e)
            override fun mouseMoved(e: MouseEvent) {
                tell(PointerEventType.Move, e)
                canvas.cursor = Cursor.getPredefinedCursor(if (bubbles.at((e.x * ring.scale).toInt(), (e.y * ring.scale).toInt())) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR)
            }
        }
        canvas.addMouseListener(hands)
        canvas.addMouseMotionListener(hands)
        bubbles.draws(System.nanoTime(), first = true)
        window.isVisible = true
    }

    /** Draws them for as long as they are there. */
    suspend fun floats() {
        while (true) {
            if (bubbles.draws(System.nanoTime())) canvas.repaint()
            delay(FRAME_MS)
        }
    }

    /** Returns when it has been left alone for long enough. */
    suspend fun left(hand: () -> BuddySpot?) {
        var been = false
        var waits = 0
        while (waits < if (been) GONE_LOOKS else COMES_LOOKS) {
            delay(LOOK_MS)
            val on = hand()?.let { window.bounds.apply { grow(AROUND, AROUND) }.contains(it.x.toInt(), it.y.toInt()) } == true
            been = been || on
            waits = if (on) 0 else waits + 1
        }
    }

    fun close() { window.dispose(); bubbles.close() }

    companion object {
        private const val LOOK_MS = 150L
        private const val GONE_LOOKS = 5
        private const val COMES_LOOKS = 25
        private const val AROUND = 16
        private const val FRAME_MS = 16L

        /** What a window that can be seen through is made with on [where]. Null: there is none, or nobody there puts it together with what is [behind] it. */
        fun clearOn(where: GraphicsConfiguration, windows: Boolean, behind: Boolean): GraphicsConfiguration? = when {
            !behind || !where.device.isWindowTranslucencySupported(WindowTranslucency.PERPIXEL_TRANSLUCENT) -> null
            windows -> where.takeIf { it.isTranslucencyCapable }
            else -> where.device.configurations.firstOrNull { it.isTranslucencyCapable }
        }
    }
}
