package com.silencelen.huginn.share

import android.content.Context
import java.io.IOException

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
    private val lock = Any()
    private val ids = LinkedHashSet<String>()

    override fun add(id: String) {
        synchronized(lock) { ids += id }
    }

    override fun remove(id: String) {
        synchronized(lock) { ids -= id }
    }

    // The copy is made under the lock: Collection.toSet() reads size and then the first element, which a thread
    // crossing the last line off in between turns into a NoSuchElementException.
    override fun pending(): Set<String> = synchronized(lock) { LinkedHashSet(ids) }
}

/**
 * The app's store: a small preferences file of its own. [add] writes with
 * commit(), so the stop is on disk before the projection goes; crossing off
 * uses apply().
 */
class PrefsStopStore(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) : StopStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * The lines written down, oldest first, each with the time it was written
     * (0: a line an older version wrote with no time). Anything under the key
     * that is not a share id is left out; garbage of another type resets the key.
     */
    private fun read(): LinkedHashMap<String, Long> {
        val all = try {
            prefs.all
        } catch (e: Throwable) {
            return LinkedHashMap()
        }
        val raw = all[KEY]
        if (raw != null && raw !is Set<*>) {
            log("[huginn] share stops: the written-down stops were not a list of ids; the list is reset")
            try {
                prefs.edit().putStringSet(KEY, emptySet()).remove(SINCE).apply()
            } catch (_: Throwable) {
            }
            return LinkedHashMap()
        }
        val stamps = HashMap<String, Long>()
        (all[SINCE] as? Set<*>)?.forEach { e ->
            val s = e as? String ?: return@forEach
            val at = s.lastIndexOf('|')
            val t = if (at > 0) s.substring(at + 1).toLongOrNull() else null
            if (t != null) stamps[s.substring(0, at)] = t
        }
        val ids = (raw as? Set<*>).orEmpty().filterIsInstance<String>().filter { it.isNotBlank() }
        return LinkedHashMap<String, Long>().also { m -> ids.sortedBy { stamps[it] ?: 0L }.forEach { m[it] = stamps[it] ?: 0L } }
    }

    private fun edit(m: Map<String, Long>) = prefs.edit()
        .putStringSet(KEY, m.keys.toMutableSet())
        .putStringSet(SINCE, m.entries.mapTo(HashSet()) { "${it.key}|${it.value}" })

    @Synchronized
    override fun add(id: String) {
        val now = read()
        if (id in now) return
        now[id] = clock()
        // The newest MAX_LINES stay: the oldest go first.
        while (now.size > MAX_LINES) now.remove(now.entries.first().key)
        if (!edit(now).commit()) throw IOException("the stop could not be written down")
    }

    @Synchronized
    override fun remove(id: String) {
        val now = read()
        if (now.remove(id) != null) edit(now).apply()
    }

    /**
     * The stops to ask again: a line older than 24 hours is dropped; a line with
     * no time (an older version's) is returned once and is old enough to go at
     * the next call. A copy: the set the preferences hand out must not be changed.
     */
    @Synchronized
    override fun pending(): Set<String> {
        val now = read()
        val cutoff = clock() - MAX_AGE_MS
        val keep = LinkedHashMap<String, Long>()
        val out = LinkedHashSet<String>()
        var changed = false
        for ((id, at) in now) {
            if (at in 1 until cutoff) {
                changed = true
            } else {
                out += id
                // Unstamped: asked once more now, stamped as long past so it goes at the next call.
                if (at == 0L) {
                    keep[id] = 1L
                    changed = true
                } else {
                    keep[id] = at
                }
            }
        }
        if (changed) edit(keep).apply()
        return out
    }

    private companion object {
        const val FILE = "huginn_share_stops"
        const val KEY = "pending"
        const val SINCE = "since"
        const val MAX_LINES = 50
        const val MAX_AGE_MS = 24L * 3_600_000L
    }
}
