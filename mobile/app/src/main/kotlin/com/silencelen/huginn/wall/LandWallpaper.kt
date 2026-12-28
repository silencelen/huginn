package com.silencelen.huginn.wall

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import com.silencelen.huginn.buddy.animationsOff
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.notify.BuddySigns
import com.silencelen.huginn.widget.Pixels
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The land the buddy lives in, behind everything else on the phone: Android's part of it. What there is to be seen is [Lands]'s,
 * and when it is painted [LandWall]'s.
 *
 * ⚠ IT IS IN THE APP'S PROCESS. Whatever goes wrong in here ends in here: the last picture stays, and nothing is said.
 */
class LandWallpaper : WallpaperService() {
    private val engines = mutableSetOf<LandEngine>()

    override fun onCreateEngine(): Engine = LandEngine()

    /** Another density need not be another size of the screen. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        engines.forEach { it.measured() }
    }

    private inner class LandEngine : Engine() {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ -> })
        private val lands: Lands by lazy { Lands.of(this@LandWallpaper) }
        private val glass by lazy { GlassPhone(this@LandWallpaper, this).let { LandGlass(it::screen, it::waits) } }
        private val wall: LandWall by lazy { LandWall(lands, moves = ::moves, works = scope + Dispatchers.Default, changed = ::changed, glass = glass, paint = ::paint) }
        private val painter = LandPainter()
        private var size = 0 to 0
        private var seen: Job? = null

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            engines += this
            // What was seen last is there with the first picture: the bare land for a moment before it would be a flash.
            quietly { runBlocking { withTimeoutOrNull(FIRST_MS) { lands.load().join() } } }
        }

        override fun onVisibilityChanged(visible: Boolean) = quietly {
            seen?.cancel()
            // What is on the glass may be of a server that nobody uses any more: it goes with the first picture there is.
            seen = if (visible) scope.launch { fits(); wall.seen() } else null
            if (!visible) wall.unseen()
        }

        override fun onCommand(action: String?, x: Int, y: Int, z: Int, extras: Bundle?, resultRequested: Boolean): Bundle? {
            if (action == GlassPhone.OPENS) quietly { glass.opens() }
            return super.onCommand(action, x, y, z, extras, resultRequested)
        }

        override fun onOffsetsChanged(xOffset: Float, yOffset: Float, xOffsetStep: Float, yOffsetStep: Float, xPixelOffset: Int, yPixelOffset: Int) =
            quietly { if (wall.turns(xOffset, xOffsetStep) && isVisible) paint() }

        override fun onSurfaceChanged(holder: SurfaceHolder?, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            size = width to height
            // Whoever sees it gets that picture as soon as there is one, and nobody else needs any.
            quietly { fits() }
        }

        /** Before this is over there has to be something on the glass. */
        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder?) = quietly { fits(); wall.soon() }

        /** What is worked on for a glass that is gone is given up, and nothing is painted on that any more. */
        override fun onSurfaceDestroyed(holder: SurfaceHolder?) {
            size = 0 to 0
            quietly { fits() }
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            engines -= this
            scope.cancel()
            super.onDestroy()
        }

        /**
         * ⚠ THE SAME ONES ALWAYS, by day and by night, and the system is never told that there are others: it asks for them by itself. From
         * Android 12 on the whole phone takes its colours from there. With those of the picture there would be a new palette for each hour
         * and each hat of the buddy, what is open would be made anew for it, and the colour that somebody has picked would be gone. A hint
         * that dark text can be read on it is part of them: with another one they are other colours to the system.
         */
        override fun onComputeColors(): WallpaperColors = WallpaperColors(Color.valueOf(GRASS), Color.valueOf(SKY), Color.valueOf(ROOF))

        /** Nothing has to be on the glass at once for that: whoever sees it gets the picture when it is ready. */
        fun measured(): Unit = quietly { fits() }

        private fun fits(): Boolean = wall.fits(size.first, size.second, (displayContext ?: this@LandWallpaper).resources.displayMetrics.density)

        private fun moves(): Boolean = !animationsOff(this@LandWallpaper) && getSystemService(PowerManager::class.java)?.isPowerSaveMode != true

        private fun changed() { painter.art = wall.art }

        private fun paint(): Unit = quietly {
            val holder = surfaceHolder?.takeIf { painter.land != null && size.first > 0 && it.surface?.isValid == true } ?: return@quietly
            val canvas = holder.lockHardwareCanvas() ?: return@quietly
            try { painter.paint(canvas, wall.aside, wall.blinks, wall.near) } finally { holder.unlockCanvasAndPost(canvas) }
        }

        private inline fun quietly(what: () -> Unit) { try { what() } catch (_: Exception) { } catch (_: LinkageError) { } catch (_: OutOfMemoryError) { } }
    }

    companion object {
        /** So long the first picture waits at most for what was seen last. */
        private const val FIRST_MS = 400L

        /** The land's own colours on a day in summer: its grass, its sky, and the roof of the buddy's house. */
        private const val GRASS = 0xFF83BF62.toInt()
        private const val SKY = 0xFF6BB5E7.toInt()
        private const val ROOF = 0xFFD76851.toInt()

        /**
         * While the app is open: what it sees of the buddy that is news to the land behind it is asked for once that is seen again, and
         * of a server that somebody leaves nothing is to be seen any more.
         */
        internal suspend fun follow(context: Context, state: Flow<BuddyState>) = coroutineScope {
            val lands = Lands.of(context)
            launch { lands.leaves() }
            launch { BuddySigns.of(context).leaves() }
            state.mapNotNull { it.view }.distinctUntilChanged().collect { lands.heard(it) }
        }

        private fun itself(context: Context) = ComponentName(context, LandWallpaper::class.java)

        /** It is behind the home screen now, or behind the locked one, as far as the system tells. */
        internal fun isUp(context: Context): Boolean = runCatching {
            val all = WallpaperManager.getInstance(context)
            val which = if (Build.VERSION.SDK_INT < 34) listOf(all.wallpaperInfo) else listOf(WallpaperManager.FLAG_SYSTEM, WallpaperManager.FLAG_LOCK).map { all.getWallpaperInfo(it) }
            which.any { it?.component == itself(context) }
        }.getOrDefault(false)

        /** What opens the system's own preview of it, or the list it is in. Null: this phone has neither, or nobody may change what is behind its home screen. */
        internal fun preview(context: Context): Intent? = runCatching {
            val all = WallpaperManager.getInstance(context)
            if (!all.isWallpaperSupported || !all.isSetWallpaperAllowed) return null
            listOf(
                Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, itself(context)),
                Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER),
            ).firstOrNull { it.resolveActivity(context.packageManager) != null }
        }.getOrNull()
    }
}

/** Puts a [LandArt] on a canvas: each of its pixels is a square of the screen's, and none of them runs into the next. */
internal class LandPainter {
    private val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false; isDither = false }
    private val patches = HashMap<Pixels, Bitmap>()
    private var pixel = 1

    /** All of the land there is, in its own pixels. */
    var land: Bitmap? = null
        private set

    var art: LandArt? = null
        set(value) {
            field = value
            patches.clear()
            pixel = value?.frame?.pixel ?: 1
            land = value?.land?.bitmap()
        }

    fun paint(canvas: Canvas, aside: Int, blinks: LandPatch?, near: GlassSpot? = null) {
        val (land, frame) = (land ?: return) to (art?.frame ?: return)
        // On a glass that has become larger the last picture is larger as well, until there is one for that: nowhere is it black.
        val larger = maxOf(canvas.width / ((frame.across - frame.spare) * pixel).toFloat(), canvas.height / (frame.rows * pixel).toFloat())
        if (larger > 1) canvas.scale(larger, larger)
        canvas.put(land, -aside, 0)
        if (blinks != null) canvas.put(made(blinks.pixels), blinks.x * pixel - aside, blinks.y * pixel)
        if (near != null) canvas.put(made(near.pixels), near.x, near.y, near.pixel)
    }

    /** Each of them is made once. With another sign there are others. */
    private fun made(pixels: Pixels): Bitmap { if (patches.size > MOST) patches.clear(); return patches.getOrPut(pixels) { pixels.bitmap() } }

    private fun Canvas.put(it: Bitmap, x: Int, y: Int, pixel: Int = this@LandPainter.pixel) = drawBitmap(it, null, Rect(x, y, x + it.width * pixel, y + it.height * pixel), paint)
    private fun Pixels.bitmap(): Bitmap = Bitmap.createBitmap(argb, wide, tall, Bitmap.Config.ARGB_8888)

    private companion object { const val MOST = 40 }
}
