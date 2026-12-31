package com.silencelen.huginn.notify

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlin.random.Random

/** What tells a notice from every other one at its place. Nobody sees it, nor what [WaitingNotice] says of a notice that a session waits, and of no other. */
private const val MADE = "com.silencelen.huginn.made"
private const val WEARS = "com.silencelen.huginn.wears"
private const val NUMBER = "com.silencelen.huginn.number"

private fun wearing(sign: BuddySign?) = Bundle().apply { putString(WEARS, sign?.key.orEmpty()); putInt(NUMBER, sign?.number ?: 0) }
private fun BuddySign.bitmap(): Bitmap? = picture()?.let { Bitmap.createBitmap(it.argb, it.wide, it.tall, Bitmap.Config.ARGB_8888) }
private fun Notification.waiting(id: Int): WaitingNotice? = extras?.run { getString(WEARS)?.let { WaitingNotice(id, getLong(MADE), it, getInt(NUMBER)) } }

/** A notice that a session waits has the buddy with its [sign] as its large picture, or is to be found by this once that is here. */
internal fun NotificationCompat.Builder.wear(sign: BuddySign) {
    addExtras(wearing(sign).apply { putLong(MADE, Random.nextLong()) })
    // Whatever is wrong with a picture, the notice goes out.
    runCatching { sign.bitmap() }.getOrNull()?.let(::setLargeIcon)
}

/** What tells it from every other one at its place, from now on. */
internal fun NotificationCompat.Builder.made(): Long = extras.getLong(MADE).takeIf { it != 0L } ?: Random.nextLong().also { made -> addExtras(Bundle().apply { putLong(MADE, made) }) }
private fun Notification.made(): Long? = extras?.getLong(MADE)?.takeIf { it != 0L }

/** Whether it has that, or will have it a moment later. */
internal fun NotificationCompat.Builder.wears(): Boolean = extras.containsKey(WEARS)

/** Whether a locked screen has the notices of a channel of this [importance] and [visibility] on it. @param silent it has silent ones as well */
internal fun seenLocked(importance: Int, visibility: Int, silent: Boolean): Boolean =
    visibility != Notification.VISIBILITY_SECRET && (importance >= NotificationManager.IMPORTANCE_DEFAULT || silent && importance == NotificationManager.IMPORTANCE_LOW)

/** The phone's own list of what is up. */
internal class PhoneNotices(private val context: Context) : WaitingNotices {
    private val all = context.getSystemService(NotificationManager::class.java)

    /** But for what the app has just taken down, or has put another one over. */
    private fun there(): List<Pair<WaitingNotice, StatusBarNotification>> = runCatching { all.activeNotifications.toList() }.getOrDefault(emptyList())
        .mapNotNull { up -> up.notification.waiting(up.id)?.takeIf { turns.stays(it.id, it.made) }?.let { it to up } }

    override fun up() = there().sortedByDescending { (_, up) -> up.postTime }.map { it.first }

    /**
     * It is the same notice but for its picture, and one that is there already makes no sound again. Between the last look whether it is there
     * and the new one there is nothing but the call.
     */
    override fun dress(one: WaitingNotice, sign: BuddySign?): Boolean {
        fun still() = there().firstOrNull { it.first == one }?.second?.notification
        val was = still() ?: return false
        // What is in there already would win over what a builder is given.
        was.extras.putAll(wearing(sign))
        val now = Notification.Builder.recoverBuilder(context, was).setOnlyAlertOnce(true).setLargeIcon(sign?.bitmap()).build()
        return turns.changes(one.id, one.made, isUp = { still() != null }) { all.notify(one.id, now) }
    }

    /**
     * Neither the phone nor whoever has it keeps them from there. What they say may be hidden. That one was put off for a while, or that the
     * phone was locked down, the system tells no app.
     */
    override fun onLocked(): Boolean {
        fun shows(what: String, unset: Boolean) = runCatching { Settings.Secure.getInt(context.contentResolver, what) != 0 }.getOrDefault(unset)
        if (!shows("lock_screen_show_notifications", unset = true)) return false
        // From Android 14 on it has none that are silent until somebody asks for them.
        val silent = shows("lock_screen_show_silent_notifications", unset = Build.VERSION.SDK_INT < 34)
        return there().any { (_, up) -> all.getNotificationChannel(up.notification.channelId)?.let { seenLocked(it.importance, it.lockscreenVisibility, silent) } != false }
    }

    companion object {
        private val turns = NoticeTurns()

        /** ⚠ WHAT MAY STAND AT A SESSION'S PLACE GOES UP BY [put] AND COMES DOWN BY [takeDown]. The buddy goes into nothing else, and into none that is gone. */
        fun put(context: Context, id: Int, notice: Notification) = turns.gives(id, notice.made()) { NotificationManagerCompat.from(context).notify(id, notice) }
        fun takeDown(context: Context, id: Int) = turns.gives(id, null) { NotificationManagerCompat.from(context).cancel(id) }

        /** The answers go [under] the notice [made] at [id], once that no longer pops up: if it is still there, and without a sound. */
        fun answers(context: Context, id: Int, made: Long, under: List<Pair<String, PendingIntent>>) {
            val all = context.getSystemService(NotificationManager::class.java)
            fun still() = runCatching { all.activeNotifications.toList() }.getOrDefault(emptyList()).firstOrNull { it.id == id && it.notification.made() == made }?.notification
            val now = Notification.Builder.recoverBuilder(context, still() ?: return).setOnlyAlertOnce(true)
            for ((says, goes) in under) now.addAction(Notification.Action.Builder(null, says, goes).build())
            turns.changes(id, made, isUp = { still() != null }) { all.notify(id, now.build()) }
        }

        /**
         * [notice] takes the place of another one at [id]. Is the buddy's picture for it not here, it keeps that one's if this has the number of
         * those [waiting] on it: else its face would go and come again with each question.
         */
        fun keepFace(context: Context, id: Int, notice: NotificationCompat.Builder, waiting: Int) {
            if (notice.extras.getString(WEARS)?.isEmpty() != true) return
            val was = PhoneNotices(context).there().firstOrNull { (one, _) -> one.id == id && BuddySign.same(one.number, waiting) } ?: return
            notice.extras.apply { putString(WEARS, was.first.wears); putInt(NUMBER, was.first.number) }
            notice.setLargeIcon(was.second.notification.getLargeIcon())
        }
    }
}
