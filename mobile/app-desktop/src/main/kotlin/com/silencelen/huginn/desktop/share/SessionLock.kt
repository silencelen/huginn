package com.silencelen.huginn.desktop.share

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext

/** What this computer's session lock says right now. */
enum class LockState {
    /** Locked (Win+L, an idle lock, an X11 screen locker): every capture here ends, as the person's Stop. */
    LOCKED,

    /** Not locked. A UAC prompt or any other secure-desktop moment is NOT a lock: Windows keeps saying this. */
    UNLOCKED,

    /** Cannot be told (no API, the call failed, an unsupported locker): a capture goes on exactly as before. */
    UNKNOWN,
}

/**
 * Whether this computer's session is locked (docs/design/screen-share.md,
 * "Locking ends the share"). [DesktopShares] asks it before every look of every
 * capture here, so it is only ever asked while this desktop has a share open.
 * Never throws; [LockState.UNKNOWN] when it cannot tell, and an unknown never
 * ends a share.
 */
fun interface SessionLock {
    /**
     * The state now. [fresh]: the answer must come from a question asked after
     * this call began. A capture's first look asks so: a reading taken before
     * the capture was armed is not about it (an Accept answered just after a
     * lock, or a press made just after an unlock).
     */
    suspend fun state(fresh: Boolean): LockState

    companion object {
        /** Never knows: every share behaves as it did before locks were noticed. */
        val NONE: SessionLock = SessionLock { LockState.UNKNOWN }
    }
}

/** One answer of a probe, and why it cannot tell when it cannot. */
data class LockReading(val state: LockState, val why: String = "")

/**
 * A blocking [probe] (a native call on Windows, process calls on Linux) made a
 * [SessionLock]:
 * - it runs on [io], never on the thread that asks: not the UI thread, not a
 *   capture's own;
 * - at most once per [gapMs] (measured from the start of one probe to the
 *   start of the next); inside the gap every question gets the last answer, and a
 *   [fresh] one waits out the gap and then asks;
 * - questions asked together make one probe;
 * - a probe that throws (a library that cannot load, a failed call) is UNKNOWN,
 *   never thrown;
 * - UNKNOWN is logged ONCE for the life of the watch, with the reason, never
 *   once per look.
 */
class LockWatch(
    private val probe: () -> LockReading,
    private val gapMs: Long,
    private val io: CoroutineContext = Dispatchers.IO,
    /** Monotonic ms. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = { println(it) },
) : SessionLock {
    private val mutex = Mutex()

    /** The newest probe's answer, and when it began ([clock]; null before the first). Read under [mutex]. */
    private var last = LockState.UNKNOWN
    private var askedAt: Long? = null

    private val told = AtomicBoolean(false)

    override suspend fun state(fresh: Boolean): LockState {
        val wanted = clock()
        return mutex.withLock {
            val t = askedAt
            if (t != null) {
                val age = clock() - t
                if (age < gapMs) {
                    // Inside the gap: share the last answer, unless it must be newer than this question.
                    if (!fresh || t >= wanted) return@withLock last
                    delay(gapMs - age)
                }
            }
            val began = clock()
            val now = read()
            askedAt = began
            last = now
            now
        }
    }

    private suspend fun read(): LockState {
        val r = try {
            withContext(io) { probe() }
        } catch (e: CancellationException) {
            // This question's own cancellation is rethrown; one the probe threw is a probe that failed.
            currentCoroutineContext().ensureActive()
            LockReading(LockState.UNKNOWN, "${e::class.simpleName}: ${e.message}")
        } catch (e: Throwable) {
            LockReading(LockState.UNKNOWN, "${e::class.simpleName}: ${e.message}")
        }
        if (r.state == LockState.UNKNOWN && told.compareAndSet(false, true)) {
            log("[huginn] screen share: cannot tell whether this computer is locked (${r.why}); locking it will not end a share")
        }
        return r.state
    }
}

/** The [SessionLock] of the computer this runs on. */
object SessionLocks {
    /** Linux asks through process calls: not more often than this. */
    const val LINUX_GAP_MS: Long = 2_000

    /**
     * Windows: WTSQuerySessionInformationW through JNA ([WtsLockProbe]), an
     * in-process call cheap enough to make before every look (no gap). Linux:
     * loginctl and the session bus ([LinuxLockProbe]), every [LINUX_GAP_MS] at
     * most. Anything else cannot tell. Nothing is loaded or run here: JNA is
     * touched at the first probe, and a probe runs only while a capture does.
     */
    fun forThisComputer(
        os: String = System.getProperty("os.name").orEmpty(),
        env: Map<String, String> = System.getenv(),
        log: (String) -> Unit = { println(it) },
    ): SessionLock = when {
        os.startsWith("Windows") -> LockWatch(probe = WtsLockProbe(), gapMs = 0, log = log)
        os.startsWith("Linux") -> LockWatch(probe = LinuxLockProbe(env = env), gapMs = LINUX_GAP_MS, log = log)
        else -> SessionLock.NONE
    }
}
