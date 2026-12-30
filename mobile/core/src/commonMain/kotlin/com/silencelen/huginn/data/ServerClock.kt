package com.silencelen.huginn.data

import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.TimeSource

/**
 * The server's clock, as this device knows it from the time every answer of the server carries. What the server says of a moment to come
 * ("waits until …") is by that clock, and this device's can be minutes off.
 *
 * Between two answers it goes on by a clock that nobody can put right ([steady]). One that stands still while the device sleeps is
 * behind the wall clock afterwards, so that the later one of the two is taken: put forward, the wall clock is believed until the next
 * answers have said otherwise, and put back it is not believed at all.
 *
 * @param steady counts milliseconds and is never put right.
 * @param sleeps whether [steady] stands still while the device sleeps.
 */
class ServerClock(private val wall: () -> Long, private var steady: () -> Long, private var sleeps: Boolean = true) {
    private data class Mark(val server: Long, val wall: Long, val steady: Long)

    @Volatile private var mark: Mark? = null
    @Volatile private var doubt: Long? = null
    private val _put = MutableStateFlow(0)

    /** Another number whenever it was put right: for whoever has read the time and waits for a later one. */
    val put: StateFlow<Int> = _put.asStateFlow()

    /** How far the server is ahead of this device's wall clock, from before this process: until an answer has come. */
    @Volatile private var before: Long = 0

    fun nowMs(): Long {
        val m = mark ?: return wall() + before
        val bySteady = m.server + (steady() - m.steady)
        return if (sleeps) maxOf(bySteady, m.server + (wall() - m.wall)) else bySteady
    }

    /** So far the server is ahead of what this device's wall clock says now. */
    fun aheadMs(): Long = nowMs() - wall()

    /** [atMs] of the server, in what this device's wall clock says then. */
    fun onThisDevice(atMs: Long): Long = atMs - aheadMs()

    /** What was known when the app last ran. [keep] is given what is known now, whenever that is another time than before. */
    fun startsWith(aheadMs: Long, keep: ((Long) -> Unit)? = null) { before = aheadMs; this.keep = keep }

    private var keep: ((Long) -> Unit)? = null

    fun runsBy(steady: () -> Long, sleeps: Boolean) { this.steady = steady; this.sleeps = sleeps; mark = null }

    /**
     * An answer says that it was [saidMs] at the server, in whole seconds. ⚠ It is never read before it was written, and may be read
     * much later on a busy device: a time that is ahead of ours is right at once, one that is behind only when the next one says it too.
     */
    fun heard(saidMs: Long) {
        val said = saidMs + 500
        val off = if (mark == null) FAR_MS else said - nowMs()
        val sure = off >= FAR_MS || off <= -FAR_MS && doubt?.let { kotlin.math.abs(off - it) < FAR_MS } == true
        doubt = if (off <= -FAR_MS && !sure) off else null
        if (!sure) return
        mark = Mark(said, wall(), steady())
        _put.update { it + 1 }
        aheadMs().let { if (kotlin.math.abs(it - before) >= FAR_MS) { before = it; keep?.invoke(it) } }
    }

    companion object {
        /** Less than that is how exact the time in an answer is. */
        const val FAR_MS: Long = 1_500

        private val began = TimeSource.Monotonic.markNow()

        /** The one of this app: it speaks to one server at a time. */
        val app: ServerClock = ServerClock({ io.ktor.util.date.getTimeMillis() }, { began.elapsedNow().inWholeMilliseconds })
    }
}
