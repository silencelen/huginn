package com.silencelen.huginn.notify

import android.content.Context
import androidx.core.app.NotificationCompat
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.magnified
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.wall.Lands
import com.silencelen.huginn.widget.Kept
import com.silencelen.huginn.widget.Pixels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File

/** The buddy as it holds up its sign, with how many sessions wait for their person. */
@Serializable
internal data class BuddySign(
    /** When the server said so. */
    val at: Long = 0,
    /** Whose buddy it is ([Lands.markOf]). */
    val of: String = "",
    /** This server has no buddy: an older one, or switched off, or it is in its egg. */
    val none: Boolean = false,
    /** The number on its sign. 0: it holds up none, as it is asleep or away. */
    val many: Int = 0,
    val sheet: BuddySheet? = null,
    /** The server's key of how the buddy looked then, whatever was on its sign. */
    val looks: String = "",
) {
    val key: String get() = sheet?.key.orEmpty()

    /** What can be read on it in a picture: from ten on it is the same. 0: there is no picture. */
    val number: Int get() = if (sheet == null) 0 else many.coerceAtMost(MOST)

    /** Whether its sign says that [waiting] do. */
    fun says(waiting: Int): Boolean = sheet != null && same(many, waiting)

    /** The buddy with it, and nothing behind it, with a little room on each side. Null: there is nothing to be seen. */
    fun picture(): Pixels? {
        val its = sheet?.takeIf { it.paintable() } ?: return null
        val step = its.steps(BuddyClips.NOW).firstOrNull() ?: return null
        val across = its.size + 2
        val art = IntArray(across * across)
        its.pixels(step.frame).forEachIndexed { i, ink -> art[(i / its.size + 1) * across + i % its.size + 1] = ink }
        val pixel = (PICTURE_PX / across).coerceAtLeast(1)
        return Pixels(magnified(art, across, pixel, across * pixel, across * pixel), across * pixel, across * pixel)
    }

    companion object {
        private const val PICTURE_PX = 204
        private const val MOST = 10

        /** Whether [many] on its sign goes for [waiting]. From ten on it says that there are more than nine. */
        fun same(many: Int, waiting: Int): Boolean = many > 0 && many.coerceAtMost(MOST) == waiting.coerceAtMost(MOST)
    }
}

/**
 * A notice that a session waits, as it is up now.
 *
 * @param id its place @param made what tells it from every other one, at that place as well
 * @param wears the key of the buddy's picture in it @param number what that has on its sign. Empty and 0: there is none in it
 */
internal data class WaitingNotice(val id: Int, val made: Long, val wears: String = "", val number: Int = 0)

/** Those of them that are up on this phone. */
internal interface WaitingNotices {
    /** The newest first. */
    fun up(): List<WaitingNotice>

    /**
     * Puts [sign] into [one] of them without a sound, or takes out what that wears. Not where it has gone meanwhile, or is another one by now.
     * Whoever has a notice to put up does not wait for this. @return whether it was changed
     */
    fun dress(one: WaitingNotice, sign: BuddySign?): Boolean

    /** Whether somebody who looks at the locked screen can see one there, as far as an app can know. */
    fun onLocked(): Boolean
}

/**
 * The buddy with its sign, for the notices that a session waits for its person, and for the land behind the locked screen.
 *
 * ⚠ NO NOTICE WAITS FOR IT. What is here already goes in with the notice ([wears]). Anything else is asked for once that is up, and is put
 * in then ([follow]), and neither holds up whoever posts the next one. The server is only asked where a notice needs that: as another number
 * waits, as the buddy looks otherwise by now, or as there is no picture here yet.
 *
 * @param server the address and the token of the server the app talks to
 * @param shown whether the buddy is seen on this phone
 * @param heard the sessions that wait, by what the app has heard last
 * @param scope the process's: whoever has posted the notice may be gone by then
 */
internal class BuddySigns(
    private val kept: Kept<BuddySign>,
    private val server: Flow<Pair<String, String>>,
    private val shown: Flow<Boolean>,
    private val heard: Flow<Set<String>>,
    private val notices: WaitingNotices,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val client: (base: String, token: String) -> HuginnClient = { base, token -> HuginnClient({ base }, { token }) },
) {
    private val reads: Job = scope.launch { kept.load() }

    /** Nothing of the buddy of another server is anybody's here. */
    private fun mine(token: String): BuddySign? = kept.last.value?.takeIf { it.of == Lands.markOf(token) }

    /**
     * What a notice that one of [waiting] sessions waits has of the buddy as it goes out: the picture, if the right one is here, or else a
     * sign without one, so that the notice is found again. Null: nothing, as there is no buddy to be seen here.
     *
     * ⚠ A picture that has not been read yet is not here: no notice waits for a file. Whoever may post one asks for [of] first of all.
     *
     * @param hatched whether there is one there. Null: nobody has said so just now
     */
    suspend fun wears(waiting: Int, hatched: Boolean? = null): BuddySign? {
        if (hatched == false || !shown.first()) return null
        val mine = mine(server.first().second)
        return if (hatched == null && mine?.none == true) null else mine?.takeIf { it.says(waiting) } ?: BuddySign()
    }

    /** The same for whoever builds that notice. That goes out whatever is wrong in here. */
    suspend fun dressing(waiting: Int, hatched: Boolean? = null): (NotificationCompat.Builder) -> Unit {
        val sign = try { wears(waiting, hatched) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        return { if (sign != null) it.wear(sign) }
    }

    /** What is done for these sessions that wait. [none]: their server has said that it has no buddy. [looks]: the key of how it looked, if that has said so. */
    private class Going(val waiting: Set<String>, val none: Boolean, val looks: String?) {
        lateinit var job: Job

        /** When it was done, and whether each notice has had the right picture since. Null: not yet, or there was nothing to do. */
        @Volatile var done: Pair<Long, Boolean>? = null
    }
    @Volatile private var going: Going? = null

    /**
     * These sessions are [waiting] now, and there is a notice of each that there is something to say of. Nobody waits for this.
     *
     * @param hatched as above
     * @param looks the key of how the buddy looks now, if somebody has said so just now
     */
    @Synchronized
    fun follow(waiting: Set<String>, hatched: Boolean? = null, looks: String? = null) {
        val none = hatched == false
        val last = going?.takeIf { it.waiting == waiting && it.none == none }
        if (last != null && (last.job.isActive || holds(last, looks))) return
        // ⚠ What was done for others is over with this. If those wait again a moment later, it is done again.
        stops()
        if (waiting.isNotEmpty()) going = Going(waiting, none, looks).also { it.job = scope.launch { it.done = goes(waiting.size, none, anew = last?.done != null)?.let { right -> now() to right } } }
    }

    /** Whether nothing has to be done for the same ones again: the buddy still looks as in the picture that is here, or nobody has said that it does not. */
    private fun holds(last: Going, looks: String?): Boolean {
        val (at, right) = last.done ?: return false
        if (looks != null && looks == kept.last.value?.looks) return true
        return now() - at in 0 until if (right && (looks == null || looks == last.looks)) FRESH_MS else AGAIN_MS
    }

    /** @param anew the server is asked whatever is here. The result is whether each notice has the right picture then, or null: there is none, or nobody is to see the buddy here. */
    private suspend fun goes(waiting: Int, none: Boolean, anew: Boolean): Boolean? {
        val here = server.first()
        if (here.second.isBlank()) return null
        reads.join()
        if (none && mine(here.second)?.none != true) kept.keep(BuddySign(now(), Lands.markOf(here.second), none = true))
        val hidden = !shown.first()
        if (none || hidden) { dresses(null); return if (hidden) null else true }
        // The system may still be about to put up what it has just been given.
        if (notices.up().isEmpty()) { delay(UP_MS); if (notices.up().isEmpty()) return null }
        fun right() = mine(here.second)?.takeIf { it.says(waiting) }
        if (anew || right()?.let { now() - it.at in 0 until FRESH_MS } != true) withTimeoutOrNull(ANSWER_MS) {
            look(here, waiting)
            // The phone may have just woken up, and the buddy puts up its sign only once it has seen who waits.
            if (right() == null && mine(here.second)?.none != true) { delay(LOOKS_UP_MS); look(here, waiting) }
        }
        // A number that is not right any more goes as well.
        dresses(right())
        return right() != null
    }

    /** One small question, and a picture if that is another one than the last. Without an answer all is as it was. */
    private suspend fun look(here: Pair<String, String>, waiting: Int) {
        val (base, token) = here
        try {
            val asks = client(base, token)
            val view = asks.buddy(null)
            val key = view?.sheets?.buddy
            val many = view?.buddy?.mood?.sign?.takeIf { it > 0 && key != null } ?: 0
            // One with another number is nobody's here.
            val sheet = if (BuddySign.same(many, waiting)) mine(token)?.sheet?.takeIf { it.key == key } ?: asks.buddySheet("buddy") else null
            // Nor is one that the server has drawn a moment later, or that of a server that the app has left meanwhile.
            if ((many == 0 || sheet?.key == key) && server.first().second == token) kept.keep(BuddySign(now(), Lands.markOf(token), none = view?.buddy == null, many, sheet, looks = key.orEmpty()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // It is asked again at the next word of what waits.
        }
    }

    /**
     * All that are up have the number of this [sign] now, or none. One that has it stays as it is, whatever the buddy has put on meanwhile:
     * a watch or a computer that shows the phone's notices may stir with each that is put up again. One after the other: the system drops what
     * comes too fast, and that must never be the next question.
     */
    private suspend fun dress(sign: BuddySign?) {
        for (one in notices.up()) if (one.number != (sign?.number ?: 0) && notices.dress(one, sign)) delay(PACE_MS)
    }

    /** Twice: what the system has put up only after the first time, or has dropped, has it a moment later. */
    private suspend fun dresses(sign: BuddySign?) { dress(sign); delay(UP_MS); dress(sign) }

    /**
     * The buddy for the glass of the locked screen, if there is a notice on that, and as many wait as its sign says. Nobody is asked.
     *
     * @param there the one that stands at the glass already. It stays there for as long as the one with the new number is on its way
     */
    suspend fun raised(there: BuddySheet? = null): BuddySheet? {
        reads.join()
        val waiting = heard.first().size
        if (waiting == 0) return null
        val its = mine(server.first().second)?.takeIf { it.says(waiting) }?.sheet ?: there?.takeIf { going?.job?.isActive == true }
        return its?.takeIf { shown.first() && notices.onLocked() }
    }

    /** While the app is open: once the buddy is hidden here it is gone from the notices that are up as well, and once nobody is signed in to its server nothing of it stays on the phone. */
    suspend fun leaves() = combine(server, shown, ::Pair).distinctUntilChanged().collect { (here, shows) ->
        val out = here.second.isBlank()
        if (out) kept.forget()
        if (out || !shows) { stops(); dresses(null) }
    }

    @Synchronized
    private fun stops() { going?.job?.cancel(); going = null }

    companion object {
        /** Asking takes no longer than this. */
        const val ANSWER_MS = 8_000L

        /** After an answer that does not go with what waits here it is asked once more so much later. */
        const val LOOKS_UP_MS = 2_000L

        /** A picture is good for this long, where nobody says how the buddy looks by now. */
        const val FRESH_MS = 60 * 60_000L

        /** For the same ones the server is asked again after this long at the soonest, as somebody hears of them: when there was no picture that is right, or the buddy looks otherwise. */
        const val AGAIN_MS = 60_000L

        /** Two in a second. The system lets an app change five, by what it has done lately: so there is room for some of the app's own at any time. */
        const val PACE_MS = 500L

        /** By then the system has put up what it was given. */
        const val UP_MS = 1_000L

        @Volatile private var one: BuddySigns? = null

        /** The app's own. It begins to read what is here as it is asked for the first time. Where that is kept no backup takes it along. */
        fun of(context: Context): BuddySigns = one ?: synchronized(this) {
            one ?: context.applicationContext.let { app ->
                val settings = SettingsStore(app)
                BuddySigns(
                    Kept(File(app.noBackupFilesDir, "buddy-sign.json"), BuddySign.serializer()), combine(settings.baseUrl, settings.token, ::Pair), settings.buddyShown, WatchNotifier.waiting(settings).unanswered(settings), PhoneNotices(app),
                    CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }),
                )
            }.also { one = it }
        }
    }
}
