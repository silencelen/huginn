package com.silencelen.huginn.wall

import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.service.wallpaper.WallpaperService
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.notify.BuddySigns

/** Android's part of the buddy at the glass: what the screen shows where [engine] paints the land, and whether something waits there. */
internal class GlassPhone(private val context: Context, private val engine: WallpaperService.Engine) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)

    /** A phone that shows no more than the time on a dark screen is not awake, and then nobody comes. */
    fun screen(): GlassScreen = when {
        engine.isPreview || keyguard == null -> GlassScreen.OPEN
        power?.isInteractive != true -> GlassScreen.DARK
        keyguard.isKeyguardLocked && locks() -> GlassScreen.LOCKED
        else -> GlassScreen.OPEN
    }

    suspend fun waits(there: BuddySheet?): BuddySheet? = BuddySigns.of(context).raised(there)

    /**
     * This land is behind the locked screen. From Android 14 on that can have a picture of its own, and the system says which of the two
     * this is. An older one has one for both, unless there is a photo on the locked screen. So have the first phones with 14, which say
     * that such a one is behind the home screen alone: what is true of all of them is that the locked screen has none of its own then.
     */
    private fun locks(): Boolean =
        Build.VERSION.SDK_INT >= 34 && engine.wallpaperFlags and WallpaperManager.FLAG_LOCK != 0 || WallpaperManager.getInstance(context).getWallpaperId(WallpaperManager.FLAG_LOCK) < 0

    companion object {
        /** What the system tells whatever is behind the locked screen as that begins to go. Phones before Android 14 say nothing. */
        const val OPENS = "android.wallpaper.keyguardgoingaway"
    }
}
