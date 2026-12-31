package com.silencelen.huginn.notify

import android.content.Context
import com.silencelen.huginn.ui.PromptWords
import com.silencelen.huginn.ui.PromptGate
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.SessionProject
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.widget.FleetWidget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns one observation of huginn into Android notifications, if anything changed.
 *
 * The Android half of the watch cycle: what an observation MEANS lives in
 * [WatchCycle] in :core — shared with the desktop client, and testable without a
 * Context. What to do about it on this platform lives here, because posting and
 * cancelling notifications needs one.
 *
 * Used by the streaming watcher and the Doze-proof alarm alike. They are two ways
 * of *arriving* at an observation and there is no reason for them to disagree
 * about what it means — but when each had its own copy of this logic they did, and
 * a bug fixed in one stayed alive in the other. There is one place to be wrong now.
 *
 * The comparison baseline is PERSISTED rather than kept in memory, which is what
 * makes an alarm-only cycle useful: if the watcher was killed while the phone slept,
 * the alarm still sees "this session was not waiting last time I looked, and is
 * now". Held in memory, that transition happened to a process that no longer exists
 * and would be lost.
 */
object WatchNotifier {

    /**
     * How many freshly-waiting sessions still get their question fetched.
     *
     * Each fetch is a pane capture on the host; three at once is ordinary, a
     * dozen means something unusual is happening and the notifications matter
     * more than their buttons.
     */
    private const val PROMPT_FETCH_CAP = 3

    /**
     * Applies an observation, optionally fetching the pending question.
     *
     * [client] is what lets a notification found by the alarm or the stream carry the
     * same question — and the same answer buttons — as one delivered by push. Without
     * it the two paths would say different things about the same event depending purely
     * on which noticed first, which is the drift this shared cycle exists to prevent.
     * Optional, so a caller with no client still works and simply gets the plain text.
     */
    /**
     * ⚠ ONE OBSERVATION AT A TIME, PROCESS-WIDE.
     *
     * [apply] is an unguarded read-modify-write over three persisted baselines
     * (notified, stalled/laddered, running/runs) with up to three `client.screen()`
     * round trips in between — 35-42 ms on loopback, hundreds from a phone —
     * plus one session-list read for the project names, and
     * FIVE same-process callers reach it with no mutual exclusion: the watch
     * service, the heartbeat, the session worker, the widget worker and the push
     * reconcile. Two cycles observing the same transition both computed the same
     * non-empty `fresh` and both posted under the same per-session id, so whichever
     * landed second won — and when the later cycle's prompt fetch came back null
     * (a transient screen error, or a caller with no client) a question with its
     * answer buttons was replaced by the buttonless "Waiting for your answer". A
     * lost baseline update can also strand a "needs you" that can never be
     * cancelled, or cancel a valid one.
     *
     * A Mutex rather than a per-baseline edit because the baselines are read and
     * written either side of network calls; the whole cycle is the critical
     * section. Contention is rare and the alternative is a shade that lies.
     */
    private val gate = Mutex()

    /** Runs [block] under the observation gate. See [gate]. */
    internal suspend fun <T> guarded(block: suspend () -> T): T = gate.withLock { block() }

    suspend fun apply(
        context: Context,
        settings: SettingsStore,
        watch: Watch,
        client: HuginnClient? = null,
        /**
         * How long sessions that stop over their account wait for others to be told with them ([AccountStops]), on a phone
         * that no push reaches. For whoever looks again at every change; who looks now and then tells at once.
         */
        gatherMs: Long = 0,
        nowMs: Long = System.currentTimeMillis(),
        /** When the server was asked for [watch]: a push can have come since then for what is not in it. */
        askedMs: Long = nowMs,
    ): WatchCycle.Outcome = guarded { applyNow(context, settings, watch, client, gatherMs, nowMs, askedMs) }.also {
        // The buddy last, and once the gate is open again: nothing that waits for an answer waits for its picture.
        BuddySigns.of(context).follow(it.sessionsNeeding - answered(settings), hatched = watch.buddy != null, looks = watch.buddy?.sheet)
        BuddyCaller.tell(context, settings, watch.buddy, client)
    }

    /** Everybody who waits for their person, by what this phone has heard last: those that ask something, and those that stopped over their account. */
    fun waiting(settings: SettingsStore): Flow<Set<String>> =
        combine(settings.notifiedSessions, settings.accountStops) { asking, stops -> asking + stops.stopped }

    /** Those who were answered here. The server may say for a while that they wait. */
    private suspend fun answered(settings: SettingsStore): Set<String> = settings.askTurns.first()?.gone.orEmpty()

    /**
     * The buddy is hidden on this phone from now on, or is seen here again: whoever waits is told of in the other way at once, with what is
     * known of their question here, and without a sound.
     */
    suspend fun buddyShown(context: Context, settings: SettingsStore, on: Boolean) {
        settings.setBuddyShown(on)
        guarded {
            val asks = AskNotices.of(context)
            val needing = settings.notifiedSessions.first()
            if (!on) for ((name, ask) in asks.apart(needing)) SessionWatchWorker.post(
                context, ask.title, ask.text, name, ask.answers.map { SessionWatchWorker.Companion.AnswerOption(it.number, it.label, it.goesOn) }, ask.read?.print, dress = { it.setSilent(true) }, until = ask.waitsUntil,
            )
            else if (settings.buddyMet.first()) asks.look(needing, emptyMap(), System.currentTimeMillis(), waiting(settings).first())
        }
    }

    /**
     * Read is dismissed: what [session] asks is not told of any more once that is open, nor that it has stopped, where it is the only one in
     * the notice of that ([StopNotices]).
     */
    suspend fun stopRead(context: Context, settings: SettingsStore, session: String) {
        runCatching { AskNotices.of(context).over(session) }
        guarded {
            if (settings.accountStops.first().notice?.names == setOf(session)) {
                runCatching { PhoneNotices.takeDown(context, SessionWatchWorker.notificationIdFor(StopNotices.KEY)) }
            }
        }
    }

    private suspend fun applyNow(
        context: Context,
        settings: SettingsStore,
        watch: Watch,
        client: HuginnClient?,
        gatherMs: Long,
        nowMs: Long,
        askedMs: Long,
    ): WatchCycle.Outcome {
        // What there is of the buddy here is read from now on, beside all that comes before the first notice.
        val signs = BuddySigns.of(context)
        // The widget's snapshot, recorded on EVERY observation and before the
        // seeding shortcut below: the very first look carries no transitions
        // worth announcing, but it is exactly as good a picture of the fleet as
        // any later one, and a freshly placed widget should not wait for the
        // second observation to say something.
        recordFleet(context, settings, watch)
        // These wait for their person, and have a notice of their own.
        val stopped = AccountStops.of(watch)
        // Those that ask. Whoever began that after the server was asked is among them, or the buddy's sign would go by a number that was right before.
        val needing = WatchCycle.asking(watch) + (AskTurns.late(settings.askTurns.first(), askedMs, System.currentTimeMillis()) - stopped)
        val running = watch.chats.filterValues { it.running }.keys
        val runsNow = watch.chats.mapValues { it.value.finishedRuns }

        // Recorded on EVERY observation, before anything else, and deliberately
        // outside the seeding shortcut below: the heartbeat re-arms itself from this
        // number the moment its own tick returns, so a cycle that skipped it would
        // re-arm on a stale tally. Every path that reaches an observation — stream,
        // alarm, worker, push reconcile — comes through here, which is the point.
        // Only when the response actually carried it. A frame without the tally
        // (an older daemon, or any shape that omits it) must leave the stored
        // count alone rather than reset it to zero.
        // WITH THE EPOCH. The two counters are only comparable inside one of the
        // host's counter epochs; stored without it, a token rotation silently
        // reset the host's tally and left the phone's climbing past it.
        watch.pushesSent?.let { settings.notePushesSent(it, watch.pushEpoch) }

        // Nothing has ever been observed, so there is no transition to speak of —
        // only a list of things that were already true. Announcing those would mean
        // switching the feature on produces a burst of notifications about the past.
        val seeded = settings.watchSeeded.first()

        // Decided before the seeding shortcut returns, so the FIRST look records
        // what is already stalled and laddered instead of announcing it. Its
        // `next` baseline is written on both paths for the same reason.
        val headroom = HeadroomNotices.plan(
            previous = HeadroomNotices.Baseline(
                stalled = settings.stalledSessions.first(),
                laddered = settings.ladderedSessions.first(),
            ),
            watch = watch,
            seeded = seeded,
            // Withheld when it would describe the very screen the reader has
            // open, exactly as an attention notice is — and consumed rather than
            // deferred, since the baseline below advances either way.
            focused = HeadroomNotices.focusedSession(),
        )
        settings.setStalledSessions(headroom.next.stalled)
        settings.setLadderedSessions(headroom.next.laddered)

        // They are told together, by the server's push. Where pushes arrive this phone waits for that one, and tells of them
        // itself only when none has come.
        val pushArrives = Heartbeat.pushArrives(settings.lastPushAt.first(), nowMs)
        val waitMs = if (pushArrives) AccountStops.PUSH_MS else gatherMs
        val stopsBefore = settings.accountStops.first()
        val stops = AccountStops.plan(
            was = stopsBefore,
            stopped = stopped,
            nowMs = nowMs,
            waitMs = waitMs,
            // As below: what was so before the first look is no news, nor is what the reader has open.
            seen = if (seeded) stopped.filterTo(HashSet()) { Foreground.showsSession(it) } else stopped,
        )
        if (stops.next != stopsBefore) settings.setAccountStops(stops.next)
        // Nothing else may happen here until their wait is over.
        AccountStops.waitLeft(stops.next, nowMs, waitMs)?.let { Heartbeat.arm(context, it) }

        if (!seeded) {
            settings.setNotifiedSessions(needing)
            settings.setRunningChats(running)
            settings.setChatRuns(runsNow)
            settings.setWatchSeeded(true)
            return WatchCycle.Outcome(needing + stopped, running, notified = 0, seeded = true)
        }

        var posted = 0

        // Headroom first: a session that stopped being stalled must have its
        // "hit the limit" taken down before anything else claims that slot.
        for (w in headroom.withdraw) {
            runCatching { PhoneNotices.takeDown(context, SessionWatchWorker.notificationIdFor(w.key)) }
        }
        for (n in headroom.notices) {
            val a = HeadroomNotices.postArgs(n)
            SessionWatchWorker.post(
                context,
                a.title,
                a.text,
                a.session,
                replyChat = a.replyChat,
                fingerprint = a.fingerprint,
                actions = a.actions,
                key = a.key,
                isResult = a.isResult,
            )
            posted++
        }

        val previouslyNeeding = settings.notifiedSessions.first()
        fun takeDown(key: String) {
            runCatching { PhoneNotices.takeDown(context, SessionWatchWorker.notificationIdFor(key)) }
        }

        // Questions that stopped waiting since the last look — answered in tmux,
        // from another device, or the session died. Their notifications come down,
        // here as well as on the push, because this is the path that runs when the
        // resolution push could not be delivered (app dead at the time) — the alarm
        // rediscovers the truth and the shade catches up.
        for (name in previouslyNeeding - needing) takeDown(name)

        // With a buddy that is seen here one notice is for all who ask ([AskNotices]). Without one each of them has its own: those too
        // that were in that one until now, and they are no news.
        val together = watch.buddy != null && settings.buddyShown.first()
        val apart = if (together) emptyMap() else AskNotices.of(context).apart(needing)
        val new = needing - previouslyNeeding
        val fresh = if (together) emptySet() else new + apart.keys
        // The buddy with its sign goes in with each notice that something waits, that of the stopped ones too, if that is here
        // already. What is not is put in once they are up (BuddySigns.follow).
        // Whoever was answered here is not counted.
        val dress = if (fresh.isEmpty() && stops.tell.isEmpty()) null
        else (needing - answered(settings)).let { needing -> signs.dressing((needing + stopped).size, hatched = watch.buddy != null) }

        if (stops.withdraw != null) takeDown(StopNotices.KEY)
        if (stops.tell.isNotEmpty()) {
            val a = StopNotices.postArgs(stops.tell, stops.tell.singleOrNull()?.let { projectsOf(client)[it] })
            SessionWatchWorker.post(context, a.title, a.text, a.session, key = a.key, openSessions = a.openSessions, dress = dress)
            posted++
        }

        // Which of them are PROJECT sessions. The digest is name → state and
        // nothing else; the daemon joins the project onto the session ROWS, so
        // a cycle about to post reads them once (never when nothing is fresh).
        // Without a client, or on a failed read, the notice still goes out,
        // under the session's own name.
        val projects = if ((new + fresh).any { !Foreground.showsSession(it) }) projectsOf(client) else emptyMap()
        // As below: what the reader has open is no news.
        if (together) AskNotices.of(context).look(needing, new.filterNot(Foreground::showsSession).associateWith { WatchCycle.needsYouTitle(it, projects[it]) }, askedMs, needing + stopped)
        // ONE NOTIFICATION PER SESSION, never an aggregate, where no buddy tells
        // of one after the other.
        //
        // The aggregate ("3 sessions need you") was posted under the FIRST
        // session's notification id, so when that one was answered the
        // resolution above cancelled the id — and the notice about the other two
        // vanished with it. They then went unannounced entirely, because their
        // transition had already been consumed from the baseline.
        //
        // Per-session also removes the reason the aggregate carried no buttons:
        // there is no longer any guessing about which question to show, so every
        // waiting session can be answered from the lock screen instead of only
        // the lucky one. Android groups them in the shade by itself.
        for (name in fresh) {
            // Withheld when this is the screen the reader has open — its prompt
            // is already rendered in front of them, buttons and all. The baseline
            // update below still runs either way, so the suppressed alert is
            // consumed rather than deferred: navigating away later must not make
            // an already-seen question suddenly buzz.
            if (Foreground.showsSession(name)) continue

            // Bounded: a burst of waiting sessions should not become a burst of
            // pane captures. Past the cap the notification still arrives, just
            // without its buttons.
            val screen = if (client != null && fresh.size <= PROMPT_FETCH_CAP) runCatching { client.screen(name, body = true) }.getOrNull() else null
            val prompt = screen?.prompt
            // ⚠ WHAT IT IS ABOUT AND THE ANSWERS TOGETHER: a Yes stood under a bare "Do you want to proceed?".
            val ask = AskTurns.alone(name, screen, apart[name]?.says)

            SessionWatchWorker.post(
                context,
                // A project member is named by its project and role, the way the
                // daemon's own push names it; the tap still opens the member.
                WatchCycle.needsYouTitle(name, projects[name]),
                ask.text,
                name,
                answerButtonsFor(prompt).takeIf { ask.answers.isNotEmpty() }.orEmpty(),
                prompt?.fingerprint,
                dress = { dress?.invoke(it); if (name in apart) it.setSilent(true) },
                until = prompt?.waitsUntil ?: apart[name]?.waitsUntil,
            )
            posted++
        }
        if (needing != previouslyNeeding) settings.setNotifiedSessions(needing)

        val previouslyRunning = settings.runningChats.first()
        val runsBefore = settings.chatRuns.first()

        // ⚠ CHATS ONLY. No observation ever posts a SESSION "finished": that is
        // the daemon's push alone (`session_finished`, gated on how long the run
        // worked and on an attached terminal, neither of which the digest can
        // see), and a project session gets none at all — its project's one
        // `project_idle` stands for the whole cluster (owner decision,
        // 2026-11-06). A session finish added here would put one "finished" per
        // member back on the shade, every time one paused.
        val finished = WatchCycle.finishedSince(runsBefore, runsNow, previouslyRunning, running)

        // A chat whose run finished is waiting on nobody: a start_session "needs
        // you" for it comes down here too, for the finish no push delivered
        // (ChatAttention). Before the post below, and whether or not it posts.
        for (id in finished) {
            runCatching { PhoneNotices.takeDown(context, SessionWatchWorker.notificationIdFor(ChatAttention.keyFor(id))) }
        }

        // Same rule for a chat whose finish the reader is already watching stream in.
        val watchingChat = finished.size == 1 && Foreground.showsChat(finished.first())
        if (finished.isNotEmpty() && !watchingChat) {
            // A chat that finished and was then deleted is no longer in the snapshot,
            // so a missing title is ordinary rather than a fault.
            val only = finished.singleOrNull()
            val chat = only?.let { watch.chats[it] }
            SessionWatchWorker.post(
                context,
                // Titled by the chat and bodied by its answer, matching what the push
                // path sends for the same event — the two must not describe the same
                // finish differently depending on which noticed it first.
                chat?.title?.take(60) ?: if (only != null) "Chat finished" else "${finished.size} chats finished",
                chat?.snippet ?: "huginn has answered",
                null,
                // Only when there is exactly one: a reply box has to know where the
                // reply goes, and with several finished at once there is no answer
                // to that which is not a guess.
                replyChat = only,
            )
            posted++
        }
        if (running != previouslyRunning) settings.setRunningChats(running)
        // Assigned wholesale rather than merged, so a deleted chat drops out instead
        // of accumulating forever.
        if (runsNow != runsBefore) settings.setChatRuns(runsNow)

        return WatchCycle.Outcome(needing + stopped, running, notified = posted, seeded = false)
    }

    /**
     * Persists the widget's view of this observation and redraws the widget.
     *
     * Inside [apply] so every path an observation arrives by feeds the widget
     * for free; public and separate so a widget-initiated refresh with
     * notifications switched OFF can still record what it saw without running
     * the announcing half — the widget staying current must never override a
     * silence the owner chose.
     */
    suspend fun recordFleet(context: Context, settings: SettingsStore, watch: Watch) {
        settings.setFleetSnapshot(Fleet.encode(Fleet.snapshot(watch, System.currentTimeMillis())))
        FleetWidget.update(context)
    }
}

/**
 * Session name → the project it belongs to, from one `GET /v1/sessions` read.
 *
 * The watch digest names each session and its state and nothing else, so a
 * cycle that has to say WHICH project a waiting member belongs to reads the
 * rows, where the daemon joins it (`project`, null outside every live project).
 * Empty without a client and on any failure: the notice is still posted, under
 * the session's own name.
 */
internal suspend fun projectsOf(client: HuginnClient?): Map<String, SessionProject> {
    if (client == null) return emptyMap()
    val rows = runCatching { client.sessions() }.getOrNull() ?: return emptyMap()
    return rows.mapNotNull { s -> s.project?.let { s.name to it } }.toMap()
}

/**
 * The answer buttons a "needs you" notification may carry for [prompt].
 *
 * ⚠ NONE FOR A MULTI-SELECT QUESTION. A button is one tap and a checkbox dialog
 * wants a SET of answers: the host refuses a single option there with 409 ("this
 * question takes several answers"), so every one of these buttons ended as "Not
 * answered". Without buttons the notification still carries the question and a
 * tap opens the session, where the dialog is answered whole. The desktop's toasts
 * and the host's own push have always left them off; this was the one path that
 * read the prompt for itself and did not.
 *
 * Nor for several questions in one, read off the pane: a tap would answer the next one as well. And none is a row of
 * Claude Code's own ("Type something."). What of the others is on a button, [AnswerButtons] says.
 */
internal fun answerButtonsFor(prompt: PanePrompt?): List<SessionWatchWorker.Companion.AnswerOption> =
    if (prompt == null || prompt.multiSelect || PromptGate.paneOnlyMultiQuestion(prompt)) emptyList()
    else PromptWords.goingOn(prompt).let { on -> prompt.options.filter { !it.extra }.map { SessionWatchWorker.Companion.AnswerOption(it.number, it.label, it.number in on) } }
