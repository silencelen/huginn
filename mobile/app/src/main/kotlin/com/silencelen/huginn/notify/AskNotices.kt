package com.silencelen.huginn.notify

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import androidx.core.app.NotificationCompat
import com.silencelen.huginn.MainActivity
import com.silencelen.huginn.R
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

/** But for those who were answered here, though the server may say for a while that they wait. */
internal fun Flow<Set<String>>.unanswered(settings: SettingsStore): Flow<Set<String>> = combine(settings.askTurns) { waiting, turns -> waiting - turns?.gone.orEmpty() }

/**
 * The one notice for all who ask something and wait for their person: Android's half of [AskTurns], where everything is decided. It is there
 * where the server has a buddy and that is seen on this phone, by what the last look has said ([SettingsStore.askTurns]). Else each of them has
 * a notice of its own, and nothing in here does anything.
 *
 * ⚠ NOBODY WAITS FOR THE NETWORK IN HERE. What a question is about is read once the question is up, from the phone's own server and from
 * nowhere else, and goes in then without a sound.
 *
 * ⚠ ONE AFTER THE OTHER: WRITTEN DOWN FIRST, PUT UP SECOND ([change]). Whoever finds the app dead goes on from what is written down.
 */
internal class AskNotices(private val app: Context, private val scope: CoroutineScope) {
    private val settings = SettingsStore(app)
    private val shade = app.getSystemService(NotificationManager::class.java)
    private val turn = Mutex()

    /** Whether this process has looked what there is from before it. */
    private var begun = false

    /** A look at the screen of a session, for what its question [nth] is about. */
    private class Reading(val nth: Long, val since: Long, val job: Job)
    @Volatile private var reading: Reading? = null
    private var again: Job? = null

    /** A look at the screens of those that were answered here ([AskTurns.next]), and when the last of these began. */
    @Volatile private var next: Job? = null
    @Volatile private var nextAt = 0L

    /** What was put up at the first of these moments the system has taken at the second one. */
    private var taken: Pair<Long, Long>? = null
    @Volatile private var putAt = 0L

    /**
     * A look at the server has found all these [needing], and with these titles who of them is new. A notice that one of them has for itself goes.
     * What is up by all that is written down, and is not there though nobody has swiped it away, is put up again.
     *
     * @param asked when that was asked for
     * @param waiting all who wait for their person, by the server
     */
    suspend fun look(needing: Set<String>, new: Map<String, String>, asked: Long, waiting: Set<String>) {
        val had = if (settings.askTurns.first() == null) alone(needing - new.keys) else emptyList()
        val state = change(waiting, begins = true) { AskTurns.look(if (stands(it)) it else AskTurns.lost(it), needing, new, now(), had, asked) }
        for (session in new.keys + had.map { it.session }) PhoneNotices.takeDown(app, SessionWatchWorker.notificationIdFor(session))
        if (state?.done?.isNotEmpty() == true && next?.isActive != true && tick() - nextAt !in 0 until NEXT_AGAIN_MS) asksNext(0)
    }

    /** The server's push that [session] asks something. @return false: it needs a notice of its own */
    suspend fun pushed(session: String, title: String, text: String, print: String, until: Long? = null): Boolean {
        if (!settings.buddyShown.first()) return false
        change { AskTurns.pushed(it, session, title, text, print, now(), until) } ?: return false
        PhoneNotices.takeDown(app, SessionWatchWorker.notificationIdFor(session))
        return true
    }

    suspend fun over(session: String) { change { AskTurns.over(it, session) } }

    /** Somebody has pressed an answer to the question [nth], [at] that moment. @return whether that was meant for it: if not, nothing is sent */
    suspend fun answers(nth: Long, at: Long): Boolean = press(nth, at) { AskTurns.sent(it, nth) }

    /** What became of that. Its session may ask the next thing at once, and the buddy's sign has another number by now. */
    suspend fun answered(nth: Long, through: Boolean) {
        change { AskTurns.answered(it, nth, through) }
        if (through) asksNext(NEXT_MS)
        BuddySigns.of(app).follow(WatchNotifier.waiting(settings).unanswered(settings).first())
    }

    /** The alarm brings it back, for the app may be asleep by then. */
    suspend fun later(nth: Long, at: Long) {
        if (press(nth, at) { AskTurns.later(it, nth, now()) }) Heartbeat.arm(app, Heartbeat.nextIn(settings, now()))
    }

    suspend fun swiped(upTo: Long, at: Long) { change { AskTurns.swiped(it, upTo, now() - (tick() - at), at) } }

    /** Whoever was put off and has their turn by now is told of, whether anybody could ask the server or not. @return whether there are more of them */
    suspend fun due(): Boolean = change { AskTurns.Change(it) }?.let { AskTurns.waitLeft(it, now()) } != null

    /** The buddy is gone, and the one notice with it. @return all of [needing] that were still to be told of there */
    suspend fun apart(needing: Set<String>): Map<String, Ask> = withContext(NonCancellable) {
        turn.withLock {
            val was = settings.askTurns.first()
            // Nobody knows who was in it, so all of them were.
            if (was == null && stamp() == null) return@withLock emptyMap()
            again?.cancel(); next?.cancel()
            PhoneNotices.takeDown(app, PLACE)
            settings.setAskTurns(null)
            was?.asks?.filter { !it.seen && it.session in needing }?.associateBy { it.session }
                ?: needing.associateWith { Ask(it, 0, WatchCycle.needsYouTitle(it, null), "", now()) }
        }
    }

    /** Back once the question that is up has been read, or cannot be, and what comes after an answer. For whoever was started by the system, which ends the app after that. */
    suspend fun settled() { withTimeoutOrNull(SETTLES_MS) { next?.join(); reading?.job?.join() } }

    /** A press on what is not there any more shows that this is what the system has up: it is told once more. Where nothing is written down it stays for the next look. */
    private suspend fun press(nth: Long, at: Long, what: (AskTurns.State) -> AskTurns.Change): Boolean {
        var takes = false
        val then = change { was ->
            takes = AskTurns.takes(was, nth, at)
            if (takes) what(was) else AskTurns.Change(if (was.up?.nth == nth) was else AskTurns.lost(was))
        }
        if (!takes && then != null && then.up == null) PhoneNotices.takeDown(app, PLACE)
        return takes
    }

    /**
     * Something has happened, and what is up is put right.
     *
     * @param begins there is a buddy now. Else nothing happens where there was none
     * @param heals what was put up last was not there a moment later. That is looked for once, as nobody can put up what the phone does not take
     * @return what there is then. Null: no buddy is seen here
     */
    private suspend fun change(waiting: Set<String>? = null, begins: Boolean = false, heals: Boolean = false, what: (AskTurns.State) -> AskTurns.Change): AskTurns.State? = withContext(NonCancellable) {
        turn.withLock {
            val was = settings.askTurns.first()
            // It counts on from a moment that was never before, so that no button from an earlier time is for a question of this one.
            val kept = was ?: if (begins) AskTurns.State(count = now()) else return@withLock null
            val first = !begun
            begun = true
            val (state, news) = what(if (first) AskTurns.started(kept, stamp()) else taken?.let { (at, tick) -> AskTurns.taken(kept, at, tick) } ?: kept)
            // One moment for all of it: what comes within the next one is waited for, and not taken for what was here already.
            val now = now()
            val at = tick()
            val plan = AskTurns.plan(state, now, at, news, ::offers)
            if (plan.next != was) settings.setAskTurns(plan.next)
            if (plan.nothing && (first || kept.up != null)) PhoneNotices.takeDown(app, PLACE)
            plan.notice?.let { put(it, ((waiting ?: WatchNotifier.waiting(settings).first()) - plan.next.gone).size); if (plan.next.up?.at == at) taken = at to tick() }
            reads(AskTurns.unread(plan.next, now))
            looksAgain(plan.next, put = plan.notice != null && !heals, now, at)
            plan.next
        }
    }

    /** @param waiting so many wait for their person, by the buddy's sign */
    private suspend fun put(one: AskTurns.Notice, waiting: Int) {
        if (!SessionWatchWorker.canNotify(app)) return
        SessionWatchWorker.ensureChannels(app)
        val ask = one.ask
        val opens = Intent(app, MainActivity::class.java).setIdentifier("ask ${ask.session}").putExtra(SessionWatchWorker.EXTRA_SESSION, ask.session)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(app, 0, opens, FLAGS)
        val notice = NotificationCompat.Builder(app, SessionWatchWorker.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_huginn)
            .setColor(SessionWatchWorker.ACCENT)
            .setContentTitle(ask.title)
            .setContentText(ask.row)
            .setStyle(NotificationCompat.BigTextStyle().bigText(ask.text))
            .setSubText(AskTurns.more(one.more))
            .setWhen(ask.since)
            // Closed, it has one row for who asks, how many more wait and since when, and the first of these is cut for the last.
            .setShowWhen(one.more == 0)
            // It goes once the session is open, and not with the tap: that may end at the app's lock.
            .setContentIntent(open)
            .setDeleteIntent(tells(AnswerReceiver.ACTION_SEEN, one.upTo))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            // Two ways to be silent: the first one is for what is up already, and the second one, by which only the head of its group is heard, for what is not.
            .setOnlyAlertOnce(!one.heard)
            .setGroup(KEY)
            .setGroupAlertBehavior(if (one.heard) NotificationCompat.GROUP_ALERT_ALL else NotificationCompat.GROUP_ALERT_SUMMARY)
            .addExtras(Bundle().apply { putString(STAMP, one.stamp) })
        WaitNotice.counts(notice, ask.waitsUntil, alone = one.more == 0)
        for (a in one.offers) notice.addAction(0, a.label, when (a) {
            AskTurns.LATER -> tells(AnswerReceiver.ACTION_LATER, ask.nth)
            AskTurns.MORE -> open
            else -> tells(AnswerReceiver.ACTION, ask.nth, "${a.number} ${ask.read?.print}") {
                putExtra(AnswerReceiver.EXTRA_SESSION, ask.session)
                putExtra(AnswerReceiver.EXTRA_OPTION, a.number)
                putExtra(AnswerReceiver.EXTRA_LABEL, a.label)
                putExtra(AnswerReceiver.EXTRA_FINGERPRINT, ask.read?.print)
                ask.waitsUntil?.let { putExtra(AnswerReceiver.EXTRA_UNTIL, it) }
            }
        })
        BuddySigns.of(app).dressing(waiting, hatched = true)(notice)
        PhoneNotices.keepFace(app, PLACE, notice, waiting)
        PhoneNotices.put(app, PLACE, notice.build())
        putAt = tick()
    }

    /** No two of these are the same for the system, or what is up already would have what is said of the next question. */
    private fun tells(action: String, nth: Long, what: String = "", more: Intent.() -> Unit = {}): PendingIntent = PendingIntent.getBroadcast(
        app, 0, Intent(app, AnswerReceiver::class.java).setAction(action).setIdentifier("ask $nth $what").putExtra(AnswerReceiver.EXTRA_NTH, nth).apply(more), FLAGS,
    )

    /**
     * What goes on the buttons under [ask]. An answer is offered only where all of its question can be read beside it, and is not cut itself.
     * How large a notice becomes no app is told: this goes by a box that is smaller than what the system gives an open one with a large text
     * on a narrow phone, whatever the phone is like, and lays the words out in it in the size that its person has chosen. What pops up shows
     * them in one row, beside the buttons: where that is too short for them the buttons come once it is on the shade.
     */
    private fun offers(ask: Ask, pops: Boolean): List<Ask.Answer> {
        val px = app.resources.displayMetrics
        fun dp(n: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n.toFloat(), px)
        val less = NARROW_DP - app.resources.configuration.screenWidthDp.coerceAtMost(NARROW_DP)
        val pen = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
        fun rows(words: String, sp: Float, wide: Int): StaticLayout {
            pen.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, px)
            return StaticLayout.Builder.obtain(words, 0, words.length, pen, dp(wide - less).toInt().coerceAtLeast(1)).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY).build()
        }
        // A long title takes its rows from the text.
        val title = rows(ask.title, TITLE_SP, TITLE_WIDE_DP)
        if (title.height + rows(ask.text, TEXT_SP, TEXT_WIDE_DP).height > dp(WORDS_HIGH_DP)) return listOf(AskTurns.LATER)
        if (pops && popsUp() && rows(ask.row, TEXT_SP, TEXT_WIDE_DP).lineCount > 1) return emptyList()
        pen.typeface = Typeface.DEFAULT_BOLD
        // Some phones have them in capitals.
        return AskTurns.buttons(ask.answers, dp(BUTTONS_WIDE_DP - less).toInt()) { ceil(maxOf(pen.measureText(it), pen.measureText(it.uppercase())) + dp(BUTTON_DP)).toInt() }
    }

    /** Only where its person has told the phone so. */
    private fun popsUp(): Boolean = (shade.getNotificationChannel(SessionWatchWorker.CHANNEL)?.importance ?: 0) >= NotificationManager.IMPORTANCE_HIGH

    private fun reads(ask: Ask?) {
        val last = reading
        if (ask == null || last?.nth == ask.nth && (last.job.isActive || tick() - last.since in 0 until AGAIN_MS)) return
        reading = Reading(ask.nth, tick(), scope.launch { read(ask) })
    }

    /** The question may be told of a moment before it stands on its session's screen. Where nobody can read it that is said as well. */
    private suspend fun read(ask: Ask) {
        val client = client()
        val all = client != null && withTimeoutOrNull(READS_MS) {
            LOOKS_MS.any { wait ->
                delay(wait)
                val read = screen(client, ask.session) ?: return@any false
                val all = read.print.isNotEmpty()
                if (all) reading = null
                change { AskTurns.read(it, ask.nth, read) }
                all
            }
        } == true
        if (!all) change { AskTurns.unreadable(it, ask.nth) }
    }

    /** After so long the screens of all who were answered here are read, and whoever asks something else by now is told of. Not one whose session is open in front of its person. */
    private fun asksNext(after: Long) {
        next?.cancel()
        next = scope.launch {
            delay(after)
            nextAt = tick()
            val client = client() ?: return@launch
            for (one in settings.askTurns.first()?.done.orEmpty()) {
                val read = screen(client, one.session) ?: continue
                if (Foreground.showsSession(one.session)) { over(one.session); continue }
                val asks = change { AskTurns.next(it, one.session, read, now(), tick()) }?.asks.orEmpty()
                // At its place it is said that the last one was answered.
                if (asks.any { it.session == one.session }) PhoneNotices.takeDown(app, SessionWatchWorker.notificationIdFor(one.session))
            }
            BuddySigns.of(app).follow(WatchNotifier.waiting(settings).unanswered(settings).first())
        }
    }

    /** Null: nobody is signed in. */
    private suspend fun client(): HuginnClient? {
        val (base, token) = settings.baseUrl.first() to settings.token.first()
        return if (token.isBlank()) null else HuginnClient({ base }, { token })
    }
    private suspend fun screen(client: HuginnClient, session: String): Ask.Read? =
        withTimeoutOrNull(READ_MS) { runCatching { client.screen(session, body = true) }.getOrNull() }?.let(AskTurns::read)

    /**
     * And once more by itself: as the system has put up what it was given, or has dropped it since the app gave it too much at once; as the time
     * comes for one that was put off; and as what popped up is back on the shade, where there is room for the answers.
     */
    private fun looksAgain(state: AskTurns.State, put: Boolean, now: Long, at: Long) {
        again?.cancel()
        val left = listOfNotNull(BuddySigns.UP_MS.takeIf { put }, AskTurns.waitLeft(state, now), AskTurns.popsLeft(state, at)?.takeIf { popsUp() }).minOrNull() ?: return
        again = scope.launch { delay(left); change(heals = true) { AskTurns.Change(if (it.up == null || it.up?.stamp == stamp()) it else AskTurns.lost(it)) } }
    }

    private fun up(): List<StatusBarNotification> = runCatching { shade.activeNotifications.toList() }.getOrDefault(emptyList())

    /** What the one that is up has on it. */
    private fun stamp(): String? = up().firstOrNull { it.id == PLACE }?.notification?.extras?.getString(STAMP)

    /** Whether the system has up what is to be there, as far as it takes anything. It needs a moment for what it was given just now. */
    private fun stands(state: AskTurns.State): Boolean =
        state.up == null || !SessionWatchWorker.canNotify(app) || tick() - putAt in 0 until BuddySigns.UP_MS || state.up?.stamp == stamp()

    /** Those of [sessions] that have a notice of their own up, that they wait. All of them where the one notice is up though nobody knows any more who is in it. */
    private fun alone(sessions: Set<String>): List<AskTurns.Told> {
        val there = up().filter { it.notification.channelId == SessionWatchWorker.CHANNEL }.associateBy { it.id }
        val all = PLACE in there
        return sessions.mapNotNull { session ->
            val says = there[SessionWatchWorker.notificationIdFor(session)]?.notification?.extras
                ?: return@mapNotNull if (all) AskTurns.Told(session, WatchCycle.needsYouTitle(session, null), "") else null
            fun word(of: String) = says.getCharSequence(of)?.toString().orEmpty()
            val title = word(NotificationCompat.EXTRA_TITLE)
            // Else it says what became of an answer.
            if (title.endsWith(" needs you")) AskTurns.Told(session, title, word(NotificationCompat.EXTRA_BIG_TEXT).ifEmpty { word(NotificationCompat.EXTRA_TEXT) }) else AskTurns.Told(session, WatchCycle.needsYouTitle(session, null), "")
        }
    }

    private fun now() = System.currentTimeMillis()
    private fun tick() = SystemClock.elapsedRealtime()

    companion object {
        /** No session has a name like this. */
        const val KEY = "asks:all"
        val PLACE: Int get() = SessionWatchWorker.notificationIdFor(KEY)
        private const val STAMP = "com.silencelen.huginn.asks"
        private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        /** One look takes no longer than this, and all of them for one question no longer than that. */
        private const val READ_MS = 6_000L
        private const val READS_MS = 7_000L
        private val LOOKS_MS = listOf(0L, 1_000L, 3_000L)

        /** So long after an answer the session has the next question on its screen, if it has one. Later on the server is asked no more often than that. */
        private const val NEXT_MS = 2_000L
        private const val NEXT_AGAIN_MS = 5_000L

        /** And whoever waits for that waits no longer than this: the system gives nobody much time. */
        private const val SETTLES_MS = 8_000L

        /** What could not be read is read again after this at the soonest, as something is heard of the sessions. */
        private const val AGAIN_MS = 30_000L

        /** The box of [offers], on a phone as wide as this or wider. */
        private const val NARROW_DP = 360
        private const val WORDS_HIGH_DP = 162
        private const val TITLE_WIDE_DP = 160
        private const val TITLE_SP = 16f
        private const val TEXT_WIDE_DP = 220
        private const val TEXT_SP = 14f
        private const val BUTTONS_WIDE_DP = 260
        private const val BUTTON_DP = 32

        @Volatile private var one: AskNotices? = null

        /** The app's own. */
        fun of(context: Context): AskNotices = one ?: synchronized(this) {
            one ?: AskNotices(context.applicationContext, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })).also { one = it }
        }
    }
}
