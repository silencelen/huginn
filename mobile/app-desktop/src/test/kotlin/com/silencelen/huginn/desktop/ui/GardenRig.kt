package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenBuilt
import com.silencelen.huginn.data.GardenBurst
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenFalling
import com.silencelen.huginn.data.GardenFind
import com.silencelen.huginn.data.GardenGuest
import com.silencelen.huginn.data.GardenHuginn
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenLamp
import com.silencelen.huginn.data.GardenLantern
import com.silencelen.huginn.data.GardenLeft
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenMoving
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenOver
import com.silencelen.huginn.data.GardenKind
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.data.GardenSaid
import com.silencelen.huginn.data.GardenSeats
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenStory
import com.silencelen.huginn.data.GardenSunset
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.data.GardenToday
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.DoorWay
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.HuginnWay
import com.silencelen.huginn.ui.LocalSentFiles
import com.silencelen.huginn.ui.SentFileHost
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenClose
import com.silencelen.huginn.ui.buddy.GardenPage
import com.silencelen.huginn.ui.buddy.GardenSounds
import com.silencelen.huginn.ui.buddy.GardenVisit
import com.silencelen.huginn.ui.theme.HuginnTheme
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The garden and its rooms over a stand-in for the server's side of them: plain pictures with something in another
 * colour wherever there is something to touch, so that where it is can be read off the screen.
 */
@OptIn(ExperimentalTestApi::class)
abstract class GardenRig {
    /** Whoever has clicked has a pointer in their hand, and nothing that can be clicked takes the keyboard until they press Tab. That is kept for the whole process: here every test begins with the keyboard. */
    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @BeforeTest
    fun atTheKeyboard() { PlatformContext.Empty.inputModeManager.requestInputMode(InputMode.Keyboard) }

    protected companion object {
        const val SKY = "#102030"
        const val GRASS = "#208040"
        const val THING = "#c06030"
        const val FLAG = "#e01020"
        const val HELD = "#20e0e0"
        const val BALL = "#e0e020"
        const val BUSH = "#7020c0"
        const val BURNS = "#ffa000"
        const val OUT = "#a0a0a0"
        const val CUT = "#804000"
        const val SUN = "#ffc080"
        const val STAR = "#e0f0ff"
        /** Huginn as it sits there, listens and says something, in the air with its lantern and without, and far off. Its lantern, and the paper they show each other. */
        const val SITS = "#303060"
        const val LISTENS = "#303090"
        const val SAYS = "#3030d0"
        const val FLIES = "#603060"
        const val LANDS = "#6030c0"
        const val FAR = "#707070"
        const val LAMP = "#ffe040"
        const val PAPER = "#f0f0e0"
        /** Its umbrella over one that stands and over one that walks. */
        const val OVER = "#2050f0"
        const val OVER_WALKS = "#50a0f0"
        /** Its rockets as they stand there, and while their fuses burn. */
        const val READY = "#40ff90"
        const val FUSES = "#ff4040"

        /** A picture's own pixel on the screen here, and the view: 120 of its columns. */
        const val PX = 3
        const val WIDE = 360
        const val TALL = 480

        /** The columns of a part of the library. */
        const val PART = 128
        const val ATTIC = "library-attic"
    }

    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun end() = scope.cancel()

    // ---------------------------------------------------- the server's side

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    protected val asked = CopyOnWriteArrayList<String>()
    /** The same with when each of them has reached the server, by [System.nanoTime]. */
    protected val reached = CopyOnWriteArrayList<Pair<String, Long>>()
    /** It answers nothing, or no room. */
    @Volatile protected var down = false
    @Volatile protected var doors = true
    @Volatile protected var houses = listOf("library")
    /** So many columns further to the right than the library stands the music hall, where there is one. What is new in that is a tune. */
    @Volatile protected var hallAt = 0
    @Volatile protected var egg = listOf<Int>()
    /** Where the buddy likes it best. */
    @Volatile protected var stand = listOf(150, 154)
    /** So many works there are in the library, two in each part and `w0` the eldest, and at this height they hang. */
    @Volatile protected var works = 10
    @Volatile protected var hang = 60
    /** The second one of a part hangs or stands so many columns after the first. */
    @Volatile protected var apart = 64
    /** What opens of the library's door: with none nothing of that is seen. */
    @Volatile protected var leaf = emptyList<Int>()
    /** They are books, thin on their shelf, and each of them is of this colour once it is out. Null: they are pictures on a wall. */
    @Volatile protected var bindings: String? = null
    /** What a server makes of the garden for whoever asks for it in layers. This one has none. */
    @Volatile protected var inLayers: (GardenPicture) -> GardenPicture = { it }
    /** By another light all parts of the rooms are other pictures. */
    @Volatile protected var light = ""
    /** What nobody has seen there yet, and whether it has been carried in; and what of that it comes home from a journey with. */
    @Volatile protected var news = emptyMap<String, Boolean>()
    @Volatile protected var trips = emptySet<String>()
    /** The stage nobody has seen it grow to yet, and whether it is time for its party: then all of the family comes down. */
    @Volatile protected var party: String? = null
    @Volatile protected var partyNow = true
    @Volatile protected var air = emptyList<GardenAir>()
    @Volatile protected var weather: String? = null
    /** The rows of the garden that are in view in every window. */
    @Volatile protected var sees = listOf(40, 170)
    /** Its umbrella, while it has that up. */
    @Volatile protected var over: GardenOver? = null
    protected val umbrella = GardenOver("over", listOf(4, 0))
    /** So many parts of the library are up in its attic. */
    @Volatile protected var above = 0
    /** Its days, each with a flower, what the egg is told of, who hands over to its child, and who comes by. */
    @Volatile protected var days = emptyList<GardenDay>()
    @Volatile protected var stories = emptyList<String>()
    @Volatile protected var handover: Int? = null
    @Volatile protected var guests = emptyList<GardenGuest>()
    /** What it has found, and what is on its mind. What is not in its corner yet goes to the column and row of that. */
    @Volatile protected var home = emptyList<GardenThing>()
    @Volatile protected var thoughts = emptyList<String>()
    protected val corner = 230 to 158
    @Volatile protected var night = false
    /** It is time for bed there, and nothing that waits begins any more. Null: as soon as it is dark. */
    @Volatile protected var late: Boolean? = null
    /** By night the old ones and its ball are all of this colour. Null: they look the same in any light. */
    @Volatile protected var inTheDark: String? = null
    /** Its sky is red, and the sun goes down in it. */
    @Volatile protected var dusk = false
    /** The light there is as somebody asks: it is the same in all of one answer, however soon the next one comes. */
    private class Light(val night: Boolean, val dusk: Boolean, val waits: Boolean, colour: String?) {
        private val colour = colour.takeIf { night }
        val dark = if (this.colour == null) "" else " by night"
        fun of(sheet: BuddySheet) = colour?.let { sheet.copy(key = sheet.key + dark, palette = sheet.palette.mapValues { _ -> it }) } ?: sheet
    }
    private fun lightNow() = Light(night, dusk, !(late ?: night), inTheDark)
    @Volatile protected var sunset: GardenSunset? = null
    /** Stars fall in the garden. */
    @Volatile protected var falling: GardenFalling? = null
    /** Huginn looks in. Once the server has heard that somebody has seen it come it sits there, and the buddy tells it about the day. */
    @Volatile protected var huginn: GardenHuginn? = null
    /** On the roof of the library, beside its lantern. */
    protected val comesBy = GardenHuginn(
        "2025-12-25", now = true, at = listOf(226, 90), lamp = GardenLamp(listOf(208, 90), "huginn-lamp"),
        talk = listOf(GardenSaid(GardenSaid.HUGINN, "rain"), GardenSaid(GardenSaid.BUDDY, "book")), says = "It says that it rained in the hills. Skaii tells it about a book.", sheet = "huginn", far = "huginn-far",
    )
    protected val tells = GardenBusy(GardenBusy.TALKS, at = listOf(178, 154), right = true)
    /** Its rockets for something large that was done, and what an old one tells: that waits until the rockets are out. While one of the two waits the buddy is at nothing else. */
    @Volatile protected var rockets: GardenRockets? = null
    @Volatile protected var telling: GardenTelling? = null
    protected val itsRockets = GardenRockets(
        "2025-12-22", GardenRockets.PROJECT, now = true, at = listOf(180, 155), from = listOf(202, 155), stand = listOf(226, 156),
        opens = listOf(
            GardenBurst("flower", listOf(170, 72), 900, listOf("#ffd35a", "#fff4bd")), GardenBurst("heart", listOf(180, 66), 3_150, listOf("#ff8fc8", "#ff8468")),
            GardenBurst("willow", listOf(190, 70), 5_400, listOf("#7acbff", "#fff4bd")),
        ),
    )
    protected val itsTelling = GardenTelling(
        "2025-12-23", by = 2, of = "2025-10-14", text = "It rained all day, and then there was cake.", clouds = listOf("rain", "cake"), name = "Tavupath", old = listOf(2, 1),
    )
    private val tale get() = telling?.takeIf { rockets?.now != true }
    /** The generation that lives there now. Those before it are elders. */
    @Volatile protected var youngest = 3
    /** The name of the second elder, and where that goes, when the picture says so. */
    @Volatile protected var second = "Tavupath"
    protected var signed: List<Int> = emptyList()
    /** What an elder has written to its child, by its generation, and the name it has given it. */
    @Volatile protected var letter = emptyMap<Int, String>()
    @Volatile protected var heirs = emptyMap<Int, String>()
    /** There is a ball beside it, something it hides behind, and it can be picked up. */
    @Volatile protected var toys = false
    /** Those that come up beside its bush. */
    @Volatile protected var bushes = emptyList<GardenKind>()
    protected val ball = 176 to 160
    /** Where the picture says that this lies, by now. */
    @Volatile protected var laid = ball
    /** So many years ago they met: all of the family comes down for a cake, by day. */
    @Volatile protected var years: Int? = null
    protected val cake = 130 to 156
    /** On the longest night: there are lanterns in the columns that has, and whether they are lit. */
    @Volatile protected var lanterns = emptyList<Int>()
    @Volatile protected var lit = false
    /** Until this is done the server does not answer whoever says that they are. */
    @Volatile protected var hears: CompletableDeferred<Unit>? = null
    /**
     * No frame is painted for as long as the garden says this: the next one has what the server answers by then.
     *
     * ⚠ WHAT IS SO ONLY UNTIL THE SERVER HAS ANSWERED IS SEEN FOR A FRAME OR TWO, OR NOT AT ALL: on a busy machine the answer can be here first.
     * Whoever looks for that says which of the two comes first: with [hears] it is the frame, and with this the answer.
     */
    @Volatile protected var skips: (GardenState) -> Boolean = { false }
    @Volatile protected var fireworks: List<Long>? = null
    /** The row in which the sky ends, for each column of the land, when that says so. */
    @Volatile protected var ends = emptyList<Int>()
    @Volatile protected var today = GardenToday()
    /** The land goes on to the sea, where there is a hut; and it is on a trip to that. It left when that was told, and comes home. */
    @Volatile protected var far = false
    /** So many columns it has then. */
    @Volatile protected var long = 900
    /** The columns it goes about in while it is at home. */
    @Volatile protected var roams = listOf(0, 290)
    /** The same for its trip. */
    @Volatile protected var roamsThere = listOf(640, 860)
    /** Where it goes by itself is always the same then, and how long it stays there. Null: left to chance, as in the apps. */
    @Volatile protected var chance: Float? = null
    @Volatile protected var trip: GardenOuting? = null
    @Volatile protected var finds = emptyList<GardenFind>()
    @Volatile protected var story: GardenStory? = null
    /** Where what it has found goes at home. */
    @Volatile protected var lies = 250 to 158
    /** What moves out there by itself: one goes to and fro between these columns, all in one colour. */
    @Volatile protected var moving = emptyList<GardenMoving>()
    @Volatile protected var mover = BuddySheet("mover", 9, mapOf("m" to CUT), listOf(List(9) { "mmmmmmmmm" }), mapOf(BuddyClips.NOW to List(41) { listOf(0.0, 100.0, it * 2.0, 0.0) }), foot = listOf(4, 8))
    protected val packs = GardenOuting(seq = 1, to = "sea", shelter = "hut", phase = GardenOuting.PACKED, why = "I want to hear the waves.", now = true)
    /** By the fire there, with a stick in its hand. */
    protected val fires = packs.copy(
        phase = GardenOuting.THERE, day = 1, now = false, does = "fire", at = listOf(760, 154), right = true, things = listOf(GardenWith("fire", listOf(780, 154), sheet = "fire"), GardenWith("stick", listOf(760, 154), front = true, sheet = "stick")),
    )
    protected val sleeps = fires.copy(does = GardenOuting.SLEEPS, inside = true, things = emptyList(), at = listOf(746, 154))
    protected val comes = packs.copy(phase = GardenOuting.BACK, day = 4)
    protected val itsStory = GardenStory(seq = 1, to = "sea", text = "A crab looked at me, and I looked at it.", clouds = listOf("ship", "sun", "star"), now = true)
    /** What it has built at home, and what it is at there. None, and null: an older server says neither. */
    @Volatile protected var builds = emptyList<GardenBuilt>()
    @Volatile protected var atHome: GardenBusy? = null
    /** What it has left lying there. None: an older server says nothing of that. */
    @Volatile protected var leaves = emptyList<GardenLeft>()
    /** Its bed is at the left end of the garden, and its lookout at the right one. */
    protected val patch = GardenBuilt("patch", "Its vegetable patch", "Peas and radishes. It sowed them on 3 April.")
    protected val tower = GardenBuilt("lookout", "Its lookout", "It finished it on 2 May.")
    protected val digs = GardenBusy(
        "digs", at = listOf(34, 154), right = true, things = listOf(GardenWith("pit", listOf(52, 154), sheet = "pit"), GardenWith("spade", listOf(34, 154), front = true, sheet = "spade")),
    )
    /** With its can along the bed, and back. */
    protected val waters = GardenBusy(
        "waters", at = listOf(34, 154), right = true,
        things = listOf(GardenWith("pours", listOf(-6, 0), front = true, rides = listOf(0, 2), sheet = "pours"), GardenWith("can", listOf(-6, 0), front = true, rides = listOf(1, 3), sheet = "can")),
        way = listOf(GardenLeg(listOf(34, 154), 2_000), GardenLeg(listOf(34, 154), 2_400, clip = "walk"), GardenLeg(listOf(90, 154), 2_000), GardenLeg(listOf(90, 154), 2_400, clip = "walk")),
    )
    /** Up its ladder, with the rail before its feet. */
    protected val stars = GardenBusy(
        "stars", at = listOf(268, 90), right = true, by = listOf(268, 152),
        things = listOf(GardenWith("falling", listOf(240, 40), sheet = "falling"), GardenWith("rail", listOf(268, 94), front = true, held = true, sheet = "rail")),
    )
    /** In front of the hall with the two old ones, each at what it plays, on Sundays. */
    protected val plays = GardenBusy(
        GardenBusy.PLAYS, at = listOf(178, 154), right = true, tune = "t0",
        things = listOf(
            GardenWith("old-2", listOf(214, 150), sheet = "old-2"), GardenWith("drum", listOf(214, 158), sheet = "drum"), GardenWith("old-1", listOf(246, 154), sheet = "old-1"), GardenWith("horn", listOf(236, 146), sheet = "horn"),
            GardenWith("notes", listOf(178, 154), front = true, sheet = "notes"), GardenWith("guitar", listOf(178, 154), front = true, sheet = "guitar"),
        ),
    )
    /** What hangs on its washing line, from column 100 on and each 22 after the one before. None: there is no line. */
    @Volatile protected var line = emptyList<String>()
    protected val atLine = 112 to 156
    /** So many works its youngest has made, on so many days it has written, and the book of one of them while it is not to be had yet. */
    @Volatile protected var made = 0
    @Volatile protected var wrote = 0
    @Volatile protected var binds: CompletableDeferred<Unit>? = null
    protected val bound = "%PDF-1.7 a book".encodeToByteArray()
    /** The little pictures for the bubbles. Null: it is older than those. */
    @Volatile protected var pictures: BubblePictures? = null
    /** It has no answer to whoever asks for one of these pictures, or for that of one of these things out there. */
    @Volatile protected var lacks = emptySet<String>()
    /** So much time has passed for what the app keeps of the garden: only this makes any of it pass. */
    @Volatile protected var passed = 0L

    /** [post]: so many columns at its left end have something before the wall. */
    private fun picture(key: String, wide: Int, stand: List<Int>, places: List<GardenPlace>, egg: List<Int> = emptyList(), post: Int = 0) = GardenPicture(
        key = key, wide = wide, tall = 200, line = 140, crown = 8, bare = post, seen = sees, walk = listOf(0, wide), floor = listOf(150, 160),
        stand = stand, egg = egg, ground = GRASS, ink = "#ffffff", shade = "#104020", places = places,
        palette = mapOf("s" to SKY, "g" to GRASS, "p" to THING),
        rows = List(200) { y ->
            String(CharArray(wide) { x ->
                when {
                    x < post && y < 140 || places.any { x in it.x until it.x + it.wide && y in it.y until it.y + it.tall } -> 'p'
                    y < 140 -> 's'
                    else -> 'g'
                }
            })
        },
    )

    private fun Light.landKey() = "land $party $night $dusk $season $houses $egg $youngest ${days.map { it.day }} ${home.map { it.thing to it.placed }} $toys $years $lit $lanterns $far $trip ${finds.map { it.placed }} ${story != null} ${builds.map { it.id }} ${weather.orEmpty()} ${tale != null} $stand $laid"
    /** Where it is as the picture says: out there, or at home, also while it can be seen coming from there. */
    private val out get() = trip?.takeIf { it.isOut && !it.now }
    private fun Light.land() = picture(
        landKey(), if (far) long else 300, stand = out?.at ?: if (out != null) listOf(760, 154) else stand, egg = egg,
        places = listOf(
            GardenPlace(GardenPlace.ELDER, generation = 1, x = 20, y = 60, wide = 32, tall = 32, tree = listOf(100, 145)),
            GardenPlace(GardenPlace.ELDER, generation = 2, x = 70, y = 70, wide = 32, tall = 32, tree = listOf(100, 145), sign = signed),
        ).take(youngest - 1) + listOf(
            GardenPlace(GardenPlace.SILO, x = 140, y = 100, wide = 24, tall = 30),
        ) + houses.map { it to if (it == "music-hall") hallAt else 0 }.map { (it, by) -> GardenPlace(GardenPlace.HOUSE, house = it, x = 200 + by, y = 90, wide = 40, tall = 40, door = listOf(220 + by, 140), opens = leaf, flag = listOf(220 + by, 92)) } +
            home.filter { it.placed }.map { GardenPlace(GardenPlace.THING, thing = it.thing, x = corner.first - 5, y = corner.second - 7, wide = 10, tall = 8) } +
            (if (far) listOf(GardenPlace(GardenPlace.SHELTER, shelter = "hut", x = 700, y = 90, wide = 40, tall = 40, door = listOf(720, 140))) else emptyList()) +
            finds.filter { it.placed }.map { GardenPlace(GardenPlace.FIND, n = it.n, find = it.find, x = lies.first - 5, y = lies.second - 7, wide = 10, tall = 8) } +
            days.mapIndexed { i, it -> GardenPlace(GardenPlace.FLOWER, day = it.day, x = 10 + 30 * i, y = 160, wide = 9, tall = 12) } +
            builds.map { if (it.id == patch.id) GardenPlace(GardenPlace.BUILD, build = it.id, x = 44, y = 136, wide = 44, tall = 14) else GardenPlace(GardenPlace.BUILD, build = it.id, x = 250, y = 60, wide = 36, tall = 90) },
    ).copy(
        roam = if (!far) emptyList() else if (out != null) roamsThere else roams, finds = finds.filter { !it.placed }.associate { "${it.n}" to listOf(lies.first, lies.second) },
        tells = story?.let { GardenSeats(listOf(126, 156), listOf(listOf(152, 158), listOf(76, 157))) }, hears = tale?.let { GardenSeats(listOf(126, 156), listOf(listOf(98, 157), listOf(158, 158))) },
        ball = if (toys) listOf(laid.first, laid.second) else emptyList(), cake = years?.let { GardenSeats(listOf(cake.first, cake.second), listOf(listOf(158, 158), listOf(76, 157)), stand = listOf(104, 154)) },
        lanterns = if (lit) emptyList() else lanterns.mapIndexed { n, x -> GardenLantern(x, 105, if (n % 2 == 0) "red" else "gold") },
        air = air, sky = ends, weather = weather, night = night, dusk = dusk, season = season, tree = listOf(100, 145), party = party?.let { GardenSeats(listOf(126, 156), listOf(listOf(152, 158), listOf(76, 157))) }, corners = home.filter { !it.placed }.associate { it.thing to listOf(corner.first, corner.second) },
    )

    private val flag = BuddySheet(
        "flag", 18, mapOf("f" to FLAG), listOf(List(18) { if (it < 8) "..ffffffffffffff.." else "..f..............." }, List(18) { "..f..............." }),
        mapOf(BuddyClips.NOW to listOf(listOf(0.0, 100.0)), BuddyClips.UP to listOf(listOf(1.0, 600.0))), foot = listOf(2, 17),
    )
    private val held = GardenPicture(key = "h", wide = 10, tall = 8, palette = mapOf("h" to HELD), rows = List(8) { "hhhhhhhhhh" })

    /** A blanket of one colour under the egg, and a lamp of another where that lights up. */
    private val cosy = BuddySheet(
        "cosy", 60, mapOf("b" to HELD, "l" to FLAG), listOf(List(60) { if (it in 40..45) "b".repeat(60) else ".".repeat(60) }, List(60) { if (it in 40..45) "b".repeat(60) else if (it < 6) "l".repeat(60) else ".".repeat(60) }),
        mapOf(BuddyClips.NOW to listOf(listOf(0.0, 400.0)), "lit" to listOf(listOf(1.0, 1_000.0))), foot = listOf(20, 44),
    )
    private val comers = BuddySheet("guests", 10, mapOf("c" to HELD), listOf(List(10) { "cccccccccc" }), listOf("bee", "snail").associateWith { listOf(listOf(0.0, 200.0)) }, foot = listOf(5, 9))
    /** It as it was before it grew: of one colour, so that this can be read off the screen. */
    private val small = BuddySheet(
        "small", 32, mapOf("h" to HELD), listOf(List(32) { if (it in 10..30) ".".repeat(8) + "h".repeat(16) + ".".repeat(8) else ".".repeat(32) }),
        listOf(BuddyClips.NOW, BuddyClips.WALK, BuddyClips.PETTED).associateWith { listOf(listOf(0.0, 200.0)) }, foot = listOf(16, 30),
    )
    /** Each of one colour: its ball, it as it is lifted, a cake that burns, is out, and is cut, and a lantern that is lit. */
    private fun plain(key: String, size: Int, foot: List<Int>, clips: Map<String, String>) = BuddySheet(
        key, size, clips.values.withIndex().associate { (i, colour) -> "${'a' + i}" to colour }, clips.values.indices.map { i -> List(size) { "${'a' + i}".repeat(size) } },
        clips.keys.withIndex().associate { (i, clip) -> clip to listOf(listOf(i.toDouble(), 200.0)) }, foot = foot,
    )
    private val ballSheet = plain("ball", 9, listOf(4, 8), mapOf(BuddyClips.NOW to BALL, "rolls" to BALL))
    private val lifted = small.copy(key = "lifted", palette = mapOf("h" to BALL))
    /** So wide as the buddy is with something at each side, and twice as high: its top is all of one colour. */
    private val overSheet = BuddySheet(
        "over", 54, mapOf("u" to OVER, "v" to OVER_WALKS), listOf("u", "v").map { c -> List(54) { y -> if (y in 4..15) "......" + c.repeat(36) + "............" else if (y in 16..51) ".".repeat(22) + c + ".".repeat(31) else ".".repeat(54) } },
        mapOf(BuddyClips.NOW to listOf(listOf(0.0, 240.0)), BuddyClips.WALK to listOf(listOf(1.0, 130.0))), foot = listOf(22, 51),
    )
    private val cakes = plain("cake", 15, listOf(7, 14), mapOf(BuddyClips.NOW to BURNS, "blown" to OUT, "cut" to CUT))
    private val lantern = plain("lantern", 9, listOf(4, 0), mapOf("red" to BURNS, "gold" to BURNS))
    /** After the last of them there is nothing left there. */
    private val three = plain("rockets", 15, listOf(7, 14), mapOf(BuddyClips.NOW to READY, "lit" to FUSES))
        .let { it.copy(frames = it.frames + listOf(List(15) { ".".repeat(15) }), clips = it.clips + ("lit" to listOf(listOf(1.0, 5_400.0), listOf(2.0, 1_350.0)))) }
    private val sun = plain("sunset", 15, listOf(7, 7), mapOf(BuddyClips.NOW to SUN))
    /** A large one and a small one, two columns to the left and one row down with each step. */
    private val star = plain("falling", 13, listOf(2, 2), mapOf(BuddyClips.NOW to STAR)).copy(
        frames = listOf(List(13) { if (it < 5) "aaaaa........" else ".".repeat(13) }),
        clips = mapOf(BuddyClips.NOW to 12, "faint" to 6).mapValues { (_, n) -> List(n) { listOf(0.0, 50.0, n - 2.0 * it, it - n / 2.0) } },
    )
    private val bird = plain(
        "huginn", 24, listOf(12, 23), mapOf(BuddyClips.NOW to SITS, HuginnWay.LOW_HEAD to LISTENS, HuginnWay.SAYS to SAYS, HuginnWay.FLIES to FLIES, HuginnWay.HOLDS_STILL to FLIES, HuginnWay.LANDS to LANDS),
    ).let { it.copy(clips = it.clips + (HuginnWay.SAYS to it.clips.getValue(HuginnWay.SAYS).map { step -> listOf(step[0], 1_400.0) })) }
    private val farOff = plain("huginn-far", 9, listOf(4, 4), mapOf(BuddyClips.NOW to FAR))
    /** Its ring is so many rows over its foot. */
    private val lamp = plain("huginn-lamp", 9, listOf(4, 8), mapOf(BuddyClips.NOW to LAMP)).copy(knot = listOf(4, 0))
    private val paper = GardenPicture(wide = 23, tall = 23, palette = mapOf("p" to PAPER), rows = List(23) { "p".repeat(23) }, foot = listOf(11, 22))
    /** What there is on a trip: something sweet has another colour for each way it can turn out, and a chest for whether it is open. */
    private fun outside(id: String) = plain(
        id, 9, listOf(4, 8),
        when (id) {
            "mallow" -> mapOf(BuddyClips.NOW to "#ffffff", "white" to "#ffffff", "golden" to BURNS, "brown" to CUT, "burnt" to "#000000")
            "chest" -> mapOf(BuddyClips.NOW to CUT, "shut" to CUT, "open" to FLAG)
            "fire" -> mapOf(BuddyClips.NOW to BURNS)
            "rail" -> mapOf(BuddyClips.NOW to FLAG)
            else -> mapOf(BuddyClips.NOW to BUSH)
        },
    )
    private val bush = GardenPicture(key = "bush", wide = 30, tall = 20, palette = mapOf("h" to BUSH), rows = List(20) { "h".repeat(30) }, foot = listOf(15, 19), leaves = listOf(BUSH, BUSH))
    private val bundle = GardenPicture(key = "bundle", wide = 9, tall = 9, palette = mapOf("f" to FLAG), rows = List(9) { "f".repeat(9) }, foot = listOf(-6, 14))
    private val cloud = GardenPicture(key = "c", wide = 30, tall = 20, palette = mapOf("h" to HELD), rows = List(20) { "h".repeat(30) }, foot = listOf(15, 19))

    /** Its hut: a bed, something that burns, and on the shelf what it has found there so far. */
    private fun hut(part: Int) = picture(
        "hut $part $light", PART, stand = listOf(60, 154), post = 4,
        places = when (part) {
            0 -> listOf(GardenPlace(GardenPlace.BED, x = 20, y = 90, wide = 80, tall = 50, at = listOf(50, 120)))
            2 -> listOf(GardenPlace(GardenPlace.TOY, toy = "kite", x = 80, y = 60, wide = 30, tall = 60), GardenPlace(GardenPlace.FIND, n = 0, find = "shell", title = "a shell", x = 20, y = 80, wide = 12, tall = 10))
            else -> emptyList()
        },
    ).copy(fire = if (part == 1) listOf(60, 138) else emptyList())
    private val bed = plain("bed", 32, listOf(16, 20), mapOf(BuddyClips.NOW to HELD, BuddyClips.PETTED to BALL))

    private fun hangs(part: Int) = (part * 2..part * 2 + 1).filter { it < works }
    private fun keyOf(part: Int) = "library $part of ${hangs(part).size}$light${if (bindings == null) "" else " bound"}"
    private fun room(part: Int) = picture(
        keyOf(part), PART, stand = listOf(60, 154), post = 4,
        places = hangs(part).map { GardenPlace(GardenPlace.WORK, id = "w$it", title = "Work $it", maker = "Wauvimi", x = 10 + it % 2 * apart, y = hang, wide = 40, tall = 50).let { of -> if (bindings == null) of else of.copy(wide = 9, tall = 19, book = listOf(of.x, hang + 5, 8, 14), cover = "c${it % 2}", form = if (it % 2 == 0) "poem" else "story") } },
    ).let { of -> bindings?.let { c -> of.copy(covers = listOf("c0", "c1").associateWith { cover(c) }) } ?: of }
    private fun cover(colour: String) = GardenPicture(wide = 34, tall = 44, palette = mapOf("c" to colour), rows = List(44) { "c".repeat(34) })

    /** A ladder that leads [to] another room, and nothing else. */
    private fun ladder(to: String) = picture("ladder to $to", PART, stand = listOf(60, 154), places = listOf(GardenPlace(GardenPlace.LADDER, house = to, x = 40, y = 30, wide = 20, tall = 110)))
    private fun room(house: String, part: Int) = when {
        house == "music-hall" -> hall(part)
        house == "hut" -> hut(part)
        house == ATTIC && part == above -> ladder("library")
        house == "library" && part == above - 1 -> ladder(ATTIC)
        else -> room(part)
    }

    /** How long the second note of a tune is, in sixteenths. */
    var lasts = 4
    /** Two tunes in the first part of the hall and none after that, each of two notes with a rest between them. */
    protected fun hall(part: Int) = picture(
        "hall $part", PART, stand = listOf(60, 154),
        places = if (part > 0) emptyList() else (0..1).map {
            val x = 10 + it * 64
            GardenPlace(GardenPlace.WORK, id = "t$it", title = "Tune $it", maker = "Wauvimi", x = x, y = 60, wide = 40, tall = 20, notes = listOf(listOf(x + 4, 70, 8), listOf(x + 24, 66, 8)))
        },
    )

    private fun tune(n: Int) = """{"work":{"id":"t$n","at":1757000000000,"kind":"tune","title":"Tune $n","building":"music-hall","generation":1,"maker":"Wauvimi",
        "instrument":"flute","notes":[["C4",4],["rest",4],["E4",$lasts]]},"before":${if (n > 0) "\"t0\"" else "null"},"after":${if (n == 0) "\"t1\"" else "null"},"part":0}"""

    private fun parts(house: String) = when {
        house == "music-hall" -> (0..2).map { "hall $it" }
        house == "hut" -> (0..2).map { "hut $it $light" }
        house == ATTIC -> (0 until above).map(::keyOf) + "ladder to library"
        above > 0 -> listOf("ladder to $ATTIC") + (above..(works - 1) / 2).map(::keyOf)
        else -> (0..(works - 1) / 2).map(::keyOf)
    }
    private fun first(house: String) = if (house == "library" && above > 0) above - 1 else 0
    private fun newest(house: String) = when (house) { "music-hall" -> 94; "hut" -> if (trip?.does == GardenOuting.SLEEPS) 60 else 2 * PART + 26; ATTIC -> above * PART + 50; else -> ((works - 1) / 2 - first(house)) * PART + 30 + (works - 1) % 2 * 64 }

    private val family get() = listOf(
        """{"generation":1,"name":"Wauvimi","living":false,"bornAt":1750000000000,"retiredAt":1758000000000,"works":2}""",
        """{"generation":2,"name":"$second","living":false,"bornAt":1758000000000,"retiredAt":1766000000000,"works":8}""",
        """{"generation":3,"name":"Skaii","living":true,"bornAt":1766000000000,"works":0}""",
    )
    private val clothes get() = if (line.isEmpty()) "null" else """{"at":[${atLine.first},${atLine.second}],"pieces":[${line.mapIndexed { i, id -> """{"id":"$id","at":[${100 + 22 * i},100],"sheet":"$id","worn":false}""" }.joinToString()}]}"""
    private fun Light.garden() = """{"family":[${family.take(youngest).mapIndexed { i, it -> it.replace("\"works\":0", "\"works\":$made,\"diary\":$wrote").dropLast(1) + ""","letter":${json.encodeToString(letter[i + 1])},"heir":${json.encodeToString(heirs[i + 1])}}""" }.joinToString()}],
        "news":[${news.entries.joinToString { (id, carried) -> """{"id":"$id","building":"${if (id.startsWith("t")) "music-hall" else "library"}","carried":$carried,"trip":${id in trips}}""" }}],
        "days":${json.encodeToString(days)},"home":${json.encodeToString(home)},"thoughts":${json.encodeToString(thoughts)},"egg":${if (egg.isEmpty()) "null" else """{"laidAt":1,"hatchesAt":2,"told":${json.encodeToString(stories)}}"""},"handover":$handover,"party":${party?.let { """{"from":"fledgling","to":"$it","old":[${(youngest - 1 downTo 1).joinToString()}],"now":$partyNow}""" }},"guests":${json.encodeToString(guests)},
        "cake":${years?.let { """{"years":$it,"old":[${(youngest - 1 downTo 1).joinToString()}],"now":$waits}""" }},"lights":${night && !lit && lanterns.isNotEmpty()},"fireworks":${json.encodeToString(fireworks)},"today":${json.encodeToString(today)},
        "sheets":{"garden":"${landKey()}","flag":"flag","elders":{${(1 until youngest).joinToString { "\"$it\":\"idle$dark\"" }}},"cosy":${if (egg.isEmpty()) "null" else "\"cosy\""},"guests":"guests","parent":${if (handover == null) "null" else "\"idle\""},"before":${if (party == null) "null" else "\"small\""},
            "ball":${if (toys) "\"ball$dark\"" else "null"},"bush":${if (toys) "\"bush\"" else "null"},"lifted":${if (toys) "\"lifted\"" else "null"},"cake":${if (years != null) "\"cake\"" else "null"},"lantern":${if (lanterns.isNotEmpty() && !lit) "\"lantern\"" else "null"},"rockets":${if (rockets?.now == true) "\"rockets\"" else "null"},
            "old":{${if (party != null && partyNow || years != null || story != null || tale != null) (1 until youngest).joinToString { "\"$it\":\"idle\"" } else ""}},"bundle":${if (news.any { it.key in trips && !it.value } || trip?.now == true) "\"bundle\"" else "null"},
            "bed":${if (trip?.does == GardenOuting.SLEEPS) "\"bed\"" else "null"},"fire":${if (far) "\"hearth\"" else "null"}},
        "clothes":$clothes,${if (leaves.isEmpty()) "" else "\"left\":${json.encodeToString(leaves)},"}${over?.let { "\"over\":${json.encodeToString(it)}," }.orEmpty()}"outing":${json.encodeToString(trip)},${if (atHome == null && builds.isEmpty()) "" else "\"busy\":${json.encodeToString(atHome.takeIf { rockets?.now != true && telling == null })},\"builds\":${json.encodeToString(builds)},"}"finds":${json.encodeToString(finds)},"moving":${json.encodeToString(moving)},"story":${json.encodeToString(story?.copy(old = (youngest - 1 downTo 1).toList(), now = waits && trip == null))},${huginn?.let { "\"huginn\":${json.encodeToString(it)}," }.orEmpty()}${sunset?.let { "\"sunset\":${json.encodeToString(it)}," }.orEmpty()}${falling?.let { "\"falling\":${json.encodeToString(it)}," }.orEmpty()}
        ${rockets?.let { "\"rockets\":${json.encodeToString(it)}," }.orEmpty()}${tale?.let { "\"telling\":${json.encodeToString(it)}," }.orEmpty()}
        "rooms":{${(houses + (if (above > 0) listOf(ATTIC) else emptyList()) + if (far) listOf("hut") else emptyList()).joinToString { """"$it":{"wide":$PART,"from":${first(it)},"parts":[${parts(it).joinToString { key -> "\"$key\"" }}],"newest":${newest(it)},"end":${PART * parts(it).size}}""" }}}}"""

    private fun work(n: Int) = """{"work":{"id":"w$n","at":1757000000000,"kind":"text","title":"Work $n","building":"library","generation":1,"maker":"Wauvimi","body":"The words of $n."},
        "before":${if (n > 0) "\"w${n - 1}\"" else "null"},"after":${if (n < works - 1) "\"w${n + 1}\"" else "null"},"room":"${if (n / 2 < above) ATTIC else "library"}","part":${n / 2}}"""

    private val postcard = """{"work":{"id":"k1","at":1757000000000,"kind":"postcard","title":"The pond","building":"travel-museum","generation":3,"maker":"Skaii",
        "tale":"One pebble did not roll away.","picture":{"wide":30,"tall":18,"palette":{"h":"$HELD"},"rows":[${List(18) { "\"${"h".repeat(30)}\"" }.joinToString(",")}]}},"before":null,"after":null}"""

    private fun resource(name: String) = GardenRig::class.java.getResource("/buddy/$name.json")!!.readText()
    private val sheet: BuddySheet = json.decodeFromString(resource("idle"))
    protected val eggSheet: BuddySheet = json.decodeFromString(resource("egg"))
    /** An old one takes half as long again for a step. */
    private val oldSheet = sheet.copy(clips = sheet.clips.mapValues { (clip, steps) -> if (clip == BuddyClips.WALK) steps.map { listOf(it[0], it[1] * 1.5) + it.drop(2) } else steps })

    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport { r ->
            val (path, ask) = r.url.encodedPath to r.url.parameters
            reached += path to System.nanoTime()
            val light = lightNow()
            asked += path + (ask["part"]?.let { " $it" } ?: "")
            if (ask["of"] == "thought" || ask["of"] == "said") asked += "${ask["of"]} ${ask["id"]}"
            val (work, told) = path.removePrefix("/v1/garden/works/").split('/').let { it[0] to it.getOrNull(1) }
            when {
                down || ask["of"] in lacks || ask["id"] in lacks -> respond("""{"error":"it is starting"}""", HttpStatusCode.ServiceUnavailable)
                path == "/v1/garden" -> respond(light.garden())
                path.startsWith("/v1/garden/elders/") -> { handover = null; respond("""{"handover":null}""") }
                path.startsWith("/v1/garden/party/") -> { party = null; respond("""{"party":null}""") }
                path == "/v1/garden/outing/1/left" -> { hears?.await(); trip = fires; respond("{}") }
                path == "/v1/garden/outing/1/home" -> { trip = null; finds = listOf(GardenFind(n = 1, find = "shell", name = "a shell", to = "sea", day = "2025-12-23", generation = 3, by = "Skaii")); story = itsStory; respond("{}") }
                path == "/v1/garden/finds/1/placed" -> { finds = finds.map { it.copy(placed = true) }; respond("{}") }
                path == "/v1/garden/stories/1/heard" -> { story = null; respond("{}") }
                ask["of"] == "hanging" -> respond(json.encodeToString(plain("hangs " + ask["id"], 17, listOf(8, 0), mapOf(BuddyClips.NOW to HELD))))
                ask["of"] == "cover" -> respond(json.encodeToString(GardenPicture(key = "cover " + ask["generation"], wide = 100, tall = 142, palette = mapOf("c" to CUT), rows = List(142) { "c".repeat(100) })))
                path == "/v1/garden/book" -> { asked += "book " + ask["generation"]; binds?.await(); if (binds?.isCancelled == true) respond("{}", HttpStatusCode.ServiceUnavailable) else respond(bound) }
                path == "/v1/garden/huginn" -> {
                    hears?.await()
                    if (huginn?.day?.let { "\"day\":\"$it\"" in (r.body as TextContent).text } == true) { huginn = huginn!!.copy(now = false); atHome = tells }
                    respond("""{"huginn":${json.encodeToString(huginn)}}""")
                }
                path == "/v1/garden/rockets" -> { asked += "rockets ${(r.body as TextContent).text}"; hears?.await(); rockets = null; respond("""{"rockets":null}""") }
                path == "/v1/garden/telling" -> { asked += "telling ${(r.body as TextContent).text}"; hears?.await(); telling = null; respond("""{"telling":null}""") }
                ask["of"] == "rockets" -> respond(json.encodeToString(three))
                ask["of"] == "outside" && ask["id"]!!.startsWith("old-") -> respond(json.encodeToString(sheet.copy(key = ask["id"]!!)))
                ask["of"] == "huginn" -> respond(json.encodeToString(bird))
                ask["of"] == "huginn-far" -> respond(json.encodeToString(farOff))
                ask["of"] == "huginn-lamp" -> respond(json.encodeToString(lamp))
                ask["of"] == "said" -> respond(json.encodeToString(paper))
                ask["of"] == "sunset" -> respond(json.encodeToString(sun))
                ask["of"] == "falling" -> { asked += "falling"; respond(json.encodeToString(star)) }
                ask["of"] == "moving" -> respond(json.encodeToString(mover))
                ask["of"] == "outside" -> respond(json.encodeToString(outside(ask["id"]!!)))
                ask["of"] == "fire" -> respond(json.encodeToString(plain("hearth", 9, listOf(4, 8), mapOf(BuddyClips.NOW to BURNS))))
                ask["of"] == "bed" -> respond(json.encodeToString(bed))
                ask["of"] == "find" -> respond(json.encodeToString(held.copy(foot = listOf(5, 7))))
                path == "/v1/garden/cake/had" -> { years = null; respond("""{"cake":null}""") }
                path == "/v1/garden/lanterns/lit" -> { hears?.await(); lit = true; respond("""{"lights":false}""") }
                ask["of"] == "ball" -> respond(json.encodeToString(light.of(ballSheet)))
                ask["of"] == "lifted" -> respond(json.encodeToString(lifted))
                ask["of"] == "over" -> respond(json.encodeToString(overSheet.copy(key = over?.sheet ?: "over")))
                ask["of"] == "cake" -> respond(json.encodeToString(cakes))
                ask["of"] == "lantern" -> respond(json.encodeToString(lantern))
                ask["of"] == "bush" -> respond(json.encodeToString(bush.copy(more = bushes)))
                path.startsWith("/v1/garden/things/") -> {
                    val thing = path.split('/')[4]
                    home = home.map { if (it.thing == thing) it.copy(placed = true) else it }
                    respond("""{"thing":"$thing","placed":true}""")
                }
                r.method == HttpMethod.Post && told != null -> {
                    if (work in news) news = if (told == "seen") news - work else news + (work to true)
                    respond("""{"news":[]}""")
                }
                ask["of"] == "bubbles" -> { asked += "bubbles"; pictures?.let { respond(json.encodeToString(it)) } ?: respond("""{"error":"no such sheet"}""", HttpStatusCode.BadRequest) }
                ask["of"] == "flag" -> respond(json.encodeToString(flag))
                ask["of"] == "work" -> respond(json.encodeToString(held))
                ask["of"] == "thing" -> respond(json.encodeToString(held.copy(foot = listOf(5, 7))))
                path.startsWith("/v1/garden/works/w") -> respond(work(path.substringAfterLast('w').toInt()))
                path.startsWith("/v1/garden/works/t") && "tune" in lacks -> respond("""{"error":"it is starting"}""", HttpStatusCode.ServiceUnavailable)
                path.startsWith("/v1/garden/works/t") -> respond(tune(path.substringAfterLast('t').toInt()))
                path == "/v1/garden/works/k1" -> respond(postcard)
                ask["of"] == "garden" -> { asked += "garden ${ask["layers"]}"; respond(json.encodeToString(light.land().let { if (ask["layers"] == "1") inLayers(it) else it })) }
                ask["of"] == "elder" || ask["of"] == "parent" || ask["of"] == "old" -> respond(json.encodeToString(light.of(oldSheet)))
                ask["of"] == "before" -> respond(json.encodeToString(small))
                ask["of"] == "bundle" -> respond(json.encodeToString(bundle))
                ask["of"] == "cosy" -> respond(json.encodeToString(cosy))
                ask["of"] == "guests" -> respond(json.encodeToString(comers))
                ask["of"] == "tale" || ask["of"] == "thought" -> respond(json.encodeToString(cloud))
                ask["of"] == "room" && !doors -> respond("""{"error":"it is busy"}""", HttpStatusCode.ServiceUnavailable)
                ask["of"] == "room" -> respond(json.encodeToString(room(ask["house"]!!, ask["part"]!!.toInt())))
                else -> respond("""{"error":"no"}""", HttpStatusCode.NotFound)
            }
        },
    )

    protected val there = BuddyState(
        available = true, sheet = sheet,
        view = BuddyView(family = "f", hatched = true, buddy = Buddy(name = "Skaii", generation = 3, stage = "grown", mood = BuddyMood(pose = "idle", mood = "content", energy = 64)), ready = true),
    )
    protected val buddy = MutableStateFlow(there)
    /** What happens as somebody asks how late it is for that. */
    @Volatile protected var asksTime: () -> Unit = {}
    protected val keeper = GardenKeeper(client, buddy, now = { asksTime(); passed })
    /** Whatever moves here goes by this, and so does what they wait for. */
    private var clock: () -> Long = { 0 }
    protected fun visits(player: TunePlayer? = null, close: GardenClose = GardenClose.here(PX.toFloat())) = GardenVisit({ clock() }, player, close)
    protected var visit = visits()

    // ---------------------------------------------------- the screen's side

    protected var size by mutableStateOf(DpSize(WIDE.dp, TALL.dp))
    protected var letters by mutableStateOf(1f)
    /** Whether the garden is what somebody looks at just now. As in the apps nothing of it is read while it is not. */
    protected var open: Boolean
        get() = opens
        set(it) { opens = it; onScreen.value = it }
    private var opens by mutableStateOf(true)
    private val onScreen = MutableStateFlow(true)

    /** The app hears of this before the garden is on the screen again. */
    protected fun ComposeUiTest.learns(what: String, done: () -> Boolean) {
        onScreen.value = true
        keeper.look()
        until(what, done)
        onScreen.value = open
    }
    protected val playing = MutableStateFlow(true)
    /** Somebody is at the screen. */
    protected var attended by mutableStateOf(true)
    protected var talks by mutableStateOf(true)
    protected var pets = 0
    protected var hatches = 0
    protected val played = mutableListOf<GardenGame.Kind>()

    /** The same with how each of them went. */
    protected val went = mutableListOf<GardenPlayed>()
    /** What it was given to wear, one after the other. Null: nothing. */
    protected val dressed = mutableListOf<String?>()
    private fun dresses(piece: String?) {
        dressed += piece
        buddy.value = buddy.value.let { on -> on.copy(view = on.view!!.copy(buddy = on.view!!.buddy!!.copy(dressed = piece))) }
    }
    /** What was answered to what it would like to make. */
    protected val answers = mutableListOf<Boolean>()
    /** The real ones, for a question they ask first. */
    protected var verbs: (@Composable () -> BuddyVerbs)? = null

    /** What it said and somebody had the time to read, and whether this window is the one in use. */
    protected val read = mutableListOf<Long>()
    protected var inFront by mutableStateOf(true)
    private val window = object : WindowInfo { override val isWindowFocused get() = inFront }
    /** What this device does with a file that is made here. Null: nothing. */
    protected var files by mutableStateOf<SentFileHost?>(null)
    /** Something else in the same window. */
    protected var beside: @Composable () -> Unit = {}
    /** What the page lies on. A window here keeps what was in it before wherever nothing is painted. */
    protected var under: @Composable () -> Unit = {}

    /** What is to be heard there, if anybody listens. And the season it has. */
    protected var sounds: GardenSounds? = null
    protected var season = ""

    /** Their phone is being turned: whatever is there goes, and is made once more. */
    protected var turned = false
    protected fun ComposeUiTest.turns(to: DpSize) {
        turned = true
        open = false
        pass(100)
        turned = false
        size = to
        open = true
        until("the page again") { there("silo") }
    }

    /** Somebody writes in a field that lies over the garden, as in the search over all of the window. */
    protected var writes by mutableStateOf(false)
    protected fun ComposeUiTest.writes(): Boolean = onNodeWithTag("field").fetchSemanticsNode().config[SemanticsProperties.Focused]

    protected fun ComposeUiTest.show(moves: Boolean = true, way: LayoutDirection = LayoutDirection.Ltr, atDesk: Boolean = true) {
        onScreen.value = true
        scope.launch { keeper.followWhile(onScreen) }
        mainClock.autoAdvance = false
        until("the garden") { keeper.state.value.let { it.land != null && it.elders.size == youngest - 1 } }
        onScreen.value = open
        page(moves, way, atDesk)
        if (open) until("the picture") { there("silo") || there("room") }
    }

    protected fun ComposeUiTest.page(moves: Boolean = true, way: LayoutDirection = LayoutDirection.Ltr, atDesk: Boolean = true) {
        val here = mainClock
        clock = { here.currentTime }
        playing.value = moves
        setContent {
            LaunchedEffect(Unit) { keeper.state.collect { waitsFor("the answer after that") { !skips(keeper.state.value) } } }
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalLayoutDirection provides way, LocalDensity provides Density(1f, letters), LocalSentFiles provides files, LocalWindowInfo provides window) {
                    under()
                    if (open) Box(Modifier.size(size)) {
                        GardenPage(
                            buddy, keeper, visit, playing = playing, still = !moves,
                            verbs = verbs?.invoke() ?: BuddyVerbs({ hatches++ }, {}, {}, {}, { dresses(it) }, { answers += it }), here = emptyList(),
                            onPet = { pets++ }, onActed = { buddy.value = buddy.value.copy(act = null) }, onRead = { read += it }, onNotNow = {},
                            now = { here.currentTime }, chance = { chance ?: Random.nextFloat() }, nowMs = 1_766_500_000_000, minutesLeftToday = 60, talks = talks, atDesk = atDesk, onPlayed = { played += it.kind; went += it }, anew = { turned }, sounds = sounds, attended = attended,
                        )
                    }
                    beside()
                    if (writes) {
                        val own = remember { FocusRequester() }
                        BasicTextField("", {}, Modifier.size(80.dp, 20.dp).focusRequester(own).testTag("field"))
                        LaunchedEffect(Unit) { own.requestFocus() }
                    }
                }
            }
        }
    }

    /** Frame by frame: time that passes in one piece is one frame for whatever moves. */
    protected fun ComposeUiTest.pass(ms: Long) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) mainClock.advanceTimeByFrame()
    }

    /** Longer than a door, the card, or going along takes. */
    protected fun ComposeUiTest.settle() {
        pass(700)
        // Whoever goes into a house takes longer, and then sees nothing of what is outside any more. Where nobody opens they have gone back by then.
        if (there("way")) pass(DoorWay.NEAR_MS + DoorWay.ROOM_MS)
    }

    /**
     * Waits for something the client does on its own threads, or somebody in the garden in their own time, then lets it reach the screen.
     * It is given up after ten seconds and a minute in the garden: on a busy machine ten seconds are only a few steps there.
     */
    protected fun ComposeUiTest.until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        val dusk = mainClock.currentTime + 60_000
        while (!done()) {
            check(System.nanoTime() < end || mainClock.currentTime < dusk) { "waited 10 s for $what" }
            Thread.sleep(3)
            mainClock.advanceTimeByFrame()
        }
        settle()
    }

    /** The client asks again until all of that is here, before another frame of the page. */
    protected fun has(what: String, there: () -> Boolean) {
        keeper.look()
        waitsFor(what, there)
    }
    private fun waitsFor(what: String, there: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!there()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3) }
    }

    protected fun ComposeUiTest.node(what: String) = onNodeWithTag("$GARDEN_TAG.$what", useUnmergedTree = true)
    protected fun ComposeUiTest.there(what: String) = onAllNodesWithTag("$GARDEN_TAG.$what", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    protected fun ComposeUiTest.left(what: String): Float = node(what).fetchSemanticsNode().positionInRoot.x
    protected fun ComposeUiTest.middle(what: String): Offset = node(what).fetchSemanticsNode().let { it.positionInRoot + Offset(it.size.width / 2f, it.size.height / 2f) }
    protected fun ComposeUiTest.press(key: Key) { onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(key) }; settle() }
    protected fun ComposeUiTest.tap(what: String) { node(what).performClick(); settle() }

    /** Frame by frame until it is [done], and [look] at each of them. */
    protected fun ComposeUiTest.watch(most: Long, what: String, look: () -> Unit = {}, done: () -> Boolean) {
        val end = mainClock.currentTime + most
        while (!done()) { check(mainClock.currentTime < end) { "$what: not within $most ms" }; mainClock.advanceTimeByFrame(); look() }
    }
    /** The column of the garden in the middle of [what]. The silo begins at 140. */
    protected fun ComposeUiTest.column(what: String): Float = 140 + (middle(what).x - left("silo")) / pixel()
    /** So many of the glass's pixels one of the picture takes: on another glass that is another number than [PX]. */
    protected fun ComposeUiTest.pixel(): Float = node("silo").fetchSemanticsNode().size.width / 24f
    /** Where the pixel of the garden at that column and row is. The silo begins at 140 and 100. */
    protected fun ComposeUiTest.spot(column: Int, row: Int) = node("silo").fetchSemanticsNode().positionInRoot + Offset((column - 140) * PX + 1f, (row - 100) * PX + 1f)
    protected fun ComposeUiTest.feet(what: String): Float = node(what).fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
    /** What is further to the right comes into view: a finger has to go some way before that is taken for a pull, and is still before it lets go. */
    protected fun ComposeUiTest.pull(columns: Int) = onNodeWithTag(GARDEN_TAG).performTouchInput {
        down(Offset(if (columns > 0) 300f else 60f, 60f))
        repeat(10) { moveBy(Offset(-(columns * PX + (if (columns > 0) 18f else -18f)) / 10, 0f)) }
        advanceEventTime(120)
        up()
    }
    protected fun ComposeUiTest.inView(what: String) = middle(what).x in 0f..size.width.value
    /** What is said of [what] stands at that, and hides nothing of it. */
    protected fun ComposeUiTest.isSaidAt(what: String) = said(what).let { (said, it) -> assertTrue(!said.overlaps(it) && said.left < it.right && said.right > it.left, "$said, $what $it") }
    protected fun ComposeUiTest.isBeside(what: String) = said(what).let { (said, it) -> assertTrue(!said.overlaps(it), "$said, $what $it") }
    private fun ComposeUiTest.said(what: String) = node("card").fetchSemanticsNode().boundsInRoot to node(what).fetchSemanticsNode().boundsInRoot

    /** What can be done with the buddy is round it, and then each of [ids] is pressed there, one after the other. */
    protected fun ComposeUiTest.bubbles(vararg ids: String) {
        if (visit.card != GardenCard.Home) { runOnUiThread { visit.show(GardenCard.Home) }; settle() }
        for (id in ids) { bubble(id).performClick(); settle() }
    }
    protected fun ComposeUiTest.bubble(id: String) = onNodeWithTag("bubble.$id", useUnmergedTree = true)
    /** Those that are there, from the first to the last. */
    protected fun ComposeUiTest.round(): List<String> = onAllNodes(SemanticsMatcher("a bubble") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("bubble.") == true }, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("bubble.") }
    /** Whether all of it can be seen: nothing is cut off, by the edge of the page or of what it is in. */
    protected fun ComposeUiTest.whole(what: String) = node(what).fetchSemanticsNode().let { abs(it.boundsInRoot.width - it.size.width) < 1f && abs(it.boundsInRoot.height - it.size.height) < 1f && it.size.width > 0 }
    /** Whether a screen reader comes upon it: what has no size, or is out of view, it passes over. */
    protected fun ComposeUiTest.canBeHeard(what: String) = node(what).fetchSemanticsNode().boundsInRoot.let { it.width >= 16 && it.height >= 16 }
    /** So many lines these words take. */
    protected fun ComposeUiTest.lines(words: String): Int = mutableListOf<TextLayoutResult>().also { all -> onNodeWithText(words, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(all) } }.single().lineCount

    /** What is painted at [at]. */
    protected fun ComposeUiTest.colour(at: Offset): Color = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()]
    protected fun thing(what: Color) = what == Color(0xFFC06030)

    /** From the outside into the library, whose newest works are painted then. */
    protected fun ComposeUiTest.intoLibrary() {
        press(Key.MoveEnd)
        tap("library")
        until("its newest work") { there("work.w${works - 1}") }
    }
}
