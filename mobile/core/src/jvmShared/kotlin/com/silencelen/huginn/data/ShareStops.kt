package com.silencelen.huginn.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The per-share stop latch both apps share (docs/design/screen-share.md): every
 * stop call a client makes goes through ONE of these, so a share is never asked
 * twice at once and a stop that did not land is asked again.
 *
 * Who asks for which share is the CALLER's rule, written here once:
 * - THE PERSON'S EXPLICIT STOP (the desktop's bar, banner or tray; the phone's
 *   notification Stop, its banner, and Android's own "Stop sharing") is asked
 *   again until it lands, for ANY share, this device's or another's: it is
 *   still the person's own request. [press] marks a share so; a call of it that
 *   does not land is asked again on the backoff ladder ([Backoff.screen]). A
 *   Decline pressed while this device's Accept was on its way, which stops the
 *   share once the Accept binds it here, is the person's own request too.
 * - Stops a client ORIGINATES (Quit, a capture that cannot go on, the start-up
 *   reconcile, a projection that ended under a capture) go only to shares bound
 *   here: captured here, OR the newest word from appd shows the share bound to
 *   this client's id. One of them that does not land is asked again by the next
 *   path that asks (the desktop's Quit asks every one again at once).
 *
 * Each call is kept with how it ended: one on its way, or one that landed, is
 * never made again; one that failed or was cancelled is made again by the next
 * path that asks. appd's "no such share" (404) has landed: nothing is left to
 * stop. Every call runs in its own scope, never a child of a capture's job and
 * never cancelled with it, so a stop on its way when the capture ends (or the
 * app quits) still lands.
 *
 * ⚠ A PRESS JOINS THE CALL ON ITS WAY, AND MAKES IT THE PERSON'S. When the
 * person presses Stop while a stop this client originated is on its way, no
 * second call is made, and that call becomes theirs: if it does not land, their
 * ladder takes over at once (no Quit needed; the phone has none).
 */
class ShareStops(
    private val calls: ShareCalls,
    /** Where a person's Stop waits for its next ask (the backoff ladder). */
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = { println(it) },
    /** A stop call that failed: the client's line about it. */
    private val failed: (id: String, e: Throwable) -> Unit = { _, _ -> },
    /** The wait before a person's Stop is asked again, by the step of the ladder. */
    private val ladder: (Int) -> Long = Backoff::screen,
) {
    /** One stop call of this process for one share, and how it ended. */
    class Call internal constructor(
        person: Boolean,
        /** The calls for this share before this one that did not land: the step of the ladder. */
        val failed: Int,
    ) {
        /**
         * The person's: asked for a share they pressed Stop (or Decline) on, or
         * pressed while this call was on its way. Asked again until it lands.
         */
        @Volatile var person: Boolean = person
            internal set

        /**
         * Null while on its way; true when appd answered (its 404 too: nothing is
         * left to stop); false when the call failed or was cancelled.
         */
        @Volatile var landed: Boolean? = null
            private set

        /** Completes when the call has ended, however it ended. */
        val done: Deferred<Unit> get() = ended

        private val ended = CompletableDeferred<Unit>()

        /** Ended with no answer: the next path that asks makes the call again. */
        val again: Boolean get() = landed == false

        internal fun end(ok: Boolean) {
            landed = ok
            ended.complete(Unit)
        }
    }

    private val pressed = ConcurrentHashMap.newKeySet<String>()
    private val stopCalls = ConcurrentHashMap<String, Call>()

    /** Where every stop call runs: its own threads, never a capture's job. */
    private val stopScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The person pressed Stop (or Decline) on [id]: every call for it from now
     * on is theirs, and so is the one on its way (an originated stop the press
     * joins): if that one does not land, their ladder takes over.
     */
    fun press(id: String) {
        pressed += id
        stopCalls[id]?.person = true
    }

    fun pressed(id: String): Boolean = id in pressed

    /** The newest call for [id] (on its way, landed or not), or null when none was asked. */
    fun call(id: String): Call? = stopCalls[id]

    /**
     * Makes the stop call of [id] unless one is on its way or has landed (then
     * null: no second call). A call that failed or was cancelled is made again.
     * [here]: the call starts in the caller's thread up to its first suspension;
     * false hands it to the IO pool at once (for a caller that must never block).
     */
    fun ask(id: String, here: Boolean = true): Call? {
        while (true) {
            val prev = stopCalls[id]
            if (prev != null && !prev.again) return null
            val next = Call(person = id in pressed, failed = if (prev == null) 0 else prev.failed + 1)
            val won = if (prev == null) stopCalls.putIfAbsent(id, next) == null else stopCalls.replace(id, prev, next)
            if (!won) continue
            stopScope.launch(start = if (here) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
                var ok = false
                try {
                    calls.stopShare(id)
                    ok = true
                } catch (e: CancellationException) {
                    log("[huginn] share $id: its stop was cancelled on its way; it is asked again")
                    throw e
                } catch (e: Throwable) {
                    // appd's "no such share" is its answer: nothing is left to stop, and asking again cannot change it.
                    ok = e is HuginnClient.HuginnException && e.code == 404
                    log("[huginn] share $id: its stop failed (${e.message})${if (ok) "" else "; it is asked again"}")
                    failed(id, e)
                } finally {
                    next.end(ok)
                    // Read AFTER the end: a press that found this call on its way (and so made
                    // no call of its own) is seen here, whenever it came.
                    if (!ok && (next.person || id in pressed)) {
                        next.person = true
                        retryLater(id, next)
                    }
                }
            }
            return next
        }
    }

    /**
     * A person's Stop whose [call] did not land is asked again after the next
     * step of the ladder, until a call lands. Only while [call] is still the
     * share's newest: a call another path made meanwhile deals with its own end.
     */
    private fun retryLater(id: String, call: Call) {
        scope.launch {
            delay(ladder(call.failed + 1))
            if (stopCalls[id] === call) ask(id)
        }
    }

    /** Asks the stop of [id] and waits for that call (or the one on its way) to end. A cancelled wait leaves the call running. */
    suspend fun stopNow(id: String) {
        ask(id)
        stopCalls[id]?.done?.await()
    }

    /** The shares whose newest call ended without landing. */
    fun unlanded(): List<String> = stopCalls.entries.filter { it.value.again }.map { it.key }

    /** One completion per call still on its way. */
    fun onTheirWay(): List<Deferred<Unit>> = stopCalls.values.filter { it.landed == null }.map { it.done }
}
