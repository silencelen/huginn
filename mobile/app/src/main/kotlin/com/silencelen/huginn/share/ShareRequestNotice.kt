package com.silencelen.huginn.share

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.silencelen.huginn.MainActivity
import com.silencelen.huginn.R
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.notify.Foreground
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The `share_request` push: "<session> asks to see your screen", the reason as
 * a labelled line of the session's words. Its tap opens the app, where the card
 * is (on every screen, at the top).
 *
 * ⚠⚠ IT NEVER ACCEPTS. No button, nothing captured, no call: consent is the
 * card's Accept AND Android's own dialog, both pressed by the person. The
 * request lives 120 s, so the notice times out with it.
 */
object ShareRequestNotice {
    const val CHANNEL = "share_requests"

    /** Same request, posted without a heads-up or sound while the app is open. */
    const val QUIET_CHANNEL = "share_requests_quiet"
    const val EXTRA_SHARE = "share"
    private const val LIFE_MS = 120_000L

    data class Notice(val shareId: String, val session: String, val title: String, val text: String)

    /** The notice for a push, or null when it is not a share request (or carries no share id). */
    fun fromPush(kind: String, subject: String?, payload: String?): Notice? {
        if (kind != "share_request" || payload.isNullOrBlank()) return null
        val o = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull() ?: return null
        fun field(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        val id = field("shareId").trim()
        if (id.isEmpty()) return null
        val session = field("session").ifBlank { subject.orEmpty() }
        val who = Shares.words(session).ifEmpty { "A session" }
        return Notice(id, session, "$who asks to see your screen", Shares.reasonLine(field("reason")))
    }

    fun notificationId(shareId: String): Int = 0x5300 xor shareId.hashCode()

    /**
     * How the notice is posted. Over the open app its card already asks, so a
     * heads-up and a sound only repeat it; but it is still posted (quietly, into
     * the shade), because if the person leaves before answering, the request must
     * be reachable from a notification. Dropping it would lose it.
     */
    data class Presentation(val channel: String, val headsUp: Boolean, val sound: Boolean, val post: Boolean)

    fun presentation(appInFront: Boolean): Presentation =
        if (appInFront) Presentation(QUIET_CHANNEL, headsUp = false, sound = false, post = true)
        else Presentation(CHANNEL, headsUp = true, sound = true, post = true)

    fun post(context: Context, n: Notice, appInFront: Boolean = Foreground.resumed) {
        val how = presentation(appInFront)
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen share requests", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "A session asks to see your screen; nothing is shared until you accept in the app"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(QUIET_CHANNEL, "Screen share requests (app open)", NotificationManager.IMPORTANCE_LOW).apply {
                description = "The same request, shown quietly while the app is open and already asking"
                setSound(null, null)
                enableVibration(false)
            },
        )
        val open = PendingIntent.getActivity(
            context,
            notificationId(n.shareId),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_SHARE, n.shareId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val built = NotificationCompat.Builder(context, how.channel)
            .setSmallIcon(R.drawable.ic_stat_huginn)
            .setContentTitle(n.title)
            .setContentText(n.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(n.text))
            .setPriority(if (how.headsUp) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setTimeoutAfter(LIFE_MS)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(notificationId(n.shareId), built) }
    }

    /** The request is answered or gone: its notice comes down. */
    fun withdraw(context: Context, shareId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(notificationId(shareId)) }
    }
}
