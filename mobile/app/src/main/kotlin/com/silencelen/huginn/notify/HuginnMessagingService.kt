package com.silencelen.huginn.notify

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import androidx.core.app.NotificationCompat
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Push arriving from huginn by way of Google.
 *
 * This is the fast path that actually reaches a sleeping phone. The alarm in
 * [Heartbeat] gets there within ten minutes and survives anything; a high-priority
 * FCM message gets there in seconds. Both remain, because they fail differently — FCM
 * needs Play Services, a network, and an app that has not been force-stopped, none of
 * which the alarm cares about.
 *
 * Messages are DATA-ONLY, which is what makes [onMessageReceived] run even while the
 * app is backgrounded. Had the host sent a `notification` block instead, the system
 * would draw it without consulting this app at all — and the app would have no idea it
 * had already told you, so the next alarm would announce the same thing again.
 */
class HuginnMessagingService : FirebaseMessagingService() {

    /**
     * A new or rotated registration token. Firebase reissues these after a reinstall,
     * a restore, or at its own discretion, and a token the host does not know about
     * delivers nothing — so this is the one callback that must not be dropped.
     */
    override fun onNewToken(token: String) {
        // runBlocking, deliberately: the process may have been started solely to
        // deliver this callback, and returning first would let it be torn down with the
        // registration half-done. Bounded so it cannot hang the service.
        runBlocking {
            withTimeoutOrNull(20_000) { register(applicationContext, token) }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val title = data["title"].orEmpty().ifBlank { "huginn" }
        val text = data["text"].orEmpty()
        val subject = data["subject"]?.takeIf { it.isNotBlank() }
        val kind = data["kind"].orEmpty()

        // The question's options, when it has any, become the notification's buttons —
        // so a permission prompt can be answered from the lock screen rather than by
        // unlocking, finding the app and finding the session.
        val answers = parseAnswers(data["options"])

        // Withheld when it would describe the very screen the reader has open — the
        // answer is already streaming into the UI in front of them, and a buzz that
        // carries nothing teaches that buzzes carry nothing. Everything AFTER the
        // post still runs: the arrival is recorded, the session claimed, the state
        // reconciled, so the suppressed notification cannot come back later through
        // the alarm rediscovering the same transition.
        // A resolution is not a notification — it is an instruction to take one
        // down. The question was answered in tmux or from another device, and the
        // "needs you" still in the shade now invites a tap whose fingerprint the
        // host will refuse. Everything below the post still runs: the arrival is
        // counted (the host counted the send, and an uncounted arrival would read
        // as a dropped push and tighten the heartbeat), and the reconcile advances
        // the shared baseline.
        if (kind == "session_resolved" && subject != null) {
            runCatching { PhoneNotices.takeDown(applicationContext, SessionWatchWorker.notificationIdFor(subject)) }
            // In the one notice for all of them the next one comes. Nothing in there waits for the network.
            runCatching { runBlocking { AskNotices.of(applicationContext).over(subject) } }
        }
        // What there is of the buddy here is read from now on, beside all that comes before the notice.
        if (kind == "session_attention" || kind == StopNotices.KIND) BuddySigns.of(applicationContext)

        // Headroom, which the daemon pushes for the two kinds a reader may want
        // to act on — a ladder move and the one-shot offer to undo a native one.
        // The other two (`headroom_limit`, `headroom_resumed`) ride the watch
        // digest instead and are decided in WatchNotifier; both are handled here
        // as well so that a daemon which later pushes them renders the same
        // notice rather than an unknown-kind fallback. See HeadroomNotices.
        val headroom = if (HeadroomNotices.isHeadroomKind(kind)) {
            // The RAW title, not the "huginn" fallback above: a headroom notice
            // has its own sentence to fall back to, and it names the session.
            //
            // `options` is a plain array of LABELS here, not the numbered answer
            // rows `parseAnswers` reads — a headroom button selects nothing on a
            // pane, so it has no number and needs no fingerprint. `payload`
            // carries the session and the rungs.
            HeadroomNotices.fromPush(
                kind = kind,
                title = data["title"].orEmpty(),
                text = text,
                subject = subject,
                payload = data["payload"],
                options = data["options"],
            )
        } else null
        // ⚠ COLLECTED, NOT POSTED YET. Everything this push would draw is built
        // here — synchronously, off the payload, with no network — and posted a
        // few lines down, AFTER the claim and under the same hold of the
        // observation gate. See [PushAnnounce] for the race that ordering closes.
        val posts = mutableListOf<suspend () -> Unit>()
        // The sessions that wait now, and what a notice of one has of the buddy: both known with the claim.
        var waiting: Set<String> = emptySet()
        var dress: ((NotificationCompat.Builder) -> Unit)? = null

        if (headroom != null) {
            // The focused-target rule, same as everywhere else: a limit notice
            // about the session on screen says nothing the screen does not. The
            // ladder kinds are NOT suppressed — they carry buttons, and a button
            // withheld is a choice the reader never gets offered.
            val hidden = headroom.kind == HeadroomNotices.Kind.LIMIT &&
                Foreground.showsSession(subject)
            if (!hidden) {
                val a = HeadroomNotices.postArgs(headroom)
                posts += { SessionWatchWorker.post(
                    applicationContext,
                    a.title,
                    a.text,
                    a.session,
                    replyChat = a.replyChat,
                    fingerprint = a.fingerprint,
                    actions = a.actions,
                    key = a.key,
                    isResult = a.isResult,
                ) }
            }
        }

        // A lead has proposed a cluster. Its two bounded buttons are built here
        // and NOT from the wire's `options` — see [ProjectNotices] for why a
        // payload may not name a button that spawns twelve sessions.
        val proposal = ProjectNotices.fromPush(
            kind = kind,
            title = data["title"].orEmpty(),
            text = text,
            subject = subject,
            payload = data["payload"],
        )
        if (proposal != null) {
            val a = ProjectNotices.postArgs(proposal)
            posts += { SessionWatchWorker.post(
                applicationContext,
                a.title,
                a.text,
                a.session,
                answers = a.answers,
                fingerprint = a.fingerprint,
                replyChat = a.replyChat,
                isResult = a.isResult,
                key = a.key,
                project = a.project,
                projectActions = a.projectActions,
            ) }
        }
        // ...and the project page, if it has that project open, re-reads it now:
        // a roster change that only reached the shade was the 2026-11-03 bug.
        ProjectPushes.projectOf(kind, subject, data["payload"])?.let { ProjectPushes.announce(it) }

        // A chat's Claude is waiting on a start_session approval: "needs you",
        // a tap opens THAT chat, no reply box and no buttons — the card in the
        // chat is where the prompt is shown. Nothing while that chat is on
        // screen. See [ChatAttention].
        val chatAsk = ChatAttention.fromPush(kind, data["title"].orEmpty(), text, subject)
        if (chatAsk != null && ChatAttention.shows(chatAsk)) {
            val a = ChatAttention.postArgs(chatAsk)
            posts += { SessionWatchWorker.post(
                applicationContext,
                a.title,
                a.text,
                a.session,
                answers = a.answers,
                fingerprint = a.fingerprint,
                replyChat = a.replyChat,
                isResult = a.isResult,
                key = a.key,
                openChat = a.openChat,
            ) }
        }
        // A chat that finished is waiting on nobody: its "needs you" comes down,
        // whether or not the finish itself is posted below.
        ChatAttention.withdraws(kind, subject)?.let { slot ->
            runCatching { PhoneNotices.takeDown(applicationContext, SessionWatchWorker.notificationIdFor(slot)) }
        }

        // A project went quiet: ONE notice for the whole project, where a
        // `session_finished` per member used to land each time one paused
        // (owner decision, 2026-11-06). Finished, no buttons, and a tap opens
        // THAT project's page. Nothing while that page is on screen. Unrouted,
        // it fell into the generic slot under Needs you with nowhere to go.
        // See [ProjectIdle].
        // A session asks to see the screen: "<session> asks to see your screen",
        // in huginn's own words with the reason as a labelled line; a tap opens
        // the app on the card. It NEVER accepts: no button, nothing captured.
        // See [com.silencelen.huginn.share.ShareRequestNotice].
        val shareAsk = com.silencelen.huginn.share.ShareRequestNotice.fromPush(kind, subject, data["payload"])
        if (shareAsk != null) posts += { com.silencelen.huginn.share.ShareRequestNotice.post(applicationContext, shareAsk) }

        // Sessions stopped over their account: ONE notice for all of them. See [StopNotices].
        val stopped = StopNotices.fromPush(kind, data["title"].orEmpty(), text, subject)
        // Withheld, like a question, from whoever has the only one of them open.
        val stopOnScreen = Foreground.showsSession(stopped?.session)
        if (stopped != null && !stopOnScreen) {
            posts += { SessionWatchWorker.post(
                applicationContext, stopped.title, stopped.text, stopped.session, key = stopped.key, openSessions = stopped.openSessions, dress = dress,
            ) }
        }

        val idle = ProjectIdle.fromPush(kind, data["title"].orEmpty(), text, subject, data["payload"])
        if (idle != null && ProjectIdle.shows(idle)) {
            val a = ProjectIdle.postArgs(idle)
            posts += { SessionWatchWorker.post(
                applicationContext,
                a.title,
                a.text,
                a.session,
                answers = a.answers,
                fingerprint = a.fingerprint,
                replyChat = a.replyChat,
                isResult = a.isResult,
                key = a.key,
                project = a.project,
                projectActions = a.projectActions,
            ) }
        }

        val redundant = proposal != null || headroom != null || chatAsk != null || idle != null || shareAsk != null || stopped != null ||
            kind == "session_resolved" || kind == "share_request" || when (kind) {
            "chat_finished" -> Foreground.showsChat(subject)
            "session_attention", "session_finished" -> Foreground.showsSession(subject)
            else -> false
        }

        // Built from the payload and without touching the network: the phone may
        // have been woken from Doze with a few seconds of grace, and an alert
        // that depends on a round trip to arrive is an alert that sometimes does
        // not. It is posted below, behind the claim and nothing else — the gate
        // is bounded at [PushAnnounce.GATE_WAIT_MS] for exactly that reason.
        // A question goes into the one notice for all who ask, where there is a buddy ([AskNotices]).
        val until = data["waitsUntil"]?.toLongOrNull()?.takeIf { kind == "session_attention" }
        if (!redundant) posts += { if (kind != "session_attention" || subject == null || !asksTogether(subject, title, text, data["fingerprint"], until)) SessionWatchWorker.post(
            applicationContext,
            title,
            text,
            // Carried for BOTH session kinds, so tapping either opens that session.
            // It does not imply buttons: those come from `answers`, which the host
            // only ever attaches to a question. A finished session therefore gets
            // the deep link and no actions, which is exactly right — there is
            // nothing to answer.
            if (kind == "session_attention" || kind == "session_finished") subject else null,
            answers,
            data["fingerprint"],
            // A finished chat can be continued from the shade. Sessions cannot: a
            // tmux pane takes keystrokes, not messages, and free text typed at one
            // lands wherever the cursor happens to be — and the owner's rule is that
            // a notification may only offer choices huginn itself put on the screen.
            replyChat = if (kind == "chat_finished") subject else null,
            isResult = kind == "session_finished",
            // The storage notice opens Settings → Server storage, filed under its
            // own slot so it replaces itself rather than stacking.
            key = if (com.silencelen.huginn.ui.CleanupRules.opensServerStorage(kind)) "storage" else null,
            openStorage = com.silencelen.huginn.ui.CleanupRules.opensServerStorage(kind),
            dress = dress,
            until = until,
        ) }

        // Then bring the app's own record up to date, so the ten-minute alarm does not
        // later rediscover this same transition and repeat it. Best effort by design —
        // if it fails the worst case is one duplicate, which is much better than a
        // missed alert.
        CoroutineScope(Dispatchers.IO).launch {
            // ⚠⚠ CLAIM FIRST, POST SECOND, BOTH UNDER ONE HOLD OF THE OBSERVATION
            // GATE. This used to post synchronously above and claim down here in
            // a separate coroutine, and in the gap any of the five same-process
            // callers of WatchNotifier.apply could see the identical transition as
            // fresh — the `notified` baseline still did not name it — and post its
            // own notification under the same per-session id. Whichever landed
            // second won, and a cycle whose prompt fetch comes back empty posts
            // the generic "Waiting for your answer": the question and its answer
            // buttons, silently replaced. The daemon reported the session
            // unclaimed for the width of the gap. See [PushAnnounce].
            PushAnnounce.announce(
                claim = {
                    // Consumes the attention transition, so nothing downstream
                    // re-announces what the push has already said.
                    if (kind == "session_attention" && subject != null) {
                        runCatching {
                            val settings = SettingsStore(applicationContext)
                            settings.setNotifiedSessions(settings.notifiedSessions.first() + subject)
                            waiting = WatchNotifier.waiting(settings).first()
                            dress = BuddySigns.of(applicationContext).dressing(waiting.size)
                        }
                    }
                    // Of several it names nobody to a program: whoever the next look finds stopped has been told of.
                    if (stopped != null) {
                        runCatching {
                            val settings = SettingsStore(applicationContext)
                            val before = settings.accountStops.first()
                            val after = AccountStops.heardOfStops(before, stopped.session, System.currentTimeMillis())
                            // Nothing was posted then, and what is up is about others.
                            settings.setAccountStops(if (stopOnScreen) after.copy(notice = before.notice) else after)
                            stopped.session?.let {
                                // It asks nothing any more, and what it asked before it stopped can no longer be answered.
                                settings.setNotifiedSessions(settings.notifiedSessions.first() - it)
                                waiting = WatchNotifier.waiting(settings).first()
                                PhoneNotices.takeDown(applicationContext, SessionWatchWorker.notificationIdFor(it))
                                AskNotices.of(applicationContext).over(it)
                            }
                            // How many several of them are nobody knows before the next look: the sign goes in with that (BuddySigns.follow).
                            dress = BuddySigns.of(applicationContext).dressing(WatchNotifier.waiting(settings).unanswered(settings).first().size)
                        }
                    }
                    // The same claim for a ladder move, and for the same reason: the
                    // reconcile below sees `laddered` gain this name and would post
                    // the identical notice a second time. Left deliberately blank as
                    // to WHICH family — any value ends the edge, and the digest
                    // writes the real one on the next pass.
                    val laddered = headroom?.takeIf { it.kind == HeadroomNotices.Kind.DOWNGRADED }?.session
                    if (laddered != null) {
                        runCatching {
                            val settings = SettingsStore(applicationContext)
                            val known = settings.ladderedSessions.first()
                            if (!known.containsKey(laddered)) {
                                settings.setLadderedSessions(known + (laddered to HeadroomNotices.PUSHED))
                            }
                        }
                    }
                },
                post = { posts.forEach { it() } },
            )
            // By now the one who asks this counts, if its last question was answered here.
            if (waiting.isNotEmpty()) BuddySigns.of(applicationContext).follow(SettingsStore(applicationContext).let { WatchNotifier.waiting(it).unanswered(it).first() })

            // Proof that push works — and the moment to act on it. Recording the
            // arrival is not enough on its own: the pending alarm was armed with
            // whatever cadence was true when it was set, so without re-arming here
            // a healthy setup still wakes the device on the tight schedule until
            // the next beat happens to notice. Feeding the watchdog on every push
            // means a phone receiving pushes may never wake for the alarm at all.
            //
            // ⚠ AFTER THE ANNOUNCEMENT, not before: these are DataStore reads and
            // writes, and nothing about the heartbeat's cadence is worth a
            // millisecond of a notification's Doze grace.
            runCatching {
                val settings = SettingsStore(applicationContext)
                val now = System.currentTimeMillis()
                settings.notePushArrived(now)
                if (settings.notifyEnabled.first()) {
                    // Read back AFTER recording the arrival, so this push counts
                    // toward the tally that decides the cadence.
                    Heartbeat.arm(applicationContext, Heartbeat.nextIn(settings, now))
                }
            }
            withTimeoutOrNull(15_000) { reconcile(applicationContext) }
            AskNotices.of(applicationContext).settled()
        }
    }

    /** Whatever goes wrong in there, the question is told. But for one that has waited too long for its turn: [PushAnnounce] tells it once more, and with a notice of its own beside that it would be heard twice. */
    private suspend fun asksTogether(session: String, title: String, text: String, print: String?, until: Long?): Boolean = try {
        AskNotices.of(applicationContext).pushed(session, title, text, print.orEmpty(), until)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    companion object {

        /**
         * Hands the current token to huginn. Safe to call on every app start: the host
         * only persists a token that actually changed.
         */
        suspend fun register(context: Context, token: String): Boolean {
            val settings = SettingsStore(context)
            val bearer = settings.token.first()
            if (bearer.isBlank()) return false        // not configured yet; a later start will
            val base = settings.baseUrl.first()
            val installId = settings.clientId()
            val client = HuginnClient({ base }, { bearer })
            return runCatching {
                client.registerPush(installId, token, android.os.Build.MODEL)
                settings.notePushToken(token, System.currentTimeMillis())
                true
            }.getOrDefault(false)
        }

        /**
         * Asks Firebase for the current token and registers it.
         *
         * Called at app start as well as from [onNewToken], because a token issued while
         * the app had no server configured — or while huginn was unreachable — would
         * otherwise never be handed over, and push would appear to be set up while
         * nothing could actually be delivered.
         */
        fun syncToken(context: Context) {
            runCatching {
                FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                    val token = usableToken(task.isSuccessful) { task.result } ?: return@addOnCompleteListener
                    CoroutineScope(Dispatchers.IO).launch { register(context, token) }
                }
            }
        }

        /**
         * The token from a finished `getToken()` task, or null.
         *
         * ⚠ THE CRASH THIS EXISTS FOR (3.9.0 on a foldable, 2026-10-02): the callback
         * read `task.result` BEFORE asking `isSuccessful`, and `getResult()` on a
         * failed task THROWS. Play services answers `SERVICE_NOT_AVAILABLE` for a
         * minute or so after an app update, so the first launches after installing
         * 3.9.0 died on the main thread, seven times in sixteen seconds. The
         * `runCatching` around `addOnCompleteListener` never covered it — the
         * callback runs later, on the main looper, outside it. A failed token is
         * not a reason to stop the app: the next start or [onNewToken] asks again.
         */
        internal fun usableToken(successful: Boolean, result: () -> String?): String? {
            if (!successful) return null
            return runCatching(result).getOrNull()?.takeIf { it.isNotBlank() }
        }

        /**
         * Re-registers the push token when the host does not have the current one.
         *
         * The heartbeat's job, and a real gap it was documented as covering: onNewToken
         * registers ONCE with no retry, and [register] records the token only after the
         * host accepts it — so a rotation while the tailnet was down (a nightly event,
         * not an exceptional one) left this phone registered under a token FCM would no
         * longer deliver to. Nothing noticed, because the app looked configured. The
         * only repair was opening the app by hand, which is exactly what push exists to
         * make unnecessary.
         *
         * Silent when nothing has changed: the comparison is against what was last
         * ACCEPTED, so an ordinary beat costs one local Firebase lookup and no request.
         */
        suspend fun ensureTokenRegistered(context: Context): Boolean {
            val current = currentToken() ?: return false
            val known = runCatching { SettingsStore(context).pushToken.first() }.getOrDefault("")
            if (current == known) return false
            return register(context, current)
        }

        /** The device's current FCM token, or null if Firebase cannot say. */
        private suspend fun currentToken(): String? = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(10_000) {
                kotlinx.coroutines.suspendCancellableCoroutine { cont ->
                    FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                        val t = if (task.isSuccessful) task.result else null
                        if (cont.isActive) cont.resume(t?.takeIf { it.isNotBlank() }) { }
                    }
                }
            }
        }.getOrNull()

        /**
         * The options list, which travels as a JSON string because an FCM data payload
         * is string-to-string. A malformed or absent value yields no buttons rather
         * than dropping the alert: being told a session needs you without buttons is
         * far better than not being told.
         */
        private fun parseAnswers(raw: String?): List<SessionWatchWorker.Companion.AnswerOption> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                Json { ignoreUnknownKeys = true }
                    .decodeFromString<List<WireOption>>(raw)
                    .filter { it.number >= 1 && it.label.isNotBlank() }
                    .map { SessionWatchWorker.Companion.AnswerOption(it.number, it.label) }
            }.getOrDefault(emptyList())
        }

        @Serializable
        private data class WireOption(val number: Int = 0, val label: String = "")

        /** Re-reads huginn's state so the shared baseline consumes this transition. */
        private suspend fun reconcile(context: Context) {
            val settings = SettingsStore(context)
            val bearer = settings.token.first()
            if (bearer.isBlank()) return
            val base = settings.baseUrl.first()
            val installId = settings.clientId()
            val canNotify = SessionWatchWorker.canNotify(context)
            val client = HuginnClient({ base }, { bearer }, { installId }, { canNotify })
            runCatching {
                val asked = System.currentTimeMillis()
                val watch = client.watch(knownHash = null, waitMs = 0)
                settings.noteContact(System.currentTimeMillis())
                WatchNotifier.apply(context, settings, watch, askedMs = asked)
            }
        }
    }
}
