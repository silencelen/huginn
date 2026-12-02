package com.silencelen.huginn.share

/**
 * The one lock between a look and the release of what it reads
 * ([ScreenProjection]'s ImageReader and VirtualDisplay): a look runs whole
 * before the release, or not at all after it. So no plane is copied from a
 * reader being closed, and nothing a look does (a turned phone makes a new
 * reader) happens after the release.
 */
class LookGuard {
    private val lock = Any()

    /** Set once, by the one [release] that ran. */
    @Volatile var released: Boolean = false
        private set

    /** Runs [block] under the lock; once released, answers [ended] without running it. */
    fun <T> look(ended: T, block: () -> T): T = synchronized(lock) {
        if (released) ended else block()
    }

    /** Runs [block] once, under the lock, after any look in progress: true for the call that released. */
    fun release(block: () -> Unit): Boolean = synchronized(lock) {
        if (released) return false
        released = true
        block()
        true
    }
}
