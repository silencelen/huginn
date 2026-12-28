package com.silencelen.huginn.widget

import android.content.Context
import android.os.SystemClock
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.silencelen.huginn.buddy.EXTRA_BUDDY_GARDEN
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.ui.BuddyStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The buddy is touched on the launcher. It is glad there, and whoever touched it stays where they are: while it is, one more
 * touch opens its garden.
 */

/** So long it is glad to be seen, and a tap goes to its garden. What draws a widget is there for five seconds after a tap at the least, and may be gone then. */
internal const val GLAD_MS = 4_600L

/** And so long that waits for what draws it to begin. */
internal const val DRAWN_MS = 8_000L

/** A launcher is given another picture no more often than this, and it goes through its answer so many times at the most. */
internal const val GLAD_STEP_MS = 280L
internal const val GLAD_TIMES = 2

/** What that tap does, from the most words for it to the fewest. */
internal val AGAIN = listOf("tap again for its garden", "again for its garden", "again: its garden")

internal object BuddyTouched {
    private val _last = MutableStateFlow<Long?>(null)

    /** When it was touched last, by a clock that only goes forward. Null: it is not glad about that any more. */
    val last: StateFlow<Long?> = _last.asStateFlow()

    /** A touch, and since when its answer is to be seen. */
    @Volatile private var seen: Pair<Long, Long>? = null

    /** Somebody touches it [now]. False: it is glad already, as whoever has seen that knows. */
    fun begins(now: Long): Boolean {
        val was = _last.value
        // What showed it can have ended before its answer was over.
        if (lasts(was, now)) return false
        return _last.compareAndSet(was, now).also { if (it) seen = null }
    }

    /** Whether it is glad about [touch] [now]. */
    fun lasts(touch: Long?, now: Long): Boolean = touch != null && (seen?.takeIf { it.first == touch }?.let { now - it.second in 0 until GLAD_MS } ?: (now - touch in 0 until DRAWN_MS))

    /** Its answer to [touch] is to be seen [now], for the first time or still: so much is left of it. */
    fun shows(touch: Long, now: Long): Long {
        val since = seen?.takeIf { it.first == touch }?.second ?: now.also { seen = touch to now }
        return since + GLAD_MS - now
    }

    /** Its answer to [touch] is over. False: that is known already, or there is a later one. */
    fun ends(touch: Long): Boolean = _last.compareAndSet(touch, null)

    /** Its answer to [touch]: every [step] of it for as long as a launcher takes, then it only stands there. Where nothing [moves] it has one look for all of that. */
    suspend fun isGlad(touch: Long, steps: List<BuddyStep>, moves: Boolean, all: Long = GLAD_MS, step: (Int?) -> Unit) {
        var left = all
        if (moves) repeat(GLAD_TIMES) {
            for ((n, one) in steps.withIndex()) {
                val ms = one.ms.coerceIn(GLAD_STEP_MS, 2 * GLAD_STEP_MS)
                if (left < ms) continue
                step(n)
                delay(ms)
                left -= ms
            }
        }
        if (moves) step(null)
        delay(left.coerceAtLeast(0))
        ends(touch)
    }
}

/** A tap on it, as long as it is not glad yet. */
class TouchBuddy : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val now = SystemClock.elapsedRealtime()
        if (!BuddyTouched.begins(now)) {
            // The second one was faster than the launcher's next picture. A phone that lets nobody open anything from here leaves it at that.
            runCatching { context.startActivity(open(context, EXTRA_BUDDY_GARDEN)) }
            return
        }
        BuddyWidget.update(context)
        // ⚠ NOT WAITED FOR. The phone brings an app one tap at a time: the next one, for its garden, would come once this one is over.
        after.launch {
            // Whatever drew it glad ends that. Where that was gone too soon it would stand there like this until the next look at the server.
            while (BuddyTouched.lasts(now, SystemClock.elapsedRealtime())) delay(LATE_MS)
            delay(LATE_MS)
            if (BuddyTouched.ends(now)) BuddyWidget.update(context)
        }
        after.launch {
            // It is glad here whatever becomes of this: away from its server nobody hears of it.
            val told = withTimeoutOrNull(TELLS_MS) {
                val settings = SettingsStore(context)
                val (base, token) = settings.baseUrl.first() to settings.token.first()
                try {
                    if (token.isBlank()) null else HuginnClient({ base }, { token }).buddyTouch("pet")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            // How it feels about that is on the widget once it is asked for.
            if (told != null) BuddyStillWorker.enqueue(context)
        }
    }

    private companion object {
        const val TELLS_MS = 6_000L

        /** So much later than what drew it this looks whether it is glad still. */
        const val LATE_MS = 400L
        val after = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    }
}
