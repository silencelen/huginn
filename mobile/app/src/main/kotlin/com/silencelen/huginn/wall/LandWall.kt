package com.silencelen.huginn.wall

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * One wallpaper, and when it is painted: as somebody begins to see it, when there is something else in it, as the home
 * screen's pages are turned, and for the few pictures in which the buddy blinks. Between those nothing happens here, and
 * nothing at all while nobody sees it. All of it on one thread.
 *
 * @param moves whether the buddy may: not in power-saving mode, nor where animations are off
 * @param changed there is another [art]
 * @param glass where the buddy comes up to the glass, on a locked screen. Null: nowhere
 * @param paint puts what there is now on the glass: [art], as far [aside] as that, what the buddy does over it, [blinks], and that itself where it is [near]
 */
internal class LandWall(private val lands: Lands, private val moves: () -> Boolean, private val changed: () -> Unit = {}, private val glass: LandGlass? = null, private val paint: () -> Unit) {
    private data class Screen(val wide: Int, val tall: Int, val density: Float)
    private var screen: Screen? = null
    private var made: Pair<Screen, LandShown>? = null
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

    /** The screen is so large, turned or unfolded, or has another density. True: there is something else to be painted. */
    fun fits(wide: Int, tall: Int, density: Float): Boolean {
        screen = Screen(wide, tall, density).takeIf { wide > 0 && tall > 0 && density > 0 }
        return make()
    }

    private fun make(): Boolean {
        val now = (screen ?: return false) to lands.shows.value
        if (now == made) return false
        val (on, shown) = now
        fun LandShown.fitted() = art(on.wide, on.tall, on.density)
        // Whatever is wrong with a land, there is a picture: without one nothing would ever be painted here again.
        arts.value = runCatching { shown.fitted() }.getOrElse { shown.picture?.let(lands::spoiled); shown.copy(picture = null).fitted() }
        made = now
        aside = asideNow()
        stands()
        changed()
        return true
    }

    /** Where the buddy is now: in the land, or before it, with its place there empty. */
    private fun stands() {
        near = screen?.let { on -> art?.let { glass?.spot(it, aside, on.wide, on.tall, on.density) } }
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
        make()
        stands()
        paint()
        launch { lands.follow() }
        launch { lands.shows.collect { if (make()) paint() } }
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
    }
}
