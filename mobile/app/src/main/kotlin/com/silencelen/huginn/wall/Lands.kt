package com.silencelen.huginn.wall

import android.content.Context
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.widget.Kept
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

/**
 * The land for every wallpaper of this phone: there can be several at a time, on the home screen, on the locked one and in the
 * system's preview, and all of them show the same and ask once.
 *
 * ⚠ ONLY WHILE SOMEBODY SEES ONE ([follow]). Then the server is asked when what is here is older than [QUARTER_MS], and at the hours
 * at which the light can change. Nothing here has an alarm, a worker or a timer of its own: with nobody in front of it there
 * is nothing that could wake the phone. A question that is on its way when the screen goes dark is brought to its end, or each short
 * look at the phone would begin it anew.
 *
 * @param server the address and the token of the server the app talks to
 * @param scope the process's: whoever has asked may be gone when the answer comes
 * @param now the time, as the clock on the wall has it
 * @param minuteOf the minute of the day here at such a time
 */
internal class Lands(
    private val kept: Kept<LandStill>,
    private val server: Flow<Pair<String, String>>,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val minuteOf: (Long) -> Int = { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).run { hour * 60 + minute } },
    private val client: (base: String, token: String) -> HuginnClient = { base, token -> HuginnClient({ base }, { token }) },
) {
    private val _shows = MutableStateFlow(LandShown(null, LandHours(null, minuteOf).lightAt(now()) == LandLight.NIGHT))

    /** What there is to be seen by this hour. */
    val shows: StateFlow<LandShown> = _shows.asStateFlow()

    /** The server whose land that is. */
    @Volatile private var whose: Pair<String, String>? = null

    /** So many times in a row this [server] has not answered by this address, the last time [at] then. */
    private class Silence(val server: Pair<String, String>, val times: Int, val at: Long)
    @Volatile private var silence: Silence? = null

    /** The app has seen something of the buddy that is not here yet. */
    @Volatile private var urged = false

    private fun stillOf(here: Pair<String, String>): LandStill? = kept.last.value?.takeIf { it.of == markOf(here.second) }
    private fun silenceOf(here: Pair<String, String>): Silence? = silence?.takeIf { it.server == here }

    /** Reads what was seen last, before anything is asked: for the first picture there is. */
    fun load(): Job = scope.launch { begins() }

    /** Somebody begins to see one, and it is still to be painted: they may have gone to another server since the last time, or have signed out. */
    suspend fun begins() {
        kept.load()
        arrives(server.first())
    }

    /** While the app is open: once it talks to another server, or to none, there is nothing to be seen of the last one any more. */
    suspend fun leaves() = server.distinctUntilChanged().collect { arrives(it) }

    private fun arrives(here: Pair<String, String>) {
        whose = here
        tell()
        // Nothing of a server stays on the phone once nobody is signed in to it.
        if (here.second.isBlank()) scope.launch { kept.forget() }
    }

    /** Nobody can paint that one: it is not kept, and there is no land until the server is asked again. */
    fun spoiled(picture: LandPicture) {
        scope.launch {
            // There may be another one here by now, which is as good as any.
            val still = kept.last.value?.takeIf { it.day === picture || it.dusk === picture || it.night === picture } ?: return@launch
            kept.keep(still.copy(none = true, day = null, dusk = null, night = null))
            tell()
        }
    }

    /** What there is to be seen by this hour, as far as that is known here. */
    private fun tell() {
        val here = whose
        // One answer that did not come may be the phone's own network, which is not there yet when the screen has just gone on.
        val silent = here != null && (silenceOf(here)?.times ?: 0) > 1
        _shows.value = shownAt(here?.let(::stillOf)?.takeIf { !it.none }, now(), silent)
    }

    /** For as long as somebody sees it. */
    suspend fun follow() = server.distinctUntilChanged().collectLatest { here ->
        kept.load()
        arrives(here)
        // Whoever only comes past, on the way from one app to the next, has nobody asked. And the address of another server is
        // written down a moment before the token that goes with it.
        delay(PASSING_MS)
        while (true) {
            tell()
            val at = now()
            val asks = asksIn(at, here)
            if (asks <= 0) ask(here) else delay(minOf(asks, hoursOf(stillOf(here)).next(at)))
        }
    }

    /** What the app has just seen of the buddy: where that is news here, it is asked for as soon as somebody sees this again. */
    fun heard(view: BuddyView) {
        val last = kept.last.value ?: return
        val its = last.last?.its?.key
        if (last.news != newsOf(view).orEmpty() || its != null && its != (view.sheets.buddy ?: view.sheets.egg)) urged = true
    }

    /** What is seen of [still] at that time. Where the server is [silent] about how it is now the clock says: but an evening that is dark stays so. */
    private fun shownAt(still: LandStill?, at: Long, silent: Boolean): LandShown {
        val hours = hoursOf(still)
        val light = when {
            still == null || silent && hours.stretchOf(at) == LandHours.MORNING -> hours.lightAt(at)
            at - still.at in 0 until HALF_DAY_MS && hours.stretchOf(still.at) == hours.stretchOf(at) -> still.lightAt(at)
            // What was seen last. Where the sky was red then it has become dark since.
            !silent && hours.unsure(at) -> if (still.dark || still.red) LandLight.NIGHT else LandLight.DAY
            // Rain and fog hide the sun.
            else -> hours.lightAt(at).let { if (it == LandLight.DUSK && still.last?.land?.weather != null) LandLight.DAY else it }
        }
        return LandShown(still?.of(light), light == LandLight.NIGHT)
    }

    private fun hoursOf(still: LandStill?) = LandHours(still?.evening, minuteOf)

    /** In how many milliseconds the server is asked again. 0: now. */
    private fun asksIn(at: Long, here: Pair<String, String>): Long {
        if (here.second.isBlank()) return Long.MAX_VALUE
        silenceOf(here)?.let { return if (at < it.at) 0 else it.at + pause(it.times) - at }
        val still = stillOf(here)?.takeIf { !urged && at >= it.at } ?: return 0
        val hours = hoursOf(still)
        return if (hours.stretchOf(still.at) != hours.stretchOf(at)) 0 else still.at + QUARTER_MS - at
    }

    private val asking = Any()
    private var answer: Pair<Pair<String, String>, Job>? = null

    /** Asks that server, together with whoever does so already. */
    private suspend fun ask(here: Pair<String, String>) =
        synchronized(asking) { answer?.takeIf { it.first == here && it.second.isActive } ?: (here to scope.launch { look(here) }).also { answer = it } }.second.join()

    private suspend fun look(here: Pair<String, String>) {
        urged = false
        val (base, token) = here
        val last = stillOf(here)
        val seen = runCatching { withTimeoutOrNull(ANSWER_MS) { lookAtLand(client(base, token), last, now()) } }.getOrNull()?.let { it.copy(of = markOf(token), evening = if (it.last?.land?.flies == null) it.evening else hoursOf(it).learned(it.at, it.dark)) }
        if (seen == null) silence = Silence(here, (silenceOf(here)?.times ?: 0) + 1, now()) else if (silenceOf(here) != null) silence = null
        // Not where the app talks to another server by now: that has a look of its own. And that this one was asked again is nothing the next start has to know.
        if (seen != null && server.first().second == token) kept.keep(seen, written = last == null || seen != last.copy(at = seen.at))
    }

    companion object {
        /** What is here is good for this long. */
        const val QUARTER_MS = 15 * 60_000L

        /** It is seen for so long before anybody is asked. */
        const val PASSING_MS = 1_000L

        /** No answer is waited for any longer than this. */
        const val ANSWER_MS = 45_000L

        /** After one that did not come it is asked again so much later, after two in twice that, and so on. */
        const val AGAIN_MS = 60_000L
        private fun pause(times: Int): Long = (AGAIN_MS shl (times - 1).coerceIn(0, 4)).coerceAtMost(QUARTER_MS)

        private const val MINUTE_MS = 60_000L
        private const val HALF_DAY_MS = 12 * 60 * MINUTE_MS

        /** Whose land it is, in a word that says nothing of the [token]: another one is another server. */
        fun markOf(token: String): String = if (token.isBlank()) "" else MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

        @Volatile private var one: Lands? = null

        /** The app's own. Where it is kept no backup takes it along. */
        fun of(context: Context): Lands = one ?: synchronized(this) {
            one ?: SettingsStore(context.applicationContext).let { settings ->
                Lands(
                    Kept(File(context.noBackupFilesDir, "buddy-land.json"), LandStill.serializer()), combine(settings.baseUrl, settings.token, ::Pair),
                    // What fails in here is not worth the app ([LandWallpaper]).
                    CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }),
                )
            }.also { one = it }
        }
    }
}
