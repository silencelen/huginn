package com.silencelen.huginn.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.WaitWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Answers a session's question straight from the notification.
 *
 * The point of the whole feature: a permission prompt reaches the lock screen in
 * seconds and can be answered there, instead of unlocking, finding the app, finding
 * the session and tapping the same option.
 *
 * Every answer carries the FINGERPRINT of the question it was offered for, and the
 * host refuses it if the pane has moved on. That check has to happen on the host, in
 * the same request, because this receiver cannot hold the pane still: between reading
 * it and sending a digit, the session may have been answered in tmux or moved to a
 * different question — and a stray digit in a Claude Code pane is not a harmless
 * keystroke, it could accept a prompt that was never seen.
 *
 * A tap therefore has exactly three outcomes, and all three say something. Silence
 * would be the worst of them: an action button that sometimes does nothing is worse
 * than no button.
 *
 * ⚠ AND NO FINGERPRINT, NO ANSWER. A blank one used to be sent as none at all,
 * which is the one request the host cannot check: the digit lands on whatever
 * dialog is on the pane by then. Buttons are only drawn with a fingerprint, so a
 * blank one means a notification from before that rule; it is refused here and
 * the owner is sent to the session to answer there ([decide]).
 */
class AnswerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Whether it was aimed at what is shown goes by when it was pressed, and not by when its turn comes in here.
        val at = SystemClock.elapsedRealtime()
        val nth = intent.getLongExtra(EXTRA_NTH, 0)
        if (nth > 0) {
            val app = context.applicationContext
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch { try { runCatching { together(app, intent, nth, at) } } finally { pending.finish() } }
            return
        }
        val session = intent.getStringExtra(EXTRA_SESSION) ?: return
        val option = intent.getIntExtra(EXTRA_OPTION, 0)
        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT).orEmpty()
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        val step = decide(option, fingerprint)
        if (step == Step.IGNORE) return

        val app = context.applicationContext

        // Taken down at once rather than when the request comes back. The tap has been
        // registered and leaving the buttons on screen invites a second, and a double
        // answer is two keystrokes into a pane that expected one.
        if (notificationId != 0) {
            runCatching { PhoneNotices.takeDown(app, notificationId) }
        }

        if (step == Step.OPEN_SESSION) {
            // A receiver cannot open an activity from a notification button, so the
            // way to the session is a notification whose tap opens it.
            SessionWatchWorker.post(
                app,
                "Not answered: $session",
                "This button did not say which question it was for. Open the session to answer there.",
                session,
            )
            return
        }

        val pending = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try { sends(app, session, option, label, fingerprint, until = until(intent)) } finally { pending.finish() }
        }
    }

    /**
     * A press on the one notice for all who ask, or that was swiped away ([AskNotices]). That one stays, with the next question on it. A press
     * that was meant for what stood there before does nothing.
     */
    private suspend fun together(app: Context, intent: Intent, nth: Long, at: Long) {
        val asks = AskNotices.of(app)
        when (intent.action) {
            ACTION_LATER -> asks.later(nth, at)
            ACTION_SEEN -> asks.swiped(nth, at)
            else -> {
                val session = intent.getStringExtra(EXTRA_SESSION) ?: return
                val option = intent.getIntExtra(EXTRA_OPTION, 0)
                val fingerprint = intent.getStringExtra(EXTRA_FINGERPRINT).orEmpty()
                if (decide(option, fingerprint) != Step.SEND || !asks.answers(nth, at)) return
                asks.answered(nth, through = sends(app, session, option, intent.getStringExtra(EXTRA_LABEL).orEmpty(), fingerprint, next = true, until = until(intent)))
            }
        }
        asks.settled()
    }

    /** @return whether the answer got through. If not, that has been said. */
    private suspend fun sends(app: Context, session: String, option: Int, label: String, fingerprint: String, next: Boolean = false, until: Long?): Boolean = try {
        withTimeoutOrNull(20_000) { answer(app, session, option, label, fingerprint, next, until) } ?: run {
            SessionWatchWorker.post(app, "Could not answer $session",
                "huginn did not answer in time, so it is not known whether your answer arrived. The question says so itself.", session)
            false
        }
    } catch (e: Exception) {
        SessionWatchWorker.post(app, "Could not answer $session",
            e.message ?: "Something went wrong sending the answer.", session)
        false
    }

    private fun until(intent: Intent): Long? = intent.getLongExtra(EXTRA_UNTIL, 0).takeIf { it > 0 }

    /** @param next the next question comes right after this one: that it got through is said without a sound, and goes by itself. */
    private suspend fun answer(
        app: Context,
        session: String,
        option: Int,
        label: String,
        fingerprint: String,
        next: Boolean,
        until: Long?,
    ): Boolean {
        val settings = SettingsStore(app)
        val bearer = settings.token.first()
        if (bearer.isBlank()) return false
        val base = settings.baseUrl.first()
        val client = HuginnClient({ base }, { bearer })

        val result = runCatching {
            client.answerPrompt(session, option, fingerprint)
        }
        result.onSuccess { r ->
            if (r.ok) {
                // Brief and self-cancelling: confirmation that the keystroke landed,
                // not a new thing to deal with.
                SessionWatchWorker.post(
                    app,
                    "Answered $session",
                    "${r.option}) ${r.label ?: label}",
                    session,
                    dress = if (next) { { it.setSilent(true).setTimeoutAfter(BRIEF_MS) } } else null,
                )
            } else {
                // The client now decodes the host's 409 into a result (so the UI can
                // steer on `reason`); an ok=false here is that refusal — the tap was
                // correct when it was offered and the world changed underneath it.
                SessionWatchWorker.post(
                    app,
                    "Not answered: $session",
                    WaitWords.late(until, ServerClock.app.nowMs(), localTimeFormat(until ?: 0), r) ?: r.error ?: "The question moved on",
                    session,
                )
            }
        }.onFailure { e ->
            val why = when {
                e is HuginnClient.HuginnException && e.code == 409 ->
                    // Expected, and worth saying plainly: the tap was correct when it
                    // was offered and the world changed underneath it.
                    e.message
                else -> e.message ?: "Could not send the answer"
            }
            SessionWatchWorker.post(app, "Not answered: $session", why, session)
        }
        return result.getOrNull()?.ok == true
    }

    /** What one tap does, decided before anything is sent. */
    enum class Step {
        /** Not an answer at all (no option): nothing happens. */
        IGNORE,

        /** No fingerprint to bind it to a question: nothing is sent; the session is offered instead. */
        OPEN_SESSION,

        /** Sent, with the fingerprint, for the host to check against the pane. */
        SEND,
    }

    companion object {
        /**
         * The whole decision, pure so it can be tested off a device. A blank
         * [fingerprint] is never sent as "none": that would ask the host to press
         * [option] on whatever is on the pane now.
         */
        fun decide(option: Int, fingerprint: String?): Step = when {
            option < 1 -> Step.IGNORE
            fingerprint.isNullOrBlank() -> Step.OPEN_SESSION
            else -> Step.SEND
        }

        const val ACTION = "com.silencelen.huginn.ANSWER"

        /** Of the one notice for all who ask: its question is put off, and it was swiped away. */
        const val ACTION_LATER = "com.silencelen.huginn.LATER"
        const val ACTION_SEEN = "com.silencelen.huginn.SEEN"

        /** Until when the question waits, by the server's clock, where that is known: an answer that is refused after that came too late. */
        const val EXTRA_UNTIL = "until"

        /** Which question was shown there ([Ask.nth]), and with [ACTION_SEEN] the last one that was in it. */
        const val EXTRA_NTH = "nth"
        private const val BRIEF_MS = 10_000L
        const val EXTRA_SESSION = "session"
        const val EXTRA_OPTION = "option"
        const val EXTRA_LABEL = "label"
        const val EXTRA_FINGERPRINT = "fingerprint"
        const val EXTRA_NOTIFICATION_ID = "notificationId"
    }
}
