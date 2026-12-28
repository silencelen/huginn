package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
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
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyMoodWords
import com.silencelen.huginn.ui.BuddyNotNow
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.DoorWay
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
import com.silencelen.huginn.ui.GardenStop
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
import com.silencelen.huginn.ui.stops
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.under
import com.silencelen.huginn.ui.waits
import com.silencelen.huginn.ui.walked
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

const val GARDEN_TAG = "garden"

/** What somebody looks at in the garden: something out there, of which they are told, or that they have before them. */
sealed interface GardenCard {
    /** The buddy itself, with the bubbles round it ([GardenVisit.part]). */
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

    /** Something it has left lying there of what it had got up to by itself, and what there is to [say] of that. */
    data class Lies(val id: String, val say: String) : GardenCard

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

    /** It is held up before them, and the garden is dark behind it. Of all else they are told out there, where it is. */
    val held: Boolean get() = this is Work || this is Print || this is Book || this is Day || this is Diary
}

/**
 * Where somebody is in the garden, and what they listen to there. The app keeps it, so that they are there again when
 * they come back.
 *
 * @param clock one that only goes forward, also while the device sleeps
 * @param player what this device plays a tune with. Null: it has nothing for that.
 * @param close how close they are to it on this device
 */
@Stable
class GardenVisit(private val clock: () -> Long, player: TunePlayer? = null, internal val close: GardenClose = GardenClose.here()) {
    /** The room they have gone into, that of a house or the attic over it, or whose door or ladder they stand before. Null: outside. */
    var house: String? by mutableStateOf(null)
        private set

    /** The one they see: [house], as soon as there is something of it to be seen, and until then the one they come from. */
    internal var open: String? by mutableStateOf(null)
        private set

    /** They wait before a door, or at the foot of a ladder. */
    internal val waits: Boolean get() = house != open

    /** They are on their way in at a door out here: until they are close to it that is not open. Null: they are not, or it is one they do not see. */
    internal var nears: WayIn? by mutableStateOf(null)
        private set

    /** They are close to that door by now, and go in if there is something behind it. */
    internal fun reaches(way: WayIn) { way.there = true; if (nears === way) goesIn(way) }

    /** This [way] is over, or there is none to be seen: whatever is behind the door is seen as soon as it is here. */
    internal fun passes(way: WayIn) { if (nears === way) { nears = null; goesIn(way) } }

    /** Nobody is let into another house than the one they are at. */
    private fun goesIn(way: WayIn) { if (way.ready && house == way.house) open = way.house }

    /** They have the map before them. */
    var map by mutableStateOf(false)
        internal set

    /** The place of the land they are at. Null: they see all of it, or it is not here yet. */
    internal var stop: GardenStop? by mutableStateOf(null)

    /** Where they are, in a word or two: that is written over the garden. */
    val title: String get() = house?.let(GardenWords::house) ?: stop?.let(GardenWords::stop) ?: GardenWords.TITLE

    /** The place they have pressed on the map, until they are there. */
    internal var bound: Bound? by mutableStateOf(null)
    internal fun flies(to: GardenStop) { map = false; walks(); bound = Bound(to) }

    /** What goes along as they do out there, and whether it does just now. */
    internal var scrolls: ScrollState? by mutableStateOf(null)
    internal val moving: Boolean get() = bound != null || scrolls?.isScrollInProgress == true

    /** What that is. Null: nothing. */
    var card: GardenCard? by mutableStateOf(null)
        private set

    /** Which of the bubbles are round the buddy, while they are. Null: the first ones. */
    var part: BubblePart? by mutableStateOf(null)
        internal set

    /** It asks something, and is not where they are: then there is only its face at the edge of the window. */
    internal var unseen by mutableStateOf(false)

    /** The same, but not what it asks elsewhere: with that there is nothing before them. What comes up by itself while they have the map waits until that is away. */
    internal val facing: GardenCard? get() = card.takeUnless { map || unseen && it is GardenCard.Idea }

    /** Something has to be answered before it is done: this is the no to that. */
    internal var asking: (() -> Unit)? by mutableStateOf(null)

    /** The last press while something stood over the garden, and what that is now: a double click does not go through it. */
    val clicks = LastPress()
    internal fun stands(): Any? = if (asking != null) "asked" else if (map) "map" else card.let { if (it == null) null else if (it.held) "held" else if (it == GardenCard.Home) "up" to part else "said" }

    /**
     * It has come before them without their going there, and they have not touched it: they are only passing. Nothing in it is seen
     * by them until then, nothing is said to them, and nothing there takes the keyboard. The first press, key or turn of a wheel in it ends that.
     */
    var guest by mutableStateOf(false)

    /**
     * What has come up before them by itself since they opened the app, and stood there for long enough to be seen: what [today] is called, and the
     * number of its [idea].
     */
    internal class Up(val today: String? = null, val idea: Long? = null)
    internal var up by mutableStateOf(Up())
        private set
    internal fun comesUp(today: String? = up.today, idea: Long? = up.idea) { if (today != up.today || idea != up.idea) up = Up(today, idea) }

    /** As much of that as does not come up once more, where they have not gone to the garden. Null: they have, and there it comes up each time. */
    internal var past: Up? by mutableStateOf(null)
        private set

    /** It is beside something else of theirs once more. */
    fun comesBy() {
        past = up
        (card as? GardenCard.Idea)?.let { if (!wanted && it.seq == up.idea) loses() }
    }

    /** They have gone to it. */
    fun comesTo() { past = null }

    /** They open the app the next time, or this is another garden: all of that is new to them. */
    fun begins() {
        up = Up()
        if (past != null) past = up
    }

    /** They would like to have a picture taken. */
    internal var snaps by mutableStateOf(false)

    /** The last thing it has said that they have seen over its head, and whether there is something it says there now. */
    internal var told by mutableLongStateOf(0L)
    internal var says by mutableStateOf(false)

    /** What it calls to whoever has just come upon it, the time number [seq] of what it gets up to by itself. */
    internal class Call(val seq: Long, val words: String)
    internal var calls: Call? by mutableStateOf(null)

    /** Nothing is said out there, over its head or at a thing, and nothing is round it. */
    internal val quietly: Boolean get() = card.let { it == null || it.held } && !says && asking == null

    /** They look at the garden and at nothing else, and have nothing to do with the buddy just now. */
    internal val free: Boolean get() = card == null && asking == null && !map && !watches && wish == null && atHand == null && puts == null && !waits

    /** Opens the card of something they have touched. Whoever stood before a door, or was on the way to one, has thought better of it. */
    fun show(card: GardenCard) {
        staysOut()
        now(card)
    }

    /** They go through no door that has not opened by now. */
    private fun staysOut() { nears = null; house = open }

    private fun now(on: GardenCard) {
        // Whoever turns to something else has not said yes.
        asking?.invoke()
        // Their hands are free for that, and nothing waits for them behind it.
        puts?.invoke()
        atHand?.ends()
        wish = null
        if (on != GardenCard.Print) print = null
        part = null
        over = false
        map = false
        if (on is GardenCard.Work) way = Way(on.id)
        // Before the card itself: whoever watches that may look at this at once.
        wanted = on is GardenCard.Idea
        card = on
    }

    /** Closes the card. A door that has not opened by then stays shut. */
    fun close() {
        (card as? GardenCard.Idea)?.let { hear(it.seq) }
        if (card == GardenCard.Print) print = null
        card = null
        staysOut()
    }

    /** The last picture they have taken here, until it has been looked at, or a while has gone by. */
    var print: GardenPrint? by mutableStateOf(null)
        internal set

    /** The idea they have put away here, or answered: it does not come up again by itself. */
    internal var heard: Long? by mutableStateOf(null)
        private set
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
    /** So often they have set off by themselves. */
    internal var strides by mutableIntStateOf(0)
        private set
    internal fun walks() { walked = true; strides++ }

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
        road = null
        room?.let(::goInto)
        if (window != null) { goTo(window); brought = window.room }
        // They are in there from the first moment on.
        nears?.let(::passes)
        led = house
    }

    /** The room they have come in to because it was at its window there. Null: they have gone somewhere by themselves since. */
    private var brought: String? = null

    /** The room they have been taken into, wherever in it the buddy is. Null: into none, or they have gone somewhere by themselves since. */
    private var led: String? = null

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
        out()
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
        // Whoever was on the way to a place has come there by the next time, and sees the garden then, and not its map.
        map = false
        bound?.at?.let { middles[null] = it }
        bound = null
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
        out()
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

    /** Whether what they would like to play waits until it is back from a way of its own. */
    internal var soon: Boolean
        get() = later && wish != null
        set(it) { later = it }
    private var later by mutableStateOf(false)

    /** What they have chosen from its washing line, until the buddy has come and put that on. */
    internal var wears: GardenDressing? by mutableStateOf(null)

    /** They would like to see that line. */
    internal var toLine by mutableStateOf(false)
    internal fun goToLine() {
        out()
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
    val goesBack: Boolean get() = map || asking != null || facing != null || house != null || puts != null || atHand != null || soon

    /** The same without what has come up by itself, or where they have been taken: that is theirs, and they come back to it. */
    val holds: Boolean get() = map || asking != null || puts != null || atHand != null || soon || hasBook() || card.let { it != null && (it !is GardenCard.Idea || wanted) } || house != null && house != led

    /** What the card is about is not there any more. */
    internal fun loses() { card = null; over = true }

    /** Puts the book that a finger has taken out back on its shelf. False: there is none. */
    internal var putsBack: () -> Boolean = { false }

    /** Whether there is one that a finger has taken out. */
    internal var hasBook: () -> Boolean = { false }

    /** Whether the card came up by itself only just now: nobody can have meant that yet. */
    internal var fresh: () -> Boolean = { false }

    /** They have asked it what it would like: that is there also while it sleeps, or is to be quiet. */
    private var wanted = false

    /**
     * What it asks about now, if anything: the card for that comes up by itself, outside and where no other is, and goes when it is over.
     * One they have [wanted] goes once that is not [open] any more.
     */
    internal fun asks(idea: Long?, open: Long?) {
        if ((card as? GardenCard.Idea)?.let { it.seq != if (wanted) open else idea } == true) loses()
        if (idea != null && idea != heard && idea != past?.idea && card == null && house == null) { wanted = false; over = false; card = GardenCard.Idea(idea) }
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

    /** How far the clouds have gone on: whoever comes back finds them where they were. */
    internal val drift = Drift()

    /** To what it has made of one kind, in the garden that [family] has now, from wherever they are. */
    fun goInto(house: String, family: String?) { family?.let(::with); goInto(house) }

    fun goInto(house: String) {
        // The newest work is what they come for, each time.
        middles.remove(house)
        map = false
        bound = null
        window = null
        brought = null
        led = null
        if (this.house != house) {
            // From outside they come closer to its door first.
            nears = if (this.house == null) WayIn(house) else null
            quiet()
            open = null
        } else nears?.hurries = true
        wish = null
        asking?.invoke()
        // This first: outside and with no card open, the buddy could ask something.
        this.house = house
        card = null
    }

    /** Up a ladder or down one, into another [room] of the same house, where whoever plays a tune is heard still. */
    fun climb(room: String) {
        asking?.invoke()
        card = null
        nears = null
        // Down there they are where they went up. Up there it is the ladder again they come out of.
        if (isAttic(room)) middles.remove(room)
        house = room
    }

    /** There is something behind the door of [house] now. */
    internal fun opens(house: String) {
        if (this.house != house) return
        val way = nears
        if (way != null && !way.there) way.ready = true else open = house
    }

    /** Nothing of the room of [house] is here any more, for now: they are before its door again, and hear nothing of it. */
    internal fun shuts(house: String) { if (open == house) { open = null; nears = null; quiet() } }

    /** [house] has no room to go into, or not any more. What is on the card is close where they are then as well. */
    internal fun hasNoRoom(house: String) {
        if (this.house != house) return
        nears = null
        if (open == house) open = null
        this.house = open
        if (open == null) quiet()
    }

    /** To [work], which [family] has made, from wherever they are: its card is open at once, and they go in as soon as its room is there to be seen. */
    fun goTo(work: BuddyWork, family: String?) {
        family?.let(::with)
        // Something new is never up in the attic.
        if (house != work.building) { if (house?.let(::houseOf) == work.building) climb(work.building) else goInto(work.building) }
        // What they come for is before them already, and the way there behind that.
        nears?.let(::passes)
        now(GardenCard.Work(work.id, work.title))
    }

    /** To something out there, from wherever they are, and from any way they were on. */
    private fun out() { map = false; bound = null; if (house != null) leave() else close() }

    /** Outside again, and with nothing before them. */
    fun leave() {
        asking?.invoke()
        map = false
        card = null
        house = null
        open = null
        nears = null
        brought = null
        led = null
        quiet()
    }

    /**
     * One step back: what has to be answered is answered with a no, whatever hangs in the air comes down, what they play is over, and
     * what waits to be played is not wanted any more, from some bubbles to the ones before, from a day to the diary it was opened in,
     * from the card, then a book goes back on its shelf, then down the ladder, then out of the house. False: there is nowhere to go back to here.
     */
    fun back(): Boolean {
        val here = house
        if (map) { map = false; return true }
        asking?.let { it(); return true }
        puts?.let { it(); return true }
        atHand?.let { it.ends(); return true }
        if (soon) { wish = null; return true }
        val on = facing
        if (on is GardenCard.Idea && fresh()) return true
        if (on == GardenCard.Home && part != null) part = part?.from
        else if ((on as? GardenCard.Day)?.diary == true) card = GardenCard.Diary else if (on != null) close() else if (here == null) return false else if (putsBack()) return true else if (isAttic(here)) climb(houseOf(here)) else leave()
        return true
    }

    private var family: String? = null

    /** In whose garden this is: another family's begins outside. The same server by another address is the same garden. */
    internal fun with(family: String) {
        if (this.family != null && this.family != family) {
            leave()
            begins()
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
 * The buddy comes along. A tap on it pets it, and what can be done with it comes up round it in soap bubbles; so it does with one
 * on the silo, where it lives. One on a house goes in, and there one on a work brings it close, and the rest is dark. What it has
 * made since they were here it takes to its house, and a flag is up on that until they have seen it there.
 *
 * @param playing false while nobody can see it, or nothing is to move ([BuddySprite])
 * @param still nothing is to move here, whoever sees it
 * @param here what is this device's own about it, or leads to that, for the last of its bubbles
 * @param onNotNow the egg is left alone, and out of the way
 * @param onPlayed they have played this with it
 * @param now a clock that only goes forward, for its steps
 * @param talks what it said is shown here
 * @param atDesk this is a computer: the arrow keys go along from the first moment
 * @param anew whoever leaves this just now is back in a moment, and has not gone anywhere: their phone has been turned
 * @param sounds has it heard how it is there, and what they see of the buddy
 * @param foot keeps whatever is over the garden off the part of the lower edge that the glass itself needs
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
    here: List<BuddyOwn>,
    onPet: () -> Unit,
    onActed: (Long) -> Unit,
    onNotNow: () -> Unit,
    now: () -> Long,
    nowMs: Long,
    minutesLeftToday: Int,
    modifier: Modifier = Modifier,
    chance: () -> Float = { Random.nextFloat() },
    talks: Boolean = true,
    atDesk: Boolean = false,
    foot: Modifier = Modifier,
    onPlayed: (GardenPlayed) -> Unit = {},
    anew: () -> Boolean = { false },
    sounds: GardenSounds? = null,
    before: Int? = null,
    attended: Boolean = true,
    onRead: (Long) -> Unit = {},
) {
    val garden by keeper.state.collectAsState()
    val pictures by keeper.bubbles.collectAsState()
    LaunchedEffect(keeper) { keeper.fetchBubbles() }
    // The first land is painted while this page is still being put together: each of the two takes a moment.
    LaunchedEffect(keeper, visit) { visit.paint.of(keeper.state.mapNotNull { it.land }.first()) }
    val guest = visit.guest
    val present = rememberUpdatedState(attended && !guest)
    // Whoever has the garden read out to them does not touch it. They have gone into something, and have not been taken to where it is by [GardenVisit.comes].
    LaunchedEffect(visit) {
        var taken = visit.moved
        snapshotFlow { Triple(visit.house, visit.card?.takeIf { it !is GardenCard.Idea }?.let { it::class }, visit.map) to visit.moved }.drop(1).collect { (on, moved) ->
            val (house, card, map) = on
            if (moved == taken && (house != null || card != null || map)) visit.guest = false
            taken = moved
        }
    }
    LaunchedEffect(buddy, visit) { buddy.mapNotNull { it.view?.family }.collect(visit::with) }
    // What they have chosen from its line it wears also where they are gone before it was there.
    val dress by rememberUpdatedState(verbs.dress)
    DisposableEffect(visit) { onDispose { if (!anew()) visit.wears?.let { dress(it.piece) }; visit.goes(anew()) } }
    DisposableEffect(sounds) { onDispose { sounds?.here(null) } }
    // It asks by itself, where its words are shown. Not while an old one waits to say goodbye, or there is to be a party:
    // that is before this. So are its rockets, but for where nothing moves: there they stand until somebody presses them.
    LaunchedEffect(buddy, keeper, visit, talks, still) {
        combine(
            buddy.map { (it.asks?.seq to it.view?.idea?.seq).takeIf { talks } }, keeper.state.map { it.garden?.run { handover != null || party?.now == true || cake?.now == true || story?.now == true || outing?.now == true || lights || !still && it.rocketsThere() != null || telling != null || huginn?.now == true } == true },
            snapshotFlow { Triple(visit.watches, visit.card, visit.house to visit.past) },
        ) { idea, waits, (watches, card) -> idea?.first.takeIf { !watches && (!waits || (card as? GardenCard.Idea)?.seq == idea?.first) } to idea?.second }.collect { (idea, open) -> visit.asks(idea, open) }
    }
    // Under the map it is not seen.
    LaunchedEffect(visit.card, visit.map, visit.up) { (visit.card as? GardenCard.Idea)?.takeIf { !visit.map }?.let { delay(SEEN_MS); visit.comesUp(idea = it.seq) } }
    // They come in where it is. What is here first may be from the last time they were: how it is by now is known a moment later.
    val where = garden.whereabouts()
    val reads = remember { before ?: garden.reads }
    remember(garden.garden != null, garden.reads > reads) {
        // Whoever plays with it by then stays with it: for that it leaves what it gets up to by itself in one of its houses.
        val plays = visit.watches && garden.garden?.busy?.scene?.room != null
        if (garden.garden != null && !plays) visit.comes(where.toString(), garden.atHome(), (where as? Whereabouts.Inside)?.on?.shelter, garden.shelters(), garden.indoors(buddy.value, visit, plays = visit.wish != null))
    }
    // A day falls off the end of them, and a thing or one of the family can be gone. An empty card would stay, and be in the way of the next.
    val lost = garden.garden?.let { all ->
        when (val on = visit.card) {
            is GardenCard.Day -> all.days.none { it.day == on.day }
            is GardenCard.Thing -> all.home.none { it.thing == on.thing }
            is GardenCard.Find -> all.finds.none { it.n == on.n }
            is GardenCard.Build -> all.builds.none { it.id == on.id }
            is GardenCard.Lies -> all.left.none { it.id == on.id }
            is GardenCard.Elder -> all.family.none { it.generation == on.generation }
            is GardenCard.Book -> all.family.none { it.generation == on.generation }
            GardenCard.Huginn -> all.huginn == null
            else -> false
        }
    } == true
    // Whoever has come in anew where they were already stands before that door again.
    visit.house?.let { key(it, visit.moved) { Door(it, garden, keeper, visit) } }
    // A tune goes on when its card is closed, and ends with the page. So does whatever is made for them.
    val scope = rememberCoroutineScope()
    val making = remember(scope) { Making(scope) }
    // The arrow keys are heard, and again once what had the keyboard is gone: a card, or a house. While glass is being
    // touched nothing has it; to a computer a click is a touch as well, and takes nothing away.
    val keys = remember { GardenKeys() }
    keys.still = still
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    val hears = !guest && (atDesk || input.inputMode != InputMode.Touch)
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
    // Whether something of the room that is in view is not here.
    val lacks = remember { mutableStateOf(false) }
    val told = remember(visit.past) { mutableStateOf(visit.past?.today) }
    val near = remember { NearHand() }
    val lens = remember { GardenLens() }
    DisposableEffect(visit, lens) {
        val here = lens.books::putsBack
        visit.putsBack = here
        visit.hasBook = { lens.books.tapped != null }
        onDispose { if (visit.putsBack === here) { visit.putsBack = { false }; visit.hasBook = { false } } }
    }
    // Where a cursor is at first it lies: the page has come up under it.
    val comesUp = remember { booleanArrayOf(true) }
    LaunchedEffect(Unit) { repeat(2) { withFrameNanos { } }; comesUp[0] = false }
    val beside by rememberUpdatedState { lens.books.tapped = null; visit.asking?.invoke() ?: visit.facing?.let { if (it !is GardenCard.Idea && !it.held) visit.close() } }
    // A click beside what has the keyboard takes it from that, and gives it to nobody: then it is the garden's.
    val heard by rememberUpdatedState(hears)
    val heir: (() -> Boolean) -> Unit = remember(scope) { { gone -> scope.launch { withFrameNanos { }; if (gone() && heard) focus.requestFocus() } } }
    BoxWithConstraints(
        modifier.fillMaxSize().testTag(GARDEN_TAG).touched(visit).onceOver(visit.clicks, visit::stands)
            .onKeyEvent { visit.nears?.takeIf { visit.open == null }?.hears(it) == true || keys.read(it) || keys.rings?.hears(it) == true || keys.plays(it) || !(inCard[0] && it.key == Key.Tab) && !visit.map && keys.on(it) }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Final).let { event ->
                        val finger = event.changes.firstOrNull()
                        near.at = finger?.position?.takeIf { event.type != PointerEventType.Exit && !(finger.type == PointerType.Touch && !finger.pressed) }
                        if (finger != null && finger.type != PointerType.Touch && event.type != PointerEventType.Exit) lens.books.cursor(finger.position, lies = comesUp[0])
                        if (event.type == PointerEventType.Release && heard && !inPage[0]) focus.requestFocus()
                        // Over a bubble the wheel turns the garden as well, unless there is more to read in that.
                        if (event.type == PointerEventType.Scroll && finger?.isConsumed == false) if (event.zooms()) { if (visit.card?.held != true) keys.zooms.lastOrNull()?.wheel(finger.scrollDelta.y, finger.position) } else keys.wheels.lastOrNull()?.invoke(finger.scrollDelta.let { if (it.x != 0f) it.x else it.y })
                    }
                }
            }
            // A press on nothing at all is one beside whatever is up there.
            .pointerInput(Unit) {
                awaitEachGesture {
                    val on = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    if (!on.isConsumed && waitForUpOrCancellation(PointerEventPass.Final) != null) beside()
                }
            }
            .onFocusChanged { inPage[0] = it.hasFocus }.focusRequester(focus).focusProperties { canFocus = atDesk || input.inputMode != InputMode.Touch }.focusable(),
    ) {
        val tall = constraints.maxHeight
        val layer = rememberGraphicsLayer()
        val dark = visit.card?.held == true
        // Behind the dark it stands still, and nobody finds anything in it: that goes on as the dark goes.
        val moves = remember(playing, visit, scope) { combine(playing, snapshotFlow { visit.card?.held == true }) { all, held -> all && !held }.stateIn(scope, SharingStarted.Eagerly, playing.value && visit.card?.held != true) }
        SideEffect { lens.dark = dark; lens.hushed = visit.facing?.held == false || visit.nears != null; lens.ringed = visit.facing == GardenCard.Home }
        val land by rememberUpdatedState(garden.land)
        LaunchedEffect(visit.nears) { visit.nears?.let { lens.nearer.goes(it, visit, land, still) } ?: lens.nearer.back(outside = visit.open == null) }
        AsDrawn { CompositionLocalProvider(LocalGardenLens provides lens, LocalHeir provides heir, LocalGardenSounds provides sounds) { sounds?.Heard(visit, garden, lens); Box(Modifier.fillMaxSize().then(if (dark) Modifier.clearAndSetSemantics { } else Modifier).behindMap(visit).seenBy(lens, layer)) {
            Crossfade(visit.open to visit.moved, Modifier.lightBehind(lens.nearer), if (still) snap() else tween(if (visit.nears != null) DoorWay.ROOM_MS else DOOR_MS)) { (house, moved) ->
                // An egg that is hatched by a key is not there any more to hear the next one.
                val hatch = { if (hears) focus.requestFocus(); verbs.hatch() }
                val hands = Hands(buddy, moves, playing, now, chance, keys, still, free = { if (visit.map || visit.card.let { it == GardenCard.Home || it?.held == true }) 0 else tall }, lacks, onPet = { visit.guest = false; onPet() }, onActed, hatch, onPlayed, keep = { if (hears && inPage[0]) focus.requestFocus() }, back = { if (hears) focus.requestFocus() }, anew, sounds, verbs.dress, attended = { present.value }, guest = { visit.guest }, rings = { if (visit.wish == null) visit.show(GardenCard.Home) })
                if (house == null) Box(Modifier.fillMaxSize().closer(lens.nearer)) { Outside(garden, keeper, visit, hands, nowMs) { visit.moved == moved } } else key(house) { Room(house, garden, keeper, visit, hands) }
            }
        } } }
        AsDrawn {
            Books(lens.books, still, Modifier.fillMaxSize())
            GardenFlash(lens, still)
        }
        visit.nears?.takeIf { visit.open == null }?.let { OnTheWay(it) }
        // The bubbles up there: in a narrow window what is written is beside them, and not in the middle.
        val clear = Modifier.behindMap(visit).then((CAMERA * 2).let { if (maxWidth < NARROW) Modifier.padding(end = it) else Modifier.padding(horizontal = it) })
        // With something before them that says so itself. A room that is here is waited for no longer, however long the way into it takes.
        if (late(true.takeIf { (lacks.value || visit.waits && visit.nears?.ready != true) && visit.facing?.held != true }))
            Note(LATE, "late", MaterialTheme.typography.bodySmall, PaddingValues(Scale.s12, Scale.s8), Modifier.align(Alignment.TopCenter).then(clear).padding(Scale.s12))
        else if (visit.open == null || visit.open in garden.shelters()) {
            val name = buddy.collectAsState().value.view?.buddy?.name.orEmpty()
            Today(garden.garden?.run { today.let(GardenWords::today) ?: outing?.takeIf { it.now || where !is Whereabouts.Home }?.let { GardenWords.outing(name, it, garden.land?.weather) } }, told, visit, still, Modifier.align(Alignment.TopCenter).then(clear))
        }
        // With something in their hand they have none free.
        val camera = visit.facing == null && !visit.waits && visit.puts == null && !visit.map
        val mapped = visit.open == null && !visit.waits && (garden.land?.let { remember(it.key) { it.stops().size } } ?: 0) > 1
        val onCamera = remember { booleanArrayOf(false) }
        // As it goes this is known still, and what had the keyboard is not there any more a moment later.
        val gone = remember(camera) { !camera && onCamera[0] }
        LaunchedEffect(gone) { if (gone && hears) focus.requestFocus() }
        CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty()) {
            GardenCamera(
                visit, lens, layer, buddy.collectAsState().value.view?.buddy?.name ?: GardenWords.TITLE, TimeWords.day(nowMs, 0, localTimeFormat(nowMs)), still,
                Modifier.align(Alignment.TopEnd).onFocusChanged { onCamera[0] = it.hasFocus }, button = camera,
            )
        }
        // It asks something as a rule: that is over its head, and in nobody's way up here.
        val opens = mapped && !visit.map && visit.puts == null && visit.facing.let { it == null || it is GardenCard.Idea }
        SideEffect { lens.corner = if (opens) BOTH else if (camera) ALONE else DpSize.Zero }
        if (opens) CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty()) {
            MapBubble(visit, Modifier.align(Alignment.TopEnd).padding(top = Scale.s12, end = CAMERA + Scale.s12))
        }
        val card = visit.facing
        val put = visit.puts == null
        // As it goes this is known still, and what had the keyboard is not there any more a moment later.
        val held = remember(put) { put && inPage[0] }
        LaunchedEffect(put) { if (held && hears) focus.requestFocus() }
        CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty()) {
            visit.puts?.let { puts ->
                val button = remember { FocusRequester() }
                SoapBubble(Bubble("puts", "Put it down here", "hand", press = puts), Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s12).focusRequester(button), still = still, tag = "$GARDEN_TAG.puts", room = HAND_WIDE)
                LaunchedEffect(Unit) { if (hears && inPage[0]) input.gives(button) }
            }
            visit.atHand?.takeIf { card == null && visit.open == null && !visit.map }?.let { AtHand(it, takes = { hears && inPage[0] }, still, Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s12)) }
            val free = card == null && visit.open == null && !visit.waits && visit.puts == null && !visit.watches && !visit.map
            if (free && visit.soon) Note(GardenWords.SOON, "soon", MaterialTheme.typography.bodyMedium, PaddingValues(Scale.s16, Scale.s12), Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s16))
            visit.why?.takeIf { card == null && visit.open == null && !visit.map }?.let {
                // On a phone that is turned there is little room under the feet of the buddy.
                Note(it, "why", MaterialTheme.typography.bodyMedium, PaddingValues(Scale.s16, Scale.s8), Modifier.align(Alignment.BottomCenter).then(foot).padding(Scale.s12))
            }
            AsDrawn {
                // It goes by itself as well: whoever has just come to it with the keyboard has that still.
                CompositionLocalProvider(LocalHeir provides heir) { AtTheEdge(visit, buddy, lens, visit.road.takeIf { free }, talks, still, Modifier.fillMaxSize().then(foot)) { if (hears) focus.requestFocus() } }
            }
            AsDrawn {
                CompositionLocalProvider(LocalGardenKeys provides keys) {
                    Before(
                        buddy, keeper, garden, visit, lens, making, scope, playing, near, still, verbs, here, talks, nowMs, minutesLeftToday, onNotNow, onRead,
                        Modifier.fillMaxSize().then(foot).onFocusChanged { inCard[0] = it.hasFocus }.focusRequester(onCard).focusGroup(),
                    )
                }
            }
        }
        val its = buddy.collectAsState().value
        if (mapped) GardenMap(visit, garden, lens, its.sheet, garden.indoors(its, visit)?.room?.let(::houseOf), playing, keys, still, within = { inPage[0] }, back = { if (hears) focus.requestFocus() })
        else if (visit.map) SideEffect { visit.map = false }
        // Whoever has opened the bubbles with the keyboard is at the first of them with that. Before something that is held up it is the
        // page that has it: the arrows go on to the next one, and Tab to what can be done.
        val rings = card == GardenCard.Home
        LaunchedEffect(dark, rings) {
            if (!(dark || rings) || !inPage[0] || inCard[0] || input.inputMode != InputMode.Keyboard) return@LaunchedEffect
            withFrameNanos { }
            if (dark) runCatching { focus.requestFocus() } else keys.rings?.go(1)
        }
    }
}

/** What they are told or shown: nothing of it moves the garden. The bubbles round the buddy, what is said out there, and what is held up before them. */
@Composable
private fun Before(
    buddy: StateFlow<BuddyState>, keeper: GardenKeeper, garden: GardenState, visit: GardenVisit, lens: GardenLens, making: Making, scope: CoroutineScope, playing: StateFlow<Boolean>, near: NearHand, still: Boolean,
    verbs: BuddyVerbs, here: List<BuddyOwn>, talks: Boolean, nowMs: Long, minutesLeftToday: Int, onNotNow: () -> Unit, onRead: (Long) -> Unit, modifier: Modifier,
) = Box(modifier) {
    val card = visit.facing
    val state by buddy.collectAsState()
    // What was on it stays on it while it goes.
    val last = remember { arrayOfNulls<GardenCard>(1) }
    if (card != null) last[0] = card
    val all = garden.garden
    fun about(on: GardenCard?): String = when (on) {
        is GardenCard.Work -> on.title.ifEmpty { visit.shown(on)?.work?.title ?: "A work" }
        is GardenCard.Elder -> all?.family?.firstOrNull { it.generation == on.generation }?.name.orEmpty()
        is GardenCard.Day -> dayName(on.day, nowMs)
        is GardenCard.Thing -> all?.home?.firstOrNull { it.thing == on.thing }?.let(GardenWords::thing).orEmpty()
        is GardenCard.Find -> all?.finds?.firstOrNull { it.n == on.n }?.let(GardenWords::find).orEmpty()
        is GardenCard.Kept -> on.name
        is GardenCard.Lies -> on.say
        is GardenCard.Build -> all?.builds?.firstOrNull { it.id == on.id }?.name.orEmpty()
        is GardenCard.Story -> GardenWords.STORY
        is GardenCard.Telling -> GardenWords.tells(on.telling, dayOf(on.telling, nowMs))
        is GardenCard.Rockets -> GardenWords.ROCKETS
        GardenCard.Huginn -> GardenWords.HUGINN
        GardenCard.Diary -> GardenWords.DIARY
        is GardenCard.Idea -> BuddyWords.idea(state.view)
        GardenCard.Print -> GardenWords.picture(visit.print?.name.orEmpty())
        is GardenCard.Book -> GardenWords.book(all?.family?.firstOrNull { it.generation == on.generation }?.name.orEmpty())
        GardenCard.Home, null -> state.view?.buddy?.name.orEmpty()
    }
    fun Modifier.named(on: GardenCard?) = semantics { paneTitle = about(on) }.testTag("$GARDEN_TAG.card")

    AnimatedVisibility(card?.held == true, enter = fadeIn(if (still) snap() else tween(CARD_MS)), exit = fadeOut(if (still) snap() else tween(CARD_MS))) {
        Box(Modifier.fillMaxSize().background(DARK).named(last[0])) {
            when (val on = last[0]) {
                is GardenCard.Work -> WorkCard(on, keeper, visit, all?.rooms, garden.news.any { it.id == on.id }, nowMs, still) { visit.tunes?.play(it, scope) }
                is GardenCard.Book -> all?.family?.firstOrNull { it.generation == on.generation }?.let { BookCard(it, keeper, making, still, visit::close) }
                is GardenCard.Day -> DayCard(on, all?.days.orEmpty(), nowMs, still, visit, state.view?.town?.credit.orEmpty())
                GardenCard.Diary -> DiaryCard(all?.days.orEmpty(), state, playing, nowMs, still, visit)
                GardenCard.Print -> remember { visit.print }?.let { PrintCard(it, making, still, visit::close) }
                else -> {}
            }
        }
    }

    // What has to be answered comes before all else, and what it was about is there again after a no.
    val question = verbs.question
    val no by rememberUpdatedState(question?.onNo)
    DisposableEffect(visit, question != null) { visit.asking = if (question == null) null else { { no?.invoke() } }; onDispose { visit.asking = null } }
    val its = remember(lens) { { lens.itself(out = true)?.takeIf(lens::sees) } }
    if (question != null) key(question.title) {
        Speech(its, still, Modifier.fillMaxSize(), Modifier.testTag("$GARDEN_TAG.question").semantics { paneTitle = question.title }) {
            Asked(question) { if (it) visit.takeIf { on -> on.card == GardenCard.Home }?.close() }
        }
        return@Box
    }
    if (card == null) {
        if (lens.pointed && !visit.watches && visit.atHand == null && visit.puts == null) Under(its, Modifier.fillMaxSize()) { ItsSign(state, garden.land?.weather, today = null, nowMs, more = false) }
        return@Box SaysNow(state, visit, talks, nowMs, still, its, onRead)
    }
    if (card.held) return@Box
    if (card == GardenCard.Home) return@Box Round(state, garden, visit, lens, near, still, verbs, here, talks, nowMs, minutesLeftToday, onNotNow, Modifier.fillMaxSize().named(card))
    val where = { if (card is GardenCard.Idea) lens.itself() else lens.about() }
    // Whoever goes away from something has heard enough of it. ⚠ Not when they are only taken along with the buddy.
    if (card !is GardenCard.Idea && card !is GardenCard.Story && card !is GardenCard.Telling) LaunchedEffect(card) {
        val began = visit.strides
        snapshotFlow { lens.about()?.let(lens::sees) to (visit.strides != began) }.dropWhile { (seen) -> seen != true }.first { (seen, gone) -> seen == false && gone }
        if (visit.card == card) visit.close()
    }
    key(card) {
        Speech(where, still, Modifier.fillMaxSize(), Modifier.named(card)) {
            when (card) {
                is GardenCard.Elder -> all?.family.orEmpty().let { family ->
                    family.firstOrNull { it.generation == card.generation }?.let { ElderCard(it, family.firstOrNull { next -> next.generation == it.generation + 1 }?.name, nowMs, visit::close) { visit.show(GardenCard.Book(card.generation)) } }
                }
                is GardenCard.Thing -> all?.home?.firstOrNull { it.thing == card.thing }?.let { ThingCard(it, nowMs, visit::close) }
                is GardenCard.Find -> all?.finds?.firstOrNull { it.n == card.n }?.let { FindCard(it, nowMs, visit::close) }
                is GardenCard.Kept -> KeptCard(card, visit::close)
                is GardenCard.Lies -> LiesCard(card, visit::close)
                is GardenCard.Build -> all?.builds?.firstOrNull { it.id == card.id }?.let { BuildCard(it, visit::close) }
                is GardenCard.Story -> StoryCard(card.story, visit::close)
                is GardenCard.Telling -> TellingCard(card.telling, nowMs, visit::close)
                is GardenCard.Rockets -> RocketsCard(card.rockets, visit::close)
                GardenCard.Huginn -> {
                    // As it leaves what it has told is there until that is gone.
                    val told = remember { arrayOfNulls<GardenHuginn>(1) }
                    all?.huginn?.let { told[0] = it }
                    told[0]?.let { HuginnCard(it, garden.tales, visit::close) }
                }
                is GardenCard.Idea -> {
                    // What it asked is there until that is gone.
                    val asked = remember { arrayOfNulls<BuddyIdea>(1) }
                    state.view?.idea?.takeIf { it.seq == card.seq }?.let { asked[0] = it }
                    asked[0]?.let { IdeaCard(it, visit, verbs.idea) }
                }
                else -> {}
            }
        }
    }
}

/** The bubbles round the buddy, or round the silo it lives in while it is not to be seen, and under it how it is. */
@Composable
private fun Round(
    state: BuddyState, garden: GardenState, visit: GardenVisit, lens: GardenLens, near: NearHand, still: Boolean, verbs: BuddyVerbs, here: List<BuddyOwn>, talks: Boolean, nowMs: Long, minutesLeftToday: Int, onNotNow: () -> Unit, modifier: Modifier,
) {
    val view = state.view ?: return
    val all = garden.garden
    val keys = LocalGardenKeys.current
    val opening = state.opening != null
    // They have come up round this one. Of its egg, or of who comes out of that, there are others.
    val whose = view.buddy?.generation to opening
    val first = remember { whose }
    LaunchedEffect(whose) { if (whose != first) visit.close() }
    val own = verbs.answering { visit.hear(view.idea?.seq) }.dressing { visit.wears = null }.playing(if (still) null else { kind -> visit.play(kind) })
    // On its trip it is what it has with it there, once all of that is here.
    val games = all?.outing?.takeIf { it.isOut && !it.now }?.let { if (state.asleep) emptyList() else GardenGame.Kind.entries.filter { kind -> garden.ready(kind) != null } }
    val done = { visit.close() }
    val birth = birthPress()
    val parts = if (view.buddy == null || opening) mapOf<BubblePart?, List<Bubble>>(
        null to if (opening) emptyList() else listOf(Bubble("hatch", "Hatch it", "egg") { done(); verbs.hatch() }, Bubble("notNow", "Not now", "away") { done(); onNotNow() }),
    ) else buddyBubbles(
        view, own, minutesLeftToday, go = { visit.part = it }, done = done,
        asks = view.idea?.takeIf { talks }?.let { idea -> Bubble("asks", "It asks", "idea", BuddyWords.idea(view)) { visit.show(GardenCard.Idea(idea.seq)) } },
        news = made(view, nowMs)?.let { work -> Bubble("made", "Look at it", pictureOf(work.kind), "Look at what it has made") { visit.goTo(work, view.family) } },
        things = buildList {
            for ((house, name, picture) in HOUSES) if (house in all?.rooms.orEmpty()) add(Bubble(house, name, picture, "Its ${name.lowercase()}") { visit.goInto(house) })
            // Its flowers are for a hand. This is the way to its days for all others.
            if (!all?.days.isNullOrEmpty()) add(Bubble("diary", "Diary", "book", GardenWords.DIARY) { visit.read() })
            all?.family?.firstOrNull { it.living && it.hasBook }?.let { add(Bubble("book", "Its book", "story", GardenWords.BOOK) { visit.show(GardenCard.Book(it.generation)) }) }
            if (birth != null) add(birthBubble { done(); birth() })
        },
        family = all?.family.orEmpty().filter { !it.living }.sortedByDescending { it.generation }.take(FAMILY_MOST).map { kin ->
            Bubble("kin.${kin.generation}", kin.name, "heart", GardenWords.who(kin), face = garden.elders[kin.generation] ?: garden.old[kin.generation]) { if (visit.house != null) visit.leave(); visit.show(GardenCard.Elder(kin.generation)) }
        },
        clothes = if (all?.clothes == null) emptyList() else listOf(Bubble("line", "On the line", "line", GardenWords.LINE) { visit.goToLine() }),
        more = listOf(Bubble("picture", "Picture", "camera", GardenWords.TAKE) { done(); visit.snaps = true }),
        here = here, games = games, noPlay = BuddyNotNow.STILL.takeIf { still },
    )
    val part = visit.part
    // Whoever walks off has turned to something else. When it is the buddy that goes out of the window, somebody may be about to press
    // one of them: they stay at the edge. ⚠ Not where it only was in the picture that is not there any more. Has it never been in view,
    // or is it in at home, they are round that.
    val began = remember { visit.strides }
    val stays = remember { booleanArrayOf(false) }
    val body = remember(lens) { {
        val it = lens.itself(out = true)
        if (it != null && lens.sees(it)) stays[0] = true
        if (it != null && stays[0]) it.takeIf { lens.sees(it) || visit.strides == began } else lens.about()
    } }
    LaunchedEffect(Unit) { snapshotFlow { visit.strides != began && body()?.let(lens::sees) != true }.collectLatest { if (it) { delay(GONE_MS); visit.close() } } }
    RoundBubbles(
        parts[part].orEmpty(), part, body, still, modifier, near,
        keys = remember(keys) { { walk: BubbleKeys? -> keys?.rings = walk } }, onAway = done, over = parts.over(part), foot = { ItsCredit(state) },
    ) { whyNot -> ItsSign(state.putDown(garden, visit), garden.land?.weather, all?.today?.let(GardenWords::today), nowMs, whyNot = whyNot, last = BuddyWords.last(view, nowMs).takeIf { talks }) }
}

/** With more than so many of them the oldest are only in their tree. */
private const val FAMILY_MOST = 9

/** They have walked on, and it is out of their view for so long. */
private const val GONE_MS = 600L

/** What it has made just now, for as long as that is news. */
internal fun made(view: BuddyView, nowMs: Long): BuddyWork? =
    view.treat?.takeIf { it.state == "done" && BuddyWords.treat(it, nowMs) != null }?.work?.takeIf { it.id.isNotEmpty() && it.building.isNotEmpty() }

/** What goes in the bubble for a work of that [kind]. */
internal fun pictureOf(kind: String): String = when (kind) { "painting", "tune", "postcard" -> kind; else -> "page" }

/** For the buddy itself: whoever points at it, or has the keyboard on it, is told how it is ([GardenLens.pointed]). */
@Composable
internal fun Modifier.isAsked(): Modifier {
    val lens = LocalGardenLens.current ?: return this
    val hand = remember { MutableInteractionSource() }
    val over by hand.collectIsHoveredAsState()
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(lens, over, on) { lens.pointed = over || on }
    DisposableEffect(lens) { onDispose { lens.pointed = false } }
    return hoverable(hand).onFocusChanged { on = it.isFocused }
}

/**
 * How it is, from the app, in a few lines under its feet: its name and how it feels, and why. With [more] there is what it makes, what
 * day this is, what it is like where it is, and what it said [last] as well.
 *
 * @param whyNot what the last press on one of its bubbles is answered with: that is there instead of all else that is about it
 */
@Composable
internal fun ItsSign(state: BuddyState, weather: String?, today: String?, nowMs: Long, more: Boolean = true, whyNot: String? = null, last: String? = null) {
    val view = state.view ?: return
    val buddy = view.buddy?.takeIf { state.opening == null }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val small = MaterialTheme.typography.bodySmall
        val feels = buddy?.let { BuddyMoodWords.of(it, view.outing, view.busy) }
        Lined(
            feels?.how ?: if (state.opening != null) BuddyWords.HATCHING else BuddyWords.EGG_WAITS, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            Modifier.semantics { heading() }.testTag("$BUDDY_PAGE_TAG.name"),
        )
        if (buddy == null) return@Column
        if (whyNot != null) return@Column Lined(whyNot, small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$BUDDY_PAGE_TAG.told"))
        // Where the weather is told, that says already what is wrong.
        feels?.why?.takeIf { GardenWords.weather(weather) == null || BuddyWords.trouble(buddy.mood ?: BuddyMood()) == null }?.let { Lined(it, small, Modifier.testTag("$BUDDY_PAGE_TAG.why")) }
        (BuddyWords.treatWithReason(view.treat, nowMs) ?: BuddyWords.treat(view.treat, nowMs) ?: BuddyWords.left(buddy.mood))?.let { Lined(it, small, Modifier.testTag("$BUDDY_PAGE_TAG.state")) }
        if (!more) return@Column
        if (today != null) Lined(today, small, Modifier.testTag("$BUDDY_PAGE_TAG.today"))
        val town = GardenWords.town(weather, view.settings.place?.name)
        (GardenWords.weather(weather) ?: town)?.let { Lined(it, small, Modifier.testTag("$BUDDY_PAGE_TAG.weather")) }
        if (view.egg != null && !view.canHatch) Lined(listOfNotNull(BuddyWords.EGG_RESTS, BuddyWords.hatches(view, nowMs, localTimeFormat(nowMs))).joinToString(". "), small, Modifier.testTag("$BUDDY_PAGE_TAG.rests"))
        // Whoever has it read out hears all of it.
        if (last != null) Lined(last, small, Modifier.semantics { contentDescription = last }.testTag("$BUDDY_PAGE_TAG.last"), rows = 2)
    }
}

/** Whose data the sky of its town is: there are links in that, and they are on something of their own. */
@Composable
private fun ItsCredit(state: BuddyState) {
    val credit = state.view?.town?.credit?.takeIf { it.isNotEmpty() && state.view?.buddy != null && state.opening == null } ?: return
    OnPaper { BuddyCredits(credit, Modifier.padding(top = Scale.s4).background(SAID_PAPER.copy(alpha = 0.92f), RoundedCornerShape(10.dp)).padding(horizontal = Scale.s8, vertical = 3.dp)) }
}

/** What has to be answered before it is done, over the buddy's head: what it costs, or who goes. [onAnswer] hears whether it was the yes, and [keys] go from one of the two to the other. */
@Composable
internal fun ColumnScope.Asked(question: BuddyConfirm, keys: BubbleKeys? = null, onAnswer: (Boolean) -> Unit) = OnPaper {
    val meant = meant(question.title)
    val down = rememberScrollState()
    ReadByKey(down)
    Column(Modifier.weight(1f, fill = false).verticalScroll(down).padding(horizontal = Scale.s20).padding(top = Scale.s16)) {
        Text(question.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
        Text(question.words, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Scale.s4).evenly().testTag("$GARDEN_TAG.question.words"))
    }
    Answers(Modifier.padding(horizontal = Scale.s20).padding(top = Scale.s4, bottom = Scale.s8)) {
        SideEffect { keys?.ids = listOf("yes", "no") }
        fun its(id: String) = if (keys == null) Modifier else Modifier.walked(keys, id)
        SaidButton(question.yes, "$GARDEN_TAG.question.yes", first = true, its("yes")) { if (meant()) { onAnswer(true); question.onYes() } }
        SaidButton(question.no, "$GARDEN_TAG.question.no", first = false, its("no")) { onAnswer(false); question.onNo() }
    }
}

/** Their first press in here, or turn of a wheel, or key: after that they are no guest any more. */
private fun Modifier.touched(visit: GardenVisit): Modifier = pointerInput(visit) {
    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).let { if (it.type == PointerEventType.Press || it.type == PointerEventType.Scroll) visit.guest = false } }
}.onPreviewKeyEvent { visit.guest = false; false }

/** What it has said just now is over its head for as long as it takes to read that, once, and goes by itself. */
@Composable
private fun SaysNow(state: BuddyState, visit: GardenVisit, talks: Boolean, nowMs: Long, still: Boolean, its: () -> BubbleBox?, onRead: (Long) -> Unit) {
    val view = state.view ?: return
    // To whoever has just come upon it before all else.
    val call = visit.calls.takeIf { talks }
    val line = state.said(nowMs)?.takeIf { talks && it.seq > visit.told && it.text != view.idea?.text }
    val words = call?.words ?: line?.text ?: return
    if (visit.watches || visit.map || visit.atHand != null || visit.puts != null || visit.wish != null || state.opening != null) return
    val seen by remember(its) { derivedStateOf { its() != null } }
    if (!seen) return
    val waits = readingMs(words, READS_MS)
    val which = if (call != null) "calls" to call.seq else "says" to line?.seq
    // Before a guest who was not there for all of that it goes by, and has not been said to anybody.
    val guest = visit.guest
    var past by remember(which, guest) { mutableStateOf(false) }
    if (past) return
    val reads by rememberUpdatedState(onRead)
    // In a window that is in the back it goes just the same, also where that was so for a part of the time: whoever comes back has not read it, and finds it under their list.
    val inFront by rememberUpdatedState(LocalWindowInfo.current.isWindowFocused)
    LaunchedEffect(which, guest) {
        val inBack = launch { snapshotFlow { inFront }.first { !it } }
        delay(waits)
        val stood = inBack.isActive
        if (guest && !stood) past = true else if (call != null) visit.calls = null else if (line != null) {
            visit.told = line.seq
            if (stood) reads(line.seq)
        }
        inBack.cancel()
    }
    DisposableEffect(visit) { visit.says = true; onDispose { visit.says = false } }
    key(which) {
        Speech(its, still, Modifier.fillMaxSize(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.says")) {
            Text(words, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = Scale.s16, vertical = 10.dp).evenly())
        }
    }
}

private const val READS_MS = 4_000L

/** Something that is not in the window: the buddy with something to ask, or far from here, and its home. */
@Composable
private fun AtTheEdge(visit: GardenVisit, buddy: StateFlow<BuddyState>, lens: GardenLens, road: GardenVisit.Road?, talks: Boolean, still: Boolean, modifier: Modifier, onGo: () -> Unit) {
    val state by buddy.collectAsState()
    // One they have asked for is there still, also where it would not come up by itself any more.
    val idea = state.asks?.seq?.takeIf { talks && it != visit.heard && (it != visit.past?.idea || (visit.card as? GardenCard.Idea)?.seq == it) }
    // It asks, and is somewhere else out there, or they are in one of the houses.
    val away by remember(lens) { derivedStateOf { lens.itself().let { it != null && !lens.sees(it) } } }
    LaunchedEffect(away) { visit.unseen = away }
    val inHouse = visit.open != null && lens.itself() == null
    val asks = idea != null && !visit.watches && !visit.map && visit.wish == null && visit.atHand == null && visit.puts == null && (inHouse && visit.card == null || away && visit.open == null && visit.facing == null)
    val name = state.view?.buddy?.name.orEmpty()
    val left = road?.left ?: true
    // Whoever has seen its face there has seen that it asks.
    if (asks) LaunchedEffect(idea, visit.up) { delay(SEEN_MS); visit.comesUp(idea = idea) }
    if (asks) EdgeBubble(
        { lens.itself() ?: lens.beyond(left = true) }, state.view?.let(BuddyWords::wants).orEmpty(), "$GARDEN_TAG.asks", still, modifier, face = state.sheet, asks = true,
    ) { onGo(); if (visit.open != null) visit.leave(); visit.take(GardenVisit.Road(home = false, left = lens.itself()?.let { it.x < 0 } ?: true)) }
    else if (road != null) key(road) {
        EdgeBubble({ if (road.home) lens.beyond(left) else lens.itself() ?: lens.beyond(left) }, if (road.home) GardenWords.HOME else GardenWords.to(name), "$GARDEN_TAG.road", still, modifier, face = state.sheet.takeIf { !road.home }) { onGo(); visit.take(road) }
    }
}

/** So much on each side of what is written at the top is the camera's, which is in the corner there. */
private val CAMERA = 60.dp

/** So much of that corner is taken by the camera with some air around it, and so much with the map and the word under that. */
private val ALONE = DpSize(64.dp, 64.dp)
private val BOTH = DpSize(124.dp, 80.dp)
private val NARROW = 600.dp

/** What can be pressed while one of these goes on. Whoever uses a keyboard has it on the first of them. */
@Composable
private fun AtHand(it: GardenAtHand, takes: () -> Boolean, still: Boolean, modifier: Modifier) = AsDrawn {
    val button = remember(it) { FocusRequester() }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(Scale.s8)) {
        val main = it.first ?: it.enough
        main?.let { (words, press) -> SoapBubble(Bubble("hand", words, inHand(words), press = press), Modifier.focusRequester(button), still = still, tag = "$GARDEN_TAG.hand", room = HAND_WIDE) }
        it.enough?.takeIf { it !== main }?.let { (words, press) -> SoapBubble(Bubble("enough", words, "away", press = press), nth = 1, still = still, tag = "$GARDEN_TAG.enough", room = HAND_WIDE) }
    }
    val input = LocalInputModeManager.current
    LaunchedEffect(it) { if (takes()) input.gives(button) }
}

/** Beside those at the foot there is room for all of their names. */
private val HAND_WIDE = 150.dp

/** The picture for what a press does while they play. */
private fun inHand(words: String): String = when (words) {
    GardenWords.GIVE_BACK -> "kite"
    GardenWords.TAKE_OUT -> "fire"
    GardenWords.THROW -> "stones"
    GardenWords.DIG -> "chest"
    else -> "away"
}

/** What today is called, for a moment as somebody comes to the garden, and again when it is another day: not once they have been [told], as they come out of a house. Null: there is nothing to say of it. */
@Composable
private fun Today(name: String?, told: MutableState<String?>, visit: GardenVisit, still: Boolean, modifier: Modifier) {
    LaunchedEffect(name, told) {
        if (name == null || told.value == name) return@LaunchedEffect
        delay(SEEN_MS)
        visit.comesUp(today = name)
        delay(TODAY_MS - SEEN_MS)
        told.value = name
    }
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

/** A door takes this long, and so does the dark behind what is held up. */
private const val DOOR_MS = 240
internal const val CARD_MS = 200

/** The garden fades in within that, once it is painted. */
private const val FADE_IN_MS = 250

/** What both kinds of places are given to touch and to move with. */
@Stable
private class Hands(
    val buddy: StateFlow<BuddyState>,
    val playing: StateFlow<Boolean>,
    /** The same also while something is held up before all of it: nobody has gone, and it goes on where it was after that. */
    val looked: StateFlow<Boolean>,
    val now: () -> Long,
    /** Where it goes by itself, and how long it stays, is left to this: from 0 to 1. */
    val chance: () -> Float,
    val keys: GardenKeys,
    val still: Boolean,
    /** The pixels of the view, from its upper edge down, in which something that is to be seen once is seen. */
    val free: () -> Int,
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
    /** They have not come here for it ([GardenVisit.guest]). */
    val guest: () -> Boolean,
    /** What can be done with the buddy comes up round it. Not while they wait for it to play with them: that comes, and a press only pets it. */
    val rings: () -> Unit,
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
    val whose = hands.buddy.collectAsState().value.view?.family.orEmpty()
    val painting = remember { mutableStateOf(visit.paint.land(land.key, whose)) }
    // All of it is in the light of the land that is painted, also while the next one is not yet.
    Outside(visit.paint.lit(garden, whose, painting.value), painting, keeper, visit, hands, nowMs, isNow)
}

@Composable
private fun Outside(garden: GardenState, painting: MutableState<Painting?>, keeper: GardenKeeper, visit: GardenVisit, hands: Hands, nowMs: Long, isNow: () -> Boolean) {
    val land = garden.land ?: return
    val state by hands.buddy.collectAsState()
    val ring = Color(argbOf(land.ink))
    val view = state.view
    val name = view?.buddy?.name.orEmpty()
    val outing = garden.garden?.outing
    val where = garden.whereabouts()
    // Out there it is where it does what it does, whatever this picture says still.
    val stand = (where as? Whereabouts.Out)?.at ?: land.stand.place() ?: (land.wide / 2 to land.line)
    val stroll = remember(view?.buddy?.generation) { GardenStroll(hands.now, hands.chance) }
    val game = stroll.play.collectAsState()
    val isPlayed by remember(game) { derivedStateOf { game.value != null } }
    // ⚠ WHAT THEY HAVE WISHED FOR HAS BEGUN before that is no wish any more, and what is played says so a frame later: without the last of these it would be back at the door for that one.
    val plays = visit.wish != null || isPlayed || stroll.play.value != null
    // And at home it is where it builds something, while it does. Is it in one of its houses it goes in there, wherever somebody has put it down. What it gets up to by
    // itself in there it leaves for whoever plays with it: it is at nothing then.
    val window = garden.indoors(state, visit, plays)
    val comesOut = window == null && garden.atWindow(state) != null
    val inTo = garden.doorTo(window, keeper)
    val doing = if (comesOut) null else inTo?.let { There(it, emptyList(), emptyList(), right = false, emptyMap()) } ?: garden.doing(state, visit)
    // What it gets up to by itself: all of that stands there also while somebody has taken it away from that.
    val alone = remember(garden.garden?.busy?.scene, garden.things, where) { garden.doingOut() }
    val does = garden.atHome()
    LaunchedEffect(does) { if (isNow()) visit.isAt(does) }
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
    stroll.listens = { naming.value || visit.card == GardenCard.Home }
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
            // is about to come before them, or has only just sat down: they would go along, and see nothing of that. What it tells is read first.
            {
                val visitor = leads[0] || keeper.state.value.let { it.reads > old && it.perch()?.now == true } && !huginn.passed() || huginn.meets(hands.now())
                keeper.state.value.errand()?.takeIf { visit.card !is GardenCard.Story && (it.house != null || hands.buddy.value.view?.buddy?.mood?.sign == null) && keeper.state.value.indoors(hands.buddy.value, visit) == null && (!visitor || stroll.at.value?.carries == it.what) }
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
            reads = { visit.card.let { it is GardenCard.Day || it is GardenCard.Thing || it is GardenCard.Find || it is GardenCard.Build || it is GardenCard.Lies || it is GardenCard.Elder || it is GardenCard.Telling || it == GardenCard.Huginn } }, free = { uncovered() }, now = hands.now, attended = hands.attended,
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
    // The one before it stays until this one is painted, with what is behind it: nobody sees an old one under a new sky.
    val painted = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(land.key) { painting.value = visit.paint.of(land); painted.value = land.key }
    // What they have seen already is there at once. The first one that they have not comes in as soon as all of it is painted.
    val comes = remember { Animatable(if (painting.value?.shown == true || hands.still) 1f else 0f) }
    LaunchedEffect(painting.value) { painting.value?.shown = true }
    val isPainted = painting.value != null
    LaunchedEffect(isPainted) { if (isPainted && comes.value < 1f) comes.animateTo(1f, tween(FADE_IN_MS, easing = LinearEasing)) }
    GardenScene(
        land, land.wide, land.walked(),
        middle = { visit.middles[null] }, onMiddle = { if (isNow()) visit.middles[null] = it }, openAt = { group?.middle()?.toFloat() ?: way.middle()?.takeIf { hasRoom(way) } ?: (doing?.at ?: stand).first.toFloat() }, keys = hands.keys, still = hands.still,
        onWalk = { errands.walks(); visit.walks() }, onTab = errands::tabs, up = (perch ?: huginn.flight?.on ?: huginn.was)?.speaking?.y, comes = { comes.value }, close = visit.close,
    ) {
        // Nobody stands in the dark: they come with the picture. All of it is of the same painting, in every frame.
        val scene = painting.value ?: return@GardenScene
        Land(scene)
        val back = scene.back
        if (back != null) {
            Sky(scene.picture, back)
            Clouds(scene.picture, back, visit.drift, hands.playing, garden.garden?.sunset?.takeIf { scene.picture.weather == null }?.suns?.firstOrNull()?.at?.getOrNull(1))
            Far(scene.picture, back)
        }
        // When the server has said all of this, by this device's own clock.
        val since = remember(garden.reads) { hands.now() - keeper.age(garden) }
        // Nobody sees it go down through clouds.
        garden.garden?.sunset?.takeIf { scene.picture.weather == null }?.let { evening -> garden.sunset?.let { Suns(scene.picture, evening, it, since, hands.now, hands.playing) } }
        garden.garden?.falling?.takeIf { !hands.still }?.let { falls -> garden.falling?.let { StarsFall(scene.picture, falls, it, hands.playing, back) } }
        FarOff(huginn, scene.picture)
        Moving(garden.garden?.moving.orEmpty(), garden.moving, hands.playing, scene.picture)
        val fires = remember(garden.reads) { garden.garden?.fireworks?.takeIf { it.size == 2 }?.let { (from, to) -> since + from..since + to } }
        if (fires != null && !hands.still) Fireworks(scene.picture, fires, hands.now, hands.playing)
        // They are there until the last of them is out, whatever the garden says of them by then.
        val firing = stroll.rockets.collectAsState()
        val burning by remember(stroll) { derivedStateOf { firing.value != null } }
        val three = remember { arrayOfNulls<Pair<GardenRocketing, BuddySheet>>(1) }
        val ready = garden.rocketing()
        if (ready != null) garden.rockets?.let { three[0] = ready to it } else if (!burning) three[0] = null
        if (burning) three[0]?.let { (on) -> Bursts(scene.picture, on.of.opens, on.at.second - ROCKET, lit = { firing.value?.lit }) }
        Places(visit, land, errands, isNow)
        HighUp(stroll, land, bursts = { if (burning) three[0]?.first?.of?.opens.orEmpty() else emptyList() })
        // A flag that is up when somebody comes does not go up before them.
        val looked = remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { looked.value = true }
        val flowers = remember(land) { land.places.filter { it.of == GardenPlace.FLOWER } }
        val day = (visit.card as? GardenCard.Day)?.day
        val sits = huginn.sits(perch, hands.still)
        val sitting by rememberUpdatedState(sits)
        LocalGardenLens.current?.let { lens -> Among(lens.others, remember(huginn) { { sitting?.speaking } }) }
        if (flowers.isNotEmpty()) Flowers(flowers, day, land, name = { dayName(it.day, nowMs) }) { visit.show(GardenCard.Day(it.day)) }
        // Whoever goes from one to the next goes along with that out here: once, and not anew in a window of another size.
        val been = remember { arrayOfNulls<String>(1) }
        LaunchedEffect(this, day) {
            if (day != been[0]) flowers.firstOrNull { it.day == day }?.takeIf { !shows(it.x) }?.let { errands.walks(); goTo(it.x + it.wide / 2f) }
            been[0] = day
        }
        // Where the one sits that tells: there is a picture without that once it is over.
        val seat = remember { arrayOfNulls<Pair<Int, Int>>(1) }
        land.hears?.seats?.firstOrNull()?.place()?.let { seat[0] = it }
        // What they are told about: that is said right over it.
        val about = when (val on = visit.card) {
            GardenCard.Home -> land.places.firstOrNull { it.of == GardenPlace.SILO }
            is GardenCard.Thing -> land.places.firstOrNull { it.of == GardenPlace.THING && it.thing == on.thing }
            is GardenCard.Find -> land.places.firstOrNull { it.of == GardenPlace.FIND && it.n == on.n }
            is GardenCard.Build -> land.places.firstOrNull { it.of == GardenPlace.BUILD && it.build == on.id }
            // Whoever tells it, and those who sit there and listen.
            is GardenCard.Story -> land.tells?.at?.place()?.let { (x, y) -> GardenPlace(x = x - TELLER, y = y - 2 * TELLER, wide = 2 * TELLER, tall = 2 * TELLER + LISTENERS) }
            is GardenCard.Telling -> seat[0]?.let { (x, y) -> GardenPlace(x = x - TELLER, y = y - 2 * TELLER, wide = 2 * TELLER, tall = 2 * TELLER + LISTENERS) }
            is GardenCard.Elder -> band?.players?.firstOrNull { it.generation == on.generation }?.let { it.sheet.placed(it.at) }
                ?: if (on.generation == handing) GardenPlace(x = waits.first - TELLER, y = waits.second - 2 * TELLER, wide = 2 * TELLER, tall = 2 * TELLER)
                else land.places.firstOrNull { it.of == GardenPlace.ELDER && it.generation == on.generation }
            is GardenCard.Rockets -> three[0]?.let { (on, sheet) -> sheet.placed(on.at) }
            GardenCard.Huginn -> sits?.speaking
            else -> null
        }
        LocalGardenLens.current?.let { lens -> Among(lens.abouts, remember(this, about) { { about?.let { seenAt(it) } } }) }
        // One of the family can be asked about from anywhere: they go to it.
        LaunchedEffect(this, visit.card) { if (visit.card is GardenCard.Elder && about != null && !shows(about.x + about.wide / 2)) { errands.walks(); goTo(about.x + about.wide / 2f) }; about?.let { shown(it) } }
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
        if (sits != null && after == null) Listen(huginn, sits, land, visit)
        // The bubbles are round it where it lives only while there is nothing of it to be seen out here.
        val lens = LocalGardenLens.current
        val atHome by remember(visit, lens) { derivedStateOf { visit.card == GardenCard.Home && lens?.itself(out = true)?.let(lens::sees) != true } }
        for (place in land.places) if (place.of != GardenPlace.FLOWER) key(place.of, place.house + place.shelter + place.build, place.generation, place.thing, place.n) {
            when (place.of) {
                GardenPlace.FIND -> garden.garden?.finds?.firstOrNull { it.n == place.n }?.let {
                    Touch(place, GardenWords.find(it), "Look at it", "$GARDEN_TAG.find.${place.n}", chosen = visit.card == GardenCard.Find(place.n), picture = land) { visit.show(GardenCard.Find(place.n)) }
                }
                GardenPlace.SHELTER -> if (place.shelter in garden.garden?.rooms.orEmpty()) Touch(place, GardenWords.house(place.shelter), "Go in", "$GARDEN_TAG.${place.shelter}", chosen = visit.house == place.shelter, picture = land) {
                    if (visit.house == place.shelter) keeper.look()
                    visit.goInto(place.shelter)
                }
                GardenPlace.THING -> garden.garden?.home?.firstOrNull { it.thing == place.thing }?.let {
                    Touch(place, GardenWords.thing(it), "Look at it", "$GARDEN_TAG.thing.${place.thing}", chosen = visit.card == GardenCard.Thing(place.thing), picture = land) { visit.show(GardenCard.Thing(place.thing)) }
                }
                GardenPlace.BUILD -> garden.garden?.builds?.firstOrNull { it.id == place.build }?.let {
                    Touch(place, it.name, "Look at it", "$GARDEN_TAG.build.${place.build}", chosen = visit.card == GardenCard.Build(place.build), picture = land) { visit.show(GardenCard.Build(place.build)) }
                }
                GardenPlace.SILO -> Touch(place, if (name.isEmpty()) "The silo" else "The silo, where $name lives", "Look in", "$GARDEN_TAG.silo", chosen = atHome, picture = land) { visit.show(GardenCard.Home) }
                GardenPlace.HOUSE -> {
                    if (place.house in garden.garden?.rooms.orEmpty()) Touch(
                        place, GardenWords.inside(place.house, place.house in flags), "Go in", "$GARDEN_TAG.${place.house}", chosen = visit.house == place.house, picture = land,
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
                    place, garden.garden?.family?.firstOrNull { it.generation == place.generation }, garden.elders[place.generation], hands.playing, glad = climbed.value == place.generation,
                    chosen = visit.card == GardenCard.Elder(place.generation),
                ) { visit.show(GardenCard.Elder(place.generation)) }
            }
            if (sits != null && place === after) Listen(huginn, sits, land, visit)
        }
        lens?.nearer?.let { Opens(it) { painting.value?.image } }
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
            Old(sheet, at, garden.garden?.family?.firstOrNull { it.generation == handing }?.name.orEmpty(), waits = goodbye == null, land.shade, hands.playing) { visit.show(GardenCard.Elder(handing)) }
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
                snapshotFlow { scroll.isScrollInProgress || taken }.first { !it }
                if (byThem || !errands.rests()) break
            }
            // ⚠ AFTER THAT, AND NOT BEFORE. Another size of the window is another view, in which this begins anew, and so it
            // does once whatever that has interrupted says so: it had been said by then that they were there, and they were
            // left standing halfway.
            once.there = true
        }
        val takes by stroll.takes.collectAsState()
        Flies(huginn, perch, fresh = garden.reads > old, later = garden.after > OLD_MS, night = land.night, there = { due && once?.there == true && sight?.what?.startsWith(COMES) == true && !takes }, hands.attended, isNow, hands.playing, hands.looked) { seen ->
            keeper.huginnCame()
            // On a phone that is turned as it comes they see it there in a moment.
            if (isNow() && (seen || hands.anew())) huginn.satDown(hands.now())
            // The buddy goes there now, and nobody has to be taken to it: they look at that already.
            if (seen && isNow()) { hands.sounds?.croak(); visit.walks() }
        }
        garden.garden?.clothes?.let { clothes ->
            Clothes(clothes, garden.hanging, state.view?.buddy?.dressed, visit, comes = !hands.still && !state.asleep && !state.travels && where == Whereabouts.Home && !garden.homes && window == null, hands.playing, hands.dress)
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
                view?.let { BuddyWords.hatches(it, nowMs, localTimeFormat(nowMs)) }, hands.playing, hands.onActed, hands.onHatch,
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
        hands.sounds?.let { Heard(it, stroll, garden, keeper, huginn, hands.playing, hands.now, isNow) }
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
            val games = plays(stroll, land, garden, visit, hands, rows, trip, home = where == Whereabouts.Home && window == null, comesOut = window != null && garden.garden?.busy?.scene != null, sure = garden.reads > old, isNow, along = { errands.along = true }) { sight != null && due && (once?.there == false || sight.look in looks()) }
            games.behind()
            trip.behind()
            // The old ones play on while somebody plays with it, or has put it down somewhere else.
            if (band != null) Players(band.players, { n -> garden.garden?.family?.firstOrNull { it.generation == n }?.name.orEmpty() }, land.shade, hands.playing) { visit.show(GardenCard.Elder(it)) }
            val time = stroll.time.collectAsState()
            Left(garden.garden?.left.orEmpty().filter { it.room == null }, garden.things, visit, hands.playing)
            if (alone != null) {
                Props(alone, front = false, time)
                if (!hands.still) ComeUpon(alone, stroll, visit, keeper, hands.playing) { isNow() && visit.free && !hands.guest() && !atPlay.value && state.act == null }
            }
            if (its != null) With(its, front = false, spot, atPlay, hands.playing, stroll::ridesFor)
            if (band != null && its?.things != band.there.things) With(band.there, front = false, spot, atPlay, hands.playing, stroll::ridesFor)
            three[0]?.let { (on, sheet) ->
                Rockets(sheet, on.at, firing, hands.playing)
                // Whoever has walked on from there is led to them again. Where nothing moves a press is all there is to it.
                val place = remember(sheet, on.at) { sheet.placed(on.at) }
                if (ready != null && !burning && place != null) Touch(place, GardenWords.ROCKETS, if (hands.still) "Look at them" else "Light them", "$GARDEN_TAG.rockets") {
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
                        way = if (has != null) way else emptyList(), ladder = has?.ladder, door = inTo != null, still = alone?.scene?.still.takeIf { hands.still },
                    ))
                },
                from = laid[0].takeIf { hatched.value } ?: come?.at?.takeIf { !state.asleep }, land.shade, ring, hands.playing,
                hands.onPet, onPressed = {
                    // There is something to be seen first, or they are at something with it, and it is only petted.
                    if (!hands.still && visit.card == null && stroll.rockets.value == null && errands.rocketing() != null) visit.goToSight()
                    else if (!visit.watches && visit.puts == null && visit.atHand == null && stroll.play.value == null) hands.rings()
                }, hands.onActed, errands = errands, looked = hands.looked,
                small = when (growing) { null -> garden.before.takeIf { grows != null }; true -> was[0]; false -> null },
                lifted = garden.lifted, hold = games.hold, onStep = hands.sounds?.takeIf { land.season == GardenPicture.WINTER }?.let { it::step },
                umbrella = umbrella ?: kept[0]?.takeIf { wet && !state.travels }, told = { it.putDown(garden, visit) },
            ) { at, high ->
                if (by == null) story?.let { Telling(it.clouds, garden.tales, feast, at, high) }
                Paper(huginn, GardenSaid.BUDDY, garden.tales) { at()?.let { it.x to it.y - high - it.up } }
                // The last work is what an egg is told of first.
                if (hands.still) Unit else if (reads) InCloud(told.asReversed(), TALES, garden, keeper, keeper::tale, at, high, hands.playing) { visit.quietly && it.clip == BuddyClips.NOW && it.x == stand.first && it.y == stand.second }
                else InCloud(garden.garden?.thoughts.orEmpty(), THOUGHTS, garden, keeper, keeper::thought, at, high, hands.playing) { minds && visit.quietly && it.carries == null && !it.inside && it.up == 0 && it.leg == null && it.ladder == null && stroll.goodbye.value == null && stroll.feast.value == null && stroll.lights.value == null && stroll.rockets.value == null && stroll.play.value == null }
            }
            if (alone != null) Props(alone, front = true, time)
            if (its != null) {
                With(its, front = true, spot, atPlay, hands.playing, stroll::ridesFor)
                val listens = rememberCoroutineScope()
                val tune = its.tune
                if (!hands.still || tune != null) WithToTouch(
                    its, spot, atPlay, offers = { !hands.still && garden.toy(it) != null && !state.asleep }, onPlay = { visit.play(it) },
                    onTune = visit.tunes?.takeIf { tune != null }?.let { tunes -> { visit.hears(tune, keeper, tunes, listens) } },
                )
            }
            trip.before(ring)
            games.before()
            Feast(feast, guests[0], { n -> garden.garden?.family?.firstOrNull { it.generation == n }?.name.orEmpty() }, land.shade, hands.playing)
            if (by != null) tale[0]?.let { Tells(it, guests[0], garden.tales, feast) }
        }
        Guests(garden.garden?.guests.orEmpty(), garden.guests, hands.playing, hands.still)
        if (!hands.still) Weather(scene, hands.playing)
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
private class Games(val hold: Modifier, val behind: @Composable () -> Unit, val before: @Composable () -> Unit)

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
 * there at [home], or [comesOut] for whoever presses its ball, and those of its [trip] are played out there: whoever plays one of them goes [along] with it from then on. [first]:
 * something is about to begin that is before these. [sure]: this is how it is by now.
 */
@Composable
private fun GardenView.plays(
    stroll: GardenStroll, land: GardenPicture, garden: GardenState, visit: GardenVisit, hands: Hands, rows: IntRange, trip: TripGames, home: Boolean, comesOut: Boolean, sure: Boolean, isNow: () -> Boolean, along: () -> Unit, first: () -> Boolean,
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
    CarriesAlong(carried.takeIf { visit.puts == null }) { stroll.at.value?.let { it.x to it.y - it.up } }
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
        before = {
            if (bush != null && !out) Bushes(bush, play)
            // Where nothing moves nobody fetches it, but it can be looked at.
            if (!busy && ball != null) garden.ball?.let { TheBall(it, ball, play, { stroll.at.value?.x }, across, awake = up && (!hands.still || !state.keen) || comesOut && !hands.still, hands.playing, may, comesOut, onThrow = { how -> throws(how) }, onWish = { visit.play(GardenGame.Kind.BALL) }) }
            if (glances || looked > 0) key(looked) { Says(GardenWords.glances(state.view?.buddy?.name.orEmpty()), "glance") }
            if (bush != null) BushesToTouch(bush, play, onGone = hands.back) { n -> stroll.touch { game, ms -> (game as? GardenSeek)?.touch(n, ms) } }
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
private fun GardenView.Elder(place: GardenPlace, kin: GardenKin?, sheet: BuddySheet?, playing: StateFlow<Boolean>, glad: Boolean, chosen: Boolean, onPress: () -> Unit) {
    val density = LocalDensity.current
    val purrs = purring(onPress)
    // How often it has been petted here: each time it answers from the beginning.
    var strokes by remember { mutableLongStateOf(0) }
    var petted by remember { mutableStateOf(glad) }
    val keyboard = remember { MutableInteractionSource() }
    Reveals(keyboard, place)
    if (sheet != null) Box(over(place)) {
        key(petted, sheet.key) {
            BuddySprite(
                sheet, if (petted) BuddyClips.PETTED else BuddyClips.NOW, size = with(density) { (place.wide * fit.pixel).toDp() }, pixel = fit.pixel,
                playing = playing, run = strokes, onEnd = if (petted) { { petted = false } } else null,
            )
        }
    }
    val shape = remember(sheet) { sheet?.shape(BuddyClips.NOW) }
    Box(
        over(place).then(if (chosen && points()) Modifier.outlined(shape) { fit.pixel } else Modifier).pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = kin?.let(GardenWords::who).orEmpty() }
            .pressable("Pet ${kin?.name.orEmpty()}", shape, { fit.pixel }, keyboard) { strokes++; petted = true; purrs() }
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
    val stroll = remember { GardenStroll(hands.now, hands.chance) }
    stroll.listens = { visit.card == GardenCard.Home }
    val books = LocalGardenLens.current?.books
    key(room.from) {
        GardenScene(
            like, room.wide * room.parts.size, 0 until room.end.coerceIn(1, room.wide * room.parts.size),
            middle = { visit.middles[house]?.minus(left) }, onMiddle = { visit.middles[house] = it + left }, openAt = { room.newest.toFloat() },
            keys = hands.keys, still = hands.still, modifier = Modifier.testTag("$GARDEN_TAG.room"), onStep = { visit.step(it, keeper::look) }, onWalk = { visit.way?.over = true }, onTab = { visit.way?.over = true; books?.rests() },
        ) {
            val state by hands.buddy.collectAsState()
            // At a window of this room, or on its rug: then it is in no other one.
            val window = garden.indoors(state, visit)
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
            // The rooms the server tells of begin further to the left than what is shown here.
            val began = garden.garden?.rooms?.get(house)?.from?.times(room.wide) ?: 0
            // Its things are in there also while it has come out to play, or has been put down somewhere else.
            val all = remember(garden.garden?.busy?.scene, garden.things, about, left, began) { garden.doingIn(house, left - began) }
            val alone = all?.takeIf { pane != null }
            val time = stroll.time.collectAsState()
            if (lit.value) {
                Left(garden.garden?.left.orEmpty().filter { it.room == house }, garden.things, visit, hands.playing, left - began)
                if (all != null) Props(all, front = false, time)
                if (alone != null) {
                    if (!hands.still) ComeUpon(alone, stroll, visit, keeper, hands.playing) { visit.open == house && visit.free && !hands.guest() && state.act == null }
                }
            }
            val comes = if (house in garden.shelters()) about.shelter == house else if (window != null) pane != null else about == Whereabouts.Home && !garden.homes && garden.doing(state, visit) == null
            // Whoever has it in view as it goes there goes along, unless they read what hangs here.
            LaunchedEffect(this, pane) { if (pane != null && visit.card == null && stroll.at.value?.let { it.x in looks() } == true) goTo(pane + 0.5f) }
            if (lit.value && comes && !state.asleep && !state.travels && state.opening == null && like.stand.size > 1) Living(
                hands.buddy, stroll,
                remember(room, like.stand, pane, window?.y, window?.right, alone) {
                    val long = 0..room.wide * room.parts.size
                    // What it gets up to by itself begins where its way does, and that can be beside its rug.
                    val at = alone?.way?.firstOrNull()?.at ?: window?.let { pane?.to(it.y) }
                    if (at != null && window != null) GardenGround(at, long, at.second..at.second, stops = listOf(at.first), right = window.right, way = alone?.way.orEmpty(), still = alone?.scene?.still.takeIf { hands.still })
                    else GardenGround(like.stand[0] to like.stand[1], long, like.stand[1]..like.stand[1], stops = room.parts.indices.map { it * room.wide + like.stand[0] })
                },
                from = null, like.shade, Color(argbOf(like.ink)), hands.playing, hands.onPet, onPressed = hands.rings, hands.onActed, music = { pane == null && (visit.tunes?.beat ?: -1) >= 0 },
                small = garden.before.takeIf { garden.garden?.party != null && !hands.still }, told = { it.putDown(garden, visit) },
            ) { at, high ->
                // What it thinks of there: the sun.
                if (!hands.still) InCloud(listOfNotNull(window?.thinks), THOUGHTS, garden, keeper, keeper::thought, at, high, hands.playing) { state.act == null && visit.quietly && it.clip == BuddyClips.NOW && it.x == pane }
            }
            if (all != null && lit.value) Props(all, front = true, time)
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
    // It hangs further along than what is in view and what is beside that: there first, and then to the very place. So does the one
    // that has the keyboard, once that has gone over to the work before them.
    LaunchedEffect(way, on?.part, room.parts.size, held) {
        val part = on?.part?.minus(room.from)?.takeIf { it in room.parts.indices && it !in near } ?: return@LaunchedEffect
        if (way != null && !way.over) goTo((part + 0.5f) * room.wide)
    }
    val state by hands.buddy.collectAsState()

    // What was new when they came in, or came since, glows until they go, seen or not.
    val new = garden.news.filter { it.building == houseOf(house) }.map { it.id }
    val glows = remember { HashSet<String>() }
    glows += new
    val books = LocalGardenLens.current?.books
    LaunchedEffect(books, visit.card == null) { if (visit.card != null) books?.tapped = null }
    // The room comes up under a cursor, or goes along under it: that only lies there.
    if (books != null) LaunchedEffect(this, books) { books.rests(); snapshotFlow { gone }.drop(1).collect { books.rests() } }
    books?.let { Holds(it) }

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
            Box(Modifier.fillMaxSize().onFocusChanged { if (it.hasFocus) held = n else if (held == n) held = null }) {
                Hearth(part, at, garden.fire, hands.playing)
                for (it in part.places) when (it.of) {
                    GardenPlace.BED -> {
                        // Awake it stands there itself, and the garden hears of that a moment later.
                        val sheet = garden.bed?.takeIf { garden.whereabouts().shelter == house && state.asleep }
                        val view = state.view
                        if (sheet == null || view == null) Kept(it, GardenWords.BED, "", part, at, visit)
                        else InBed(it, at, sheet, BuddyWords.picture(view), view.buddy?.name.orEmpty(), hands.playing, hands.onPet, onPressed = hands.rings)
                    }
                    GardenPlace.TOY -> GardenWords.toy(it.toy).let { (name, words) -> Kept(it, name, words, part, at, visit) }
                    GardenPlace.FIND -> Kept(it, GardenWords.called(it.title.ifEmpty { it.find }), "", part, at, visit)
                }
                for (ladder in part.places) if (ladder.of == GardenPlace.LADDER && ladder.house in garden.garden?.rooms.orEmpty()) key(ladder.house) {
                    Touch(ladder, GardenWords.ladder(ladder.house), "Climb", "$GARDEN_TAG.ladder", at, chosen = visit.house == ladder.house, picture = part) {
                        if (visit.house == ladder.house) keeper.look()
                        visit.climb(ladder.house)
                    }
                }
                for (work in part.places) if (work.of == GardenPlace.WORK) key(work.id) {
                    val isNew = work.id in glows
                    val within = GardenWords.form(work.form, isNew)
                    val words = listOf(work.title, within.orEmpty(), work.maker, if (isNew && within == null) "new" else "").filter { it.isNotEmpty() }.joinToString(", ")
                    val shows = { visit.show(GardenCard.Work(work.id, work.title, work.maker)) }
                    val cover = part.covers[work.cover]?.takeIf { work.book.size > 3 && it.wide > 0 && it.tall > 0 }
                    if (isNew && books?.which != work.id) Glows(work, at, hands.playing, hands.still)
                    if (books == null || cover == null) Touch(work, words, "Look at it", "$GARDEN_TAG.work.${work.id}", at, chosen = work.id == on?.id, picture = part, onPress = shows)
                    else Book(work, at, part, cover, words, within, chosen = work.id == on?.id, free = visit.card == null, hands.still, books, { visit.paint[part.key]?.image }, shows)
                    // It has been in front of them for a moment: they have seen it.
                    if (work.id in new) LaunchedEffect(Unit) {
                        snapshotFlow { !hands.guest() && at + work.x + work.wide / 2 in looks() }.collectLatest { if (it) { delay(SEEN_MS); keeper.seen(work.id) } }
                    }
                    // From the card one goes on to the next, and that comes into the middle. Whoever walks on from there is not fetched back.
                    if (way != null && way.id == work.id) LaunchedEffect(way) {
                        if (way.over) return@LaunchedEffect
                        val middle = at + work.x + work.wide / 2f
                        if (scroll.isScrollInProgress || middle.toInt() !in looks().let { it.first + work.wide..it.last - work.wide }) goTo(middle)
                        way.over = true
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
private fun GardenView.Kept(place: GardenPlace, name: String, words: String, part: GardenPicture, from: Int, visit: GardenVisit) = key(place.of, place.n) {
    val chosen = visit.card.let { it is GardenCard.Kept && it.place == place }
    if (chosen) LocalGardenLens.current?.let { lens -> Among(lens.abouts, remember(this, place, from) { { seenAt(place, from) } }) }
    Touch(place, name, "Look at it", "$GARDEN_TAG.${place.of}${if (place.of == GardenPlace.FIND) place.n else ""}", from, chosen = chosen, picture = part) { visit.show(GardenCard.Kept(place, name, words)) }
}

/** The tune that is on lights up on its sheet on the wall, note by note, as it is heard. */
@Composable
private fun GardenView.Notes(place: GardenPlace, at: Int, tunes: GardenTunes) = Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.notes")) {
    val beat = tunes.beat
    if (beat < 0) return@Canvas
    fun box(x: Int, y: Int, wide: Int, tall: Int, colour: Color, alpha: Float = 1f) =
        drawRect(colour, Offset(across(at + x).toFloat(), down(y).toFloat()), Size(wide * fit.pixel, tall * fit.pixel), alpha)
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
