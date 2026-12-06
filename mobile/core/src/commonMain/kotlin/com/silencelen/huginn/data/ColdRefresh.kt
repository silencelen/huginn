package com.silencelen.huginn.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * How many calls a cold start has on the wire at once. OkHttp allows five per
 * host; the one left over is for the list's own poller and whatever the reader
 * opens first.
 */
const val COLD_REFRESH_LIMIT = 4

/**
 * Runs [steps] side by side, at most [limit] at a time, and returns when every
 * one has ended.
 *
 * Built for the first refresh after a start, which used to be one serial chain:
 * the session list the screen waits for sat behind `status`, which took 600 ms
 * on a cold daemon. The first step is the first to start (permits are handed
 * out in the order asked), so put the call the screen is waiting for first.
 *
 * ⚠ A STEP THAT FAILS CANCELS NOTHING. Each step already handles its own
 * failure (a 404 probe turns its feature off, a 401 marks disconnected), as it
 * did in the chain; whatever still escapes is dropped here so that one call
 * failing never takes the others down with it. A CANCELLATION is not dropped:
 * the whole run stops, as the chain did.
 */
suspend fun runBounded(limit: Int, steps: List<suspend () -> Unit>) {
    val permits = Semaphore(limit.coerceAtLeast(1))
    coroutineScope {
        for (step in steps) {
            launch {
                permits.withPermit {
                    try {
                        step()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }
}
