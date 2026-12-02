package com.silencelen.huginn.share

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Shares
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One MediaProjection, read through a VirtualDisplay into an ImageReader at a
 * long edge of at most [Shares.LONG_EDGE] (the system scales the screen into it).
 *
 * Android draws a FLAG_SECURE window (the app lock) black in this display: the
 * rest of the screen is shared, the lock's content never is. On Android 14+ the
 * person may have picked ONE app in Android's dialog: the display then holds that
 * app alone.
 *
 * The VirtualDisplay renders only when the screen changes, so a look with no new
 * image is the last look again (same hash: [ShareCapture] sends nothing). Each
 * look's change hash counts every pixel of the reader's plane ([PlaneHash]).
 *
 * ⚠ AN ENDED PROJECTION IS NOT "NO CHANGE". Once it has ended (Android's onStop,
 * the display stopped by the system, the app's own [end]) the grabber answers
 * [ScreenGrabber.ENDED]: the capture ends at once, and the controller takes an
 * end it did not make as the system's Stop. The callback is registered before
 * the display is made (Android 14 requires it), so no onStop is lost.
 *
 * ⚠ ONE LOCK FOR A LOOK AND THE RELEASE ([LookGuard]). A look holds it while it
 * reads the reader (and while a turned phone gets a new reader); the release
 * takes it to close them. No plane is copied from a closed reader, a look after
 * the release answers ENDED without touching the reader, and no reader is made
 * after it.
 *
 * [end] is the app's own end: the onStop Android sends after it is swallowed
 * here. Any other onStop (Android's "Stop sharing", the lock screen) reaches
 * [onSystemStop] FIRST, so the person's Stop is on its way before the display
 * and the reader go.
 */
class ScreenProjection(
    private val context: Context,
    private val projection: MediaProjection,
    private val onSystemStop: () -> Unit,
    /** Released, however it ended: the service drops it. */
    private val onReleased: () -> Unit,
) : Projection {
    /** Over, for whatever reason: nothing is read from it again. */
    private val over = AtomicBoolean(false)
    @Volatile private var selfEnded = false
    private val thread = HandlerThread("huginn-share").apply { start() }
    private val handler = Handler(thread.looper)
    private val guard = LookGuard()
    private val hasher = PlaneHash()

    // Touched only under [guard].
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var landscape: Boolean? = null
    private var last: Look? = null

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            over.set(true)
            val mine = selfEnded
            try {
                if (!mine) onSystemStop()
            } finally {
                release()
            }
        }
    }

    /** The system stopped the display's projection: it never renders again. The grabber says so at its next look. */
    private val displayCallback = object : VirtualDisplay.Callback() {
        override fun onStopped() {
            over.set(true)
        }
    }

    /** Registers the callback (Android 14 requires it first), then the display. Throws when Android refuses. */
    fun start() {
        projection.registerCallback(callback, handler)
        guard.look(Unit) {
            val (w, h, dpi) = screen()
            val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader = r
            landscape = w > h
            display = projection.createVirtualDisplay(
                "huginn-share", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, displayCallback, handler,
            )
        }
    }

    /** The screen's size scaled to the long-edge cap, and its density. */
    private fun screen(): Triple<Int, Int, Int> {
        val m = context.resources.displayMetrics
        val wm = context.getSystemService(android.view.WindowManager::class.java)
        val (rw, rh) = if (android.os.Build.VERSION.SDK_INT >= 30) {
            wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            @Suppress("DEPRECATION")
            android.util.DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
        }
        val (w, h) = FrameFit.size(rw, rh, Shares.LONG_EDGE)
        return Triple(w, h, m.densityDpi)
    }

    /** A turned phone: the display and the reader follow its shape. Only inside a look, so never after the release. */
    private fun followRotation() {
        val turned = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val was = landscape ?: return
        if (turned == was) return
        val (w, h, dpi) = screen()
        if ((w > h) == was) return
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        display?.resize(w, h, dpi)
        display?.surface = r.surface
        reader?.close()
        reader = r
        landscape = w > h
        last = null
    }

    override val ended: Boolean get() = over.get() || guard.released

    override fun grabber(): ScreenGrabber = ScreenGrabber {
        if (over.get() || guard.released) return@ScreenGrabber ScreenGrabber.ENDED
        withContext(Dispatchers.Default) {
            guard.look(ScreenGrabber.ENDED) { if (over.get()) ScreenGrabber.ENDED else look() }
        }
    }

    /** Under [guard]: the reader cannot be closed while this reads it. */
    private fun look(): ScreenLook? {
        followRotation()
        val image = reader?.acquireLatestImage() ?: return last
        return image.use { img ->
            val plane = img.planes[0]
            // Every pixel, before the copy below moves the plane's position.
            val hash = hasher.of(plane.buffer, img.width, img.height, plane.rowStride, plane.pixelStride)
            val stride = plane.pixelStride
            val padded = Bitmap.createBitmap(plane.rowStride / stride, img.height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            val bmp = if (padded.width == img.width) padded else Bitmap.createBitmap(padded, 0, 0, img.width, img.height).also { padded.recycle() }
            Look(bmp, System.currentTimeMillis(), hash).also { last?.bitmap?.recycle(); last = it }
        }
    }

    private class Look(val bitmap: Bitmap, override val at: Long, override val thumbHash: Long) : ScreenLook {
        override fun encode(longEdge: Int, maxBytes: Int): EncodedFrame? =
            FrameFit.fit(bitmap.width, bitmap.height, longEdge, maxBytes) { w, h, q ->
                if (bitmap.isRecycled) return@fit null
                val scaled = if (w == bitmap.width && h == bitmap.height) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
                val out = ByteArrayOutputStream()
                val ok = scaled.compress(Bitmap.CompressFormat.JPEG, (q * 100).toInt(), out)
                if (scaled !== bitmap) scaled.recycle()
                if (ok) out.toByteArray() else null
            }
    }

    /**
     * The app's own end. It always releases, also after an end Android made (a
     * stopped display), or the service would keep its notification for nothing.
     */
    override fun end() {
        if (over.compareAndSet(false, true)) selfEnded = true
        release()
        runCatching { projection.stop() }
    }

    /** After any look in progress, once: the callback, the display and the reader go. */
    private fun release() {
        over.set(true)
        val first = guard.release {
            runCatching { projection.unregisterCallback(callback) }
            runCatching { display?.release() }
            runCatching { reader?.close() }
            display = null
            reader = null
        }
        if (!first) return
        handler.post { thread.quitSafely() }
        onReleased()
    }
}
