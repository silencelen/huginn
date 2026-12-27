package com.silencelen.huginn.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * What [what] brings, or why it did not. [way] is what it goes by: once that is not [on] any more, it is not waited for
 * and [wasLeft]. An address is left because it does not answer, more often than not, and a request waits half a minute
 * for one that is silent.
 */
internal suspend fun <W, T> goingBy(way: StateFlow<W>, on: W, what: suspend () -> T): Result<T> = coroutineScope {
    val doing = async { attempt { what() } }
    val leaving = launch { way.first { it != on }; doing.cancel() }
    try {
        doing.await()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        Result.failure(e)
    } finally {
        leaving.cancel()
    }
}

/** It has come to nothing because its way was left, see [goingBy]. */
internal val Result<*>.wasLeft: Boolean get() = exceptionOrNull() is CancellationException

/** [runCatching] that leaves a cancelled caller cancelled. */
internal inline fun <T> attempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
