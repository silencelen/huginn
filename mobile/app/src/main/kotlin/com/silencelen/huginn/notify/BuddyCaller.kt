package com.silencelen.huginn.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.silencelen.huginn.MainActivity
import com.silencelen.huginn.R
import com.silencelen.huginn.buddy.EXTRA_BUDDY
import com.silencelen.huginn.buddy.EXTRA_BUDDY_WORK
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.data.WatchBuddy
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.widget.BuddyStill
import com.silencelen.huginn.widget.portrait
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the buddy calls its person for, on this phone's shade. [BuddyCalling] says what that is and when; here is what it
 * looks like: the buddy in its meadow, what there is, and under an idea the two answers to it. It has a channel of its
 * own, so that it can be silenced by itself.
 */
internal object BuddyCaller {
    const val CHANNEL = "buddy"

    private val turn = Mutex()

    /** Whether what it calls with gets through on this phone: that can be turned off for the whole app, and for the buddy by itself. */
    fun canCall(context: Context): Boolean = SessionWatchWorker.canNotify(context) &&
        context.getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    /**
     * Passes on what the last look at the server has found. One at a time, or it would be told twice.
     *
     * ⚠ NOT UNDER THE GATE OF [WatchNotifier]: its picture comes over the network, and a session's question that arrives meanwhile would wait for that.
     */
    suspend fun tell(context: Context, settings: SettingsStore, buddy: WatchBuddy?, client: HuginnClient?): Unit = turn.withLock {
        if (buddy == null) return
        val told = settings.buddyTold.first()
        val plan = BuddyCalling.plan(buddy, told, may = settings.buddyShown.first() && settings.buddyCalls.first() && settings.notifyEnabled.first(), here = Foreground.resumed)
        // First of all: told twice is worse than not told.
        if (plan.told != told) settings.setBuddyTold(plan.told.orEmpty())
        takeDown(context, plan.over)
        if (!SessionWatchWorker.canNotify(context)) return
        for (call in plan.tell) {
            val (title, more) = BuddyWords.call(call)
            val idea = call.takeIf { it.kind == BuddyCall.Kind.IDEA }?.let { Idea(it.of.toLong(), it.says, title) }
            post(context, call.kind, title, more, client?.let { picture(it, egg = call.kind == BuddyCall.Kind.EGG) }, call.work, idea)
        }
    }

    /**
     * An idea that can be answered here.
     *
     * @param says it, in the buddy's words, and [title] what stands over them
     * @param confirmed whoever goes on knows what it takes
     */
    data class Idea(val seq: Long, val says: String, val title: String, val confirmed: Boolean = false)

    /** They are over, or have been seen where they lead to. */
    fun takeDown(context: Context, kinds: Collection<BuddyCall.Kind>) {
        for (kind in kinds) runCatching { NotificationManagerCompat.from(context).cancel(slot(kind)) }
    }

    private fun name(kind: BuddyCall.Kind) = "buddy:${kind.name.lowercase()}"
    fun slot(kind: BuddyCall.Kind): Int = SessionWatchWorker.notificationIdFor(name(kind))

    /** @param silent it stands in the place of one they have just touched */
    fun post(context: Context, kind: BuddyCall.Kind, title: String, text: String?, picture: Bitmap?, work: BuddyWork? = null, idea: Idea? = null, silent: Boolean = false) {
        if (!SessionWatchWorker.canNotify(context)) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Buddy", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Its egg can hatch, it has made something by itself, or it has an idea"
            },
        )
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (work != null) putExtra(EXTRA_BUDDY_WORK, arrayOf(work.id, work.building, work.title)) else putExtra(EXTRA_BUDDY, true)
        }
        // A code of its own for each of them: one that is shared hands the newest one's extras to all.
        fun code(what: String) = "${name(kind)} $what".hashCode()
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_huginn).setColor(SessionWatchWorker.ACCENT)
            .setContentTitle(title).setAutoCancel(true).setSilent(silent)
            .setContentIntent(PendingIntent.getActivity(context, code("open"), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        if (text != null) builder.setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
        if (picture != null) builder.setLargeIcon(picture)
        if (idea != null) for ((words, go) in listOf("Go on" to true, "Not now" to false)) {
            val answer = Intent(context, BuddyAnswerReceiver::class.java).apply {
                putExtra(BuddyAnswerReceiver.EXTRA_IDEA, idea.seq)
                putExtra(BuddyAnswerReceiver.EXTRA_SAYS, idea.says)
                putExtra(BuddyAnswerReceiver.EXTRA_TITLE, idea.title)
                putExtra(BuddyAnswerReceiver.EXTRA_CONFIRMED, idea.confirmed)
                putExtra(BuddyAnswerReceiver.EXTRA_GO, go)
            }
            builder.addAction(0, words, PendingIntent.getBroadcast(context, code(words), answer, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        NotificationManagerCompat.from(context).notify(slot(kind), builder.build())
    }

    /** The buddy, or its [egg], in its meadow. Null when that does not come in time: it calls all the same. */
    suspend fun picture(client: HuginnClient, egg: Boolean = false): Bitmap? = withTimeoutOrNull(PICTURE_MS) {
        try {
            // One without a name is one in its egg.
            val still = BuddyStill(name = if (egg) "" else "it", sheet = client.buddySheet(if (egg) "egg" else "buddy"), meadow = client.buddyMeadow())
            if (still.drawn) still.portrait(PICTURE_PX).let { Bitmap.createBitmap(it.argb, it.wide, it.tall, Bitmap.Config.ARGB_8888) } else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private const val PICTURE_MS = 8_000L
    private const val PICTURE_PX = 192
}

/**
 * "Go on" and "Not now" under what the buddy would like to make.
 *
 * Bounded, as a proposal's two are ([ProjectActionReceiver]): nothing that somebody has typed goes through here, and what
 * it would take of the plan is said before that is asked for. What becomes of an answer is said only where that is not
 * what they have asked for.
 */
class BuddyAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val idea = BuddyCaller.Idea(
            intent.getLongExtra(EXTRA_IDEA, 0).takeIf { it > 0 } ?: return, intent.getStringExtra(EXTRA_SAYS).orEmpty(), intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            intent.getBooleanExtra(EXTRA_CONFIRMED, false),
        )
        val go = intent.getBooleanExtra(EXTRA_GO, false)
        val app = context.applicationContext
        // At once: a second press would be a second answer.
        BuddyCaller.takeDown(app, listOf(BuddyCall.Kind.IDEA))
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { answer(app, idea, go) } finally { pending.finish() }
        }
    }

    private suspend fun answer(app: Context, idea: BuddyCaller.Idea, go: Boolean) {
        val settings = SettingsStore(app)
        val (base, token) = settings.baseUrl.first() to settings.token.first()
        if (token.isBlank()) return
        val client = HuginnClient({ base }, { token })
        val reply = withTimeoutOrNull(ANSWER_MS) { Answered(BuddyCalling.answer(client, idea.seq, go, idea.confirmed)) } ?: Answered(BuddyCalling.Reply(BuddyCalling.NO_ANSWER, idea.confirmed))
        val says = reply.says ?: return
        // What it takes is said over its words, and what went wrong is too: those are what is answered.
        BuddyCaller.post(
            app, BuddyCall.Kind.IDEA, idea.title, listOf(idea.says, says.says).filter { it.isNotBlank() }.joinToString("\n"), picture = null,
            idea = idea.copy(confirmed = says.confirmed), silent = true,
        )
    }

    private class Answered(val says: BuddyCalling.Reply?)

    companion object {
        const val EXTRA_IDEA = "idea"
        const val EXTRA_SAYS = "says"
        const val EXTRA_TITLE = "title"
        const val EXTRA_CONFIRMED = "confirmed"
        const val EXTRA_GO = "go"
        private const val ANSWER_MS = 25_000L
    }
}
