package com.silencelen.huginn.share

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.silencelen.huginn.MainActivity
import com.silencelen.huginn.R
import com.silencelen.huginn.data.Shares

/**
 * Holds the phone's screen capture: a foreground service of type
 * mediaProjection, with the persistent notification "Sharing your screen with
 * <session>" and its Stop for the whole time it captures, whatever the app's
 * window does.
 *
 * ⚠⚠ IN THE FOREGROUND FIRST. Android 14 refuses getMediaProjection to a
 * service that is not yet in the foreground as mediaProjection, and Android
 * 10-13 throw from startForeground for a type the manifest entry does not
 * declare (ShareServiceTest holds both). minSdk is 29, where the typed
 * startForeground exists.
 *
 * The service does no sharing of its own: [ShareRuntime]'s [PhoneShares] decides
 * everything, and this only turns Android's yes into a projection, shows the
 * notification, and goes away when no projection is left.
 */
class ShareCaptureService : Service() {

    private val held = HashSet<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val key = intent?.getStringExtra(EXTRA_KEY)
        when (intent?.action) {
            // The notification's Stop: the person's Stop, then the projection goes at once.
            ACTION_STOP -> {
                if (key != null) ShareRuntime.stopPressed(applicationContext, key)
                if (held.isEmpty()) stopSelf(startId)
            }
            ACTION_START -> if (key != null) start(intent, key) else stopSelf(startId)
            else -> if (held.isEmpty()) stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent, key: String) {
        val session = intent.getStringExtra(EXTRA_SESSION).orEmpty()
        // ⚠ FIRST, before getMediaProjection below (Android 14). Android may refuse it (a consent
        // token already used or withdrawn): then there is no projection, the share binds nothing,
        // and the service goes away instead of taking the app down with it.
        try {
            startForeground(NOTIFICATION_ID, notification(this, session, key), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } catch (e: Exception) {
            ShareRuntime.log("[huginn] share $key: Android refused the capture service (${e::class.simpleName}: ${e.message})")
            ShareRuntime.projected(key, null)
            if (held.isEmpty()) stopSelf()
            return
        }
        held += key
        val code = intent.getIntExtra(EXTRA_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }
        val made = try {
            val mp = data?.let { getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, it) }
            mp?.let { p ->
                ScreenProjection(
                    context = this,
                    projection = p,
                    onSystemStop = { ShareRuntime.systemStopped(key) },
                    onReleased = { ShareRuntime.main.post { drop(key) } },
                ).also { s ->
                    try { s.start() } catch (e: Throwable) { s.end(); throw e }
                }
            }
        } catch (e: Throwable) {
            ShareRuntime.log("[huginn] share $key: Android gave no screen capture (${e::class.simpleName}: ${e.message})")
            null
        }
        ShareRuntime.projected(key, made)
        if (made == null) drop(key)
    }

    private fun drop(key: String) {
        held -= key
        if (held.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        // Android took the service down under a capture: the capture cannot go on.
        if (held.isNotEmpty()) ShareRuntime.serviceGone(applicationContext)
        held.clear()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.silencelen.huginn.share.START"
        const val ACTION_STOP = "com.silencelen.huginn.share.STOP"
        const val EXTRA_KEY = "key"
        const val EXTRA_SESSION = "session"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val CHANNEL = "screen_share"
        const val NOTIFICATION_ID = 0x5348

        /** "Sharing your screen with <session>": the session's words, cleaned. */
        fun title(session: String): String = "Sharing your screen with ${Shares.words(session).ifEmpty { "a session" }}"

        fun start(context: Context, key: String, session: String, grant: Grant) {
            val i = Intent(context, ShareCaptureService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_KEY, key)
                .putExtra(EXTRA_SESSION, session)
                .putExtra(EXTRA_CODE, grant.resultCode)
                .putExtra(EXTRA_DATA, grant.data as? Intent)
            context.startForegroundService(i)
        }

        private fun notification(context: Context, session: String, key: String): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown for the whole time this phone shares its screen with a session"
                },
            )
            val stop = PendingIntent.getService(
                context,
                key.hashCode(),
                Intent(context, ShareCaptureService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_KEY, key),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_huginn)
                .setContentTitle(title(session))
                .setContentText("Tap Stop to end it. The session sees nothing more.")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .build()
        }
    }
}
