package com.silencelen.huginn.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Has [plays] do its work on a thread of its own called [name], and comes back when that is over. Is this cancelled meanwhile,
 * `goesOn` says no from then on, and it comes back only once [plays] has: nothing of it is left then. Nobody's thread waits for that.
 *
 * What goes wrong in there is the end of it and nothing more: an app does not fall over because something cannot be heard.
 */
suspend fun onOwnThread(name: String, plays: (goesOn: () -> Boolean) -> Unit) {
    val goes = AtomicBoolean(true)
    val over = CompletableDeferred<Unit>()
    thread(isDaemon = true, name = name, priority = Thread.MAX_PRIORITY) {
        try { plays(goes::get) } catch (_: Throwable) { /* it is over, then */ } finally { over.complete(Unit) }
    }
    try { over.await() } finally {
        goes.set(false)
        withContext(NonCancellable) { over.await() }
    }
}
