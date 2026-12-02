package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.desktop.attach.ImageScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Robot
import java.awt.Window
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import javax.imageio.stream.MemoryCacheImageOutputStream
import kotlin.coroutines.CoroutineContext

/**
 * A screen image into a frame the daemon takes: a JPEG at quality ~0.8, long
 * edge at most 1568 (the attach path's [ImageScale.fit]), at most 1.5 MiB, and
 * the size it declares is the image's own. Pure, so it is tested headless.
 */
object ScreenFrames {

    /** Quality steps tried before the image is made smaller. */
    private val QUALITIES = floatArrayOf(Shares.QUALITY, 0.6f, 0.45f)

    private const val THUMB_W = 32
    private const val THUMB_H = 18

    fun encode(image: BufferedImage, longEdge: Int, maxBytes: Int): EncodedFrame? {
        var edge = minOf(longEdge, Shares.LONG_EDGE).coerceAtLeast(64)
        repeat(6) {
            val fit = ImageScale.fit(image.width, image.height, edge)
            val scaled = scaled(image, fit.width, fit.height)
            for (q in QUALITIES) {
                val bytes = jpeg(scaled, q)
                if (bytes.size <= maxBytes) return EncodedFrame(bytes, "image/jpeg", fit.width, fit.height)
            }
            edge = edge * 3 / 4
            if (edge < 64) return null
        }
        return null
    }

    /**
     * Whether the screen changed: a 32x18 grey thumbnail, hashed (FNV-1a over
     * whole 64-bit words). Each thumbnail cell is the SUM of the grey of every
     * screen pixel in its box (a box filter over the whole frame), hashed as it
     * is: never cut to a few levels, which would hide a line of text whenever
     * the cell's average did not happen to sit at a level's edge. Any changed
     * pixel moves its cell's sum. A bilinear shrink reads only the 2x2 pixels
     * under each thumbnail pixel and misses whatever falls between. Captures
     * are pixel-exact, so the same screen always gives the same hash.
     */
    fun thumbHash(image: BufferedImage): Long {
        val w = image.width
        val h = image.height
        val sums = LongArray(THUMB_W * THUMB_H)
        val column = IntArray(w) { x -> (x.toLong() * THUMB_W / w).toInt() }
        val row = IntArray(w)
        for (y in 0 until h) {
            image.getRGB(0, y, w, 1, row, 0, w)
            val base = (y.toLong() * THUMB_H / h).toInt() * THUMB_W
            for (x in 0 until w) {
                val p = row[x]
                // Grey x10, kept whole: the cell's sum is hashed unquantized.
                sums[base + column[x]] += (((p shr 16) and 0xFF) * 3 + ((p shr 8) and 0xFF) * 6 + (p and 0xFF)).toLong()
            }
        }
        var hash = -0x340d631b7bdddcdbL
        for (s in sums) hash = (hash xor s) * 0x100000001b3L
        return hash
    }

    private fun scaled(src: BufferedImage, w: Int, h: Int): BufferedImage {
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(src, 0, 0, w, h, null)
        } finally {
            g.dispose()
        }
        return out
    }

    private fun jpeg(image: BufferedImage, quality: Float): ByteArray {
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        try {
            MemoryCacheImageOutputStream(out).use { stream ->
                writer.output = stream
                val p = writer.defaultWriteParam.apply {
                    compressionMode = ImageWriteParam.MODE_EXPLICIT
                    compressionQuality = quality
                }
                writer.write(null, IIOImage(image, null, null), p)
            }
        } finally {
            writer.dispose()
        }
        return out.toByteArray()
    }
}

/** A screen's place on the desktop, in the system's own coordinates. */
data class ScreenBox(val x: Int, val y: Int, val width: Int, val height: Int)

/** One screen this computer has right now. */
interface ScreenDevice {
    /** The system's name for it (`GraphicsDevice.getIDstring()`). */
    val id: String

    val bounds: ScreenBox

    /** Its size in the system's own pixels (the display mode), for its name on a chip. */
    val pixels: Pair<Int, Int> get() = bounds.width to bounds.height

    /** Reads the whole screen. */
    fun capture(): BufferedImage
}

/**
 * The screens, enumerated afresh at every call. Behind an interface so that
 * the pin and the pause are tested with fake devices.
 */
fun interface ScreenSource {
    fun screens(): List<ScreenDevice>
}

/**
 * The screen a share captures, resolved ONCE (at Accept, or at "Share screen")
 * by its device id AND its bounds. A look reads only a device that matches
 * both; when none does, the look reads nothing.
 */
data class ScreenPin(val id: String, val bounds: ScreenBox) {
    fun matches(d: ScreenDevice): Boolean = d.id == id && d.bounds == bounds

    companion object {
        fun of(d: ScreenDevice): ScreenPin = ScreenPin(d.id, d.bounds)
    }
}

/** A screen the card offers: its pin, and its name by place and size. */
data class ScreenChoice(val pin: ScreenPin, val label: String)

/** Screens named for the person: by their place and size, never by the system's order. */
object ScreenChoices {

    fun of(screens: List<ScreenDevice>): List<ScreenChoice> {
        val boxes = screens.map { it.bounds }
        return screens.map { d ->
            val (w, h) = d.pixels
            ScreenChoice(ScreenPin.of(d), "${place(d.bounds, boxes)} · ${w}×$h")
        }
    }

    /**
     * "Left", "Right", "Middle", "Top", "Bottom", or both ("Top left"): where
     * [box] sits among [all], from which screens lie wholly beside it.
     */
    fun place(box: ScreenBox, all: List<ScreenBox>): String {
        val others = all.filter { it !== box }
        val left = others.any { it.x + it.width <= box.x }
        val right = others.any { it.x >= box.x + box.width }
        val above = others.any { it.y + it.height <= box.y }
        val below = others.any { it.y >= box.y + box.height }
        val across = when {
            left && right -> "Middle"
            right -> "Left"
            left -> "Right"
            else -> null
        }
        val down = when {
            above && below -> "Middle"
            below -> "Top"
            above -> "Bottom"
            else -> null
        }
        return when {
            across != null && down != null -> "$down ${across.lowercase()}"
            across != null -> across
            down != null -> down
            else -> "Screen at ${box.x}, ${box.y}"
        }
    }
}

/** The real screens, through AWT. One Robot per screen, made at its first read. */
object AwtScreens : ScreenSource {
    private val robots = ConcurrentHashMap<ScreenPin, Robot>()

    override fun screens(): List<ScreenDevice> =
        runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.toList() }
            .getOrDefault(emptyList())
            .mapNotNull { dev -> runCatching { AwtScreen(dev) }.getOrNull() }

    private class AwtScreen(private val device: GraphicsDevice) : ScreenDevice {
        override val id: String = device.iDstring
        override val bounds: ScreenBox = device.defaultConfiguration.bounds.let { ScreenBox(it.x, it.y, it.width, it.height) }
        override val pixels: Pair<Int, Int> = runCatching { device.displayMode.let { it.width to it.height } }.getOrNull()
            ?.takeIf { it.first > 0 && it.second > 0 } ?: (bounds.width to bounds.height)

        override fun capture(): BufferedImage {
            val robot = robots.getOrPut(ScreenPin(id, bounds)) { Robot(device) }
            return robot.createScreenCapture(Rectangle(bounds.x, bounds.y, bounds.width, bounds.height))
        }
    }
}

/** Where this desktop can capture, and which screens it has. */
object CaptureSupport {

    /**
     * Why this desktop cannot capture, or null when it can. Wayland needs the
     * xdg-desktop-portal (a later piece): `java.awt.Robot` there reads only
     * XWayland's own windows, so it is refused with the reason, not tried.
     */
    fun refusal(
        env: Map<String, String> = System.getenv(),
        os: String = System.getProperty("os.name").orEmpty(),
    ): String? {
        if (os.startsWith("Windows")) return null
        if (env["XDG_SESSION_TYPE"].equals("wayland", ignoreCase = true) || !env["WAYLAND_DISPLAY"].isNullOrBlank() ||
            waylandSocketIn(env["XDG_RUNTIME_DIR"])
        ) {
            return Shares.WAYLAND_REFUSAL
        }
        if (os.startsWith("Linux") && env["DISPLAY"].isNullOrBlank()) return "this session has no X11 display to share"
        return null
    }

    /**
     * XWayland: an app started with `WAYLAND_DISPLAY` unset (and `DISPLAY` set)
     * still runs inside a Wayland session, whose compositor keeps its
     * `wayland-*` socket in `$XDG_RUNTIME_DIR`. Robot there reads only
     * XWayland's own windows, so such a session is refused like Wayland.
     */
    fun waylandSocketIn(runtimeDir: String?): Boolean {
        if (runtimeDir.isNullOrBlank()) return false
        return runCatching { File(runtimeDir).list()?.any { it.startsWith("wayland-") } ?: false }.getOrDefault(false)
    }

    /**
     * Which of [screens] this app's window is on (the default to share): the
     * active window's, else the first showing one's, else the first screen.
     * Only windows that can take focus count, so the share bar never decides.
     */
    fun windowScreen(screens: List<ScreenDevice>): Int? {
        if (screens.isEmpty()) return null
        val window = runCatching { Window.getWindows().filter { it.isShowing && it.focusableWindowState } }.getOrDefault(emptyList())
            .let { ws -> ws.firstOrNull { it.isActive } ?: ws.firstOrNull() }
        val gc = window?.graphicsConfiguration ?: return 0
        val box = gc.bounds.let { ScreenBox(it.x, it.y, it.width, it.height) }
        return screens.indexOfFirst { it.id == gc.device.iDstring && it.bounds == box }.takeIf { it >= 0 } ?: 0
    }
}

/** A grabber that can say its pinned screen is not there (the bar says so). */
interface PinWatch {
    /** True while the last look found no screen matching the pin. */
    val pinMissing: Boolean
}

/**
 * Reads the pinned screen (Windows, X11). Only
 * [com.silencelen.huginn.data.ShareCapture] calls [look], and only while its
 * share is open and was accepted on this computer.
 *
 * ⚠ NO FALLBACK, EVER. A look reads only a device whose id AND bounds equal
 * [pin]. When none does (unplugged, moved, another monitor on that port), the
 * look reads nothing: a pause until that screen is back or the person stops.
 * Without a pin, nothing is ever read.
 */
class PinnedGrabber(
    private val pin: ScreenPin?,
    private val screens: ScreenSource,
    private val io: CoroutineContext = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) : ScreenGrabber, PinWatch {
    @Volatile override var pinMissing: Boolean = false
        private set

    override suspend fun look(): ScreenLook? = withContext(io) {
        val dev = pin?.let { p -> screens.screens().firstOrNull { p.matches(it) } }
        pinMissing = dev == null
        if (dev == null) return@withContext null
        val img = dev.capture()
        val at = now()
        val hash = ScreenFrames.thumbHash(img)
        object : ScreenLook {
            override val thumbHash = hash
            override val at = at
            override fun encode(longEdge: Int, maxBytes: Int) = ScreenFrames.encode(img, longEdge, maxBytes)
        }
    }
}
