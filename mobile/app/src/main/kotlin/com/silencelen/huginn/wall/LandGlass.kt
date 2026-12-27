package com.silencelen.huginn.wall

import com.silencelen.huginn.data.BuddySheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What this phone shows where the land is: nothing, as its screen is dark, what somebody has opened, or that it is locked. */
internal enum class GlassScreen { DARK, OPEN, LOCKED }

/**
 * The buddy at the glass of the locked screen: when it comes there, how long it stays, and when it goes back. By which steps is [GlassWay]'s.
 *
 * ⚠ IT ONLY LOOKS, and only while somebody sees the land ([follow]): at the screen, and at what is up on this phone. No server is asked
 * for that, nothing in here can wake the phone, and whatever goes wrong ends with the buddy at its place.
 *
 * @param screen what the screen shows now
 * @param waits the buddy with its sign up, if something waits for its person. It is told which one is at the glass already. Null: nothing does, or nobody knows how it looks with that
 */
internal class LandGlass(private val screen: () -> GlassScreen, private val waits: suspend (BuddySheet?) -> BuddySheet?) {
    private data class Seen(val screen: GlassScreen, val sheet: BuddySheet? = null)
    private val seen = MutableStateFlow(Seen(GlassScreen.OPEN))
    private val opens = Channel<Unit>(Channel.CONFLATED)
    private var way: GlassWay? = null

    /** How it looks now, away from its place in the land. Null: it is there. */
    var look: GlassLook? = null
        private set

    /** For as long as somebody sees the land. @param moves whether it may, as in [LandWall] @param paint it looks otherwise now */
    suspend fun follow(moves: () -> Boolean, paint: () -> Unit) {
        fun looks(so: GlassLook?) { if (so != look) { look = so; paint() } }
        try {
            coroutineScope {
                back()
                while (opens.tryReceive().isSuccess) Unit
                launch { watch() }
                seen.collectLatest { (screen, sheet) ->
                    val its = sheet?.let(::GlassWay)
                    if (its?.still != null) {
                        val from = look?.near ?: 0
                        if (from == 0 && moves()) delay(LandWall.SOON_MS)
                        way = its
                        if (moves()) for (step in its.comes()) if (step.look.near > from) { looks(step.look); delay(step.ms) }
                        for (step in its.stands()) { looks(if (moves()) step.look else its.still); delay(step.ms) }
                    }
                    val near = look?.near ?: return@collectLatest
                    if (screen != GlassScreen.DARK && moves()) for (step in way?.leaves(near).orEmpty()) { looks(step.look); delay(step.ms) }
                    looks(null)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            looks(null)
        } catch (_: LinkageError) {
            looks(null)
        }
    }

    private suspend fun watch() {
        var sheet: BuddySheet? = null
        var asks = 0
        var empty = false
        while (true) {
            val now = screen()
            // What is up is read less often than whether the screen is still locked.
            if (now != GlassScreen.LOCKED) { sheet = null; asks = 0 } else if (asks++ % EACH == 0) {
                val its = waits(sheet)
                // One look may fall into the moment in which something else begins to wait. It goes when the next one finds nothing either.
                if (its != null || empty) sheet = its
                empty = its == null
            }
            seen.value = Seen(now, sheet)
            val next = if (sheet != null || look != null) CLOSE_MS else { asks = 0; if (now == GlassScreen.OPEN) OPEN_MS else SHUT_MS }
            if (withTimeoutOrNull(next) { opens.receive() } != null) {
                // For a moment the system still calls it locked.
                seen.value = Seen(GlassScreen.OPEN)
                sheet = null; asks = 0
                delay(OPENS_MS)
            }
        }
    }

    /** The system says that the locked screen is about to go. */
    fun opens() { opens.trySend(Unit) }

    /** It is at its place at once. True: it was away from there. */
    fun back(): Boolean = (look != null).also { look = null; seen.value = Seen(GlassScreen.OPEN) }

    /** What is painted of it over the land as [art] has that on [wide] by [tall] pixels of a screen, with [aside] of them on its left. Null: it is at its place, or there is no room for another. */
    fun spot(art: LandArt, aside: Int, wide: Int, tall: Int, density: Float): GlassSpot? {
        val (its, now) = (way ?: return null) to (look ?: return null)
        val pixel = art.frame.pixel
        val places = its.places(GlassPlace(pixel, art.home.first * pixel - aside, art.home.second * pixel), wide, tall, density) ?: return null
        return its.spot(now, places[now.near - 1], art.shade)
    }

    companion object {
        /** So often is the screen looked at while the buddy is at the glass or on its way, and at every [EACH]th time what is up. */
        const val CLOSE_MS = 500L
        const val EACH = 4

        /** While the screen is locked or dark and nothing waits, and while it is open: then it goes dark before it is locked again, and nobody sees the land. */
        const val SHUT_MS = 1_000L
        const val OPEN_MS = 5_000L

        /** After the system has said that it opens. */
        const val OPENS_MS = 2_000L
    }
}
