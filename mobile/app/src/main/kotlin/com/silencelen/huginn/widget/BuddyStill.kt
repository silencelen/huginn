package com.silencelen.huginn.widget

import android.content.Context
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyCut
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.cut
import com.silencelen.huginn.ui.magnified
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.ui.still
import com.silencelen.huginn.ui.under
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * What the buddy's widget draws, without the launcher: what was seen of the buddy last, and how that fills a widget
 * of any size. [BuddyWidget] puts it on the home screen.
 */

/** The buddy as it was seen last: one picture, what it is called and how it feels. */
@Serializable
internal data class BuddyStill(
    /** When the server said so. 0: it was asked, and has not answered yet. */
    val at: Long = 0,
    /** This server has no buddy: an older one, or switched off. */
    val none: Boolean = false,
    /** Empty while it is in its egg. */
    val name: String = "",
    /** The server's word for how it feels. */
    val mood: String = "",
    /** Where it is on its trip, or while it is at something at home, in words, and whether it looks to the right there. Empty: it is at nothing. */
    val place: String = "",
    val right: Boolean = false,
    /** It is on a journey: there is only its sign, and nobody to be touched. */
    val away: Boolean = false,
    val sheet: BuddySheet? = null,
    val meadow: BuddyMeadow? = null,
) {
    val clip: String get() = if (name.isEmpty()) BuddyClips.WAITING else BuddyClips.NOW

    /** Whether there is something to draw. */
    val drawn: Boolean get() = meadow?.paintable() == true && sheet?.paintable() == true && sheet.steps(clip).isNotEmpty()

    /** How it is glad when it is touched, step by step. None: there is nobody who could be. */
    val glad: List<BuddyStep> get() = if (name.isEmpty() || away) emptyList() else sheet?.steps(BuddyClips.PETTED).orEmpty()
}

/** What the app shows of the buddy, as a widget would. Null while the app does not have all of it. */
internal fun stillOf(state: BuddyState, at: Long): BuddyStill? {
    if (state.available == false) return BuddyStill(at, none = true)
    val buddy = state.view?.buddy
    val sheet = (if (buddy != null) state.sheet else state.egg) ?: return null
    return stillOf(state.view, at, sheet, state.meadow ?: return null)
}

private fun stillOf(view: BuddyView?, at: Long, sheet: BuddySheet, meadow: BuddyMeadow): BuddyStill {
    val its = view?.takeIf { it.buddy != null }
    return BuddyStill(
        at, name = its?.buddy?.name.orEmpty(), mood = its?.buddy?.mood?.mood.orEmpty(), place = its?.let(BuddyWords::place).orEmpty(), right = its?.looksRight == true,
        away = its?.buddy?.mood?.pose == "away",
        sheet = sheet, meadow = meadow,
    )
}

/**
 * Asks the server how the buddy is, for the widget: no visit, as nobody is looking. A picture that [last] has already
 * is not fetched again. Throws when there is no answer, or not all of it.
 */
internal suspend fun lookAtBuddy(client: HuginnClient, last: BuddyStill?, at: Long): BuddyStill {
    val view = client.buddy(null) ?: return BuddyStill(at, none = true)
    val buddy = view.buddy
    val key = (if (buddy != null) view.sheets.buddy else view.sheets.egg) ?: return BuddyStill(at, none = true)
    val sheet = last?.sheet?.takeIf { it.key == key } ?: client.buddySheet(if (buddy != null) "buddy" else "egg")
    val meadow = last?.meadow?.takeIf { it.key == view.sheets.meadow } ?: client.buddyMeadow()
    return stillOf(view, at, sheet, meadow)
}

/** A mood is worth a word for this long. After that the server has not answered for some time, and it may feel otherwise. */
internal const val MOOD_FOR_MS = 2 * 60 * 60_000L

/** Its name, and how it feels, or where it is while it is away from home. */
internal fun BuddyStill.words(nowMs: Long): List<String> = when {
    name.isEmpty() -> listOf("An egg", "waiting to hatch")
    mood.isEmpty() || nowMs - at > MOOD_FOR_MS -> listOf(name)
    else -> listOf(name, place.ifEmpty { BuddyWords.mood(mood) })
}

/**
 * How a widget is filled: a square of [pixel] by [pixel] of the screen's pixels for each of the art's, the part of the
 * meadow that is in it, and the [words] there is room for on the grass under the buddy. They take [across] of the
 * art's pixels.
 */
internal data class BuddyFrame(val pixel: Int, val cut: BuddyCut, val words: List<String>, val across: Int) {
    /** The height of the grass under its feet, in the screen's pixels. */
    val grass: Int get() = (cut.tall - cut.y) * pixel
}

/** The sizes of its name and of the word under it, in sp, and how high a line of each is. */
internal const val NAME_SP = 17f
internal const val MOOD_SP = 12f
private val LINE_DP = listOf(23f, 16f)
/** How wide a letter is, at most, as a part of its size: of a bold name, and of a word in the mono. */
private val LETTER = listOf(0.66f, 0.61f)
private val SP = listOf(NAME_SP, MOOD_SP)

/** What it takes from side to side, and from its feet to the tips of its ears, in its pixels. */
private const val ITS_WIDTH = 32
private const val ITS_HEIGHT = 30
/** The grass above its feet, up to the horizon, where a server does not say how much that is, and that under them in a widget with room. */
private const val BEFORE_IT = 12
private const val GRASS = 0.3f

/**
 * Fills [wide] by [tall] pixels of a screen. The buddy is in the middle, as large as it can be with a little of its
 * meadow around it, and closer by where there is not much room. It is always there from its feet to its ears, and
 * gets a little smaller for its words. Where that is not enough they go, the mood first.
 */
internal fun BuddyMeadow.framed(wide: Int, tall: Int, density: Float, fontScale: Float, words: List<String>): BuddyFrame {
    val roomy = min(wide / 40f, tall / 60f)
    val closeBy = min(3 * density, min(wide / 36f, tall / 44f))
    val whole = min(wide / ITS_WIDTH, tall / (ITS_HEIGHT + 1))
    val largest = min(max(roomy, closeBy).roundToInt(), whole).coerceAtLeast(1)

    fun rowsFor(lines: Int, pixel: Int) = ceil((LINE_DP.take(lines).sum() * fontScale + 10) * density / pixel).toInt()
    val widths = words.zip(LETTER.zip(SP)) { word, (letter, sp) -> word.length * letter * sp * fontScale * density }
    val short = widths.takeWhile { it <= wide - 8 * density }.size
    val under = this.under ?: BEFORE_IT
    val grass = this.tall - turf - under
    fun lines(pixel: Int) = (short downTo 1).firstOrNull { rowsFor(it, pixel) <= min(grass, tall / pixel - ITS_HEIGHT) } ?: 0

    val pixel = (largest downTo ceil(largest * 0.8f).toInt()).maxBy(::lines)
    val fits = lines(pixel)
    val rows = (tall + pixel - 1) / pixel
    val below = max(if (fits == 0) 1 else rowsFor(fits, pixel), min((rows * GRASS).toInt(), rows - ITS_HEIGHT))
    val cut = cut((wide + pixel - 1) / pixel, rows, under = under, below = below, onIt = true)
    return BuddyFrame(pixel, cut, words.take(fits), ceil((widths.take(fits).maxOrNull() ?: 0f) / pixel).toInt())
}

/**
 * The [ground] and nothing else where the words of [frame] go on [art]. What grows there goes as a whole: half a
 * flower beside a word would look like a slip.
 */
private fun mown(art: IntArray, frame: BuddyFrame, ground: Int) {
    val (wide, tall) = frame.cut.wide to frame.cut.tall
    // The buddy and its shade end a row further up.
    val first = frame.cut.y + 1
    val from = frame.cut.x - frame.across / 2 - 1
    val next = ArrayDeque<Int>()
    fun take(x: Int, y: Int) {
        if (x !in 0 until wide || y !in first until tall || art[y * wide + x] == ground) return
        art[y * wide + x] = ground
        next += y * wide + x
    }
    if (frame.words.isNotEmpty()) for (y in first until tall) for (x in from..from + frame.across + 2) take(x, y)
    while (next.isNotEmpty()) next.removeFirst().let { at -> for (dy in -1..1) for (dx in -1..1) take(at % wide + dx, at / wide + dy) }
}

/** A picture: its pixels as `0xAARRGGBB`, [wide] to a row. */
internal class Pixels(val argb: IntArray, val wide: Int, val tall: Int)

/**
 * The most pixels one picture may have. A launcher takes the pictures for all sizes a widget can have, up to four on a
 * phone that folds, in one go, and refuses more than a screen and a half of them.
 */
internal const val PICTURE_MAX = 640_000

/**
 * The picture in [frame], for [wide] by [tall] pixels: as many as that, or in the same shape as many as may be.
 *
 * @param glad it is touched, and at this step of its answer. Null: it is as it was seen.
 */
internal fun BuddyStill.picture(frame: BuddyFrame, wide: Int, tall: Int, glad: Int? = null): Pixels {
    val part = sqrt(PICTURE_MAX.toFloat() / wide / tall)
    val pixel = if (part >= 1) frame.pixel else (frame.pixel * part).toInt().coerceAtLeast(1)
    val w = ceil(wide * pixel / frame.pixel.toFloat()).toInt()
    val h = ceil(tall * pixel / frame.pixel.toFloat()).toInt()
    val meadow = checkNotNull(meadow)
    val art = meadow.still(frame.cut, sheet, if (glad == null) clip else BuddyClips.PETTED, mirrored = right, step = glad ?: 0).also { mown(it, frame, argbOf(meadow.ground)) }
    return Pixels(magnified(art, frame.cut.wide, pixel, w, h), w, h)
}

/** It in its meadow as a square of [px] pixels, close by: for a notification. */
internal fun BuddyStill.portrait(px: Int): Pixels = picture(checkNotNull(meadow).framed(px, px, density = px / 64f, fontScale = 1f, words = emptyList()), px, px)

/**
 * Keeps the last of what was seen, in [file] also for the app's next start. The app, its workers, its widgets and its
 * wallpaper are one process, so [last] is how whatever is being drawn hears of a new one.
 */
internal open class Kept<T : Any>(private val file: File, private val of: KSerializer<T>) {
    private val new = File(file.path + ".new")
    private val turn = Mutex()
    private var read = false
    private val _last = MutableStateFlow<T?>(null)

    /** Null until one was kept, and before the first [load]. */
    val last: StateFlow<T?> = _last.asStateFlow()

    suspend fun load(): T? = turn.withLock {
        if (!read) {
            _last.value = withContext(Dispatchers.IO) { runCatching { json.decodeFromString(of, file.readText()) }.getOrNull() }
            read = true
        }
        _last.value
    }

    /** @param written false: nothing in it is worth a file, and the next start has the one before it */
    suspend fun keep(still: T, written: Boolean = true) = turn.withLock {
        read = true
        _last.value = still
        if (written) withContext(Dispatchers.IO) {
            runCatching {
                new.writeText(json.encodeToString(of, still))
                new.renameTo(file)
            }
        }
        Unit
    }

    suspend fun forget() = turn.withLock {
        read = true
        _last.value = null
        // A process that ended in the middle of [keep] has left the new one there.
        withContext(Dispatchers.IO) { file.delete(); new.delete() }
        Unit
    }

    private companion object { val json = Json { ignoreUnknownKeys = true } }
}

/** The last [BuddyStill]. */
internal class BuddyStills(file: File) : Kept<BuddyStill>(file, BuddyStill.serializer()) {
    /**
     * One look at the server the app talks to. It is not kept when the app has moved to another one meanwhile:
     * that has a look of its own.
     *
     * @param server its address, and the token for it
     */
    suspend fun look(server: suspend () -> Pair<String, String>, nowMs: Long, client: (base: String, token: String) -> HuginnClient) {
        val asked = server()
        val (base, token) = asked
        if (token.isBlank()) return
        val seen = try {
            lookAtBuddy(client(base, token), load(), nowMs)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Away from the server, or that is restarting: what was seen last stays.
            null
        }
        when {
            server() != asked -> Unit
            seen != null -> keep(seen)
            load() == null -> keep(BuddyStill())
        }
    }

    companion object {
        @Volatile private var one: BuddyStills? = null

        /** The app's own. Where it is, no backup takes it along. */
        fun of(context: Context): BuddyStills = one ?: synchronized(this) {
            one ?: BuddyStills(File(context.noBackupFilesDir, "buddy-still.json")).also { one = it }
        }
    }
}
