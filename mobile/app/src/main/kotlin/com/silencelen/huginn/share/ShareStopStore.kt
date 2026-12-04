package com.silencelen.huginn.share

import android.content.Context
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Where [PhoneShares] writes a share's stop down BEFORE it lets that share's
 * projection go, and crosses it off once appd has answered it (its 404 too:
 * nothing is left to stop). It outlives the process: letting the projection go
 * takes the capture service out of the foreground, after which Android may end
 * the process before the stop call has left it. The next process start asks
 * every stop still written here again ([PhoneShares.reconcileAtStart], or the
 * first share digest, whichever comes first).
 *
 * [add] returns only once the stop is written where the next process finds it,
 * and may throw (a disk that cannot be written): the stop is asked anyway. A
 * line crossed off and then lost with the process only means one more stop,
 * which appd answers 404.
 */
interface StopStore {
    fun add(id: String)

    fun remove(id: String)

    /** The stops written down and not crossed off. */
    fun pending(): Set<String>
}

/** A store that lives as long as the process: the default, and a test's (two PhoneShares over one store play a process end). */
class MemoryStopStore : StopStore {
    private val ids = ConcurrentHashMap.newKeySet<String>()

    override fun add(id: String) {
        ids += id
    }

    override fun remove(id: String) {
        ids -= id
    }

    override fun pending(): Set<String> = ids.toSet()
}

/**
 * The app's store: a small preferences file of its own. [add] writes with
 * commit(), so the stop is on disk before the projection goes; crossing off
 * uses apply().
 */
class PrefsStopStore(context: Context) : StopStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    @Synchronized
    override fun add(id: String) {
        val now = pending()
        if (id in now) return
        if (!prefs.edit().putStringSet(KEY, now + id).commit()) throw IOException("the stop could not be written down")
    }

    @Synchronized
    override fun remove(id: String) {
        val now = pending()
        if (id in now) prefs.edit().putStringSet(KEY, now - id).apply()
    }

    // A copy: the set the preferences hand out must not be changed.
    override fun pending(): Set<String> = prefs.getStringSet(KEY, null)?.toSet().orEmpty()

    private companion object {
        const val FILE = "huginn_share_stops"
        const val KEY = "pending"
    }
}
