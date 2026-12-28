package com.silencelen.huginn.wall

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * One wallpaper, and when it is painted: as somebody begins to see it, when there is something else in it, as the home
 * screen's pages are turned, and for the few pictures in which the buddy blinks. Between those nothing happens here, and
 * nothing at all while nobody sees it. All of it on one thread, which is the app's own: only an [art] is made beside that.
 *
 * @param moves whether the buddy may: not in power-saving mode, nor where animations are off
 * @param changed there is another [art]
 * @param glass where the buddy comes up to the glass, on a locked screen. Null: nowhere
 * @param works where an [art] is made. The last one stays until it is ready. Once it is begun it is finished, whether or not somebody still sees it, unless
 * there is another land by then, or another size of the glass. Null: on the thread that paints, at once, which holds that one up
 * @param paint puts what there is now on the glass: [art], as far [aside] as that, what the buddy does over it, [blinks], and that itself where it is [near]
 */
internal class LandWall(
    private val lands: Lands, private val moves: () -> Boolean, private val works: CoroutineScope?, private val changed: () -> Unit = {}, private val glass: LandGlass? = null, private val paint: () -> Unit,
) {
    private data class Screen(val wide: Int, val tall: Int, val density: Float)
    private data class Wanted(val screen: Screen, val shown: LandShown)
    private val screens = MutableStateFlow<Screen?>(null)

    /** What [art] is of, and what the next one is of, which is worked on or lies ready. */
    private var made: Wanted? = null
    private var next: Pair<Wanted, Deferred<LandArt>>? = null
    private val arts = MutableStateFlow<LandArt?>(null)

    /** How far the home screen's pages are turned, and how many there are. */
    private var turned = 0f to 1

    /** Null: there is no screen for it yet. */
    val art: LandArt? get() = arts.value

    /** So many of the screen's pixels of it are to the left of what is seen. */
    var aside = 0
        private set
    var blinks: LandPatch? = null
        private set

    /** The buddy on its way to the glass, or close to it. Null: it is at its place in the land. */
    var near: GlassSpot? = null
        private set

    /**
     * The screen is so large, turned or unfolded, or has another density. Without any size there is none, and nothing is worked on for it.
     * True: there is something else to be painted. [seen] does that, or [soon] where it cannot wait.
     */
    fun fits(wide: Int, tall: Int, density: Float): Boolean {
        screens.value = Screen(wide, tall, density).takeIf { wide > 0 && tall > 0 && density > 0 }
        val now = wanted()
        if (next?.first != now) stops()
        if (now == null || now == made) return false
        if (works == null) puts(now, now.fitted {})
        return true
    }

    /** What there is to be seen by now. Null: nothing, as there is no screen for it. */
    private fun wanted(): Wanted? = screens.value?.let { Wanted(it, lands.shows.value) }

    /** The picture of it. Whatever is wrong with a land, there is one: without it nothing would ever be painted here again. */
    private fun Wanted.fitted(goesOn: () -> Unit): LandArt {
        fun LandShown.fitted() = art(screen.wide, screen.tall, screen.density, goesOn)
        return runCatching { shown.fitted() }.getOrElse { if (it is CancellationException) throw it; shown.picture?.let(lands::spoiled); shown.copy(picture = null).fitted() }
    }

    /** Here is the [art] of [now]. Null: it is something to be seen until there is the right one. */
    private fun puts(now: Wanted?, art: LandArt) {
        arts.value = art
        made = now
        aside = asideNow()
        stands()
        changed()
    }

    /** Works on that one from now on, and on no other. While nobody sees it nobody says either that there is another land: the work looks for that itself. */
    private fun CoroutineScope.begins(now: Wanted): Pair<Wanted, Deferred<LandArt>> {
        stops()
        return (now to async { now.fitted { ensureActive(); if (now != wanted()) throw CancellationException("There is something else to be seen") } }).also { next = it }
    }

    /** The next picture is not of what there is to be seen any more. */
    private fun stops() { next?.second?.cancel(); next = null }

    /** Has the [art] made of what there is to be seen by now, and once that is ready, by then. True: it is another one than before. */
    private suspend fun make(): Boolean {
        while (true) {
            val now = wanted()?.takeIf { it != made }
            if (now == null || works?.isActive == false) { stops(); return false }
            val art = if (works == null) now.fitted {} else {
                val its = next?.takeIf { it.first == now } ?: works.begins(now)
                try {
                    its.second.await()
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    if (next === its) next = null
                    // It was given up for a newer one.
                    if (e is CancellationException) continue else throw e
                }
            }
            // Meanwhile somebody else may have had it, or there is something else to be seen: then it is not this one.
            if (now != made && now == wanted()) { next = null; puts(now, art); return true }
        }
    }

    /**
     * Paints what there is to be seen by now, and is not over before something is on the glass. For its picture it waits, but not for longer than
     * [WAITS_MS]: after that it paints what was there before. Where nothing was, it waits for [FIRST_MS], and then there is the bare land. The right
     * one is finished all the same, and comes as soon as it is ready and somebody sees it.
     */
    fun soon() {
        if (works != null) runBlocking { withTimeoutOrNull(if (art == null) FIRST_MS else WAITS_MS) { make() } }
        if (art == null) wanted()?.let { puts(null, it.copy(shown = it.shown.copy(picture = null)).fitted {}) }
        paint()
    }

    /** Where the buddy is now: in the land, or before it, with its place there empty. */
    private fun stands() {
        // The last picture is one for the screen as that was then.
        near = (made?.screen ?: screens.value)?.let { on -> art?.let { glass?.spot(it, aside, on.wide, on.tall, on.density) } }
        blinks = if (near == null) null else art?.gone
    }

    private fun asideNow(): Int = art?.frame?.aside(turned.first, turned.second) ?: 0

    /**
     * The home screen is turned [part] of the way from its first page to its last one, and each of them is a [step] of that. Of a launcher
     * that does not say, that is nothing, or makes no sense. True: the land is somewhere else now.
     */
    fun turns(part: Float, step: Float): Boolean {
        turned = if (step > 0f && step <= 1f && part in 0f..1f) part to (1 / step).roundToInt() + 1 else 0f to 1
        return asideNow().let { to -> (to != aside).also { aside = to; if (it && near != null) stands() } }
    }

    /** For as long as somebody sees it. */
    suspend fun seen(): Unit = coroutineScope {
        // It may have become dark since somebody saw it last, and the app may talk to another server by now, or to none.
        lands.begins()
        glass?.back()
        // The first picture is painted in any case. What is different before that is there is already in it.
        val first = CompletableDeferred<Unit>()
        launch { combine(screens, lands.shows, ::Pair).collectLatest { if (make() || first.isActive) { stands(); paint(); first.complete(Unit) } } }
        first.await()
        launch { lands.follow() }
        if (glass != null) launch { glass.follow(moves) { val was = near; stands(); if (was != null || near != null) paint() } }
        arts.collectLatest { if (it != null) live(it.steps) }
    }

    /** Nobody sees it any more. Whoever does so next sees the buddy at its place first: the last picture on the glass is that one. */
    fun unseen() { if (glass?.back() == true) { stands(); paint() } }

    /** The buddy, for as long as that picture is there. Where nobody sees it there is nothing to be done. */
    private suspend fun live(steps: List<LandStep>) {
        if (steps.isEmpty()) return
        delay(SOON_MS)
        while (true) {
            if (moves()) for (step in steps) { does(step.patch); delay(step.ms) }
            does(null)
            delay(REST_MS)
        }
    }

    private fun does(patch: LandPatch?) { if (near == null && patch !== blinks) { blinks = patch; paint() } }

    companion object {
        /** So soon after somebody begins to see it the buddy blinks, and so long it stands still after that. */
        const val SOON_MS = 1_500L
        const val REST_MS = 12_000L

        /** So long the thread that paints waits at most for a picture that has to be on the glass now, and so long for the first there is at all. */
        const val WAITS_MS = 400L
        const val FIRST_MS = 1_500L
    }
}
