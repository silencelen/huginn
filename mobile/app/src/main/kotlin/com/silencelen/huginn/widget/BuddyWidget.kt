package com.silencelen.huginn.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.silencelen.huginn.MainActivity
import com.silencelen.huginn.buddy.EXTRA_BUDDY
import com.silencelen.huginn.buddy.EXTRA_BUDDY_GARDEN
import com.silencelen.huginn.buddy.animationsOff
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.argbOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * The server's buddy on the launcher: it stands in its meadow, with a word for how it feels. It is glad when it is touched, and
 * one more tap opens its garden ([BuddyTouched]).
 *
 * Like [FleetWidget] it draws what was seen last ([BuddyStill]) and never asks for itself. [BuddyStillWorker] looks
 * when it is placed and at the system's tick every half hour, and the app passes on what it sees while it is open
 * ([follow]).
 */
class BuddyWidget : GlanceAppWidget() {

    /** Pixel art is only sharp in the launcher's own pixels. */
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val token = SettingsStore(context).token
        val signedInNow = token.first().isNotBlank()
        val stills = BuddyStills.of(context)
        stills.load()
        provideContent {
            // ⚠ COLLECTED, NOT READ ONCE. An update that comes while the last one's session is still there only draws
            // what is in here again: it does not come through provideGlance.
            val signedIn by remember { token.map { it.isNotBlank() } }.collectAsState(signedInNow)
            val still by stills.last.collectAsState()
            GlanceTheme(colors = HuginnGlanceColors) { BuddyContent(signedIn, still) }
        }
    }

    companion object {
        /** Draws every one that is placed again. A launcher that will not have it must not cost the caller anything. */
        suspend fun update(context: Context) {
            try {
                BuddyWidget().updateAll(context)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        fun placed(context: Context): Boolean = runCatching {
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, BuddyWidgetReceiver::class.java)).isNotEmpty()
        }.getOrDefault(false)

        /**
         * While the app is there: what it sees of the buddy is on the widget too, and another address, or another server,
         * is asked at once.
         */
        internal suspend fun follow(context: Context, state: Flow<BuddyState>, settings: SettingsStore) = coroutineScope {
            launch {
                state.mapNotNull { stillOf(it, System.currentTimeMillis()) }
                    .distinctUntilChanged { old, new -> old.copy(at = 0) == new.copy(at = 0) }
                    .collect { if (placed(context)) { BuddyStills.of(context).keep(it); update(context) } }
            }
            launch {
                combine(settings.token, settings.baseUrl, ::Pair).distinctUntilChanged().drop(1)
                    .collect { if (placed(context)) { update(context); BuddyStillWorker.enqueue(context, elsewhere = true) } }
            }
            Unit
        }
    }
}

/** The system's word that one is placed, and its tick every half hour. */
class BuddyWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BuddyWidget()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        BuddyStillWorker.enqueue(context)
    }

    /** The last one is gone. The next one starts from what the server says then. */
    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        BuddyStillWorker.cancel(context)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch { try { BuddyStills.of(context).forget() } finally { pending.finish() } }
    }
}

/** One look at the buddy for its widgets. */
class BuddyStillWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = SettingsStore(context)
        BuddyStills.of(context).look({ settings.baseUrl.first() to settings.token.first() }, System.currentTimeMillis()) { base, token -> HuginnClient({ base }, { token }) }
        // Also without an answer: a mood that is old goes, and a widget without a token says so.
        BuddyWidget.update(context)
        return Result.success()
    }

    companion object {
        private const val WORK = "buddy-still"

        /**
         * ⚠ NOT EXPEDITED, as [FleetRefreshWorker]'s is not: that fails before it runs below API 31.
         *
         * @param elsewhere the app goes by another address, or to another server, from now on: a look at the last one is not waited for
         */
        fun enqueue(context: Context, elsewhere: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<BuddyStillWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (elsewhere) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) { WorkManager.getInstance(context).cancelUniqueWork(WORK) }
    }
}

private val CORNERS = 28.dp

/** The app, at [what] of the buddy's: [EXTRA_BUDDY] or [EXTRA_BUDDY_GARDEN]. Null: as it was left. */
internal fun open(context: Context, what: String?) = Intent(context, MainActivity::class.java).apply {
    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    if (what != null) putExtra(what, true)
}

@Composable
private fun BuddyContent(signedIn: Boolean, still: BuddyStill?) = when {
    !signedIn -> OnlyWords("Open Huginn to sign in")
    still == null -> OnlyWords("Looking for your buddy…")
    still.none -> OnlyWords("This server has no buddy")
    !still.drawn -> OnlyWords("This server has not answered yet")
    else -> InMeadow(still)
}

@Composable
private fun OnlyWords(words: String) {
    val context = LocalContext.current
    Box(
        GlanceModifier.fillMaxSize().background(GlanceTheme.colors.background).cornerRadius(CORNERS).padding(12.dp)
            .clickable(actionStartActivity(open(context, null))),
        contentAlignment = Alignment.Center,
    ) {
        Text(words, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp, textAlign = TextAlign.Center))
    }
}

@Composable
private fun InMeadow(still: BuddyStill) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val fontScale = context.resources.configuration.fontScale
    val wide = (LocalSize.current.width.value * density).roundToInt().coerceAtLeast(1)
    val tall = (LocalSize.current.height.value * density).roundToInt().coerceAtLeast(1)
    val meadow = still.meadow ?: return
    // It is glad where it can be, and about the last touch for as long as that goes on.
    val answers = still.glad.isNotEmpty()
    val touch by BuddyTouched.last.collectAsState()
    val glad = touch?.takeIf { answers && BuddyTouched.lasts(it, SystemClock.elapsedRealtime()) }
    var step by remember(glad) { mutableStateOf(if (glad == null) null else 0) }
    val moves = remember(context) { !animationsOff(context) }
    if (glad != null) LaunchedEffect(glad) { BuddyTouched.isGlad(glad, still.glad, moves, BuddyTouched.shows(glad, SystemClock.elapsedRealtime())) { step = it } }
    val words = still.words(System.currentTimeMillis())
    val usual = remember(still, wide, tall, density, fontScale, words) { meadow.framed(wide, tall, density, fontScale, words) }
    // What the next tap does stands in the place of how it feels, if there is room for that there.
    val frame = if (glad == null) usual else remember(usual) {
        AGAIN.map { meadow.framed(wide, tall, density, fontScale, listOf(still.name, it)) }.firstOrNull { it.words.size == 2 && it.pixel == usual.pixel && it.cut == usual.cut } ?: usual
    }
    val made = remember(still, frame, wide, tall) { HashMap<BuddyStep?, Bitmap>() }
    // Another picture of it can come while it is glad.
    val at = step?.takeIf { it in still.glad.indices }
    val picture = made.getOrPut(at?.let(still.glad::get)) {
        still.picture(frame, wide, tall, at).let { Bitmap.createBitmap(it.argb, it.wide, it.tall, Bitmap.Config.ARGB_8888) }
    }
    val tap = when {
        glad != null -> actionStartActivity(open(context, EXTRA_BUDDY_GARDEN))
        answers -> actionRunCallback<TouchBuddy>()
        else -> actionStartActivity(open(context, EXTRA_BUDDY))
    }
    val ink = ColorProvider(Color(argbOf(meadow.ink)))
    Box(
        // The grass is under the picture too, for a launcher that has made the widget larger and not drawn it yet.
        GlanceModifier.fillMaxSize().background(Color(argbOf(meadow.ground))).cornerRadius(CORNERS)
            .clickable(tap),
    ) {
        Image(
            ImageProvider(picture),
            contentDescription = if (glad != null) "${still.name} is glad. Once more opens its garden." else words.joinToString(", ").takeIf { frame.words.size < words.size },
            modifier = GlanceModifier.fillMaxSize(), contentScale = ContentScale.FillBounds,
        )
        if (frame.words.isNotEmpty()) Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
            Column(
                GlanceModifier.fillMaxWidth().height((frame.grass / density).dp),
                verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(frame.words[0], style = TextStyle(color = ink, fontSize = NAME_SP.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                frame.words.getOrNull(1)?.let {
                    Text(it, style = TextStyle(color = ink, fontSize = MOOD_SP.sp, fontFamily = FontFamily.Monospace), maxLines = 1)
                }
            }
        }
    }
}
