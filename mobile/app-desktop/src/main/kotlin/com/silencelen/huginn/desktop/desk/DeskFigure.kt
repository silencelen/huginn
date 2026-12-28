package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.steps
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsConfiguration
import java.awt.GraphicsDevice.WindowTranslucency
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JWindow
import javax.swing.RepaintManager
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** [sheet]'s pictures as they are on a screen with this [scale], each made when it is first shown. */
internal class DeskPictures(val sheet: BuddySheet, scale: Float) {
    /** How many pixels of the glass one of its own takes, on either side. */
    val pixel: Int = buddyPixel(sheet.size * DeskWalk.STEP * scale, sheet.size)

    /** How far its steps take it out of its picture, in pixels of its own. */
    val margin: Int = listOf(BuddyClips.NOW, BuddyClips.WALK, BuddyClips.PETTED, BuddyClips.POKED).flatMap(sheet::steps)
        .maxOfOrNull { maxOf(abs(it.dx), abs(it.dy)) } ?: 0

    /** The colour that most of it has. */
    val most: Int = sheet.steps(BuddyClips.NOW).firstOrNull()?.let { s -> sheet.pixels(s.frame).filter { it != 0 }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key } ?: 0

    private val images = HashMap<Pair<Int, Boolean>, BufferedImage>()
    private val bodies = HashMap<Pair<Int, Boolean>, List<Rectangle>>()

    private fun art(frame: Int, mirrored: Boolean): IntArray = sheet.pixels(frame).let { a -> if (mirrored) IntArray(a.size) { a[it / sheet.size * sheet.size + sheet.size - 1 - it % sheet.size] } else a }

    fun image(frame: Int, mirrored: Boolean): BufferedImage = images.getOrPut(frame to mirrored) {
        val art = art(frame, mirrored)
        val side = sheet.size * pixel
        BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB_PRE).apply {
            setRGB(0, 0, side, side, IntArray(side * side) { art[it / side / pixel * sheet.size + it % side / pixel] }, 0, side)
        }
    }

    /** What there is of it to press, in pixels of its own: rows, and those alike under each other as one. */
    fun body(frame: Int, mirrored: Boolean): List<Rectangle> = bodies.getOrPut(frame to mirrored) {
        val art = art(frame, mirrored)
        val all = ArrayList<Rectangle>()
        var above = emptyList<Rectangle>()
        for (y in 0 until sheet.size) {
            val row = ArrayList<Rectangle>()
            var x = 0
            while (x < sheet.size) {
                val from = x
                while (x < sheet.size && art[y * sheet.size + x] ushr 24 != 0) x++
                if (x > from) row += above.firstOrNull { it.x == from && it.width == x - from }?.also { it.height++ } ?: Rectangle(from, y, x - from, 1).also { all += it }
                x++
            }
            above = row
        }
        all
    }
}

/**
 * How it is on its window just now: one [step] of its [pictures], [low] of it behind the lower edge. All in pixels of the
 * glass, of which AWT's units have [scale], [left] and [top] from the window's corner.
 */
internal data class DeskDrawing(val pictures: DeskPictures, val step: BuddyStep, val mirrored: Boolean, val low: Int, val left: Int, val top: Int, val scale: Float) {
    private val x: Int get() = left + (if (mirrored) -step.dx else step.dx) * pictures.pixel
    private val y: Int get() = top + step.dy * pictures.pixel + low

    /** Where the lower edge is. */
    private val foot: Int get() = top + pictures.sheet.ground() * pictures.pixel

    /** Draws it, and with [clears] nothing where it is not. */
    fun draw(on: Graphics2D, clears: Boolean) {
        // In pixels, and not in units that some screens have one and a half of: no column of it is wider than another.
        on.transform = on.transform.let { AffineTransform.getTranslateInstance(it.translateX.roundToInt().toDouble(), it.translateY.roundToInt().toDouble()) }
        on.composite = AlphaComposite.Src
        on.color = Color(0, 0, 0, 0)
        if (clears) on.clipBounds?.let(on::fill)
        if (low > 0) on.clipRect(0, 0, Int.MAX_VALUE / 2, foot)
        on.drawImage(pictures.image(step.frame, mirrored), x, y, null)
    }

    /** What there is of it to see and to press, in AWT's units. */
    fun outline(): Path2D = Path2D.Float().also { path ->
        val p = pictures.pixel
        for (r in pictures.body(step.frame, mirrored)) {
            val top = y + r.y * p
            val tall = if (low > 0) minOf(r.height * p, foot - top) else r.height * p
            if (tall > 0) path.append(Rectangle2D.Float((x + r.x * p) / scale, top / scale, r.width * p / scale, tall / scale), false)
        }
    }
}

/**
 * Where its window goes when it stands at [at] of the [glass], in AWT's units ([box]), and where in that window its
 * picture begins, in pixels.
 *
 * ⚠ AWT has whole units only, for where a window is and for how large it is. On a screen whose units are one and a half
 * pixels that can come to half a pixel, and then a window and what is painted for it are not of one size. So it begins
 * and ends where a unit and a pixel do so together, and what is over is made up for inside.
 */
internal class DeskPlace(glass: Glass, at: BuddySpot, pictures: DeskPictures) {
    val box: Rectangle
    val left: Int
    val top: Int

    init {
        val scale = glass.scale
        // So many units are whole pixels together: two of one and a half, or four of one and a quarter.
        val whole = (1..20).firstOrNull { it * scale % 1 == 0f } ?: 1
        val p = pictures.pixel
        val room = pictures.margin * p
        val (footX, footY) = glass.pixel(at)
        val fromLeft = footX - pictures.sheet.size / 2 * p - glass.pane.left
        val fromTop = footY - pictures.sheet.ground() * p - glass.pane.top
        fun units(pixels: Int) = floor(pixels / scale / whole).toInt() * whole
        val x = units(fromLeft - room)
        val y = units(fromTop - room)
        left = fromLeft - (x * scale).roundToInt()
        top = fromTop - (y * scale).roundToInt()
        val side = ceil((pictures.sheet.size * p + 2 * room + whole * scale - 1) / scale / whole).toInt() * whole
        box = Rectangle(glass.box.left.toInt() + x, glass.box.top.toInt() + y, side, side)
    }
}

/** Its window's inside. */
internal class DeskCanvas(private val clears: Boolean) : JComponent() {
    var drawing: DeskDrawing? = null

    override fun paintComponent(g: Graphics) {
        val on = g.create() as Graphics2D
        try { drawing?.draw(on, clears) } finally { on.dispose() }
    }
}

/**
 * The buddy on the glass: a window as large as its picture, which takes the keyboard from nobody and is in no list of
 * windows. Beside its picture a press goes to what is behind it. For the UI thread.
 *
 * Its pictures are finished and are put there as they are. Where a see-through window lets a press through where nothing
 * is drawn, it is one ([cut] false: Windows). An X server hands it every press on its whole rectangle, whatever is drawn
 * there, so there the window is cut to the picture, which needs nothing of the desktop.
 *
 * @param still its picture stays as it is
 * @param onPress a press on it, and where on the desktop that was. [onMenu]: one with the other button.
 */
internal class DeskFigure(
    private val glass: Glass, where: GraphicsConfiguration, name: String, private val cut: Boolean, still: Boolean, type: Window.Type,
    private val onPress: (BuddySpot) -> Unit, private val onMenu: (BuddySpot) -> Unit,
) {
    /**
     * ⚠ With each new shape an X server tells the window which parts of it can be seen now, a dozen at a time, and to have
     * those painted is half of what the buddy costs out there. So it is told nothing, and paints by itself: also what
     * something else has covered, with its next picture. Where there is no next one it is told.
     */
    private val alone = cut && !still

    private val canvas = DeskCanvas(clears = !cut)

    private val window = JWindow(null, where).apply {
        this.type = type
        focusableWindowState = false
        isAutoRequestFocus = false
        if (!cut) background = Color(0, 0, 0, 0)
        ignoreRepaint = alone
        contentPane = canvas
        accessibleContext.accessibleName = name
        stayOnTop()
    }

    init {
        // As the button goes down: by the time it comes up, a buddy on its way is somewhere else.
        canvas.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                val at = BuddySpot(e.xOnScreen.toFloat(), e.yOnScreen.toFloat())
                if (SwingUtilities.isLeftMouseButton(e)) onPress(at) else if (SwingUtilities.isRightMouseButton(e)) onMenu(at)
            }
        })
    }

    /** Puts it there with its feet at [at], showing [step] of [pictures], [low] dp of it behind the lower edge. */
    fun draw(at: BuddySpot, low: Float, pictures: DeskPictures, step: BuddyStep, mirrored: Boolean) {
        val place = DeskPlace(glass, at, pictures)
        val next = DeskDrawing(pictures, step, mirrored, (low.roundToInt() * glass.scale).roundToInt(), place.left, place.top, glass.scale)
        val was = window.bounds
        val to = place.box
        if (was.size != to.size) window.bounds = to else if (was != to) window.setLocation(to.x, to.y)
        if (next != canvas.drawing) {
            // What an X server fills a part with that was not in its shape before, until the picture is there. Once: it clears the window.
            if (cut && canvas.drawing == null) window.background = Color(pictures.most)
            canvas.drawing = next
            if (cut) window.shape = next.outline()
            if (window.isVisible) show()
        }
        if (!window.isVisible) {
            window.isVisible = true
            if (alone) show()
        }
        Toolkit.getDefaultToolkit().sync()
    }

    private fun show() {
        if (alone) window.graphics?.let { try { canvas.drawing?.draw(it as Graphics2D, clears = false) } finally { it.dispose() } }
        else {
            canvas.repaint()
            RepaintManager.currentManager(canvas).paintDirtyRegions()
        }
    }

    /** Over a window that has come to the front meanwhile, all of it: nobody tells it which part of it was covered. */
    fun raise() {
        window.toFront()
        if (alone) show()
    }

    fun close() = window.dispose()

    companion object {
        /** Whether it is to be cut to its shape on [where]. Null: that is not possible there either, and it cannot be shown. */
        fun cut(where: GraphicsConfiguration, windows: Boolean): Boolean? = where.device.let { d ->
            when {
                windows && where.isTranslucencyCapable && d.isWindowTranslucencySupported(WindowTranslucency.PERPIXEL_TRANSLUCENT) -> false
                d.isWindowTranslucencySupported(WindowTranslucency.PERPIXEL_TRANSPARENT) -> true
                else -> null
            }
        }
    }
}
