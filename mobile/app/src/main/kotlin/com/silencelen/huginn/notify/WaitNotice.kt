package com.silencelen.huginn.notify

import androidx.core.app.NotificationCompat
import com.silencelen.huginn.data.ServerClock

/**
 * A notice about a question that waits only so long: the system counts that down in it, second by second, and takes the notice away when
 * the time is up. Nothing of ours runs for either, nor wakes the phone.
 */
internal object WaitNotice {
    /** The system's own count may be a moment behind, and the server says itself that a question is over. */
    private const val AFTER_MS = 2_000L

    /**
     * ⚠ A notice in the same place as one that was to go by itself has to say something else of its own: the system's timer for the
     * first one is not stopped by the second, which would go with it.
     */
    const val NEVER_MS = 30L * 86_400_000

    /** How long there is still to count, or null where there is nothing to count: no end is known, or it is over. */
    fun left(until: Long?, serverNow: Long): Long? = until?.let { it - serverNow }?.takeIf { it > 0 }

    /** @param alone nothing else is told in it: only then may all of it go when this question's time is up. */
    fun counts(notice: NotificationCompat.Builder, until: Long?, alone: Boolean = true, clock: ServerClock = ServerClock.app, wall: Long = System.currentTimeMillis()) {
        // One that is over, or seems so by a clock that nobody has compared yet, is told like any other: its text says until when it waited.
        val left = left(until, clock.nowMs())?.takeIf { alone } ?: return let { notice.setTimeoutAfter(NEVER_MS) }
        notice.setWhen(wall + left).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true).setTimeoutAfter(left + AFTER_MS)
    }
}
