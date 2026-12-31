package com.silencelen.huginn.notify

import androidx.compose.ui.graphics.toArgb
import com.silencelen.huginn.ui.theme.HuginnDarkColorScheme
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.silencelen.huginn.MainActivity
import com.silencelen.huginn.R
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.ui.PromptWords
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * The opportunistic check: whenever the system happens to give the app a moment,
 * look and see.
 *
 * Kept, but demoted, and it is worth recording why it cannot be the main mechanism.
 * WorkManager work is DEFERRED BY DOZE — a periodic job does not run while the
 * device is idle, it waits for a maintenance window or for the screen to come on.
 * So this delivers promptly all day and then nothing at all overnight, which is
 * exactly the symptom that prompted the rewrite. [Heartbeat] is the path that fires
 * while the phone sleeps; this one still earns its place by costing nothing and by
 * covering the case where the alarm has been dropped (an app update cancels pending
 * alarms) but WorkManager's own persistence has not.
 *
 * Also home to [post] and [canNotify], which everything else notifies through.
 */
class SessionWatchWorker(
    private val context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = SettingsStore(context)
        val token = settings.token.first()
        if (token.isBlank()) return Result.success()
        if (!settings.notifyEnabled.first()) return Result.success()
        val base = settings.baseUrl.first()
        val id = settings.clientId()
        val canNotify = canNotify(context)

        val client = HuginnClient({ base }, { token }, { id }, { canNotify })
        val asked = System.currentTimeMillis()
        val watch = try {
            client.watch(knownHash = null, waitMs = 0)
        } catch (e: Exception) {
            // Off the tailnet, asleep, daemon restarting: all ordinary. Retrying
            // would just burn battery for a notification that is not urgent.
            settings.noteWatchError(e.message ?: "unreachable", System.currentTimeMillis())
            return Result.success()
        }
        settings.noteContact(System.currentTimeMillis())

        // The same cycle the stream and the alarm run. Sharing it is what makes three
        // overlapping mechanisms safe: the comparison baseline is persisted, so
        // whichever of them notices a transition first consumes it, and the others
        // find nothing left to announce.
        WatchNotifier.apply(context, settings, watch, client, askedMs = asked)
        AskNotices.of(context).settled()
        return Result.success()
    }

    companion object {
        const val CHANNEL = "sessions_attention"

        /**
         * A separate channel for chat results, because they are a different kind of
         * interruption and were sharing the sessions one. A session waiting on you
         * is blocking — work has stopped until you answer — whereas a chat that
         * finished is news you asked for. Sharing a channel meant silencing the
         * chatty one silenced the blocking one too, and Android gives that choice to
         * the person holding the phone only if the app bothers to split them.
         *
         * A new id rather than reworking the old channel, necessarily: Android
         * ignores importance changes to a channel that already exists, since the
         * user's own setting owns it from creation onward.
         */
        const val CHANNEL_CHATS = "chat_results"
        const val EXTRA_SESSION = "session"
        const val EXTRA_CHAT = "chat"

        /**
         * The project a notification is about, carried so a tap lands on its
         * dashboard.
         *
         * A THIRD extra rather than a reuse of [EXTRA_SESSION]: a project id is a
         * uuid and a session is a tmux name, and the read-is-dismissed effect in
         * MainActivity cancels by session name — handing it a uuid would cancel
         * nothing and open a session that does not exist.
         */
        const val EXTRA_PROJECT = "project"

        /** The server-storage notice: a tap opens Settings → Server storage. A flag, it carries no id. */
        const val EXTRA_STORAGE = "storage"

        /** A notice about several sessions ([StopNotices]): a tap opens the list of them. A flag, like [EXTRA_STORAGE]. */
        const val EXTRA_SESSIONS = "sessions"

        /**
         * Project proposals: a lead has sized the work and wants a yes. Their own
         * channel (brand PR 5) rather than riding "Finished", because a proposal is
         * neither news you asked for nor a session blocked on you, and the reader
         * should be able to silence one kind without the other.
         */
        const val CHANNEL_PROPOSALS = "proposals"

        /**
         * The notification accent: primary moss (`#7CB98E`, BRAND.md section 4,
         * "the notification accent is primary"). Read from the scheme so the token
         * has one home; the small icon stays the white tile glyph.
         */
        val ACCENT: Int get() = HuginnDarkColorScheme.primary.toArgb()

        /**
         * Which channel a notification rides, by NATURE. A proposal (it carries
         * the bounded Spawn/Discard buttons) is its own kind; a chat result and a
         * finished session are news; everything else is a session waiting on you.
         */
        fun channelFor(replyChat: String?, isResult: Boolean, proposal: Boolean): String = when {
            proposal -> CHANNEL_PROPOSALS
            replyChat != null || isResult -> CHANNEL_CHATS
            else -> CHANNEL
        }

        /**
         * Every channel, created together so any can be posted to at any time.
         * The display names are the brand's state words (BRAND.md section 8);
         * re-creating an existing channel updates its name and description, and
         * leaves the user's own importance setting alone.
         */
        fun ensureChannels(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Needs you", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A session needs you: Claude asks something, or cannot go on"
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_CHATS, "Finished", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A chat, or a long-running session, has finished on huginn"
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PROPOSALS, "Proposals", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A project lead has proposed the sessions to create"
                }
            )
        }
        private const val NOTIFY_ID = 4711
        private const val WORK = "session-watch"

        /** 15 minutes is WorkManager's floor for periodic work. */
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<SessionWatchWorker>(15, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
        }

        /** True when the system will actually deliver what we post. */
        fun canNotify(context: Context): Boolean {
            val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        /** One answer to a session's question. [goesOn]: its label is only the beginning of it ([Ask.Answer]). */
        data class AnswerOption(val number: Int, val label: String, val goesOn: Boolean = false)

        /**
         * The two participants in a chat thread.
         *
         * Keys are stable strings rather than defaults, because MessagingStyle uses
         * them to decide which messages are yours: a Person without a key compares
         * by name, so a rebuilt notification can fail to recognise its own history
         * and render your last reply as though huginn had said it.
         */
        fun you(context: Context): androidx.core.app.Person =
            androidx.core.app.Person.Builder().setKey("owner").setName("You").build()

        fun huginn(): androidx.core.app.Person =
            androidx.core.app.Person.Builder().setKey(ChatThread.HUGINN).setName("huginn").setBot(true).build()

        /**
         * The chat's thread as it currently stands on the shade, or a new one.
         *
         * Shared by both writers, and it has to be. When only the reply path
         * appended, a conversation survived exactly until huginn answered: the next
         * chat_finished push built a FRESH single-message thread and the exchange
         * above it vanished. Measured on-device — the reply reached the chat, the
         * chat answered, and the notification came back showing one message with no
         * trace of what had been asked.
         *
         * Read from the live notification rather than a store of our own, because
         * the shade already IS the store: it holds exactly what the reader can see
         * and forgets it the moment they swipe it away. A parallel history could
         * resurrect messages that had been deliberately cleared.
         */
        fun threadFor(context: Context, id: Int, title: String): NotificationCompat.MessagingStyle {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = runCatching {
                nm.activeNotifications.firstOrNull { it.id == id }?.notification
            }.getOrNull()
            val recovered = existing?.let {
                runCatching {
                    NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it)
                }.getOrNull()
            }
            return recovered ?: NotificationCompat.MessagingStyle(you(context))
                .setConversationTitle(title)
                // Shown even with one participant; otherwise Android hides the title
                // as redundant.
                .setGroupConversation(true)
        }

        /** When the notification that is up under [id] was posted; null where none is. */
        private fun postedAt(context: Context, id: Int): Long? = runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.activeNotifications.firstOrNull { it.id == id }?.postTime
        }.getOrNull()

        /** Android shows at most three buttons. What of a question's answers is on them, [AnswerButtons] says. */
        private const val MAX_ACTIONS = 3

        /**
         * A stable slot per session, so two sessions waiting at once do not overwrite
         * each other's question — which, with a single shared id, meant the first was
         * silently replaced and its answer buttons vanished.
         *
         * Nudged off the two fixed ids rather than assumed distinct from them: a
         * collision with the ongoing foreground notification would replace the thing
         * Android requires the watch service to keep showing.
         */
        fun notificationIdFor(session: String?): Int {
            if (session == null) return NOTIFY_ID
            val id = session.hashCode()
            return if (id == NOTIFY_ID || id == 4712) id + 7 else id
        }

        /**
         * Posts a notification, creating the channel first. Shared by the poller
         * and by the test button in Settings, so what you verify is the same path
         * that fires for real.
         */
        /**
         * @param replyChat when set, the notification carries an inline reply box
         *        whose text is posted to that chat — so answering a finished chat
         *        costs a swipe-down and a sentence rather than unlocking, finding
         *        the app, finding the chat and scrolling to the bottom of it.
         *        While the app lock is on it carries "Open Huginn to reply"
         *        instead (see [chatReplyAction]).
         * @param actions bounded headroom buttons (Undo · OK, Back to Fable ·
         *        Stay). Unlike [answers] these carry no fingerprint, because
         *        there is no pane question they could answer stale — they reach
         *        one named session's model. Also unlike the reply box, they carry
         *        no free text, so they carry no authentication requirement either.
         * @param key the notification's SLOT, when it is not the session's own.
         *        A headroom ladder notice files under `ladder:<name>` so it
         *        cannot replace a "needs you" that is still waiting.
         * @param openSessions the tap opens the list of sessions: a notice about several of them ([StopNotices]).
         * @param openChat a chat the tap opens WITHOUT a reply box — a chat
         *        waiting on you ([ChatAttention]). [replyChat] opens one too,
         *        but brings the box and the "Finished" channel with it.
         * @param dress what goes in before its buttons: into a notice that a
         *        session waits, the buddy with its sign ([BuddySigns.dressing]).
         */
        fun post(
            context: Context,
            title: String,
            text: String,
            session: String?,
            answers: List<AnswerOption> = emptyList(),
            fingerprint: String? = null,
            replyChat: String? = null,
            isResult: Boolean = false,
            actions: List<HeadroomNotices.Action> = emptyList(),
            key: String? = null,
            project: String? = null,
            projectActions: List<ProjectNotices.Action> = emptyList(),
            openSessions: Boolean = false,
            openChat: String? = null,
            openStorage: Boolean = false,
            dress: ((NotificationCompat.Builder) -> Unit)? = null,
            /** Until when its question waits, by the server's clock. */
            until: Long? = null,
        ) {
            if (!canNotify(context)) return
            // By NATURE, not by type. A session waiting on you is blocking — work has
            // stopped until you answer — while a chat result and a finished session
            // are both news you asked for. Splitting them that way is what lets the
            // chatty kind be silenced without silencing the kind that blocks.
            val channel = channelFor(replyChat, isResult, proposal = projectActions.isNotEmpty())
            ensureChannels(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (session != null) putExtra(EXTRA_SESSION, session)
                (replyChat ?: openChat)?.let { putExtra(EXTRA_CHAT, it) }
                if (project != null) putExtra(EXTRA_PROJECT, project)
                if (openStorage) putExtra(EXTRA_STORAGE, true)
                if (openSessions) putExtra(EXTRA_SESSIONS, true)
            }
            val pending = PendingIntent.getActivity(
                context,
                // Distinct per target, for the same reason the answer buttons are:
                // one shared request code plus FLAG_UPDATE_CURRENT means the newest
                // notification's extras are handed to every earlier one, so tapping
                // an older alert opens whatever arrived last.
                (key ?: session ?: replyChat ?: openChat ?: project)?.hashCode() ?: 0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notificationId = notificationIdFor(key ?: session ?: replyChat?.let { "chat:$it" } ?: project)
            // Sessions that stop later join the notice that is up, and it does not ring again for them.
            val joins = key == StopNotices.KEY && StopNotices.joins(postedAt(context, notificationId), System.currentTimeMillis())
            val builder = NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_huginn)
                .setColor(ACCENT)
                .setContentTitle(title)
                // Closed, it has one row for all of a question. What a chat or a session has said is prose, and goes on in that.
                .setContentText(if (replyChat == null && !isResult) PromptWords.oneRow(text) else text)
                .setAutoCancel(true)
                .setOnlyAlertOnce(joins)
                .setContentIntent(pending)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            if (session != null) WaitNotice.counts(builder, until)

            if (replyChat != null) {
                // A chat really is a conversation, so it is rendered as one. This is
                // not decoration: MessagingStyle is what makes a reply APPEND to the
                // thread instead of overwriting the body, so the shade keeps showing
                // what huginn answered next to what you sent back. Android also files
                // these under its Conversations section and lets them be bubbled or
                // prioritised individually, none of which BigTextStyle can offer.
                // APPENDED to whatever is already on the shade, not a fresh thread.
                // Building a new one here is what silently discarded the exchange
                // every time huginn answered a reply.
                val thread = threadFor(context, notificationId, title)
                // ⚠ BUT NOT TWICE. The same finish arrives by push and again by the
                // next observation, and appended both times it showed the answer
                // twice and could buzz again. Left as it is instead, the way a
                // second post of any other notice only replaces the first.
                // See [ChatThread].
                val last = thread.messages.lastOrNull()
                val lastSender = last?.person?.let { it.key ?: it.name?.toString() }
                if (ChatThread.repeatsLast(lastSender, last?.text, text)) return
                builder.setStyle(thread.addMessage(text, System.currentTimeMillis(), huginn()))
                // Deliberately NO setShortcutId. Android's Conversations section
                // wants one, but only alongside a published long-lived dynamic
                // shortcut — and naming a shortcut that does not exist gets the
                // notification demoted rather than promoted. The thread rendering
                // and the reply history, which are the point, need no shortcut.
            } else {
                // The question is often longer than one line, and truncating it to
                // "Do you want to create the fi…" defeats the purpose of sending it.
                builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
            }

            // No fingerprint, no buttons — the desktop's rule, now shared.
            //
            // The fingerprint identifies the question these buttons were drawn for,
            // and the host refuses an answer that no longer matches it. Offering a
            // button without one used to mean the tap went through UNCHECKED (the
            // host treated a missing fingerprint as permission to skip the guard),
            // so it could answer whatever question had replaced it on the pane.
            // The host requires one now, which turns the same situation into a
            // button that visibly fails — and "an action button that sometimes does
            // nothing is worse than no button", as AnswerReceiver's header puts it.
            //
            // Either way the honest thing is to leave them off. The notification
            // still arrives, still carries the question, and still opens the
            // session on tap. WindowsToastNotifier has said the same since it was
            // written: "with none, there are no buttons at all rather than buttons
            // that answer whatever is on the pane."
            dress?.invoke(builder)
            // Nor is there one where not all of the question can be read over it, or where the words do not say what it is about, as those of an
            // older server. The buddy's face takes its part of that room.
            val room = if (session == null || fingerprint.isNullOrEmpty() || answers.isEmpty() || PromptWords.isBare(text)) null
                else NoticeRoom(context, face = builder.wears()).takeIf { it.holds(title, text) }
            val under = mutableListOf<Pair<String, PendingIntent>>()
            if (session != null && room != null) {
                for (a in AnswerButtons.of(answers.map { Ask.Answer(it.number, it.label, it.goesOn) }, room.row, room::wide)) {
                    // The way there, as the tap on the notice is: it goes once the session is open.
                    if (a == AskTurns.MORE) { under += a.label to pending; continue }
                    val answerIntent = Intent(context, AnswerReceiver::class.java).apply {
                        action = AnswerReceiver.ACTION
                        putExtra(AnswerReceiver.EXTRA_SESSION, session)
                        putExtra(AnswerReceiver.EXTRA_OPTION, a.number)
                        putExtra(AnswerReceiver.EXTRA_LABEL, answers.first { it.number == a.number }.label)
                        putExtra(AnswerReceiver.EXTRA_FINGERPRINT, fingerprint.orEmpty())
                        until?.let { putExtra(AnswerReceiver.EXTRA_UNTIL, it) }
                        putExtra(AnswerReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    }
                    // Numbered as the pane numbers them, so what you tap on the lock
                    // screen matches what you would have picked looking at the session.
                    under += a.label to PendingIntent.getBroadcast(
                        context,
                        // A DISTINCT request code per option. Sharing one would make
                        // FLAG_UPDATE_CURRENT hand every button the same intent, so
                        // all three would answer whichever was built last — a bug
                        // that looks like the wrong option being chosen at random.
                        requestCodeFor(session, a.number),
                        answerIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                }
            }
            // What pops up shows its words in one row, beside the buttons: where that is not all of them the answers come once it is back on the shade.
            val later = under.isNotEmpty() && popsUp(context) && room?.isOneRow(PromptWords.oneRow(text)) != true
            val made = if (later) builder.made() else 0L
            if (!later) for ((says, goes) in under) builder.addAction(0, says, goes)
            // Headroom's bounded buttons. No fingerprint gate in front of them,
            // and that is not an oversight: the fingerprint identifies a pane
            // QUESTION, and these answer none — "put this session back on the
            // model huginn moved it off" is true whatever the pane went on to do.
            // They are still bounded choices with fixed labels, which is the bar
            // the owner's rule actually sets, so they need no authentication.
            for (a in actions.take(MAX_ACTIONS)) {
                val undoIntent = Intent(context, UndoReceiver::class.java).apply {
                    action = UndoReceiver.ACTION
                    putExtra(UndoReceiver.EXTRA_SESSION, a.session)
                    putExtra(UndoReceiver.EXTRA_VERB, a.verb)
                    putExtra(UndoReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                }
                builder.addAction(
                    0,
                    a.label.take(28),
                    PendingIntent.getBroadcast(
                        context,
                        UndoReceiver.requestCodeFor(a.session, a.verb),
                        undoIntent,
                        // IMMUTABLE, unlike the reply box: nothing is written
                        // into this intent after it is built, because nothing
                        // about it is typed.
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }

            // A proposal's two bounded buttons. No fingerprint in front of them
            // for the headroom reason — they answer no pane question — and no
            // authentication either, because neither carries a keystroke or a
            // word of free text. What is NOT here is Edit: see [ProjectNotices].
            for (a in projectActions.take(MAX_ACTIONS)) {
                val projectIntent = Intent(context, ProjectActionReceiver::class.java).apply {
                    action = ProjectActionReceiver.ACTION
                    putExtra(ProjectActionReceiver.EXTRA_PROJECT, a.projectId)
                    putExtra(ProjectActionReceiver.EXTRA_VERB, a.verb)
                    putExtra(ProjectActionReceiver.EXTRA_MANIFEST_REV, a.manifestRev)
                    putExtra(ProjectActionReceiver.EXTRA_TOKEN, a.token)
                    putExtra(ProjectActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                }
                builder.addAction(
                    0,
                    a.label.take(28),
                    PendingIntent.getBroadcast(
                        context,
                        ProjectActionReceiver.requestCodeFor(a.projectId, a.verb),
                        projectIntent,
                        // IMMUTABLE: nothing is written into this intent after it
                        // is built, because nothing about it is typed.
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }

            // A reply box for CHATS ONLY, and deliberately never for a session.
            //
            // A session's notification offers the options huginn itself put on the
            // screen, and nothing else. That bound is what lets the answer buttons
            // work on a locked phone with no authentication: whoever taps one can
            // only choose among answers the session was already waiting for, so the
            // worst case is a wrong choice among expected ones. Free text into a
            // pane is a different power entirely — it is arbitrary instruction to
            // Claude Code on the host — and offering that from a lock screen would
            // demand a login in front of it. Owner's rule, 2026-07-28.
            //
            // A session that is asking something the buttons cannot express is
            // answered by opening the app, which is one tap away on the same
            // notification.
            //
            // ⚠ AND NOT WHILE THE APP LOCK IS ON. The box's own gate asks for the
            // DEVICE to be unlocked, never Huginn, so on a phone handed over
            // unlocked it was free text to Claude past the app lock. With the
            // lock on the notification offers "Open Huginn to reply" instead,
            // which opens to the lock and then to this chat; ReplyReceiver
            // refuses to send for a box posted before the lock was turned on.
            if (replyChat != null && chatReplyAction(AppLock.enabledNow(context)) == ChatReplyAction.OPEN_TO_REPLY) {
                builder.addAction(0, ReplyReceiver.OPEN_TO_REPLY, pending)
            } else if (replyChat != null) {
                val remote = RemoteInput.Builder(ReplyReceiver.KEY_REPLY)
                    .setLabel("Reply to huginn")
                    .build()
                val replyIntent = Intent(context, ReplyReceiver::class.java).apply {
                    action = ReplyReceiver.ACTION
                    putExtra(ReplyReceiver.EXTRA_CHAT, replyChat)
                    putExtra(ReplyReceiver.EXTRA_NOTIFICATION_ID, notificationId)
                    putExtra(ReplyReceiver.EXTRA_TITLE, title)
                }
                builder.addAction(
                    NotificationCompat.Action.Builder(0, "Reply", PendingIntent.getBroadcast(
                        context,
                        // Offset from the answer buttons' codes, which are
                        // session.hashCode()*31 + option: a bare hashCode could
                        // collide with one of those and hand the reply box an
                        // answer intent.
                        replyChat.hashCode() * 31 + 99,
                        replyIntent,
                        // MUTABLE, and it has to be: RemoteInput delivers what was
                        // typed by writing it into this very intent, which an
                        // immutable one forbids — the reply arrives empty.
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    ))
                        .addRemoteInput(remote)
                        // Free text is arbitrary instruction to Claude on the host, so
                        // the device must be unlocked before it is sent — the same bar
                        // the owner set for sessions, met here rather than by dropping
                        // the feature. The ANSWER buttons deliberately carry no such
                        // requirement: a choice among offered options is bounded, which
                        // is exactly why it needs no login. (The DEVICE unlock only;
                        // the app lock is the branch above and ReplyReceiver's gate.)
                        .setAuthenticationRequired(true)
                        .build()
                )
            }
            PhoneNotices.put(context, notificationId, builder.build())
            if (later) Handler(Looper.getMainLooper()).postDelayed({ PhoneNotices.answers(context.applicationContext, notificationId, made, under) }, AskTurns.POPS_MS)
        }

        /** Whether a question's notice pops up over whatever is on the screen: only where its person has told the phone so. */
        internal fun popsUp(context: Context): Boolean =
            (context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance ?: 0) >= NotificationManager.IMPORTANCE_HIGH

        private fun requestCodeFor(session: String, option: Int): Int =
            session.hashCode() * 31 + option
    }
}
