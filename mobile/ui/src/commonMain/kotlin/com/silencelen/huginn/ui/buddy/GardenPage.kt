package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenHuginn
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenKin
import com.silencelen.huginn.data.GardenLantern
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.data.GardenRoom
import com.silencelen.huginn.data.GardenSaid
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenStory
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.data.GardenWorkView
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenDressing
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenGlance
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLift
import com.silencelen.huginn.ui.GardenMusic
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.GardenRoast
import com.silencelen.huginn.ui.GardenRocketing
import com.silencelen.huginn.ui.GardenSeek
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStretch
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenThrow
import com.silencelen.huginn.ui.GardenWay
import com.silencelen.huginn.ui.GardenWindow
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.TimeWords
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneVoice
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.around
import com.silencelen.huginn.ui.at
import com.silencelen.huginn.ui.brow
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.houseOf
import com.silencelen.huginn.ui.isAttic
import com.silencelen.huginn.ui.newestParts
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.ui.system.HouseMenu
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.under
import com.silencelen.huginn.ui.waits
import com.silencelen.huginn.ui.walked
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

const val GARDEN_TAG = "garden"

/** What is open at the foot of the garden. */
sealed interface GardenCard {
    /** The buddy itself, which lives in the silo. */
    data object Home : GardenCard

    /** One of the family in its tree. */
    data class Elder(val generation: Int) : GardenCard

    /** One of its days, which has a flower out there. Opened in the [diary], the way back leads there. */
    data class Day(val day: String, val diary: Boolean = false) : GardenCard

    /** What it has written of all of them. */
    data object Diary : GardenCard

    /** Something that was brought home and stands out there. */
    data class Thing(val thing: String) : GardenCard

    /** The same from one of its trips, by the number of that. */
    data class Find(val n: Long) : GardenCard

    /** Something it has built out there, by the server's name for that. */
    data class Build(val id: String) : GardenCard

    /** Something in the room it has on its trips, at this [place] in a part of that: what it is, and what there is to say of it. */
    data class Kept(val place: GardenPlace, val name: String, val words: String) : GardenCard

    /** What it tells of its last trip. */
    data class Story(val story: GardenStory) : GardenCard

    /** What an old one has told them of a day. */
    data class Telling(val telling: GardenTelling) : GardenCard

    /** What the buddy has its rockets for. */
    data class Rockets(val rockets: GardenRockets) : GardenCard

    /** Huginn, while that is there, and what it and the buddy have told each other. */
    data object Huginn : GardenCard

    /** What it would like to make, by the number of that idea: it asks. */
    data class Idea(val seq: Long) : GardenCard

    /** The picture they have just taken ([GardenVisit.print]). */
    data object Print : GardenCard

    /** All that the one of this [generation] has made, bound as a book. */
    data class Book(val generation: Int) : GardenCard

    /**
     * A work, and what the wall says of it before it is here itself.
     *
     * @param part the part of its room it is in, once that is known: it may be far from what is in view
     */
    data class Work(val id: String, val title: String = "", val maker: String = "", val part: Int? = null) : GardenCard
}

/**
 * Where somebody is in the garden, and what they listen to there. The app keeps it, so that they are there again when
 * they come back.
 *
 * @param clock one that only goes forward, also while the device sleeps
 * @param player what this device plays a tune with. Null: it has nothing for that.
 */
@Stable
class GardenVisit(private val clock: () -> Long, player: TunePlayer? = null) {
    /** The room they have gone into, that of a house or the attic over it, or whose door or ladder they stand before. Null: outside. */
    var house: String? by mutableStateOf(null)
        private set

    /** The one they see: [house], as soon as there is something of it to be seen, and until then the one they come from. */
    internal var open: String? by mutableStateOf(null)
        private set

    /** They wait before a door, or at the foot of a ladder. */
    internal val waits: Boolean get() = house != open

    /** What the card at the foot is about. */
    var card: GardenCard? by mutableStateOf(null)
        private set

    /** Opens the card of something they have touched. Whoever stood before a door has thought better of it. */
    fun show(card: GardenCard) {
        house = open
        now(card)
    }

    private fun now(on: GardenCard) {
        // Their hands are free for that, and nothing waits for them behind it.
        puts?.invoke()
        atHand?.ends()
        wish = null
        if (on != GardenCard.Print) print = null
        card = on
        over = false
        if (on is GardenCard.Work) way = Way(on.id)
    }

    /** Closes the card. A door that has not opened by then stays shut. */
    fun close() {
        (card as? GardenCard.Idea)?.let { hear(it.seq) }
        if (card == GardenCard.Print) print = null
        card = null
        house = open
    }

    /** The last picture they have taken here, until it has been looked at, or a while has gone by. */
    var print: GardenPrint? by mutableStateOf(null)
        internal set

    /** The idea they have put away here, or answered: it does not come up again by itself. */
    private var heard: Long? = null
    internal fun hear(idea: Long?) { heard = idea }

    /** The last card has gone by itself just now, and nobody closed it. */
    internal var over = false

    /** Something goes on before their eyes that is to be seen once: an old one says goodbye to its child, or there is a party. */
    var watches by mutableStateOf(false)
        internal set

    /**
     * One of these, [what] it is.
     *
     * @property there they have been taken to it, as it waited to begin
     * @property again so often something has come between while they watched: they are taken to it once more each time
     */
    internal class Once(val what: String) {
        var there by mutableStateOf(false)
        var again by mutableIntStateOf(0)
    }
    private var once: Once? = null

    /** That, as far as they are with it. */
    internal fun once(what: String): Once = once?.takeIf { it.what == what } ?: Once(what).also { once = it }
    internal fun interrupted() { once?.run { there = false; again++ } }

    /** So often they have asked to be taken to it. */
    internal var sent by mutableIntStateOf(0)
        private set

    /** Where the buddy was as they came in there the last time: at home, or out there. Whether they have gone anywhere by themselves since, or have come for something else. */
    private var where: String? = null
    /** What it was at at home as they came in there the last time, or have seen it there since. */
    private var did: String? = null
    private var walked = false
    private var elsewhere = false
    internal fun walks() { walked = true }

    /** They have seen it go there, on its own feet, and are not taken anywhere for that. */
    internal fun sees(at: Whereabouts) { where = at.toString() }
    internal fun sees(trip: Long) { where = "out $trip" }
    internal fun sees(does: String) { did = does }

    /** So often they have come in somewhere else than they were: their view of that begins anew. */
    internal var moved by mutableIntStateOf(0)
        private set

    /**
     * They have come, and the buddy is [at] this place, in its [room] there if that is given, or at what it [does] at home. They
     * come in where it is, if it has gone there since the last time. Not so whoever looks at something, or is in one of the houses: only the [shelters]
     * are where it was. They come in there the next time, then. It may be said twice: what is known at first is of the last time.
     *
     * While it looks out of the [window] of a room at home that is where it is, and they are in no house of their own there.
     */
    internal fun comes(at: String, does: String?, room: String?, shelters: Set<String>, window: GardenWindow? = null) {
        if (card != null || house.let { it != null && it !in shelters && it != brought }) elsewhere = true
        if (walked || elsewhere) return
        // At nothing there it goes about wherever they look.
        val gone = at != where || does != null && does != did || brought != null && brought != window?.room
        where = at
        did = does
        if (!gone) return
        if (house != null) leave()
        middles.remove(null)
        moved++
        // What the view of where they were has said of this visit is over with that, and there is nobody else to take it back.
        along = false
        watches = false
        why = null
        puts = null
        atHand = null
        games = emptyList()
        road = null
        room?.let(::goInto)
        if (window != null) { goTo(window); brought = window.room }
    }

    /** The room they have come in to because it was at its window there. Null: they have gone somewhere by themselves since. */
    private var brought: String? = null

    /** They go in to the buddy at this one, and not to the newest work. Null: to that. */
    internal var window: GardenWindow? by mutableStateOf(null)
        private set

    /** In to the buddy, which looks out of that [window]. */
    internal fun goTo(window: GardenWindow) {
        goInto(window.room)
        middles[window.room] = window.x + 0.5f
        this.window = window
    }

    /** Where they can be taken out there with one press: [home], or else to the buddy. That is on their [left], or on their right. */
    internal data class Road(val home: Boolean, val left: Boolean)

    /** The one there is just now, where it is far from what they see. Null: there is no need of one. */
    internal var road: Road? by mutableStateOf(null)

    /** They have asked for it, and are not there yet. */
    internal var taken: Road? by mutableStateOf(null)
        private set
    internal fun take(road: Road) {
        walked = true
        taken = road
        // Whoever goes home does not want to play out there any more.
        if (road.home && wish?.away == true) wish = null
    }
    internal fun arrives() { taken = null }

    /** It tells them of its trip: that is on a card. False: they look at something else. */
    internal fun tells(story: GardenStory): Boolean {
        if (card == null && house == null) { card = GardenCard.Story(story); over = false }
        return (card as? GardenCard.Story)?.story?.seq == story.seq
    }

    /** The same with what an old one has told them. */
    internal fun tells(telling: GardenTelling): Boolean {
        if (card == null && house == null) { card = GardenCard.Telling(telling); over = false }
        return (card as? GardenCard.Telling)?.telling?.day == telling.day
    }

    /** They look at nothing else than that. */
    internal val attends: Boolean get() = card.let { it == null || it is GardenCard.Telling }

    /** In words what the buddy lights its rockets for, while it does that before their eyes. */
    internal var why: String? by mutableStateOf(null)

    /** The tune the family has played last, as it is heard there. */
    internal var music: GardenMusic? by mutableStateOf(null)

    /** To what there is to be seen once in the garden that [family] has now, from wherever they are. */
    fun goToSight(family: String? = null) {
        family?.let(::with)
        if (house != null) leave() else close()
        // They may have been there already, and have walked on by themselves before it was over.
        rests()
        sent++
    }

    /** It is as if it had not begun to wait yet: so in the morning, after everybody has slept. */
    internal fun rests() { once?.run { there = false; again = 0 } }

    /**
     * Whatever still waits is what they come for the next time, and the buddy is where it lives again. [anew]: they are here
     * still, and only the page is made once more, as on a phone that is turned. What they wish for waits on then.
     */
    internal fun goes(anew: Boolean = false) {
        // What they look at begins once more before them. Whoever has walked on from that stays where they have gone.
        if (anew) { if (!walked) once = null; return }
        once = null
        toLine = false
        wish = null; along = false; wears = null; placed = null; left = null; lay = null; rolled = null
        // What is on the card stays there.
        if (card != GardenCard.Print) print = null
        walked = false
        taken = null
        elsewhere = false
        visits++
    }

    /** They go along with the buddy, until they go somewhere themselves. */
    internal var along = false

    /** When Huginn sat down before their eyes, by their clock, while it and the buddy have not told each other all of it yet. That goes on where a phone is turned meanwhile. */
    internal var met: Long? = null

    /** What they would like to play with it out there, as soon as it can. */
    internal var wish: GardenGame.Kind? by mutableStateOf(null)
        private set

    /** So long that has waited for it, as far as somebody has counted. Where there is no garden to be seen nobody does, nor while the page is made anew: that is added once it is [late]. */
    internal var waited = 0L
    private var until = 0L
    internal fun counted() { until = clock() }
    internal fun late() { waited += (clock() - until).coerceAtLeast(0); counted() }

    /** To the garden, from wherever they are, to play this with the buddy of [family]. */
    fun play(kind: GardenGame.Kind, family: String? = null) {
        family?.let(::with)
        if (house != null) leave() else close()
        later = false
        waited = 0
        counted()
        wish = kind
    }

    /** They are at it, or it could not be. */
    internal fun plays() { wish = null }

    /** The tune with this id, on its guitar: from [keeper], for as long as [scope] is there. Whoever hears it already has heard enough. */
    internal fun hears(tune: String?, keeper: GardenKeeper, tunes: GardenTunes, scope: CoroutineScope) {
        if (tune == null || tunes.on == tune) return tunes.stop()
        scope.launch { keeper.work(tune)?.work?.let { tunes.play(it, scope, TuneVoice.GUITAR) } }
    }

    /** It hangs in the air before them, in nobody's hand: this puts it down. Null: it does not. */
    internal var puts: (() -> Unit)? by mutableStateOf(null)

    /** What can be pressed while they play something with it on its trip. Null: nothing. */
    internal var atHand: GardenAtHand? by mutableStateOf(null)

    /** What they can play with it there now: it is there before them. And whether what they would like waits until it is back from a way of its own. */
    internal var games: List<GardenGame.Kind> by mutableStateOf(emptyList())
    internal var soon: Boolean
        get() = later && wish != null
        set(it) { later = it }
    private var later by mutableStateOf(false)

    /** What they have chosen from its washing line, until the buddy has come and put that on. */
    internal var wears: GardenDressing? by mutableStateOf(null)

    /** They would like to see that line. */
    internal var toLine by mutableStateOf(false)
    internal fun goToLine() {
        if (house != null) leave() else close()
        toLine = true
    }

    /** Where they have put it, the column and the row under its feet: for as long as they are here that is its place. */
    internal var placed: Pair<Int, Int>? by mutableStateOf(null)
        private set

    /** Where its ball lay as they came. Null: nobody knows that yet. */
    internal var lay: Pair<Int, Int>? by mutableStateOf(null)

    /** Where that has come to rest since, thrown to one that did not get up for it. Null: it lies where it lay. */
    internal var rolled: Pair<Int, Int>? by mutableStateOf(null)

    /** What they have taken it away from at home as they did that ([atHome]): it does not go back to that. */
    internal var left: String? by mutableStateOf(null)
        private set

    /** So many times somebody has been here. What they had in their hand as they went is put down [at] a place in a [visit] that is over, away [from] what it was at at home. */
    internal var visits = 0
        private set
    internal fun put(at: Pair<Int, Int>, visit: Int, from: String?) { if (visit == visits) { placed = at; left = from } }

    /** By now it is at this at home. Null: at nothing. */
    internal fun isAt(what: String?) {
        if (what != left) left = null
        if (what == null) did = null
    }

    /** Whether there is a step [back] to be made. */
    val goesBack: Boolean get() = card != null || house != null || puts != null || atHand != null || soon

    /** What the card is about is not there any more. */
    internal fun loses() { card = null; over = true }

    /** Whether the card came up by itself only just now: nobody can have meant that yet. */
    internal var fresh: () -> Boolean = { false }

    /** What it asks about now, if anything: the card for that comes up by itself, outside and where no other is, and goes when it is over. */
    internal fun asks(idea: Long?) {
        if ((card as? GardenCard.Idea)?.let { it.seq != idea } == true) loses()
        if (idea != null && idea != heard && card == null && house == null) { card = GardenCard.Idea(idea); over = false }
    }

    /** Where they are in its diary. */
    internal var page = ScrollState(Int.MAX_VALUE)
        private set

    /** Opens the diary of the one that [family] has now, at the last day, out in the garden. */
    fun read(family: String? = null) {
        family?.let(::with)
        if (house != null) leave()
        page = ScrollState(Int.MAX_VALUE)
        now(GardenCard.Diary)
    }

    /** What is heard in the music hall. */
    val tunes: GardenTunes? = player?.let(::GardenTunes)

    /** Nobody is there to listen any more. */
    fun quiet() { tunes?.stop() }

    /** The last work that was here whole. */
    private var seen: GardenWorkView? by mutableStateOf(null)

    /** What there is to be seen on the card of [on]: until the next one is here the last one, unless the wall has said already what the next is called. */
    internal fun shown(on: GardenCard.Work): GardenWorkView? = seen?.takeIf { it.work.id == on.id || on.title.isEmpty() }

    /** [work] is here: its card says all there is of it, and it is known where it hangs. In another room of the same house: they go there. */
    internal fun has(work: GardenWorkView) {
        val on = (card as? GardenCard.Work)?.takeIf { it.id == work.work.id } ?: return
        seen = work
        card = on.copy(title = work.work.title, maker = work.work.maker, part = work.part)
        if (work.room.isNotEmpty() && house?.let(::houseOf) == houseOf(work.room)) house = work.room
    }

    /** The work on the card should have been here by now. */
    internal var late = false

    /** From the work that is seen close to the one on its left or right. Whoever has waited long for it has it asked for [again]. False: there is none close. */
    internal fun step(by: Int, again: () -> Unit): Boolean {
        val on = card as? GardenCard.Work ?: return false
        val here = shown(on)
        (if (by < 0) here?.before else here?.after)?.takeIf { it != on.id }?.let { now(GardenCard.Work(it)) }
        if (late) again()
        return true
    }

    /** The wall is to go to the work [id]: once, and only until somebody goes along by themselves. */
    internal class Way(val id: String) { var over = false }

    internal var way: Way? by mutableStateOf(null)
        private set

    internal val middles = HashMap<String?, Float>()
    internal val paint = GardenPaint()

    fun goInto(house: String) {
        // The newest work is what they come for, each time.
        middles.remove(house)
        window = null
        brought = null
        if (this.house != house) { quiet(); open = null }
        wish = null
        // This first: outside and with no card open, the buddy could ask something.
        this.house = house
        card = null
    }

    /** Up a ladder or down one, into another [room] of the same house, where whoever plays a tune is heard still. */
    fun climb(room: String) {
        card = null
        // Down there they are where they went up. Up there it is the ladder again they come out of.
        if (isAttic(room)) middles.remove(room)
        house = room
    }

    /** There is something behind the door of [house] now. */
    internal fun opens(house: String) { if (this.house == house) open = house }

    /** Nothing of the room of [house] is here any more, for now: they are before its door again, and hear nothing of it. */
    internal fun shuts(house: String) { if (open == house) { open = null; quiet() } }

    /** [house] has no room to go into, or not any more. What is on the card is close where they are then as well. */
    internal fun hasNoRoom(house: String) {
        if (this.house != house) return
        if (open == house) open = null
        this.house = open
        if (open == null) quiet()
    }

    /** To [work], which [family] has made, from wherever they are: its card is open at once, and they go in as soon as its room is there to be seen. */
    fun goTo(work: BuddyWork, family: String?) {
        family?.let(::with)
        // Something new is never up in the attic.
        if (house != work.building) { if (house?.let(::houseOf) == work.building) climb(work.building) else goInto(work.building) }
        now(GardenCard.Work(work.id, work.title))
    }

    /** Outside again. */
    fun leave() {
        card = null
        house = null
        open = null
        brought = null
        quiet()
    }

    /**
     * One step back: whatever hangs in the air comes down, what they play is over, and what waits to be played is not wanted any more, from
     * a day to the diary it was opened in, from the card, then down the ladder, then out of the house. False: there is nowhere to go back to here.
     */
    fun back(): Boolean {
        val here = house
        puts?.let { it(); return true }
        atHand?.let { it.ends(); return true }
        if (soon) { wish = null; return true }
        if (card is GardenCard.Idea && fresh()) return true
        if ((card as? GardenCard.Day)?.diary == true) card = GardenCard.Diary else if (card != null) close() else if (here == null) return false else if (isAttic(here)) climb(houseOf(here)) else leave()
        return true
    }

    private var family: String? = null

    /** In whose garden this is: another family's begins outside. The same server by another address is the same garden. */
    internal fun with(family: String) {
        if (this.family != null && this.family != family) {
            leave()
            heard = null
            where = null
            goes()
            seen = null
            music = null
            met = null
            way = null
            middles.clear()
            paint.clear()
        }
        this.family = family
    }
}

/**
 * The garden: one long meadow somebody walks along, with the family in its tree, and a room behind every door.
 *
 * The buddy comes along. A tap on it pets it, and so does one on an elder; one on the silo, where it lives, says how
 * it is and what can be done with it; one on a house goes in, and there one on a work brings it close. What it has
 * made since they were here it takes to its house, and a flag is up on that until they have seen it there.
 *
 * @param playing false while nobody can see it, or nothing is to move ([BuddySprite])
 * @param still nothing is to move here, whoever sees it
 * @param here what this device itself has to offer about it, for the end of its menu
 * @param onNotNow the egg is left alone, and out of the way
 * @param onPlayed they have played this with it
 * @param now a clock that only goes forward, for its steps
 * @param talks what it said is shown here
 * @param atDesk this is a computer: the arrow keys go along from the first moment
 * @param anew whoever leaves this just now is back in a moment, and has not gone anywhere: their phone has been turned
 * @param sounds has it heard how it is there, and what they see of the buddy
 * @param foot keeps the card at the foot off the part of the lower edge that the glass itself needs
 * @param before so often the server had answered as they opened this: what is here first may be from the last time they were. Null: as often as by now
 */
@Composable
fun GardenPage(
    buddy: StateFlow<BuddyState>,
    keeper: GardenKeeper,
    visit: GardenVisit,
    playing: StateFlow<Boolean>,
    still: Boolean,
    verbs: BuddyVerbs,
    here: List<HouseMenuItem>,
    onPet: () -> Unit,
    onActed: (Long) -> Unit,
    onNotNow: () -> Unit,
    now: () -> Long,
    nowMs: Long,
    minutesLeftToday: Int,
    modifier: Modifier = Modifier,
    talks: Boolean = true,
    atDesk: Boolean = false,
    foot: Modifier = Modifier,
    onPlayed: (GardenPlayed) -> Unit = {},
    anew: () -> Boolean = { false },
    sounds: GardenSounds? = null,
    before: Int? = null,
    attended: Boolean = true,
) {
    val garden by keeper.state.collectAsState()
    val present = rememberUpdatedState(attended)
    LaunchedEffect(buddy, visit) { buddy.mapNotNull { it.view?.family }.collect(visit::with) }
    // What they have chosen from its line it wears also where they are gone before it was there.
    val dress by rememberUpdatedState(verbs.dress)
    DisposableEffect(visit) { onDispose { if (!anew()) visit.wears?.let { dress(it.piece) }; visit.goes(anew()) } }
    DisposableEffect(sounds) { onDispose { sounds?.here(null) } }
    // It asks by itself, where its words are shown. Not while an old one waits to say goodbye, or there is to be a party:
    // that is before this. So are its rockets, but for where nothing moves: there they stand until somebody presses them.
    LaunchedEffect(buddy, keeper, visit, talks, still) {
        combine(
            buddy.map { it.asks?.seq?.takeIf { talks } }, keeper.state.map { it.garden?.run { handover != null || party?.now == true || cake?.now == true || story?.now == true || outing?.now == true || lights || !still && it.rocketsThere() != null || telling != null || huginn?.now == true } == true },
            snapshotFlow { Triple(visit.watches, visit.card, visit.house) },
        ) { idea, waits, (watches, card) -> idea.takeIf { !watches && (!waits || (card as? GardenCard.Idea)?.seq == idea) } }.collect(visit::asks)
    }
    // They come in where it is. What is here first may be from the last time they were: how it is by now is known a moment later.
    val where = garden.whereabouts()
    val reads = remember { before ?: garden.reads }
    remember(garden.garden != null, garden.reads > reads) {
        if (garden.garden != null) visit.comes(where.toString(), garden.atHome(), (where as? Whereabouts.Inside)?.on?.shelter, garden.shelters(), garden.atWindow(buddy.value))
    }
    // A day falls off the end of them, and a thing or one of the family can be gone. An empty card would stay, and be in the way of the next.
    val lost = garden.garden?.let { all ->
        when (val on = visit.card) {
            is GardenCard.Day -> all.days.none { it.day == on.day }
            is GardenCard.Thing -> all.home.none { it.thing == on.thing }
            is GardenCard.Find -> all.finds.none { it.n == on.n }
            is GardenCard.Build -> all.builds.none { it.id == on.id }
            is GardenCard.Elder -> all.family.none { it.generation == on.generation }
            is GardenCard.Book -> all.family.none { it.generation == on.generation }
            GardenCard.Huginn -> all.huginn == null
            else -> false
        }
    } == true
    visit.house?.let { key(it) { Door(it, garden, keeper, visit) } }
    // A tune goes on when its card is closed, and ends with the page. So does whatever is made for them.
    val scope = rememberCoroutineScope()
    val making = remember(scope) { Making(scope) }
    // The arrow keys are heard, and again once what had the keyboard is gone: a card, or a house. While glass is being
    // touched nothing has it; to a computer a click is a touch as well, and takes nothing away.
    val keys = remember { GardenKeys() }
    keys.still = still
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    val hears = atDesk || input.inputMode != InputMode.Touch
    // ⚠ NOT WHEN A CARD GOES BY ITSELF, unless that had it: somebody may be writing somewhere else in the window.
    val inCard = remember { booleanArrayOf(false) }
    // What was on it goes in the same moment, and the keyboard with that: by then nobody knows any more that it was there.
    val wasIn = remember(lost) { lost && inCard[0] }
    LaunchedEffect(lost) { if (lost) { visit.loses(); if (wasIn && hears) focus.requestFocus() } }
    // ⚠ WHAT COMES AND GOES BY ITSELF IN HERE HAS IT ONLY WHILE IT IS SOMEWHERE IN HERE: somebody may be writing over the garden.
    val inPage = remember { booleanArrayOf(false) }
    val comes = remember { booleanArrayOf(true) }
    // Whoever leaves a house has done that. A door opens when there is something behind it, and shuts when there is not.
    val within = remember(visit.open) { inPage[0] }
    LaunchedEffect(visit.open) { if (hears && !comes[0] && visit.card == null && (visit.house == null || within)) focus.requestFocus() }
    LaunchedEffect(visit.card == null, hears) {
        // Whoever comes back to a card has the keys here as well.
        if (hears && (comes[0] || visit.card == null && (!visit.over || inCard[0]))) focus.requestFocus()
        comes[0] = false
        visit.over = false
    }
    // From a line of the diary to the card of that day, or once the buddy's question is answered on its own card: what had
    // it is not there any more.
    val onCard = remember { FocusRequester() }
    val asks by remember(buddy) { buddy.map { it.view?.idea?.seq } }.collectAsState(null)
    val had = remember(visit.card, asks) { inCard[0] }
    LaunchedEffect(visit.card, asks) {
        if (visit.card == null || !had) return@LaunchedEffect
        // Only by the next frame it is known to be gone.
        withFrameNanos { }
        if (!inCard[0]) runCatching { onCard.requestFocus() }
    }
    // What the card and what is under it take of the view, and whether something of the room that is in it is not here.
    val taken = remember { mutableIntStateOf(0) }
    val lacks = remember { mutableStateOf(false) }
    val told = remember { mutableStateOf<String?>(null) }
    // A click beside what has the keyboard takes it from that, and gives it to nobody: then it is the garden's.
    val heard by rememberUpdatedState(hears)
    val heir: (() -> Boolean) -> Unit = remember(scope) { { gone -> scope.launch { withFrameNanos { }; if (gone() && heard) focus.requestFocus() } } }
    BoxWithConstraints(
        modifier.fillMaxSize().testTag(GARDEN_TAG).onKeyEvent { keys.read(it) || keys.plays(it) || !(inCard[0] && it.key == Key.Tab) && keys.on(it) }
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Final).type == PointerEventType.Release && heard && !inPage[0]) focus.requestFocus() }
            }
            .onFocusChanged { inPage[0] = it.hasFocus }.focusRequester(focus).focusProperties { canFocus = atDesk || input.inputMode != InputMode.Touch }.focusable(),
    ) {
        val tall = constraints.maxHeight
        val lens = remember { GardenLens() }
        val layer = rememberGraphicsLayer()
        AsDrawn { CompositionLocalProvider(LocalGardenLens provides lens, LocalHeir provides heir) { Box(Modifier.fillMaxSize().seenBy(lens, layer)) {
            Crossfade(visit.open to visit.moved, animationSpec = if (still) snap() else tween(DOOR_MS)) { (house, moved) ->
                // An egg that is hatched by a key is not there any more to hear the next one.
                val hatch = { if (hears) focus.requestFocus(); verbs.hatch() }
                val hands = Hands(buddy, playing, now, keys, still, free = { (tall - taken.intValue).takeIf { visit.card == null || taken.intValue > 0 } }, lacks, onPet, onActed, hatch, onPlayed, keep = { if (hears && inPage[0]) focus.requestFocus() }, back = { if (hears) focus.requestFocus() }, anew, sounds, verbs.dress, attended = { present.value })
                if (house == null) Outside(garden, keeper, visit, hands, nowMs) { visit.moved == moved } else key(house) { Room(house, garden, keeper, visit, hands) }
            }
        } } }
        AsDrawn { GardenFlash(lens, still) }
        // With a card open that says so itself.
        if (late(true.takeIf { lacks.value || visit.waits && visit.card == null }))
            Note(LATE, "late", MaterialTheme.typography.bodySmall, PaddingValues(Scale.s12, Scale.s8), Modifier.align(Alignment.TopCenter).padding(horizontal = CAMERA).padding(Scale.s12))
        else if (visit.open == null || visit.open in garden.shelters()) {
            val name = buddy.collectAsState().value.view?.buddy?.name.orEmpty()
            Today(garden.garden?.run { today.let(GardenWords::today) ?: outing?.takeIf { it.now || where !is Whereabouts.Home }?.let { GardenWords.outing(name, it, garden.land?.weather) } }, told, still, Modifier.align(Alignment.TopCenter).padding(horizontal = CAMERA))
        }
        // With a card at the foot there is less to be seen of it, and with something in their hand they have none free.
        val camera = visit.card == null && !visit.waits && visit.puts == null
        val onCamera = remember { booleanArrayOf(false) }
        // As it goes this is known still, and what had the keyboard is not there any more a moment later.
        val gone = remember(camera) { !camera && onCamera[0] }
        LaunchedEffect(gone) { if (gone && hears) focus.requestFocus() }
        if (camera) GardenCamera(
            visit, lens, layer, buddy.collectAsState().value.view?.buddy?.name ?: GardenWords.TITLE, TimeWords.day(nowMs, 0, localTimeFormat(nowMs)), still,
            Modifier.align(Alignment.TopEnd).onFocusChanged { onCamera[0] = it.hasFocus },
        )
        val card = visit.card
        val put = visit.puts == null
        // As it goes this is known still, and what had the keyboard is not there any more a moment later.
        val held = remember(put) { put && inPage[0] }
        LaunchedEffect(put) { if (held && hears) focus.requestFocus() }
        visit.puts?.let { puts ->
            val button = remember { FocusRequester() }
            Button(puts, Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s16).heightIn(min = 48.dp).focusRequester(button).testTag("$GARDEN_TAG.puts")) { Text("Put it down here") }
            LaunchedEffect(Unit) { if (hears && inPage[0]) button.requestFocus() }
        }
        visit.atHand?.takeIf { card == null && visit.open == null }?.let { AtHand(it, takes = { hears && inPage[0] }, Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s16)) }
        val free = card == null && visit.open == null && !visit.waits && visit.puts == null && !visit.watches
        val road = visit.road.takeIf { free }
        // With the menu open there is in it what there was: the buddy may go out of view meanwhile.
        val menu = remember { mutableStateOf(false) }
        val offered = remember { arrayOf(emptyList<GardenGame.Kind>()) }
        if (!menu.value) offered[0] = visit.games
        val games = offered[0].takeIf { free && visit.wish == null }.orEmpty()
        val (onRoad, onGames) = remember { booleanArrayOf(false) to booleanArrayOf(false) }
        // They go by themselves as well: whoever has just come to one with the keyboard has that still. While this is asked it is there.
        val lost = remember(road == null, games.isEmpty()) { road == null && onRoad[0] || games.isEmpty() && onGames[0] }
        LaunchedEffect(lost) { if (lost) focus.requestFocus() }
        if (road != null || games.isNotEmpty() || free && visit.soon) AsDrawn {
            Beside(Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s16)) {
                if (road != null) WayThere(road, buddy.collectAsState().value.view?.buddy?.name.orEmpty(), Modifier.onFocusChanged { onRoad[0] = it.hasFocus }) {
                    // The button is about to go, and the keyboard with it.
                    if (hears) focus.requestFocus()
                    visit.take(road)
                }
                if (games.isNotEmpty()) PlayThere(games, menu, Modifier.onFocusChanged { onGames[0] = it.hasFocus }) {
                    if (hears) focus.requestFocus()
                    visit.play(it)
                } else if (visit.soon) Note(GardenWords.SOON, "soon", MaterialTheme.typography.bodyMedium, PaddingValues(Scale.s16, Scale.s12))
            }
        }
        visit.why?.takeIf { card == null && visit.open == null }?.let {
            // On a phone that is turned there is little room under the feet of the buddy.
            Note(it, "why", MaterialTheme.typography.bodyMedium, PaddingValues(Scale.s16, Scale.s8), Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s12))
        }
        // What was on it stays on it while it goes.
        val last = remember { arrayOfNulls<GardenCard>(1) }
        if (card != null) last[0] = card
        val about = when (val on = last[0]) {
            is GardenCard.Work -> on.title.ifEmpty { visit.shown(on)?.work?.title ?: "A work" }
            is GardenCard.Elder -> garden.garden?.family?.firstOrNull { it.generation == on.generation }?.name.orEmpty()
            is GardenCard.Day -> dayName(on.day, nowMs)
            is GardenCard.Thing -> garden.garden?.home?.firstOrNull { it.thing == on.thing }?.let(GardenWords::thing).orEmpty()
            is GardenCard.Find -> garden.garden?.finds?.firstOrNull { it.n == on.n }?.let(GardenWords::find).orEmpty()
            is GardenCard.Kept -> on.name
            is GardenCard.Build -> garden.garden?.builds?.firstOrNull { it.id == on.id }?.name.orEmpty()
            is GardenCard.Story -> GardenWords.STORY
            is GardenCard.Telling -> GardenWords.tells(on.telling, dayOf(on.telling, nowMs))
            is GardenCard.Rockets -> GardenWords.ROCKETS
            GardenCard.Huginn -> GardenWords.HUGINN
            GardenCard.Diary -> GardenWords.DIARY
            is GardenCard.Idea -> BuddyWords.idea(buddy.value.view)
            GardenCard.Print -> GardenWords.picture(visit.print?.name.orEmpty())
            is GardenCard.Book -> GardenWords.book(garden.garden?.family?.firstOrNull { it.generation == on.generation }?.name.orEmpty())
            GardenCard.Home, null -> buddy.value.view?.buddy?.name.orEmpty()
        }
        AnimatedVisibility(
            card != null,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { taken.intValue = it.height }.onFocusChanged { inCard[0] = it.hasFocus }.focusRequester(onCard).then(foot),
            enter = if (still) fadeIn(snap()) else slideInVertically(tween(CARD_MS)) { it } + fadeIn(tween(CARD_MS)),
            exit = if (still) fadeOut(snap()) else slideOutVertically(tween(CARD_MS)) { it } + fadeOut(tween(CARD_MS)),
        ) {
            // ⚠ What is not here any more says no size of its own: the garden would be covered for good after the first card.
            DisposableEffect(Unit) { onDispose { taken.intValue = 0 } }
            Surface(
                // Its menu, and what the buddy has said, stand out from it: they are a tier above.
                color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(Scale.radiusSheet), shadowElevation = 3.dp,
                // Named as a pane is: whoever does not see it come is told.
                modifier = Modifier.padding(Scale.s12).widthIn(max = 560.dp).fillMaxWidth()
                    .heightIn(max = (this@BoxWithConstraints.maxHeight * CARD_PART).coerceAtLeast(CARD_LEAST * LocalDensity.current.fontScale))
                    .semantics { paneTitle = about }.testTag("$GARDEN_TAG.card"),
            ) {
                CompositionLocalProvider(LocalGardenKeys provides keys) { when (val on = last[0]) {
                    is GardenCard.Work -> WorkCard(on, keeper, visit, garden.garden?.rooms, garden.news.any { it.id == on.id }, nowMs) { visit.tunes?.play(it, scope) }
                    is GardenCard.Elder -> garden.garden?.family.orEmpty().let { all ->
                        all.firstOrNull { it.generation == on.generation }?.let { ElderCard(it, all.firstOrNull { next -> next.generation == it.generation + 1 }?.name, nowMs, visit::close) { visit.show(GardenCard.Book(on.generation)) } }
                    }
                    is GardenCard.Book -> garden.garden?.family?.firstOrNull { it.generation == on.generation }?.let { BookCard(it, keeper, making, visit::close) }
                    is GardenCard.Day -> DayCard(on, garden.garden?.days.orEmpty(), nowMs, visit, buddy.collectAsState().value.view?.town?.credit.orEmpty())
                    is GardenCard.Thing -> garden.garden?.home?.firstOrNull { it.thing == on.thing }?.let { ThingCard(it, nowMs, visit::close) }
                    is GardenCard.Find -> garden.garden?.finds?.firstOrNull { it.n == on.n }?.let { FindCard(it, nowMs, visit::close) }
                    is GardenCard.Kept -> KeptCard(on, visit::close)
                    is GardenCard.Build -> garden.garden?.builds?.firstOrNull { it.id == on.id }?.let { BuildCard(it, visit::close) }
                    is GardenCard.Story -> StoryCard(on.story, visit::close)
                    is GardenCard.Telling -> TellingCard(on.telling, nowMs, visit::close)
                    is GardenCard.Rockets -> RocketsCard(on.rockets, visit::close)
                    GardenCard.Huginn -> {
                        // As it leaves what it has told is on the card until that is gone.
                        val told = remember { arrayOfNulls<GardenHuginn>(1) }
                        garden.garden?.huginn?.let { told[0] = it }
                        told[0]?.let { HuginnCard(it, garden.tales, visit::close) }
                    }
                    GardenCard.Diary -> DiaryCard(garden.garden?.days.orEmpty(), buddy.collectAsState().value, playing, nowMs, visit)
                    is GardenCard.Idea -> {
                        // What it asked is on the card until that is gone.
                        val asked = remember { arrayOfNulls<BuddyIdea>(1) }
                        buddy.collectAsState().value.view?.idea?.takeIf { it.seq == on.seq }?.let { asked[0] = it }
                        asked[0]?.let { IdeaCard(it, visit, verbs.idea) }
                    }
                    GardenCard.Home -> HomeCard(buddy, garden, nowMs, minutesLeftToday, verbs, here, onNotNow, visit, talks)
                    GardenCard.Print -> remember { visit.print }?.let { PrintCard(it, making, visit::close) }
                    null -> {}
                } }
            }
        }
    }
}

/** So much on each side of what is written at the top is the camera's, which is in the corner there. */
private val CAMERA = 60.dp

/** A button at the foot of the garden, as the pill that leads to the end of a conversation. */
@Composable
private fun Pill(tag: String, modifier: Modifier, onPress: () -> Unit, content: @Composable RowScope.() -> Unit) = FilledTonalButton(
    onPress, modifier.heightIn(min = 48.dp).testTag("$GARDEN_TAG.$tag"),
    colors = ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface),
    border = BorderStroke(1.dp, LocalHuginnColors.current.outlineHairline), content = content,
)

/** What is at the foot, side by side. Where there is no room for that, as with large letters, one is under the other. */
@Composable
private fun Beside(modifier: Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { all, room ->
    val gap = Scale.s8.roundToPx() * (all.size - 1).coerceAtLeast(0)
    val fits = all.sumOf { it.maxIntrinsicWidth(Constraints.Infinity) } + gap <= room.maxWidth
    val put = all.map { it.measure(room.copy(minWidth = 0, minHeight = 0)) }
    val (wide, tall) = (put.maxOfOrNull { it.width } ?: 0) to (put.maxOfOrNull { it.height } ?: 0)
    var at = 0
    if (fits) layout(put.sumOf { it.width } + gap, tall) { put.forEach { it.place(at, (tall - it.height) / 2); at += it.width + Scale.s8.roundToPx() } }
    else layout(wide, put.sumOf { it.height } + gap) { put.forEach { it.place((wide - it.width) / 2, at); at += it.height + Scale.s8.roundToPx() } }
}

/** What there is to play with the buddy where it is on its trip: one of these [games], from a [menu]. */
@Composable
private fun PlayThere(games: List<GardenGame.Kind>, menu: MutableState<Boolean>, modifier: Modifier, onPlay: (GardenGame.Kind) -> Unit) = Box {
    var open by menu
    DisposableEffect(Unit) { onDispose { menu.value = false } }
    Pill("play", modifier, { open = true }) { Text(GardenWords.PLAY, Modifier.padding(horizontal = Scale.s4)) }
    HouseMenu(open, { open = false }, games.map { HouseMenuItem(GardenWords.play(it)) { open = false; onPlay(it) } })
}

/** What can be pressed while one of these goes on. Whoever uses a keyboard has it on the first of them. */
@Composable
private fun AtHand(it: GardenAtHand, takes: () -> Boolean, modifier: Modifier) = AsDrawn {
    val button = remember(it) { FocusRequester() }
    Beside(modifier) {
        val main = it.first ?: it.enough
        main?.let { (words, press) -> Pill("hand", Modifier.focusRequester(button), press) { Text(words) } }
        it.enough?.takeIf { it !== main }?.let { (words, press) -> Pill("enough", Modifier, press) { Text(words) } }
    }
    LaunchedEffect(it) { if (takes()) button.requestFocus() }
}

/** A button that takes somebody home, or to the buddy called [name]: that is far from here, where its arrow points. */
@Composable
private fun WayThere(road: GardenVisit.Road, name: String, modifier: Modifier, onPress: () -> Unit) = AsDrawn {
    Pill("road", modifier, onPress) {
        if (road.left) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = null)
        Text(if (road.home) GardenWords.HOME else GardenWords.to(name), Modifier.padding(horizontal = Scale.s4))
        if (!road.left) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
    }
}

/** What today is called, for a moment as somebody comes to the garden, and again when it is another day: not once they have been [told], as they come out of a house. Null: there is nothing to say of it. */
@Composable
private fun Today(name: String?, told: MutableState<String?>, still: Boolean, modifier: Modifier) {
    LaunchedEffect(name) { if (name != null) { delay(TODAY_MS); told.value = name } }
    AnimatedVisibility(name != null && told.value != name, modifier, enter = fadeIn(snap()), exit = fadeOut(if (still) snap() else tween(CARD_MS))) {
        Note(name.orEmpty(), "today", MaterialTheme.typography.titleSmall, PaddingValues(Scale.s16, Scale.s8), Modifier.padding(Scale.s12))
    }
}

/** A few words over the garden, for a while. A finger there is one on the garden, and pulls at that: on a Surface it would be on nothing. */
@Composable
private fun Note(words: String, tag: String, style: TextStyle, room: PaddingValues, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Scale.radiusSheet)
    Box(modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.$tag").shadow(3.dp, shape).background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)) {
        Text(words, color = MaterialTheme.colorScheme.onSurface, style = style, modifier = Modifier.padding(room))
    }
}

private const val TODAY_MS = 6_000L

/** Whether [what] somebody waits for should have been here by now. Null: they wait for nothing. */
@Composable
internal fun late(what: Any?): Boolean {
    var late by remember(what) { mutableStateOf(false) }
    LaunchedEffect(what) { if (what != null) { delay(LATE_MS); late = true } }
    return late
}

private const val LATE_MS = 2_000L
internal const val LATE = "This server has not answered yet"

/** Whoever has something new in view for this long has seen it. */
private const val SEEN_MS = 1_000L

/** A door takes this long, and the card at the foot, with the wall that makes room for it. */
private const val DOOR_MS = 240
internal const val CARD_MS = 200

/** The card takes this much of the view at most, or as much as it needs for more than its name where that is less. */
private const val CARD_PART = 0.62f
private val CARD_LEAST = 200.dp

/** What both kinds of places are given to touch and to move with. */
@Stable
private class Hands(
    val buddy: StateFlow<BuddyState>,
    val playing: StateFlow<Boolean>,
    val now: () -> Long,
    val keys: GardenKeys,
    val still: Boolean,
    /** The pixels of the view, from its upper edge down, that the card at the foot leaves. Null: there is one, and how tall it is nobody knows yet. */
    val free: () -> Int?,
    /** Something in the view is not here yet. */
    val lacks: MutableState<Boolean>,
    val onPet: () -> Unit,
    val onActed: (Long) -> Unit,
    val onHatch: () -> Unit,
    val onPlayed: (GardenPlayed) -> Unit,
    /** The page has the keyboard again, where one is used: what had it is about to go. */
    val keep: () -> Unit,
    /** The same once that has gone: whoever says so has seen that it had the keyboard. */
    val back: () -> Unit,
    /** All of this goes just now, and is made once more in a moment. */
    val anew: () -> Boolean,
    val sounds: GardenSounds?,
    val dress: (String?) -> Unit,
    /** Somebody is there: the window alone can be open for hours. */
    val attended: () -> Boolean,
)

/** How it is [around] them in this place is heard, for as long as it is the one they see: as a door opens there are two of them. */
@Composable
private fun Hands.Hears(here: () -> Boolean, around: () -> GardenAround) {
    val now by rememberUpdatedState(around)
    val open by rememberUpdatedState(here)
    if (sounds != null) LaunchedEffect(sounds) { snapshotFlow { if (open()) now() else null }.collect { if (it != null) sounds.here(it) } }
}

// ------------------------------------------------------------ outside

/** Who lived here until the one there is now hatched, as it looked then, and where it was. */
private class Before(val generation: Int, val sheet: BuddySheet, val stroll: GardenStroll)

/** [what] there is to be seen out here once: whoever comes for that has column [look] in the middle, and [all] of that in view where it says so, and the buddy is [at] that place. It is in any light, or only in the [night]'s. */
private data class Sight(val what: String, val look: Int, val at: Pair<Int, Int>, val night: Boolean = false, val all: IntRange? = null)

/**
 * The garden itself.
 *
 * @param isNow this is the view of where they are. ⚠ AS THEY COME IN SOMEWHERE ELSE THERE ARE TWO for as long as the old one
 *   takes to fade: what that says of the visit then would be said of the new one, and nothing of theirs is its to use up.
 */
@Composable
private fun Outside(garden: GardenState, keeper: GardenKeeper, visit: GardenVisit, hands: Hands, nowMs: Long, isNow: () -> Boolean) {
    val land = garden.land ?: return
    val state by hands.buddy.collectAsState()
    val ring = Color(argbOf(land.ink))
    val view = state.view
    val name = view?.buddy?.name.orEmpty()
    val outing = garden.garden?.outing
    val where = garden.whereabouts()
    // Out there it is where it does what it does, whatever this picture says still.
    val stand = (where as? Whereabouts.Out)?.at ?: land.stand.place() ?: (land.wide / 2 to land.line)
    // And at home it is where it builds something, while it does. Is it in one of its houses it goes in there, wherever somebody has put it down.
    val window = garden.atWindow(state)
    val inTo = garden.doorTo(window, keeper)
    val doing = inTo?.let { There(it, emptyList(), emptyList(), right = false, emptyMap()) } ?: garden.doing(state, visit)
    val does = garden.atHome()
    LaunchedEffect(does) { if (isNow()) visit.isAt(does) }
    val stroll = remember(view?.buddy?.generation) { GardenStroll(hands.now) }
    // Huginn, where it is there or on its way, and all of the two while the buddy is with it. What is here first may be from another
    // evening: nobody sees it come or leave before the garden has said so again.
    val perch = garden.perch()
    val huginn = remember(visit) { HuginnHere(visit) }
    val two = doing?.takeIf { garden.garden?.busy?.does == GardenBusy.TALKS }?.let { perch?.both(it.at.first) }
    // The old ones it plays music with, and all of those while it does: they are seen at once, where there is room for that.
    val band = garden.band()
    val group = two ?: band?.takeIf { doing != null }?.all
    var old by remember { mutableIntStateOf(if (keeper.age(garden) > OLD_MS) garden.reads else -1) }
    // There may be a newer one by the time they look again, and what they see first is as old as it was all the same.
    val shown by rememberUpdatedState(garden)
    LaunchedEffect(hands.playing) {
        hands.playing.drop(1).collect { if (it) for (was in listOf(shown, keeper.state.value)) if (keeper.age(was) > OLD_MS) old = maxOf(old, was.reads) }
    }
    // An old one stays where it was when its egg hatched, until it leads its child away from there.
    val last = remember { arrayOfNulls<Before>(1) }
    val before = remember(view?.buddy?.generation) { last[0]?.takeIf { it.generation + 1 == view?.buddy?.generation } }
    if (state.opening == null) SideEffect { state.sheet?.let { sheet -> view?.buddy?.let { last[0] = Before(it.generation, sheet, stroll) } } }
    // One that was far from its egg is there with its child all the same, and not on its trip any more.
    val waits = before?.stroll?.at?.value?.takeIf { at -> land.waits().let { it == null || abs(at.x - it.first) <= NEAR_HOME } }?.let { it.x to it.y } ?: land.waits() ?: stand
    // It has hatched while somebody is here: what the old one calls it is what it hears first, and only then the two go.
    val naming = remember(stroll) { mutableStateOf(before != null && !hands.still) }
    stroll.listens = { naming.value }
    // Who has just climbed to its nest, before the eyes of somebody.
    val climbed = remember { mutableStateOf<Int?>(null) }
    // The window may have another height by then.
    val uncovered by rememberUpdatedState(hands.free)
    val played by rememberUpdatedState(hands.onPlayed)
    // They look at something else by now.
    val over = remember(stroll) { booleanArrayOf(false) }
    // It has that over its shoulder until it is there, also when the server has no use for its picture any more.
    val bundle = remember { arrayOfNulls<GardenPicture>(1) }
    garden.bundle?.let { bundle[0] = it }
    // They are taken in a moment to what there is to be seen once.
    val leads = remember { booleanArrayOf(false) }
    val errands = remember(stroll) {
        Errands(
            visit,
            // With its hands full of a sign it takes nothing out, nor while it is in there at its window. Nor does it set off anywhere as they are taken to something, as Huginn
            // is about to come before them, or has only just sat down: they would go along, and see nothing of that.
            {
                val visitor = leads[0] || keeper.state.value.let { it.reads > old && it.perch()?.now == true } && !huginn.passed() || huginn.meets(hands.now())
                keeper.state.value.errand()?.takeIf { (it.house != null || hands.buddy.value.view?.buddy?.mood?.sign == null) && keeper.state.value.atWindow(hands.buddy.value) == null && (!visitor || stroll.at.value?.carries == it.what) }
            },
            { keeper.state.value.held[it] },
            { e -> if (e.house == null) keeper.placed(listOf(e.what)) else keeper.carried(keeper.state.value.news.filter { it.building == e.house }.map { it.id }) },
            leaving = { keeper.state.value.leaving()?.copy(waits = waits) }, climbed = { climbed.value = it; keeper.climbed(it) },
            // What it has to tell it tells whoever looks at nothing else. So does an old one, and that on the evening it is for.
            party = {
                keeper.state.value.let { now -> now.party()?.takeIf { if (it.telling != null) now.reads > old && visit.attends else it.story == null || visit.card.let { on -> on == null || on is GardenCard.Story } } }
            },
            partied = {
                it.telling?.let { telling -> keeper.listened(telling.day); if (isNow()) visit.tells(telling) } ?: it.story?.let { story -> keeper.heard(story.seq) }
                    ?: if (it.cake == null) keeper.partied(it.to) else keeper.hadCake(it.years)
            },
            attends = { visit.attends },
            lighting = { keeper.state.value.lighting() }, lit = keeper::lit, played = { played(it) },
            rocketing = { keeper.state.value.let { now -> now.rocketing()?.takeIf { now.reads > old } } }, fired = { keeper.fired(it.of.day) },
            // Not while it cannot take what is new to its house yet, unless it is on its way already. Whoever has seen it all the way out there, or let it
            // go by itself, has been there. The others come in there the next time.
            going = { keeper.state.value.let { now -> now.going()?.takeIf { !now.fetches || stroll.at.value?.pack == true } } }, gone = { if (!over[0]) visit.sees(it.seq); keeper.left(it.seq) },
            dressing = { visit.wears }, dresses = { if (visit.wears == it) { visit.wears = null; hands.dress(it.piece) } },
            comes = { keeper.state.value.comes }, brings = { keeper.state.value.brings }, pack = { bundle[0] }, homes = { keeper.state.value.homes }, came = { visit.sees(Whereabouts.Home); keeper.home() }, stopped = visit::interrupted,
            reads = { visit.card.let { it is GardenCard.Day || it is GardenCard.Thing || it is GardenCard.Find || it is GardenCard.Build || it is GardenCard.Elder || it is GardenCard.Telling || it == GardenCard.Huginn } }, free = { uncovered() ?: 0 }, now = hands.now, attended = hands.attended,
        )
    }
    // Whoever comes out of a house stays there, wherever they went with it before.
    DisposableEffect(stroll) { onDispose { if (isNow() && !hands.anew()) visit.along = false } }
    // The garden may not have heard yet that there is a child: it is as it was then.
    val handing = garden.garden?.handover ?: before?.generation?.takeIf { garden.garden?.family?.lastOrNull()?.generation == it }
    // Nobody has seen yet that it has grown: until then it is as small out here as it was.
    val grows = garden.garden?.party?.takeIf { !hands.still }
    // An old one that waits to say goodbye is who they come for, or else a party, wherever the buddy likes it best: they
    // come in there, and that is there as well. Once: it may have to wait, and they have been to a house meanwhile.
    // After that there is the cake for the day they met, and what it has to tell; and on the longest night there are its
    // lanterns. When it leaves for a trip, or comes home from one, they come in where it lives. After all of that it has its
    // rockets, and an old one something to tell. When nothing of that is on they see Huginn come for the evening.
    val cake = garden.garden?.cake
    val story = garden.garden?.story
    val rockets = garden.rocketsThere()?.takeIf { garden.reads > old }?.let {
        Sight("rockets ${it.of.day}", if (hands.still) (it.at.first + it.stand.first) / 2 else it.all.middle(), it.stand, all = it.all)
    }
    val telling = garden.garden?.telling?.takeIf { garden.reads > old }
    val sight = when {
        handing != null -> Sight("goodbye $handing", waits.first, waits.first + BESIDE to waits.second)
        outing?.now == true && outing.isOut -> Sight("coming ${outing.seq}", stand.first, stand)
        grows?.now == true -> land.party?.at(grows.old.size)?.let { (at, middle) -> Sight("party ${grows.to}", middle, at) }
        cake?.now == true -> land.cake?.at(cake.old.size)?.let { (at, middle) -> Sight("cake ${cake.years}", middle, at) }
        story?.now == true -> land.tells?.at(story.old.size)?.let { (at, middle) -> Sight("story ${story.seq}", middle, at) }
        outing?.now == true -> Sight("$LEAVES ${outing.seq}", stand.first, stand)
        garden.garden?.lights == true && land.lanterns.isNotEmpty() -> land.lanterns.let { Sight("lanterns", (it.first().x + it.last().x) / 2, it.first().x to stand.second, night = true) }
        rockets != null -> rockets
        telling != null -> land.hears?.at(telling.old.size)?.let { (at, middle) -> Sight("telling ${telling.day}", middle, at) }
        perch?.now == true -> Sight("$COMES ${perch.day}", perch.both().middle(), perch.at.first - LISTENS to stand.second, night = true, all = perch.both())
        else -> null
    }
    // Whether it is time for all the others the garden says itself. Whoever says goodbye does so in the dark as well, but not from their beds.
    val due = sight != null && hands.attended() && (land.night || !sight.night) && !(handing != null && land.night && state.asleep)
    val once = sight?.let { visit.once(it.what) }
    // Where nothing moves only its rockets are to be seen of all that: they stand there until somebody presses them.
    val toSee = due && (!hands.still || sight == rockets)
    // Whoever comes back to a card that tells of something out there reads that first.
    val come = remember {
        sight.takeIf { once?.there == false && toSee && !errands.reads() }?.also { once?.there = true; visit.middles[null] = it.look.toFloat() }
    }
    // As it is about to leave it still takes what is new to its house: once it has gone nobody carries that before their eyes.
    leads[0] = due && once?.there == false && !errands.reads() && sight?.what?.startsWith(LEAVES) != true
    DisposableEffect(stroll) { onDispose { over[0] = true; stroll.letsGo(); if (isNow()) { visit.watches = false; visit.why = null; visit.puts = null } } }
    LaunchedEffect(stroll) { combine(stroll.goodbye, stroll.feast, stroll.lights, stroll.rockets, stroll.play) { some -> some.any { it != null } }.collect { if (isNow()) visit.watches = it } }
    // What they are for is said for as long as it lights them.
    LaunchedEffect(stroll) { stroll.rockets.map { it != null }.distinctUntilChanged().collect { on -> if (isNow()) visit.why = if (on) keeper.state.value.garden?.rockets?.let(GardenWords::why) else null } }
    // Where nothing moves nobody climbs, nobody grows, and nobody has a cake or lights anything before their eyes: all of that has been.
    LaunchedEffect(hands.still, hands.attended(), garden.garden?.handover, garden.garden?.party, cake, garden.garden?.lights, outing) {
        if (hands.still && hands.attended()) garden.garden?.run {
            handover?.let(keeper::climbed); party?.let { keeper.partied(it.to) }; cake?.takeIf { it.now }?.let { keeper.hadCake(it.years) }; if (lights) keeper.lit()
            outing?.takeIf { it.now }?.let { if (it.isOut) { visit.sees(Whereabouts.Home); keeper.home() } else { visit.sees(it.seq); keeper.left(it.seq) } }
        }
    }
    LaunchedEffect(hands.still, hands.attended(), story, visit.card == null) { if (hands.still && hands.attended() && story?.now == true && visit.tells(story)) keeper.heard(story.seq) }
    LaunchedEffect(hands.still, hands.attended(), telling, visit.card == null) { if (hands.still && hands.attended() && telling != null && visit.tells(telling)) keeper.listened(telling.day) }
    // As it tells of its trip, what it says is on a card. That is there until they have read it.
    LaunchedEffect(story?.clouds) { story?.clouds?.forEach { keeper.thought(it) } }
    LaunchedEffect(telling?.clouds) { telling?.clouds?.forEach { keeper.thought(it) } }
    val talk = garden.garden?.huginn?.talk
    LaunchedEffect(talk) { talk?.forEach { keeper.said(it.id) } }
    LaunchedEffect(stroll) { stroll.feast.map { it != null && it.cloud != null && it.by == null }.distinctUntilChanged().collect { tells -> if (tells) keeper.state.value.garden?.story?.let { visit.tells(it) } } }
    // Where it does not go anywhere, what is new is in its house already.
    val waiting = garden.news.filter { !it.carried }
    val stays = hands.still || state.staysAtHome() || window != null
    LaunchedEffect(waiting, stays, hands.attended()) { if (stays && hands.attended() && waiting.isNotEmpty()) keeper.carried(waiting.map { it.id }) }
    // What it has found it takes out when it is up again. Where it never goes anywhere that stands there already.
    val lies = garden.lies
    val never = hands.still || state.sheet?.steps(BuddyClips.WALK)?.isEmpty() == true
    LaunchedEffect(lies, never, hands.attended()) { if (never && hands.attended() && lies.isNotEmpty()) keeper.placed(lies) }
    val flags = garden.news.filter { it.carried }.mapTo(HashSet()) { it.building }
    // What it goes along out there by itself: they see all of that at once, where there is room for it.
    val outside = remember(outing?.way, outing?.at) { outing?.let(GardenWay::of).orEmpty() }
    val way = doing?.way ?: outside
    GardenScene(
        land, land.wide, land.walked(),
        middle = { visit.middles[null] }, onMiddle = { if (isNow()) visit.middles[null] = it }, openAt = { group?.middle()?.toFloat() ?: way.middle()?.takeIf { hasRoom(way) } ?: (doing?.at ?: stand).first.toFloat() }, keys = hands.keys, still = hands.still,
        onWalk = { errands.walks(); visit.walks() }, onTab = errands::tabs, up = (perch ?: huginn.flight?.on ?: huginn.was)?.speaking?.y,
    ) {
        val lit = remember { mutableStateOf(visit.paint[land.key] != null) }
        val painted = remember { mutableStateOf<String?>(null) }
        Painted(land, 0, visit.paint) { lit.value = true; painted.value = land.key }
        // Nobody stands in the dark: they come with the picture.
        if (!lit.value) return@GardenScene
        // When the server has said all of this, by this device's own clock.
        val since = remember(garden.reads) { hands.now() - keeper.age(garden) }
        // Nobody sees it go down through clouds.
        garden.garden?.sunset?.takeIf { land.weather == null }?.let { evening -> garden.sunset?.let { Suns(land, evening, it, since, hands.now, hands.playing) } }
        garden.garden?.falling?.takeIf { !hands.still }?.let { falls -> garden.falling?.let { StarsFall(land, falls, it, hands.playing) } }
        FarOff(huginn, land)
        Moving(garden.garden?.moving.orEmpty(), garden.moving, hands.playing)
        val fires = remember(garden.reads) { garden.garden?.fireworks?.takeIf { it.size == 2 }?.let { (from, to) -> since + from..since + to } }
        if (fires != null && !hands.still) Fireworks(land, fires, hands.now, hands.playing)
        // They are there until the last of them is out, whatever the garden says of them by then.
        val firing = stroll.rockets.collectAsState()
        val burning by remember(stroll) { derivedStateOf { firing.value != null } }
        val three = remember { arrayOfNulls<Pair<GardenRocketing, BuddySheet>>(1) }
        val ready = garden.rocketing()
        if (ready != null) garden.rockets?.let { three[0] = ready to it } else if (!burning) three[0] = null
        if (burning) three[0]?.let { (on) -> Bursts(land, on.of.opens, on.at.second - ROCKET, lit = { firing.value?.lit }) }
        // A flag that is up when somebody comes does not go up before them.
        val looked = remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { looked.value = true }
        val flowers = remember(land) { land.places.filter { it.of == GardenPlace.FLOWER } }
        val day = (visit.card as? GardenCard.Day)?.day
        val sits = huginn.sits(perch, hands.still)
        val sitting by rememberUpdatedState(sits)
        LocalGardenLens.current?.let { lens -> Among(lens.others, remember(huginn) { { sitting?.speaking } }) }
        if (flowers.isNotEmpty()) Flowers(flowers, day, ring, name = { dayName(it.day, nowMs) }) { visit.show(GardenCard.Day(it.day)) }
        // Whoever goes from one to the next on the card goes along with that out here: once, and not anew in a window of another size.
        val been = remember { arrayOfNulls<String>(1) }
        LaunchedEffect(this, day) {
            if (day != been[0]) flowers.firstOrNull { it.day == day }?.takeIf { !shows(it.x) }?.let { errands.walks(); goTo(it.x + it.wide / 2f) }
            been[0] = day
        }
        // Where the one sits that tells: there is a picture without that once it is over.
        val seat = remember { arrayOfNulls<Pair<Int, Int>>(1) }
        land.hears?.seats?.firstOrNull()?.place()?.let { seat[0] = it }
        // And what the card is about is over that, not behind it.
        val about = when (val on = visit.card) {
            is GardenCard.Day -> flowers.firstOrNull { it.day == on.day }
            is GardenCard.Thing -> land.places.firstOrNull { it.of == GardenPlace.THING && it.thing == on.thing }
            is GardenCard.Find -> land.places.firstOrNull { it.of == GardenPlace.FIND && it.n == on.n }
            is GardenCard.Build -> land.places.firstOrNull { it.of == GardenPlace.BUILD && it.build == on.id }
            // Whoever tells it, and those who sit there and listen.
            is GardenCard.Story -> land.tells?.at?.place()?.let { (x, y) -> GardenPlace(x = x - TELLER, y = y - 2 * TELLER, wide = 2 * TELLER, tall = 2 * TELLER + LISTENERS) }
            is GardenCard.Telling -> seat[0]?.let { (x, y) -> GardenPlace(x = x - TELLER, y = y - 2 * TELLER, wide = 2 * TELLER, tall = 2 * TELLER + LISTENERS) }
            is GardenCard.Elder -> band?.players?.firstOrNull { it.generation == on.generation }?.let { it.sheet.placed(it.at) }
            GardenCard.Huginn -> sits?.speaking
            // Whoever asks, in every row it goes in, or in the one where it is at something.
            is GardenCard.Idea -> (doing?.at?.second?.let { it to it } ?: land.floor.let { (it.getOrNull(0) ?: stand.second) to (it.getOrNull(1) ?: stand.second) }).let { (up, down) ->
                GardenPlace(x = (doing?.at ?: stand).first - TELLER, y = up - 2 * TELLER, wide = 2 * TELLER, tall = 2 * TELLER + down - up + 1)
            }
            else -> null
        }
        val free = hands.free()
        LaunchedEffect(this, about, free) { if (free != null) lift(about, free) }
        // What it has put down lies there until the picture that has it is painted. By then nobody holds it any more: it is
        // here with what it looks like.
        val put = remember { arrayOf(emptyList<Triple<String, Pair<Int, Int>, GardenPicture>>()) }
        val laidDown = garden.put.mapNotNull { (thing, at) -> garden.held[thing]?.let { Triple(thing, at, it) } }
        put[0] = if (painted.value == land.key) laidDown else (laidDown + put[0]).distinctBy { it.first }
        for ((thing, at, picture) in put[0]) key(thing) { Small(picture, "$GARDEN_TAG.put.$thing") { at } }
        val feast = stroll.feast.collectAsState()
        // Once there is something else in the picture the last of these is still there until that is painted: a cake that is
        // cut, and that until all have had of it, and the lanterns with their light.
        val new = painted.value == land.key
        val feasts by remember(stroll) { derivedStateOf { feast.value?.cake != null } }
        val cakes = remember { arrayOfNulls<Pair<BuddySheet, Pair<Int, Int>>>(1) }
        val baked = land.cake?.at?.place()
        if (baked != null) (garden.cake ?: cakes[0]?.first)?.let { cakes[0] = it to baked } else if (new && !feasts) cakes[0] = null
        cakes[0]?.let { (sheet, at) -> Cake(sheet, at, feast, had = cake == null, hands.playing) }
        val hung = remember { arrayOfNulls<Pair<BuddySheet, List<GardenLantern>>>(1) }
        if (land.lanterns.isNotEmpty()) (garden.lantern ?: hung[0]?.first)?.let { hung[0] = it to land.lanterns } else if (new) hung[0] = null
        val lights = stroll.lights.collectAsState()
        val shine by remember(stroll) { derivedStateOf { lights.value?.lit ?: 0 } }
        hung[0]?.let { (sheet, all) -> Lanterns(sheet, if (garden.lit) all else all.take(shine), hands.playing) }
        val down by remember(stroll) { derivedStateOf { feast.value?.old?.keys.orEmpty() } }
        val away = down + band?.players.orEmpty().map { it.generation }
        val after = remember(land, sits) { sits?.let(land::beside) }
        val under = remember(land, sits) { sits?.let { land.under(it.at) } }
        if (sits != null && after == null) Listen(huginn, sits, land, ring, visit)
        for (place in land.places) if (place.of != GardenPlace.FLOWER) key(place.of, place.house + place.shelter + place.build, place.generation, place.thing, place.n) {
            when (place.of) {
                GardenPlace.FIND -> garden.garden?.finds?.firstOrNull { it.n == place.n }?.let {
                    Touch(place, GardenWords.find(it), "Look at it", ring, "$GARDEN_TAG.find.${place.n}", chosen = visit.card == GardenCard.Find(place.n)) { visit.show(GardenCard.Find(place.n)) }
                }
                GardenPlace.SHELTER -> if (place.shelter in garden.garden?.rooms.orEmpty()) Touch(place, GardenWords.house(place.shelter), "Go in", ring, "$GARDEN_TAG.${place.shelter}", chosen = visit.house == place.shelter) {
                    if (visit.house == place.shelter) keeper.look()
                    visit.goInto(place.shelter)
                }
                GardenPlace.THING -> garden.garden?.home?.firstOrNull { it.thing == place.thing }?.let {
                    Touch(place, GardenWords.thing(it), "Look at it", ring, "$GARDEN_TAG.thing.${place.thing}", chosen = visit.card == GardenCard.Thing(place.thing)) { visit.show(GardenCard.Thing(place.thing)) }
                }
                GardenPlace.BUILD -> garden.garden?.builds?.firstOrNull { it.id == place.build }?.let {
                    Touch(place, it.name, "Look at it", ring, "$GARDEN_TAG.build.${place.build}", chosen = visit.card == GardenCard.Build(place.build)) { visit.show(GardenCard.Build(place.build)) }
                }
                GardenPlace.SILO -> Touch(place, if (name.isEmpty()) "The silo" else "The silo, where $name lives", "Look in", ring, "$GARDEN_TAG.silo", chosen = visit.card == GardenCard.Home) { visit.show(GardenCard.Home) }
                GardenPlace.HOUSE -> {
                    if (place.house in garden.garden?.rooms.orEmpty()) Touch(
                        place, GardenWords.inside(place.house, place.house in flags), "Go in", ring, "$GARDEN_TAG.${place.house}", chosen = visit.house == place.house,
                        up = if (sits != null && place === under) huginn.over(place, sits) else 0,
                    ) {
                        // Whoever knocks again has the server asked again.
                        if (visit.house == place.house) keeper.look()
                        // To the buddy, if it is in there and nothing is new.
                        window?.takeIf { houseOf(it.room) == place.house && place.house !in flags }?.let(visit::goTo) ?: visit.goInto(place.house)
                    }
                    garden.flag?.takeIf { place.house in flags }?.let { Flag(place, it, goesUp = remember { looked.value && !hands.still }, hands.playing) }
                }
                // The nest of one that has not climbed up yet is empty, and that of one that is down at a party or plays music.
                GardenPlace.ELDER -> if (place.generation != handing && place.generation !in away) Elder(
                    place, garden.garden?.family?.firstOrNull { it.generation == place.generation }, garden.elders[place.generation], hands.playing, ring, glad = climbed.value == place.generation,
                ) { visit.show(GardenCard.Elder(place.generation)) }
            }
            if (sits != null && place === after) Listen(huginn, sits, land, ring, visit)
        }
        // Over the flags on the roofs: one of those would wave before its face.
        Huginn(huginn, sits, land, garden.tales, hands.playing)
        // It opens where it lies, and who was in it sets off from there. The picture that has no egg in it any more may
        // be here by then: what was round it stays until it is open.
        val opening = state.opening
        val egg = land.egg.place()
        val laid = remember { arrayOf(stand) }
        if (egg != null) laid[0] = egg
        val cosy = remember { arrayOfNulls<BuddySheet>(1) }
        garden.cosy?.let { cosy[0] = it }
        val hatched = remember { mutableStateOf(false) }
        if (handing != null) (garden.parent ?: before?.sheet)?.let { sheet ->
            val goodbye by stroll.goodbye.collectAsState()
            val at = remember(waits, laid[0]) { { goodbye.let { if (it != null) it.old else GardenSpot(waits.first, waits.second, mirrored = laid[0].first > waits.first) } } }
            Old(sheet, at, garden.garden?.family?.firstOrNull { it.generation == handing }?.name.orEmpty(), waits = goodbye == null, land.shade, ring, hands.playing) { visit.show(GardenCard.Elder(handing)) }
        }
        if (opening != null) hatched.value = true
        if (before != null && opening == null) key(stroll) {
            val all = garden.garden?.family.orEmpty()
            Named(
                knows = all.any { it.generation > before.generation }, given = all.firstOrNull { it.generation == before.generation }?.heir == name, waits = handing != null,
                name, waits, before.sheet, stroll, hands.playing,
            ) { naming.value = false }
        }
        // Whoever is out here goes along to see that, wherever they are, and then to the one that waits for its child.
        LaunchedEffect(this, opening != null) { if (opening != null && !shows(laid[0].first)) goTo(laid[0].first + 0.5f) }
        // Where nothing moves nobody is taken there because it gets dark. They are once they ask for what there is to be seen.
        LaunchedEffect(this, visit.sent) { if (hands.still && toSee && sight != null && once?.there == false) { once.there = true; goTo(sight.look + 0.5f) } }
        val there by rememberUpdatedState(sight)
        val homewards by rememberUpdatedState(outing?.now == true && outing.isOut)
        LaunchedEffect(this, once, opening != null, due, once?.again, visit.sent) {
            if (!due) visit.rests()
            if (once == null || opening != null || once.there || hands.still || !due) return@LaunchedEffect
            // Whoever is with it as it sets off for home sees it go, and goes along if they like.
            if (homewards && stroll.at.value.let { it != null && !it.inside && it.x in looks() }) { once.there = true; return@LaunchedEffect }
            // Once there is nothing in the way of it: a card before them, one that tells of something else out here, what they
            // play with it, a screen that is off, the buddy itself, which is on its way somewhere before their eyes, or takes something
            // there and is not out again yet, or the end of what they have seen last: the young one comes back from the tree still, or
            // the guests climb up again.
            val shown = combine(stroll.play, stroll.feast, stroll.lights, stroll.rockets) { some -> some.any { it != null } }
            val other = combine(shown, stroll.goodbye, stroll.takes) { shows, goodbye, takes -> shows || goodbye != null && handing == null || takes }
            // As it is about to leave it takes what is new to its house first. They go along with it then, and are taken to where it leaves from after that.
            val takesFirst = combine(keeper.state, hands.buddy) { _, _ -> there?.what?.startsWith(LEAVES) == true && errands.next() != null }
            while (true) {
                combine(hands.playing, other.distinctUntilChanged(), stroll.sets, takesFirst.distinctUntilChanged(), snapshotFlow { stroll.clear() && !errands.reads() }) { moves, plays, sets, first, free -> moves && !plays && !sets && !first && free }.first { it }
                // Whoever has walked on by themselves meanwhile stays there. They may be at it already: then to where they are.
                val now = stroll.goodbye.value?.look
                // One that has just hatched, and the one that says what it is called: both of them, where there is room for that.
                val both = listOf(waits.first, laid[0].first).takeIf { handing != null && now == null && before != null && it.max() - it.min() + 2 * GardenStroll.BODY <= wide / fit.pixel }
                val to = when {
                    once.again > 0 && !errands.along -> null
                    // It leaves from where it is, or from the door of the house it is in: whoever has that before them sees it.
                    there?.what?.startsWith(LEAVES) == true && stroll.at.value.let { it != null && it.x in looks() } -> null
                    both != null -> (both.sum() / 2f).takeIf { both.any { it - GardenStroll.BODY !in looks() || it + GardenStroll.BODY !in looks() } }
                    // It begins only where the buddy can be seen at it, and they look at the middle of all who are.
                    else -> (now ?: there?.look)?.takeIf { it !in looks() || now == null && (there?.at?.first.let { on -> on != null && on !in looks() } || there?.all?.let { all -> shows(all) } == false) }?.let { it + 0.5f }
                }
                if (to == null || goTo(to)) break
                // Something else has taken them along on their way there, and not they themselves: once that is over they are taken there all the same.
                snapshotFlow { scroll.isScrollInProgress }.first { !it }
                if (byThem || !errands.rests()) break
            }
            // ⚠ AFTER THAT, AND NOT BEFORE. Another size of the window is another view, in which this begins anew, and so it
            // does once whatever that has interrupted says so: it had been said by then that they were there, and they were
            // left standing halfway.
            once.there = true
        }
        val takes by stroll.takes.collectAsState()
        Flies(huginn, perch, fresh = garden.reads > old, later = garden.after > OLD_MS, night = land.night, there = { due && once?.there == true && sight?.what?.startsWith(COMES) == true && !takes }, hands.attended, isNow, hands.playing) { seen ->
            keeper.huginnCame()
            // On a phone that is turned as it comes they see it there in a moment.
            if (isNow() && (seen || hands.anew())) huginn.satDown(hands.now())
            // The buddy goes there now, and nobody has to be taken to it: they look at that already.
            if (seen && isNow()) { hands.sounds?.croak(); visit.walks() }
        }
        garden.garden?.clothes?.let { clothes ->
            Clothes(clothes, garden.hanging, state.view?.buddy?.dressed, visit, comes = !hands.still && !state.asleep && !state.travels && where == Whereabouts.Home && !garden.homes && window == null, ring, hands.playing, hands.dress)
            LaunchedEffect(this, visit.toLine) {
                if (!visit.toLine) return@LaunchedEffect
                errands.walks()
                clothes.at.place()?.let { goTo(it.first + 0.5f) }
                visit.toLine = false
            }
        }
        (opening?.sheet ?: state.egg?.takeIf { egg != null })?.let { sheet ->
            Egg(
                state, sheet, opening != null, laid[0], garden.cosy ?: cosy[0].takeIf { opening != null },
                view?.let { BuddyWords.hatches(it, nowMs, localTimeFormat(nowMs)) }, hands.playing, ring, hands.onActed, hands.onHatch,
            )
        }
        // It is a long way from one end of the land to the other: whoever does not see the buddy can be taken there, and
        // whoever is there with it home again.
        val lives = land.places.firstOrNull { it.of == GardenPlace.SILO }?.let { it.x + it.wide / 2 }
        val sleeps = (where as? Whereabouts.Inside)?.let { on -> land.places.firstOrNull { it.of == GardenPlace.SHELTER && it.shelter == on.shelter } }?.let { it.x + it.wide / 2 }
        val gone = where !is Whereabouts.Home || state.travels || garden.homes
        val itself = { at: GardenSpot? -> if (state.travels || where == Whereabouts.Between || stroll.unseen) null else sleeps ?: at?.x }
        LaunchedEffect(this, stroll, where.toString(), state.travels, garden.homes, lives) {
            combine(stroll.at, snapshotFlow { near() }) { at, near ->
                val it = itself(at)
                when {
                    it != null && it !in near -> GardenVisit.Road(home = false, left = it < near.first)
                    gone && lives != null && lives !in near -> GardenVisit.Road(home = true, left = lives < near.first)
                    else -> null
                }
            }.distinctUntilChanged().collectLatest { if (it != null) delay(ROAD_MS); if (isNow()) visit.road = it }
        }
        DisposableEffect(this) { onDispose { if (isNow()) visit.road = null } }
        LaunchedEffect(this, visit.taken) {
            val road = visit.taken ?: return@LaunchedEffect
            errands.walks()
            val to = if (road.home) lives else itself(stroll.at.value)
            val came = to == null || goTo(to + 0.5f)
            // Whoever has gone to it out there, or where it is at something, is with it from then on. Whoever has turned back on the way there is not.
            if (came && !road.home && (where is Whereabouts.Out || doing != null)) errands.along = true
            visit.arrives()
            // It sleeps in there: they go in as well.
            if (!road.home && to != null && to == sleeps && to in looks()) visit.goInto((where as Whereabouts.Inside).on.shelter)
            // And to its window, where it is in there by now.
            if (!road.home && inTo != null && to == inTo.first && to in looks() && stroll.at.value?.inside == true) window?.let(visit::goTo)
        }
        val out = where as? Whereabouts.Out
        val spot = stroll.at.collectAsState()
        // Out on a wave it has all that is there with it until it is back from that, whatever it does by then. So it has up its ladder until it is down.
        val rides by remember(stroll) { derivedStateOf { spot.value?.leg != null } }
        val up by remember(stroll) { derivedStateOf { spot.value?.ladder } }
        val had = remember(stroll) { arrayOfNulls<There>(1) }
        val has = out?.let { There(it.on, it.at, garden.things) } ?: doing
        val its = if (where != Whereabouts.Home && out == null) null else
            had[0]?.takeIf { rides && it.way.isNotEmpty() && it.way != has?.way || up != null && it.ladder == up && has?.ladder != up } ?: has
        had[0] = its
        val play = stroll.play.collectAsState()
        val atPlay = remember(play) { derivedStateOf { play.value != null } }
        val music = heardOf(band?.there?.tune.takeIf { hands.sounds != null }, keeper, visit)
        hands.Hears(here = { visit.open == null }) {
            // The one it sits at by itself, and the one they roast something over.
            val burns = its?.things.orEmpty() + garden.toy(GardenGame.Kind.ROAST)?.things.orEmpty().takeIf { play.value?.toy is GardenRoast.Now }.orEmpty()
            // They are heard for as long as somebody sees them, and the buddy is at that with them.
            val plays = band != null && play.value == null && spot.value?.let { !it.inside && it.x to it.y == band.there.at } == true && looks().let { it.last >= band.all.first && it.first <= band.all.last }
            looks().let { seen -> land.around(seen, fire = burns.any { it.id == GardenWith.FIRE && it.at.place()?.first?.let { x -> x in seen } == true }).copy(music = music.takeIf { plays }) }
        }
        // What there is to play with it is there for whoever sees it, as soon as all of that is here.
        val toys = if (out == null || hands.still || state.asleep) emptyList() else GardenGame.Kind.entries.filter { garden.ready(it) != null }
        LaunchedEffect(this, stroll, toys) {
            combine(stroll.at, snapshotFlow { looks() }) { at, seen -> at != null && !at.inside && at.x in seen }.distinctUntilChanged().collect { if (isNow()) visit.games = if (it) toys else emptyList() }
        }
        DisposableEffect(this) { onDispose { if (isNow()) visit.games = emptyList() } }
        // Where there is no room for that they go along with it on its way as well, until they go somewhere themselves. Nobody is
        // taken away from what they read of.
        LaunchedEffect(this, stroll, way) {
            if (way.isEmpty() || hands.still || hasRoom(way)) return@LaunchedEffect
            if (errands.stays && stroll.at.value?.let { it.x in looks() } == true) errands.along = true
            stroll.at.collect { if (it?.leg != null && errands.along && !errands.reads()) follow(it.x) }
        }
        // Whoever sees it set off for what it is at at home goes along, unless they read of something out there or go somewhere
        // themselves just then, or have all of that and Huginn in view already.
        LaunchedEffect(this, stroll, doing?.at) {
            if (isNow() && doing != null && !(group != null && shows(group)) && !atPlay.value && !errands.reads() && !led && stroll.at.value?.let { it.x in looks() && it.x to it.y != doing.at } == true) errands.along = true
        }
        // Once they have seen it at that, it has not gone there since.
        LaunchedEffect(this, stroll, does, doing != null, window != null) {
            // Whoever has seen it go in is taken to its window the next time.
            if (does == null || doing == null || window != null) return@LaunchedEffect
            combine(stroll.at, snapshotFlow { looks() }) { at, seen -> at != null && at.x in seen && at.x to at.y == doing.at }.first { it }
            if (isNow()) visit.sees(does)
        }
        // Whoever has come here with it goes along to what it does here as well, and so does who has played with it, once that is over.
        // On a long way the view goes along with it by itself. ⚠ NOT WHILE THEY ARE TAKEN SOMEWHERE ELSE: each step here ends that.
        val far by stroll.sets.collectAsState()
        // From Huginn it goes away with something, or to what there is to be seen once: whoever is with it at that is taken back to the two of them with it.
        val absent = atPlay.value || far || two != null && (takes || due)
        val goes = has?.at
        LaunchedEffect(this, stroll, goes, absent, errands.taken) {
            if (goes == null || absent || errands.taken || !errands.along || group != null && shows(group)) return@LaunchedEffect
            // A phone that has been turned shows less of the land, and there it begins its ride anew: from where it stands.
            stroll.at.value?.let { if (!shows(it.x) && !errands.reads()) goTo(it.x + 0.5f) }
            if (stroll.at.value?.let { it.x in looks() } != true) return@LaunchedEffect
            stroll.at.takeWhile { it?.x != goes.first }.collect { if (it != null && errands.along && !errands.reads()) follow(it.x) }
            // All of its way from there is in view again, where there is room for that.
            if (errands.along && !errands.reads() && hasRoom(way)) way.middle()?.let { goTo(it) }
            if (errands.along && !errands.reads()) group?.let { goTo(it.middle() + 0.5f) }
        }
        if (opening == null) key(view?.buddy?.generation) {
            val mood = view?.buddy?.mood
            val told = garden.garden?.egg?.told.orEmpty()
            val settled = mood?.settled == true
            val reads = settled && told.isNotEmpty()
            val light = mood?.pose == LANTERN
            val naps = mood?.pose == BuddyMood.NAPPING
            stroll.sits = { settled }
            stroll.naps = { naps }
            stroll.walks = { light }
            // Nothing is on its mind while it is busy with somebody, or has something to say to them, nor on that of a sign.
            val minds = state.act == null && !state.asleep && !state.travels && mood?.sign == null && group == null
            // The two talk while it stands there and nobody has it do anything else.
            val before = doing?.at.takeIf { two != null && sits != null }
            val beside by remember(stroll, before) { derivedStateOf { spot.value?.let { !it.inside && it.carries == null && it.clip == BuddyClips.NOW && it.x to it.y == before } == true } }
            val moves by hands.playing.collectAsState()
            Talking(huginn, beside && moves && !hands.still && !atPlay.value && state.act == null && mood?.sign == null, keeper)
            // How it looked, and those who come down, are kept until the party is over: the server has no use for them after it has heard of that.
            val was = remember { arrayOfNulls<BuddySheet>(1) }
            garden.before?.let { was[0] = it }
            val guests = remember { arrayOf(emptyMap<Int, BuddySheet>()) }
            if (garden.old.isNotEmpty()) guests[0] = garden.old
            val growing by remember(stroll) { derivedStateOf { feast.value?.small } }
            // An old one tells something, and what that was is kept as well.
            val by by remember(stroll) { derivedStateOf { feast.value?.by } }
            val tale = remember { arrayOfNulls<GardenTelling>(1) }
            garden.garden?.telling?.let { tale[0] = it }
            val rows = land.floor.let { (it.getOrNull(0) ?: stand.second)..(it.getOrNull(1) ?: stand.second) }
            // Where somebody has put it, it stays about: not with something of its own to do, which is where that is, unless they have
            // taken it away from that.
            val place = visit.placed?.takeIf { (!settled || visit.left != null) && !state.asleep && !state.travels && where == Whereabouts.Home } ?: stand
            // What there is to be seen once comes first, for whoever is there or is taken there in a moment.
            val trip = tripGames(stroll, garden, visit, hands.buddy, out != null, rows, hands.keys, hands.playing, hands.keep, hands.sounds, isNow)
            val games = plays(stroll, land, garden, visit, hands, rows, trip, home = where == Whereabouts.Home && window == null, sure = garden.reads > old, isNow, along = { errands.along = true }) { sight != null && due && (once?.there == false || sight.look in looks()) }
            games.behind()
            trip.behind()
            // The old ones play on while somebody plays with it, or has put it down somewhere else.
            if (band != null) Players(band.players, { n -> garden.garden?.family?.firstOrNull { it.generation == n }?.name.orEmpty() }, land.shade, ring, hands.playing) { visit.show(GardenCard.Elder(it)) }
            if (its != null) With(its, front = false, spot, atPlay, hands.playing, stroll::ridesFor)
            if (band != null && its?.things != band.there.things) With(band.there, front = false, spot, atPlay, hands.playing, stroll::ridesFor)
            three[0]?.let { (on, sheet) ->
                Rockets(sheet, on.at, firing, hands.playing)
                // Whoever has walked on from there is led to them again. Where nothing moves a press is all there is to it.
                val place = remember(sheet, on.at) { sheet.placed(on.at) }
                if (ready != null && !burning && place != null) Touch(place, GardenWords.ROCKETS, if (hands.still) "Look at them" else "Light them", ring, "$GARDEN_TAG.rockets") {
                    if (hands.still) { visit.show(GardenCard.Rockets(on.of)); keeper.fired(on.of.day) } else visit.goToSight()
                }
            }
            // It has thought of another place for what it does. It goes there on its own feet, and where that is out of their view whoever sees it set
            // off goes along, until they go somewhere themselves or are taken there. In a window of another size they still do.
            var heads by remember(stroll) { mutableStateOf(false) }
            val sat = remember(stroll) { arrayOfNulls<Pair<Int, Int>>(1) }
            // It is on such a way still, also as it thinks of the next place.
            val bound = remember(stroll) { booleanArrayOf(false) }
            val here by rememberUpdatedState(this)
            val settles = place.takeIf { settled && garden.reads > old && doing == null && where == Whereabouts.Home && !state.asleep && !state.travels }
            LaunchedEffect(stroll, settles) {
                val last = sat[0]
                sat[0] = settles
                val goes = bound[0]
                bound[0] = false
                if (settles == null || last == null || settles == last || here.shows(settles.first)) return@LaunchedEffect
                if (stroll.at.value?.let { it.x in here.looks() && (goes || it.x to it.y == last || it.clip == BuddyClips.WALK && here.shows(last.first)) } != true) return@LaunchedEffect
                if (hands.still || atPlay.value || here.led || errands.reads() || errands.taken || !isNow()) return@LaunchedEffect
                errands.along = true
                heads = true
                bound[0] = true
                try {
                    stroll.at.takeWhile { it?.x != settles.first && errands.along && !errands.taken && !errands.reads() && !atPlay.value }.collect { if (it != null) here.follow(it.x) }
                    bound[0] = false
                } finally { heads = false }
            }
            // At home it goes about there, and out there about its place, or it does what it does in the one place for that.
            val roam = land.roam.place()?.let { (from, to) -> (from..to).takeIf { from < to } } ?: land.walked()
            val busy = out != null && out.on.does != GardenOuting.LOOKS
            // It has left, and where it is out there nobody here knows yet. While it is before their eyes it goes on, to its door there.
            val leaves by remember(stroll) { derivedStateOf { spot.value?.inside == false } }
            val door = land.places.takeIf { where == Whereabouts.Between && leaves }?.firstOrNull { it.of == GardenPlace.SHELTER && it.shelter == outing?.shelter }?.door?.place()?.let { it.first to stand.second }
            // Where it is dry it needs no umbrella, and the garden has none for it from the moment it sets off. For as long as it rains it keeps the last
            // one over it until it is there. Along the puddles it has none.
            val goal = door ?: doing?.at ?: place
            val wet by remember(stroll, goal) { derivedStateOf { spot.value?.let { !it.inside && it.leg == null && it.x to it.y != goal } == true } }
            val umbrella = remember(garden.garden?.over, garden.over) { garden.umbrella() }
            val kept = remember(stroll) { arrayOfNulls<Umbrella>(1) }
            if (umbrella != null || !GardenPicture.rains(land.weather)) kept[0] = umbrella
            if (where == Whereabouts.Home || out != null || door != null) Living(
                hands.buddy, stroll,
                goal.let { at ->
                    stroll.ends(GardenGround(
                        at, roam, rows, stops = if (busy || door != null || doing != null || heads) listOf(at.first) else emptyList(), right = has?.right, away = where != Whereabouts.Home,
                        way = if (has != null) way else emptyList(), ladder = has?.ladder, door = inTo != null,
                    ))
                },
                from = laid[0].takeIf { hatched.value } ?: come?.at?.takeIf { !state.asleep }, land.shade, ring, hands.playing,
                onPet = { hands.onPet(); if (!hands.still && visit.card == null && stroll.rockets.value == null && errands.rocketing() != null) visit.goToSight() }, hands.onActed, errands = errands,
                small = when (growing) { null -> garden.before.takeIf { grows != null }; true -> was[0]; false -> null },
                lifted = garden.lifted, hold = games.hold, onStep = hands.sounds?.takeIf { land.season == GardenPicture.WINTER }?.let { it::step },
                umbrella = umbrella ?: kept[0]?.takeIf { wet && !state.travels },
            ) { at, high ->
                if (by == null) story?.let { Telling(it.clouds, garden.tales, feast, at, high) }
                Paper(huginn, GardenSaid.BUDDY, garden.tales) { at()?.let { it.x to it.y - high - it.up } }
                // The last work is what an egg is told of first.
                if (hands.still) Unit else if (reads) InCloud(told.asReversed(), TALES, garden, keeper, keeper::tale, at, high, hands.playing) { it.clip == BuddyClips.NOW && it.x == stand.first && it.y == stand.second }
                else InCloud(garden.garden?.thoughts.orEmpty(), THOUGHTS, garden, keeper, keeper::thought, at, high, hands.playing) { minds && it.carries == null && !it.inside && it.up == 0 && it.leg == null && it.ladder == null && stroll.goodbye.value == null && stroll.feast.value == null && stroll.lights.value == null && stroll.rockets.value == null && stroll.play.value == null }
            }
            if (its != null) {
                With(its, front = true, spot, atPlay, hands.playing, stroll::ridesFor)
                val listens = rememberCoroutineScope()
                val tune = its.tune
                if (!hands.still || tune != null) WithToTouch(
                    its, spot, atPlay, ring, offers = { !hands.still && garden.toy(it) != null && !state.asleep }, onPlay = { visit.play(it) },
                    onTune = visit.tunes?.takeIf { tune != null }?.let { tunes -> { visit.hears(tune, keeper, tunes, listens) } },
                )
            }
            trip.before(ring)
            games.before(ring)
            Feast(feast, guests[0], { n -> garden.garden?.family?.firstOrNull { it.generation == n }?.name.orEmpty() }, land.shade, ring, hands.playing)
            if (by != null) tale[0]?.let { Tells(it, guests[0], garden.tales, feast) }
        }
        Guests(garden.garden?.guests.orEmpty(), garden.guests, hands.playing, hands.still)
        if (!hands.still) Weather(land, hands.playing)
        // What is written there can be read through snow and rain. Whoever is down here has none up there meanwhile: it would lie
        // over what the buddy tells them.
        for (place in land.places) if (place.of == GardenPlace.ELDER && place.generation != handing && place.generation !in away) key(place.generation) {
            val kin = garden.garden?.family?.firstOrNull { it.generation == place.generation }?.name.orEmpty()
            if (kin.isNotEmpty() && roomForNames()) Name(kin, place)
        }
    }
}

// ------------------------------------------------------------ what is played with it

/** What there is of the games in the garden: what is behind the buddy and what is before it, and how a hand takes hold of it. */
private class Games(val hold: Modifier, val behind: @Composable () -> Unit, val before: @Composable (ring: Color) -> Unit)

/**
 * Something they have asked for is begun as soon as it can be. Not any more after this long where it cannot be, as it sleeps,
 * nor after so long whatever that waits for: nobody thinks of it by then. What there is to be seen once has so long to begin before it.
 */
private const val WISH_MS = 6_000L
private const val WISHES_MS = 60_000L

/** What it takes may be on its way here still: nobody waits for that any longer than this. */
private const val PICTURES_MS = 15_000L
private const val FIRST_MS = 4_000L
private const val TRIES_MS = 100L

/** One that does not get up for a ball has come no nearer for so long: it is as near as it comes. */
private const val STAYS_MS = 3_000L

/** So many of those with a finger on the garden, one after the other or not, and what they wished for is let go. */
private const val HELD = 10

/** The bushes come up this many rows over the last ones it walks on. */
private const val BUSH_UP = 8

/** From where it is lifted by nobody's hand it comes to the middle of what they see in this time. */
private const val COMES_MS = 300

/**
 * Where its ball lies for them. The picture has it beside the place the buddy is at, and that can be another one while they are here: before
 * their eyes the ball stays where it is, and goes there once they see neither of the two. [sure]: the garden has said by now how it is.
 */
@Composable
private fun GardenView.layOf(ball: Pair<Int, Int>?, visit: GardenVisit, sure: Boolean, isNow: () -> Boolean): Pair<Int, Int>? {
    LaunchedEffect(this, ball, sure) {
        if (ball == null || !sure || !isNow()) return@LaunchedEffect
        visit.lay?.takeIf { it != ball }?.let { was -> snapshotFlow { looks() }.first { seen -> listOf(was, ball).none { (x) -> x in seen.first - BALL..seen.last + BALL } } }
        visit.lay = ball
    }
    return ball?.let { visit.lay ?: it }
}

/** So many columns of its ball are on each side of where that lies. */
private const val BALL = 8

/**
 * The games: the ball that lies there, the bushes it hides behind, and somebody's hand that picks it up. All of that is while it is out
 * there at [home], and those of its [trip] are played out there: whoever plays one of them goes [along] with it from then on. [first]:
 * something is about to begin that is before these. [sure]: this is how it is by now.
 */
@Composable
private fun GardenView.plays(
    stroll: GardenStroll, land: GardenPicture, garden: GardenState, visit: GardenVisit, hands: Hands, rows: IntRange, trip: TripGames, home: Boolean, sure: Boolean, isNow: () -> Boolean, along: () -> Unit, first: () -> Boolean,
): Games {
    val state by hands.buddy.collectAsState()
    val play = stroll.play.collectAsState()
    val across = land.walked()
    val isHome by rememberUpdatedState(home)
    val may = { isHome && stroll.plays(hands.buddy.value) }
    // Somebody is at one, or at something that is seen only once: its ball is out of the way of that.
    val busy by remember(stroll) { combine(stroll.goodbye, stroll.feast, stroll.lights, stroll.rockets) { some -> some.any { it != null } }.distinctUntilChanged() }.collectAsState(false)
    val up = home && !state.asleep && !state.travels && state.opening == null
    val awake = up && !hands.still

    val lay = layOf(land.ball.place(), visit, sure, isNow)
    val ball = lay?.let { visit.rolled ?: it }
    // So often it has only looked at that where nothing moves.
    var looked by remember { mutableIntStateOf(0) }
    LaunchedEffect(looked) { if (looked > 0) { delay(LOOKED_MS); looked = 0 } }
    fun throws(it: GardenThrow) {
        val its = hands.buddy.value
        if (lay == null || ball == null) return
        // Whoever fetches it brings it back to where it lay, or, where they do not see so far by now, to where it lies. One that does not feel like it
        // stays where it is, and so does the ball then.
        val back = if (shows(lay.first)) lay else ball
        if (its.keen) { if (stroll.begin(its) { at, pace -> GardenFetch(back, it, at, rows, pace) }) visit.rolled = back.takeIf { on -> on != lay }; return }
        val looks = its.sheet?.steps(BuddyClips.PEEKS).orEmpty().sumOf { step -> step.ms }
        if (hands.still) looked++ else if (!stroll.begin(its, comes = false) { at, _ -> GardenGlance(lay.second, it, at, looks) }) return
        visit.rolled = it.to to lay.second
    }
    // Awake, or with somebody's hand on it, it looks at no ball any more.
    LaunchedEffect(stroll, state.keen, state.act != null) { if (state.keen || state.act != null) stroll.touch { game, ms -> (game as? GardenGlance)?.wakes(ms) } }
    val glances by remember(play) { derivedStateOf { play.value?.child?.clip == BuddyClips.PEEKS } }

    val bush = garden.bush
    fun hides() {
        val high = hands.buddy.value.sheet?.run { ground() - brow() } ?: return
        val all = bushes(bush?.wide ?: return, (rows.last - BUSH_UP).coerceAtLeast(rows.first), across)
        // Whatever had the keyboard may be about to go.
        if (stroll.begin(hands.buddy.value) { at, _ -> GardenSeek(all, Random.nextInt(all.size), at, high, middle.roundToInt(), rows) }) hands.keep()
    }

    // In somebody's hand, or in nobody's, since that visit.
    var carried by remember(stroll) { mutableStateOf<GardenLift?>(null) }
    val since = remember(stroll) { intArrayOf(0) }
    fun lifts(): Boolean {
        if (garden.lifted == null) return false
        var lift: GardenLift? = null
        if (!stroll.begin(hands.buddy.value) { at, _ -> GardenLift(at, rows, across).also { lift = it } }) return false
        carried = lift
        since[0] = visit.visits
        return true
    }
    fun puts() {
        val lift = carried ?: return
        carried = null
        if (isNow()) visit.puts = null
        stroll.touch { game, ms -> if (game === lift) { lift.letGo(ms); if (isNow()) visit.put(lift.under, since[0], garden.atHome()) } }
    }
    val drops by rememberUpdatedState(::puts)
    DisposableEffect(this, stroll) { onDispose { drops() } }
    // Whatever has ended that, it is in nobody's hand any more: so it is where nobody sees the garden for a while.
    LaunchedEffect(stroll) { stroll.play.collect { if (it == null) { carried = null; if (isNow()) visit.puts = null } } }
    CarriesAlong(carried.takeIf { visit.puts == null }) { stroll.at.value?.x }
    // In nobody's hand it hangs in the middle of what they see, and goes along with that.
    val hangs = carried.takeIf { visit.puts != null }
    LaunchedEffect(this, hangs) {
        if (hangs == null) return@LaunchedEffect
        val from = stroll.at.value?.x?.toFloat() ?: middle
        fun over(x: Float) = stroll.touch { game, _ -> if (game === hangs) hangs.over(x) }
        animate(0f, 1f, animationSpec = tween(COMES_MS)) { f, _ -> over(from + (middle - from) * f) }
        snapshotFlow { middle }.collect(::over)
    }

    val wish = visit.wish
    val begins by rememberUpdatedState { kind: GardenGame.Kind ->
        when (kind) {
            GardenGame.Kind.BALL -> if (ball != null && garden.ball != null && may()) { throws(thrown(ball, stroll.at.value?.x, across)); true } else false
            GardenGame.Kind.HIDE -> if (bush != null && hands.buddy.value.keen && may()) { hides(); true } else false
            GardenGame.Kind.LIFT -> if (lifts()) { visit.puts = ::puts; true } else false
            else -> trip.begins(kind)
        }
    }
    val before by rememberUpdatedState(first)
    val now by rememberUpdatedState(garden)
    val lies by rememberUpdatedState(ball?.first)
    LaunchedEffect(this, wish) {
        if (wish == null) return@LaunchedEffect
        var (never, begin, comes) = listOf(0L, 0L, 0L)
        // They may have wished for that long before there was anything to be seen here, or have been away since.
        visit.late()
        // For so long it has been at this column.
        var (stays, last) = 0L to 0
        // They have been taken to it while it was on its ride (true), or was not (false).
        var rode: Boolean? = null
        // So often something has come between on the way there, such as a finger, and where they were then. Whoever goes on with that,
        // or is a whole view away from there after it, would rather be somewhere else.
        var (held, left) = 0 to 0f
        // Nobody is pulled back while they pull at the garden themselves, nor while a flick of theirs goes on.
        suspend fun goes(x: Float): Boolean = (!led && goTo(x)).also { if (it) held = 0 else if (held++ == 0) left = middle }
        while (true) {
            val from = hands.now()
            hands.playing.first { it }
            if (!isNow()) return@LaunchedEffect
            visit.waited += hands.now() - from
            visit.counted()
            if (visit.waited >= WISHES_MS || never >= WISH_MS || comes >= PICTURES_MS || held >= HELD || held > 0 && byThem && abs(middle - left) > wide / fit.pixel) break
            val on = stroll.game
            // They are at that. A ball is thrown again when it is back, and what is as good as over out there begins again after that.
            if (on == wish && on != GardenGame.Kind.BALL && !(on.away && visit.atHand == null)) break
            if (!stroll.shows) {
                visit.waited += TRIES_MS
                if (before() && begin < FIRST_MS) begin += TRIES_MS else {
                    // One game at a time: it comes out by itself, or is put down.
                    if (on == GardenGame.Kind.HIDE) stroll.touch { game, ms -> (game as? GardenSeek)?.comesOut(ms) } else if (on?.away == true) visit.atHand?.ends() else visit.puts?.invoke()
                    // Whoever would like to play that out there sees it come back from its ride, and is taken to where that is
                    // played: each of that once, for they may go somewhere themselves.
                    val rides = wish.away && stroll.rides
                    val toy = now.toy(wish)
                    // It may also be on a long way back from where they played the last time.
                    visit.soon = rides || toy != null && stroll.sets.value
                    var there = true
                    if (toy != null) {
                        val at = stroll.at.value?.x ?: middle.toInt()
                        val to = middleOf(toy, at)
                        // Whoever has gone far from all of that since then has thought better of it.
                        if (rode != null && at !in near() && to.toInt() !in near()) break
                        if (rides) {
                            if (rode != true) {
                                if (!shows(at)) goTo(at + 0.5f)
                                rode = true
                                along()
                            }
                            // They may have looked about while it waited: it begins before their eyes, and nowhere else.
                        } else if (rode != false || !sees(to) && stroll.plays(hands.buddy.value) && now.ready(wish) != null) {
                            there = goes(to)
                            if (there) { rode = false; along() }
                        }
                    }
                    if (wish == GardenGame.Kind.BALL) lies?.let { x ->
                        // One that does not get up for that is to be seen as well: until it has come along with them and lies there nobody throws anything.
                        val its = stroll.at.value?.takeIf { !hands.buddy.value.keen }
                        val both = its?.takeIf { abs(it.x - x) + 2 * GardenStroll.BODY <= wide / fit.pixel }?.x
                        if (!shows(x) || both != null && !shows(both)) there = goes(((both ?: x) + x) / 2f + 0.5f)
                        // Its ground can end before what they see: as near as it comes it is thrown all the same.
                        if (its != null) {
                            if (its.x == last) stays += TRIES_MS else { stays = 0; last = its.x }
                            if ((its.x !in looks() || its.clip != BuddyClips.NOW) && stays < STAYS_MS) there = false
                        }
                    }
                    // It may have begun to stand still meanwhile.
                    if (there && hands.playing.value && isNow() && begins(wish)) break
                    // What it takes may be on its way here still, and the buddy at something.
                    if (hands.buddy.value.let { it.asleep || it.travels || wish == GardenGame.Kind.HIDE && !it.keen } || !now.offers(wish) || !wish.away && !isHome) never += TRIES_MS
                    else if (toy != null && now.ready(wish) == null) comes += TRIES_MS
                }
            }
            delay(TRIES_MS)
        }
        visit.plays()
    }

    val out by remember(play) { derivedStateOf { play.value?.before == true } }
    return Games(
        hold = if (!awake || garden.lifted == null) Modifier else Modifier.liftable(
            stroll, onHold = { stroll.held = it }, onLift = ::lifts, onMove = { by -> stroll.touch { game, _ -> (game as? GardenLift)?.by(by.x / fit.pixel, by.y / fit.pixel) } }, onDrop = ::puts,
        ),
        behind = { if (bush != null && out) Bushes(bush, play) },
        before = { ring ->
            if (bush != null && !out) Bushes(bush, play)
            // Where nothing moves nobody fetches it, but it can be looked at.
            if (!busy && ball != null) garden.ball?.let { TheBall(it, ball, play, { stroll.at.value?.x }, across, awake = up && (!hands.still || !state.keen), ring, hands.playing, may, onThrow = { how -> throws(how) }, onWish = { visit.play(GardenGame.Kind.BALL) }) }
            if (glances || looked > 0) key(looked) { Says(GardenWords.glances(state.view?.buddy?.name.orEmpty()), "glance") }
            if (bush != null) BushesToTouch(bush, play, ring, onGone = hands.back) { n -> stroll.touch { game, ms -> (game as? GardenSeek)?.touch(n, ms) } }
            PlayAir(play, bush?.leaves.orEmpty().map { Color(argbOf(it)) })
        },
    )
}

/** Where nothing moves it is said for so long that it has looked at its ball. */
private const val LOOKED_MS = 2_700L

/** The column in the middle of a way that the buddy goes along by itself. Null: there is none. */
private fun List<GardenStretch>.middle(): Float? = takeIf { it.isNotEmpty() }?.map { it.at.first }?.let { (it.min() + it.max()) / 2f }

/** Whether all of that is seen at once here, with whoever goes along it and what that has with it. */
private fun GardenView.hasRoom(way: List<GardenStretch>): Boolean = way.map { it.at.first }.let { all -> all.isNotEmpty() && all.max() - all.min() + 2 * RIDER <= wide / fit.pixel }
private const val RIDER = 34

/** What there is to be seen as Huginn comes, before the day of that. And what was said longer ago than this may be from another evening. */
private const val COMES = "huginn"
private const val LEAVES = "leaving"
private const val OLD_MS = 10 * 60_000L

/** From no further than this does an old one come to the tree with its child: everything of its home is nearer than that. */
private const val NEAR_HOME = 500

/** Whatever can be seen again in a moment needs no button. */
private const val ROAD_MS = 1_500L

/** So many columns from an old one stands its child. */
private const val BESIDE = 28

/** Whoever tells of a trip is so wide to each side of their feet, and twice as high, and those who listen sit so many rows further down. */
private const val TELLER = 20

/** So many rows over the grass is the middle of one of its rockets. */
private const val ROCKET = 12
private const val LISTENERS = 18

/** The pose of one that is up at night, with a light. */
private const val LANTERN = "lantern"

/** Whether it takes nothing anywhere just now: it sleeps, or has a sign to hold up, or cannot walk. Not so while its picture is on its way. */
private fun BuddyState.staysAtHome(): Boolean {
    val buddy = view?.let { it.buddy ?: return true } ?: return false
    return asleep || buddy.mood?.sign != null || sheet?.steps(BuddyClips.WALK)?.isEmpty() == true
}

/** One of the family in its nest. A tap pets it, and says who it was. One that has just climbed up there is [glad]. */
@Composable
private fun GardenView.Elder(place: GardenPlace, kin: GardenKin?, sheet: BuddySheet?, playing: StateFlow<Boolean>, ring: Color, glad: Boolean, onPress: () -> Unit) {
    val density = LocalDensity.current
    // How often it has been petted here: each time it answers from the beginning.
    var strokes by remember { mutableLongStateOf(0) }
    var petted by remember { mutableStateOf(glad) }
    if (sheet != null) Box(over(place)) {
        key(petted, sheet.key) {
            BuddySprite(
                sheet, if (petted) BuddyClips.PETTED else BuddyClips.NOW, size = with(density) { (place.wide * fit.pixel).toDp() },
                playing = playing, run = strokes, onEnd = if (petted) { { petted = false } } else null,
            )
        }
    }
    Box(
        over(place).pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = kin?.let(GardenWords::who).orEmpty() }
            .pressable("Pet ${kin?.name.orEmpty()}", ring) { strokes++; petted = true; onPress() }
            .testTag("$GARDEN_TAG.elder${place.generation}"),
    )
}

// ------------------------------------------------------------ in a room

/** The part of this room that its door opens to: where the newest work is. */
private fun GardenRoom.door(): Int = (newest / wide).coerceIn(parts.indices)

/** A door opens onto something: until what they come for in [house] is here, and painted, they stand before it. That is the newest work, or the buddy at its window. */
@Composable
private fun Door(house: String, garden: GardenState, keeper: GardenKeeper, visit: GardenVisit) {
    val room = garden.garden?.rooms?.get(house)?.newestParts()
    if (room == null) {
        // It is asked for again before it is not there: the work they come for can be the first of its house, and what was
        // read before that knows nothing of it.
        val before = remember { garden.reads }
        LaunchedEffect(Unit) { keeper.look() }
        LaunchedEffect(garden.reads) { if (garden.reads != before) visit.hasNoRoom(house) }
        return
    }
    val n = visit.window?.takeIf { it.room == house }?.let { it.part - room.from }?.takeIf { it in room.parts.indices } ?: room.door()
    val first = room.parts[n]
    LaunchedEffect(first) { keeper.part(house, room.from + n, first) }
    val picture = garden.parts[first]
    LaunchedEffect(picture?.key) { if (picture != null) { visit.paint.of(picture); visit.opens(house) } }
}

@Composable
private fun Room(house: String, garden: GardenState, keeper: GardenKeeper, visit: GardenVisit, hands: Hands) {
    val room = garden.garden?.rooms?.get(house)?.newestParts()
    // By night all of it has other names, and in a storm: whoever is in it stays, with what there was of it, until the first of them is here.
    val last = remember { arrayOfNulls<GardenPicture>(1) }
    val like = room?.run { garden.parts[parts[door()]] ?: parts.firstNotNullOfOrNull { garden.parts[it] } ?: last[0] }
    last[0] = like
    if (room == null || like == null) {
        // It is not there any more, or it is another one's.
        LaunchedEffect(Unit) { visit.shuts(house) }
        return
    }
    DisposableEffect(Unit) { onDispose { hands.lacks.value = false } }
    // The first parts of a room go up into its attic, and those of a very long one are left out: with each of them all the
    // others move. Where somebody is in it is counted from where it began once.
    val left = room.from * room.wide
    val stroll = remember { GardenStroll(hands.now) }
    key(room.from) {
        GardenScene(
            like, room.wide * room.parts.size, 0 until room.end.coerceIn(1, room.wide * room.parts.size),
            middle = { visit.middles[house]?.minus(left) }, onMiddle = { visit.middles[house] = it + left }, openAt = { room.newest.toFloat() },
            keys = hands.keys, still = hands.still, modifier = Modifier.testTag("$GARDEN_TAG.room"), onStep = { visit.step(it, keeper::look) }, onWalk = { visit.way?.over = true },
        ) {
            val state by hands.buddy.collectAsState()
            // At a window of this room, or on its rug: then it is in no other one.
            val window = garden.atWindow(state)
            val pane = window?.takeIf { it.room == house }?.let { it.x - left }
            hands.Hears(here = { visit.open == house }) {
                // By the hearth, and nowhere else in a house. And the rain, where it is at a window.
                val at = room.parts.indices.mapNotNull { n -> garden.parts[room.parts[n]]?.fire?.place()?.let { n * room.wide + it.first } }
                looks().let { seen -> (pane != null && pane in seen && garden.garden?.busy?.atWindow == true).let { near -> GardenAround(fire = garden.fire != null && at.any { it in seen }, weather = garden.land?.weather.takeIf { near }, window = near) } }
            }
            val lit = remember { mutableStateOf(visit.paint[like.key] != null) }
            Wall(house, room, like, garden, keeper, visit, hands) { lit.value = true }
            // Whoever is with it in there as it goes to bed goes along, and so in the morning.
            val middle = remember { intArrayOf(room.newest) }
            LaunchedEffect(this, room.newest) {
                if (room.newest != middle[0] && house in garden.shelters() && visit.card == null) goTo(room.newest.toFloat())
                middle[0] = room.newest
            }
            // Asleep it is where it lives, and on a journey it is not here at all. Awake it comes with the first of the wall: into
            // the houses while it is at home and at nothing there, and out there into the room it has there.
            val about = garden.whereabouts()
            val comes = if (house in garden.shelters()) about.shelter == house else if (window != null) pane != null else about == Whereabouts.Home && !garden.homes && garden.doing(state, visit) == null
            // Whoever has it in view as it goes there goes along, unless they read what hangs here.
            LaunchedEffect(this, pane) { if (pane != null && visit.card == null && stroll.at.value?.let { it.x in looks() } == true) goTo(pane + 0.5f) }
            if (lit.value && comes && !state.asleep && !state.travels && state.opening == null && like.stand.size > 1) Living(
                hands.buddy, stroll,
                remember(room, like.stand, pane, window?.y, window?.right) {
                    val long = 0..room.wide * room.parts.size
                    if (pane != null && window != null) GardenGround(pane to window.y, long, window.y..window.y, stops = listOf(pane), right = window.right)
                    else GardenGround(like.stand[0] to like.stand[1], long, like.stand[1]..like.stand[1], stops = room.parts.indices.map { it * room.wide + like.stand[0] })
                },
                from = null, like.shade, Color(argbOf(like.ink)), hands.playing, hands.onPet, hands.onActed, music = { pane == null && (visit.tunes?.beat ?: -1) >= 0 },
                small = garden.before.takeIf { garden.garden?.party != null && !hands.still },
            ) { at, high ->
                // What it thinks of there: the sun.
                if (!hands.still) InCloud(listOfNotNull(window?.thinks), THOUGHTS, garden, keeper, keeper::thought, at, high, hands.playing) { state.act == null && it.clip == BuddyClips.NOW && it.x == pane }
            }
        }
    }
}

/**
 * The parts of [room] that are in view and those beside them, with what hangs there.
 *
 * @param like a part that is here: one that is not is a bare wall like its
 */
@Composable
private fun GardenView.Wall(
    house: String, room: GardenRoom, like: GardenPicture, garden: GardenState, keeper: GardenKeeper, visit: GardenVisit, hands: Hands, onPainted: () -> Unit,
) {
    val seen by remember(this, room) { derivedStateOf { looks().let { it.first / room.wide..it.last / room.wide } } }
    // What has the keyboard stays, however far they go from it: the keyboard would be gone with it.
    var held by remember { mutableStateOf<Int?>(null) }
    val near = room.parts.indices.filter { it in seen.first - 1..seen.last + 1 || it == held }

    val on = visit.card as? GardenCard.Work
    val way = visit.way?.takeIf { it.id == on?.id }
    // It hangs further along than what is in view and what is beside that: there first, and then to the very place.
    LaunchedEffect(way, on?.part, room.parts.size) {
        val part = on?.part?.minus(room.from)?.takeIf { it in room.parts.indices && it !in near } ?: return@LaunchedEffect
        if (way != null && !way.over) goTo((part + 0.5f) * room.wide)
    }
    // What the card is about hangs over it, not behind it. Until the next one is known the wall stays as it is.
    val kept = (visit.card as? GardenCard.Kept)?.place
    val place = kept ?: on?.let { near.firstNotNullOfOrNull { n -> garden.parts[room.parts[n]]?.places?.firstOrNull { it.of == GardenPlace.WORK && it.id == on.id } } }
    val free = hands.free()
    LaunchedEffect(this, on == null, place, free) { if (free != null && (on == null || place != null)) lift(place, free) }
    val state by hands.buddy.collectAsState()

    // What was new when they came in, or came since, has stars round it until they go, seen or not.
    val new = garden.news.filter { it.building == houseOf(house) }.map { it.id }
    val starred = remember { HashSet<String>() }
    starred += new

    var bare = false
    for (n in near) key(n) {
        val at = n * room.wide
        LaunchedEffect(room.parts[n]) { keeper.part(house, room.from + n, room.parts[n]) }
        // Something new hangs there: what was there stays until that is here.
        val last = remember { arrayOfNulls<GardenPicture>(1) }
        // A house that has grown has another room, with other rows.
        val part = (garden.parts[room.parts[n]] ?: last[0])?.takeIf { it.tall == like.tall && it.line == like.line }
        last[0] = part
        if (part == null && n in seen) bare = true
        var painted by remember { mutableStateOf(part != null && visit.paint[part.key] != null) }
        if (!painted) Bare(like, at, room.wide)
        if (part != null) {
            Painted(part, at, visit.paint) { painted = true; onPainted() }
            val ring = Color(argbOf(part.ink))
            Box(Modifier.fillMaxSize().onFocusChanged { if (it.hasFocus) held = n else if (held == n) held = null }) {
                Hearth(part, at, garden.fire, hands.playing)
                for (it in part.places) when (it.of) {
                    GardenPlace.BED -> {
                        // Awake it stands there itself, and the garden hears of that a moment later.
                        val sheet = garden.bed?.takeIf { garden.whereabouts().shelter == house && state.asleep }
                        val view = state.view
                        if (sheet == null || view == null) Kept(it, GardenWords.BED, "", at, ring, visit)
                        else InBed(it, at, sheet, BuddyWords.picture(view), view.buddy?.name.orEmpty(), ring, hands.playing, hands.onPet)
                    }
                    GardenPlace.TOY -> GardenWords.toy(it.toy).let { (name, words) -> Kept(it, name, words, at, ring, visit) }
                    GardenPlace.FIND -> Kept(it, GardenWords.called(it.title.ifEmpty { it.find }), "", at, ring, visit)
                }
                for (ladder in part.places) if (ladder.of == GardenPlace.LADDER && ladder.house in garden.garden?.rooms.orEmpty()) key(ladder.house) {
                    Touch(ladder, GardenWords.ladder(ladder.house), "Climb", ring, "$GARDEN_TAG.ladder", at, chosen = visit.house == ladder.house) {
                        if (visit.house == ladder.house) keeper.look()
                        visit.climb(ladder.house)
                    }
                }
                for (work in part.places) if (work.of == GardenPlace.WORK) key(work.id) {
                    val words = listOf(work.title, work.maker, if (work.id in starred) "new" else "").filter { it.isNotEmpty() }.joinToString(", ")
                    Touch(work, words, "Look at it", ring, "$GARDEN_TAG.work.${work.id}", at, chosen = work.id == on?.id) { visit.show(GardenCard.Work(work.id, work.title, work.maker)) }
                    if (work.id in starred) Twinkle(work, at, hands.playing)
                    // It has been in front of them for a moment: they have seen it.
                    if (work.id in new) LaunchedEffect(Unit) {
                        snapshotFlow { at + work.x + work.wide / 2 in looks() }.collectLatest { if (it) { delay(SEEN_MS); keeper.seen(work.id) } }
                    }
                    // From the card one goes on to the next, and that comes into the middle. Whoever walks on from there is not fetched back.
                    if (way != null && way.id == work.id) LaunchedEffect(way) {
                        if (way.over) return@LaunchedEffect
                        way.over = true
                        val middle = at + work.x + work.wide / 2f
                        if (scroll.isScrollInProgress || middle.toInt() !in looks().let { it.first + work.wide..it.last - work.wide }) goTo(middle)
                    }
                    visit.tunes?.takeIf { it.on == work.id }?.let { Notes(work, at, it) }
                }
            }
        }
    }
    SideEffect { hands.lacks.value = bare }
}

/** Something in the room it has on its trips, in the part of that which begins at column [from]. */
@Composable
private fun GardenView.Kept(place: GardenPlace, name: String, words: String, from: Int, ring: Color, visit: GardenVisit) = key(place.of, place.n) {
    Touch(place, name, "Look at it", ring, "$GARDEN_TAG.${place.of}${if (place.of == GardenPlace.FIND) place.n else ""}", from, chosen = visit.card.let { it is GardenCard.Kept && it.place == place }) { visit.show(GardenCard.Kept(place, name, words)) }
}

/** The tune that is on lights up on its sheet on the wall, note by note, as it is heard. */
@Composable
private fun GardenView.Notes(place: GardenPlace, at: Int, tunes: GardenTunes) = Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.notes")) {
    val beat = tunes.beat
    if (beat < 0) return@Canvas
    fun box(x: Int, y: Int, wide: Int, tall: Int, colour: Color, alpha: Float = 1f) =
        drawRect(colour, Offset(across(at + x).toFloat(), down(y).toFloat()), Size((wide * fit.pixel).toFloat(), (tall * fit.pixel).toFloat()), alpha)
    for ((bar, where) in tunes.bars.zip(place.notes)) {
        if (where.size < 3 || bar.from + bar.long <= beat) continue
        val (x, y, wide) = where
        if (bar.from > beat) box(x, y, wide, 2, PAPER, 1 - NOT_YET) else {
            box(x, y, wide, 2, PAPER)
            box(x - 1, y - 3, wide + 2, 4, RIM)
            box(x, y - 2, wide, 2, inkOf(bar.pitch))
        }
    }
}
