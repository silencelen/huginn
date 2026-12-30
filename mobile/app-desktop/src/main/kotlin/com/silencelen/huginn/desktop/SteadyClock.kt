package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.ServerClock
import java.io.File

/**
 * What the server's clock goes on by between two of its answers, on this computer: a clock that nobody sets, and one that goes on while the
 * computer sleeps, where there is one. Linux counts the seconds since its start in a file, and what Java counts by on Windows goes on in a sleep.
 * On a Mac it stands still: there the wall clock is believed as well, whichever is ahead ([ServerClock]).
 */
object SteadyClock {
    fun start(os: String = System.getProperty("os.name").orEmpty(), clock: ServerClock = ServerClock.app, uptime: () -> String = { File("/proc/uptime").readText() }) {
        when {
            os.startsWith("Linux") && sinceStart(uptime) != null -> {
                // It was there a moment ago. Should it not be once, the last time stands, and the next answer of the server puts that right.
                var last = 0L
                clock.runsBy({ sinceStart(uptime)?.also { last = it } ?: last }, sleeps = false)
            }
            os.startsWith("Windows") -> clock.runsBy({ System.nanoTime() / 1_000_000 }, sleeps = false)
        }
    }

    /** Null: there is no such file, or it says something else. */
    internal fun sinceStart(uptime: () -> String): Long? =
        runCatching { uptime().substringBefore(' ').trim().toDouble() }.getOrNull()?.takeIf { it.isFinite() && it >= 0 }?.let { (it * 1000).toLong() }
}
