package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyMoodWords
import com.silencelen.huginn.ui.BuddyNotNow
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.cut
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.shaded
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.under
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

const val BUDDY_PAGE_TAG = "buddy.page"

/** How far below the first grass it stands, and how much of the meadow is below that, in the meadow's own rows. */
private const val UNDER_THE_TURF = 23
private const val BELOW_IT = 12

/** While Huginn sits up on a roof there its picture may take so many times as much of the page. */
private const val HIGHER = 1.2f

/** So many rows of the meadow are a good picture of it, but for those evenings: with more room than for those it is seen from nearer, up to so many times. */
private const val GOOD_ROWS = 104
private const val NEARER = 4f / 3

/** An old buddy's egg stands this far right of it. */
private const val EGG_BESIDE = 24

/** What it stands in until the meadow is here: the same places, and nothing drawn. */
private val BARE = BuddyMeadow(wide = 260, tall = 96, turf = 61, stand = 110)

/**
 * The buddy in its meadow: all of a phone's page for it, in a sheet over whatever was on screen before. Most of that is the
 * picture. A tap on the buddy pets it, and what can be done with it comes up round it as soap bubbles, in the picture, or under
 * that where it is too low. What it says is over its head, and how it is stands under the picture.
 *
 * @param tallest how much of the page its picture may take at most, but for the evenings on which Huginn is in it ([HIGHER])
 * @param playing false while nobody can see it ([BuddySprite])
 * @param still nothing is to move here, whoever sees it: then there is nothing in the air
 * @param here what is this phone's own among all that can be done with it
 * @param onNotNow the first egg's other answer
 * @param wrong why the last thing asked of it did not happen
 * @param onWork goes to something it has just made
 * @param onGarden goes to its garden, and to what waits for them there. Null: there is none here to go to.
 * @param things what is its own and can be looked at from here
 * @param pictures what is in the bubbles. Null: this server has none, or they are not here yet.
 * @param rise whether they are up, for whoever has a step back for them
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BuddyPage(
    state: BuddyState,
    nowMs: Long,
    minutesLeftToday: Int,
    playing: StateFlow<Boolean>,
    verbs: BuddyVerbs,
    onPet: () -> Unit,
    onActed: (Long) -> Unit,
    here: List<BuddyOwn>,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
    tallest: Dp = Dp.Infinity,
    still: Boolean = false,
    wrong: String? = null,
    onWork: ((BuddyWork) -> Unit)? = null,
    onGarden: (() -> Unit)? = null,
    things: List<Bubble> = emptyList(),
    pictures: BubblePictures? = null,
    rise: BuddyRise = remember { BuddyRise(round = true) },
    onRead: (Long) -> Unit = {},
) {
    val view = state.view ?: return
    val buddy = view.buddy?.takeIf { state.opening == null }
    // Not as this page comes up: on a phone that has been turned what was asked before is asked still.
    val whose = Triple(buddy == null, view.family, view.buddy?.generation)
    val before = remember(rise) { arrayOf(whose) }
    LaunchedEffect(whose) { if (before[0] != whose) { before[0] = whose; rise.leaves() } }
    DisposableEffect(rise) { onDispose { rise.close() } }
    val input = LocalInputModeManager.current
    val news = made(view, nowMs)?.takeIf { onWork != null }?.let { work -> Bubble("news", "Look at it", pictureOf(work.kind), "Look at what it has made") { rise.close(); onWork?.invoke(work) } }
    val garden = onGarden?.let { go -> Bubble("garden", "Its garden", "home", "Go to its garden") { rise.close(); go() } }
    val parts = buddyBubbles(
        view, verbs, minutesLeftToday, go = { rise.part = it }, done = rise::close, news = news, things = things, here = here,
        noPlay = if (onGarden == null) BuddyNotNow.NO_GARDEN else if (verbs.play == null) BuddyNotNow.STILL else null, garden = garden,
    )
    // The first egg has two of them for as long as it is there: that is all there is to do with it.
    val egg = listOf(Bubble("hatch", "Hatch it", "egg", "Hatch the egg", press = verbs.hatch), Bubble("notNow", "Not now", "away", press = onNotNow)).takeIf { view.buddy == null && state.opening == null }
    val part: Any? = if (egg != null) EGG else rise.part
    val all = egg ?: parts[rise.part].orEmpty().takeIf { rise.up && buddy != null }
    // Whether they have room round it in its picture, as large as somebody's letters are. As long as they are there they stay where they are.
    var room by remember { mutableStateOf<Pair<BubbleBox, BubbleBox>?>(null) }
    val density = LocalDensity.current
    val inIt = remember(all != null, part, room, density) { room.let { it == null || all == null || density.ringOf(density.fontScale.coerceIn(1f, LETTERS_MOST)).fits(all.size, it.first, it.second) } }
    // What it has said just now is over its head, and is not said once more under it.
    val says = state.said(nowMs)?.takeIf { buddy != null && it.text != view.idea?.text }
    ReadInTime(says.takeIf { !rise.up && verbs.question == null }, attended = true, onRead)
    // On a low screen they may have been under it just now: it comes back for those that are round it.
    val scroll = rememberScrollState()
    LaunchedEffect(all != null && inIt, part) { if (all != null && inIt) scroll.animateScrollTo(0) }
    Box(modifier.fillMaxWidth().verticalScroll(scroll).testTag(BUDDY_PAGE_TAG).risesOver(rise)) {
        var high by remember { mutableIntStateOf(0) }
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.onSizeChanged { high = it.height }) {
                AsDrawn {
                    Meadow(
                        state, view, playing, still, tallest, onPet, { rise.open(byKey = input.inputMode == InputMode.Keyboard) }, verbs.hatch.takeIf { view.canHatch }, onActed,
                        Modifier.risesFrom(rise), onRoom = { body, window -> room = body to window },
                    )
                    // Something new to go to stands beside it, for as long as there is nothing else round it.
                    val new = listOfNotNull(news, garden?.takeIf { BuddyWords.waits(view) != null }).firstOrNull()
                    // On its other side is the sign that it is to be quiet: that leads to what ends it.
                    val quiet = BuddyWords.quiet(view, nowMs, localTimeFormat(nowMs))?.let { says -> Bubble("quiet", "Quiet", "hush", says) { rise.open(byKey = input.inputMode == InputMode.Keyboard); rise.part = BubblePart.MORE } }
                    if (buddy != null && all == null && verbs.question == null) CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty()) {
                        if (new != null) SoapBubble(new, Modifier.align(Alignment.BottomEnd).padding(end = Scale.s8, bottom = Scale.s12), still = still, tag = "$BUDDY_PAGE_TAG.new")
                        if (quiet != null) SoapBubble(quiet, Modifier.align(Alignment.BottomStart).padding(start = Scale.s8, bottom = Scale.s12), nth = 1, still = still, tag = "$BUDDY_PAGE_TAG.quiet")
                    }
                }
            }
            if (all != null && !inIt && verbs.question == null) CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty()) {
                // On a low screen the page goes up for them, as far as it takes to see all of them. Before they are laid out nobody knows how far that is.
                val seen = remember { BringIntoViewRequester() }
                var tall by remember { mutableIntStateOf(0) }
                LaunchedEffect(part, tall) { if (tall > 0) { withFrameNanos { }; seen.bringIntoView() } }
                BubblesInRows(all, part, still, Modifier.fillMaxWidth().padding(top = Scale.s8).bringIntoViewRequester(seen).onSizeChanged { tall = it.height }, rise.near, keys = remember(rise) { { rise.keys = it } }, onAway = if (egg != null) null else rise::close, over = parts.over(rise.part), onWhy = { rise.whyNot = it })
            }
            BuddyInWords(
                state, nowMs, wrong, Modifier.padding(horizontal = Scale.s20).padding(top = Scale.s12, bottom = Scale.s20), state.meadow?.weather, whyNot = rise.whyNot, last = BuddyWords.last(view, nowMs).takeIf { (says == null || view.idea != null) && view.lines.lastOrNull()?.text != view.idea?.text },
                waits = onGarden != null, hint = "Tap it to see what you can do.".takeIf { all == null || inIt }, hinted = all != null,
            )
        }
        // The same place as the picture: they go round it there, and what it says is over its head.
        val there = Modifier.fillMaxWidth().height(with(density) { high.toDp() })
        if (egg != null) { if (inIt) CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty()) { AsDrawn { RoundBubbles(egg, EGG, rise::body, still, there, rise.near) } } }
        else if (buddy != null) {
            BuddyRisen(rise, parts, verbs.question, pictures, still, there, ring = inIt)
            val idea = view.idea
            if (!rise.up && verbs.question == null && (idea != null || says != null)) AsDrawn {
                key(idea?.seq, says?.seq.takeIf { idea == null }) {
                    Speech(rise::body, still, there, Modifier.testTag("$BUDDY_PAGE_TAG.said")) { if (idea != null) BuddyAsks(idea, verbs.idea) else says?.let { SaidNow(it.text) } }
                }
            }
        }
    }
}

private const val EGG = "egg"

/** What it has said just now, which whoever has the page read out hears. */
@Composable
private fun ColumnScope.SaidNow(words: String) = Text(
    words, style = MaterialTheme.typography.bodyMedium,
    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = Scale.s16, vertical = 10.dp).evenly().semantics { liveRegion = LiveRegionMode.Polite },
)

/**
 * The buddy in words: what is under its picture on its page. Its name, how it is and why, and what else there is to know now.
 *
 * @param weather what it is like where it is, when that is not the season's
 * @param whyNot why nothing has come of the last press on one of its bubbles: that is there instead of why it feels so
 * @param last what it said last, once that is no longer news
 * @param waits there is a way to its garden from here, and so to what waits for them there
 * @param hint what to do next, for whoever has not done it yet
 * @param hinted they have: only its room is kept, so that nothing here moves
 */
@Composable
fun BuddyInWords(
    state: BuddyState,
    nowMs: Long,
    wrong: String?,
    modifier: Modifier = Modifier,
    weather: String? = null,
    whyNot: String? = null,
    last: String? = null,
    waits: Boolean = false,
    hint: String? = null,
    hinted: Boolean = false,
) {
    val view = state.view ?: return
    val opening = state.opening != null
    val buddy = view.buddy?.takeIf { !opening }
    val falls = if (buddy == null) null else GardenWords.town(weather, view.settings.place?.name)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Scale.s8), horizontalAlignment = Alignment.CenterHorizontally) {
        @Composable
        fun line(words: String, tag: String, faint: Boolean = false, says: Modifier = Modifier) = Text(
            words, style = MaterialTheme.typography.bodyMedium, color = if (faint) MaterialTheme.colorScheme.onSurfaceVariant else LocalContentColor.current, textAlign = TextAlign.Center, modifier = says.testTag("$BUDDY_PAGE_TAG.$tag"),
        )
        Text(
            buddy?.name ?: if (opening) BuddyWords.HATCHING else BuddyWords.EGG_WAITS, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() }.testTag("$BUDDY_PAGE_TAG.name"),
        )
        if (wrong != null) Wrong(wrong)
        if (buddy == null) return@Column BuddyCredits(view.town?.credit.orEmpty())
        val making = BuddyWords.treat(view.treat, nowMs)
        if (wrong == null) Text(
            // Where the weather is told, that says already what is wrong.
            BuddyWords.treatWithReason(view.treat, nowMs) ?: making ?: BuddyWords.state(buddy, view.outing, why = GardenWords.weather(weather) == null, view.busy),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.testTag("$BUDDY_PAGE_TAG.state"),
        )
        // What is wrong on the server is said already.
        if (whyNot != null) line(whyNot, "told", says = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        else BuddyMoodWords.of(buddy, view.outing, view.busy).why?.takeIf { wrong == null && making == null && BuddyWords.trouble(buddy.mood ?: BuddyMood()) == null }?.let { line(it, "why") }
        if (waits) BuddyWords.waits(view)?.let { line(it, "waits") }
        GardenWords.weather(weather)?.let { line(it, "weather") } ?: falls?.let { TownWeather(it, view.town?.credit.orEmpty()) }
        if (view.egg != null && !view.canHatch) line(listOfNotNull(BuddyWords.EGG_RESTS, BuddyWords.hatches(view, nowMs, localTimeFormat(nowMs))).joinToString(". "), "rests")
        if (last != null) line(last, "last", faint = true)
        if (hint != null) line(hint, "hint", faint = true, says = if (hinted) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier)
        // Whose data the sky of its town is. While something falls out of that it stands there, and else at the end.
        if (falls == null) BuddyCredits(view.town?.credit.orEmpty())
    }
}

/** In the place of how it is, right under its name: on a phone on its side the end of the page is under the edge. */
@Composable
private fun Wrong(words: String) = Text(
    words, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$BUDDY_PAGE_TAG.wrong"),
)

const val BUDDY_ASKS_TAG = "buddy.asks"

/** What it would like to make, in its own words, and the two answers to that. */
@Composable
private fun ColumnScope.BuddyAsks(idea: BuddyIdea, onAnswer: (Boolean) -> Unit) = OnPaper {
    val meant = meant(idea.seq)
    Column(Modifier.testTag(BUDDY_ASKS_TAG).padding(start = Scale.s20, end = Scale.s20, top = Scale.s16, bottom = Scale.s8)) {
        Text(
            idea.text, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).evenly().semantics { liveRegion = LiveRegionMode.Polite }.testTag("$BUDDY_ASKS_TAG.words"),
        )
        Answers(Modifier.padding(top = Scale.s4)) {
            SaidButton("Go on", "$BUDDY_ASKS_TAG.go", first = true) { if (meant()) onAnswer(true) }
            SaidButton("Not now", "$BUDDY_ASKS_TAG.notNow", first = false) { if (meant()) onAnswer(false) }
        }
    }
}

/**
 * Whether a press is meant for [what], which comes up by itself: not in its first moment. Somebody was about to press
 * what was there before, and "Go on" takes something of their plan.
 */
@Composable
internal fun meant(what: Any?): () -> Boolean {
    val there = remember(what) { booleanArrayOf(false) }
    LaunchedEffect(what) { delay(MEANT_MS); there[0] = true }
    return { there[0] }
}

private const val MEANT_MS = 600L

/** It takes nothing of that for itself. */
private val ALONG = object : NestedScrollConnection {}

/**
 * As much of the meadow as is wide enough, with the buddy or its egg in it, and the sheet's handle over the sky.
 *
 * @param itself is given to the buddy, or to the first egg
 * @param onRoom is told where it is, and what there is round it, in pixels of all this
 */
@Composable
private fun Meadow(
    state: BuddyState,
    view: BuddyView,
    playing: StateFlow<Boolean>,
    still: Boolean,
    tallest: Dp,
    onPet: () -> Unit,
    onPressed: () -> Unit,
    onHatch: (() -> Unit)?,
    onActed: (Long) -> Unit,
    itself: Modifier,
    onRoom: (body: BubbleBox, all: BubbleBox) -> Unit,
) {
    val meadow = state.meadow ?: BARE
    val density = LocalDensity.current
    val picture = remember(meadow) { bitmapOf(meadow.pixels(), meadow.wide, meadow.tall) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val under = meadow.under ?: UNDER_THE_TURF
        val all = meadow.turf + under + BELOW_IT
        val talks = view.busy?.does == GardenBusy.TALKS
        val far = with(density) { buddyPixel(BUDDY_SIZE.toPx(), ART) }
        val pixel = if (tallest == Dp.Infinity) far else with(density) { (tallest.toPx() / if (talks) all else minOf(all, GOOD_ROWS)).toInt().coerceIn(far, maxOf(far, buddyPixel((BUDDY_SIZE * NEARER).toPx(), ART))) }
        val some = if (tallest == Dp.Infinity) all else with(density) { tallest.toPx() / pixel }.toInt()
        val most = with(density) { tallest.toPx() * HIGHER / pixel }.toInt().coerceAtMost(all)
        // Huginn is higher up than all else there. Where there is not room for all of it even so, the grass at the buddy's feet is left out first.
        // On a phone on its side there is none for both, and it is as on any other evening.
        val higher = talks && some < all && most > all * 2 / 3
        val rows = if (higher) most else some
        val below = if (higher) (BELOW_IT - (all - most)).coerceAtLeast(1) else BELOW_IT
        val across = (constraints.maxWidth + pixel - 1) / pixel
        // On the side it is nearer to there is room for one of its bubbles.
        val beside = with(density) { (ONE_BESIDE.toPx() / pixel).roundToInt() }
        val cut = remember(meadow, across, rows, below, beside) { meadow.cut(across, rows, under, below, beside = beside) }
        Canvas(Modifier.fillMaxWidth().height(with(density) { (cut.tall * pixel).toDp() }).clipToBounds()) {
            drawImage(
                picture,
                srcOffset = IntOffset(cut.left, cut.top), srcSize = IntSize(cut.wide, cut.tall),
                dstSize = IntSize(cut.wide * pixel, cut.tall * pixel),
                filterQuality = FilterQuality.None,
            )
            for ((row, from, columns) in meadow.shaded(cut)) {
                drawRect(Color(argbOf(meadow.shade)), Offset(from * pixel.toFloat(), row * pixel.toFloat()), Size(columns * pixel.toFloat(), pixel.toFloat()))
            }
        }
        val opening = state.opening != null
        val buddy = view.buddy?.takeIf { !opening }
        // What is written on its grass is seen on it.
        val ring = Color(argbOf(meadow.ink))
        val size = with(density) { (pixel * ART).toDp() }
        // A finger that is quickly over it moves what it would beside it: the page, or the sheet that is in.
        val along = remember { NestedScrollDispatcher() }
        val scope = rememberCoroutineScope()
        val passes = remember(along, scope) { along.passing(scope) }
        val strokes = if (state.travels) Modifier
        else Modifier.nestedScroll(ALONG, along).strokable(passes, passes, rests = true, over = { state.act == null }, onLaid = onPressed, onStroke = onPet)
        state.atHome?.let { sheet ->
            val body = remember(sheet, cut, pixel) {
                val its = sheet.extent(BuddyClips.NOW, BuddyClips.WALK) ?: sheet.extent(BuddyClips.WAITING)
                val (left, top) = cut.x * pixel - pixel * sheet.size / 2 to cut.y * pixel - pixel * sheet.ground()
                its?.let { BubbleBox(left + it.left * pixel, top + it.top * pixel, left + it.right * pixel, cut.y * pixel) } ?: BubbleBox(cut.x * pixel, cut.y * pixel, cut.x * pixel, cut.y * pixel)
            }
            val edge = with(density) { Scale.s4.roundToPx() }
            val window = BubbleBox(edge, edge, constraints.maxWidth - edge, cut.tall * pixel - edge)
            LaunchedEffect(body, window) { onRoom(body, window) }
            BuddyStanding(
                state, sheet, if (buddy != null) BuddyClips.NOW else BuddyClips.WAITING, playing, onActed,
                feet = { IntOffset(cut.x * pixel, cut.y * pixel) }, size = size,
                hand = itself.semantics { contentDescription = if (opening) BuddyWords.HATCHING else BuddyWords.picture(view) }
                    .then(if (opening) Modifier else if (buddy != null) Modifier.pressable("Pet ${buddy.name}", ring) { onPet(); onPressed() }.then(strokes) else onHatch?.let { Modifier.pressable("Hatch it", ring, it) } ?: Modifier)
                    .testTag("$BUDDY_PAGE_TAG.it"),
                // It looks at what it does, on a trip or at home.
                mirrored = !opening && view.looksRight, air = ring,
            )
        }
        val egg = state.egg?.takeIf { buddy != null }
        if (egg != null) {
            BuddyStanding(
                BuddyState(view = BuddyView(), egg = egg), egg, BuddyClips.WAITING, playing, onActed = {},
                feet = { IntOffset((cut.x + EGG_BESIDE) * pixel, cut.y * pixel) }, size = size,
                hand = Modifier.semantics { contentDescription = BuddyWords.egg(view) }.then(onHatch?.let { Modifier.pressable("Hatch it", ring, it) } ?: Modifier).testTag("$BUDDY_PAGE_TAG.egg"),
            )
            // That it can be is written under it, and a press on that is one on the egg. For whoever has the page read out there is only the egg.
            if (onHatch != null) Box(Modifier.offset { IntOffset((cut.x + EGG_BESIDE) * pixel, cut.y * pixel) }) {
                val hatch by rememberUpdatedState(onHatch)
                Written(
                    "Hatch it",
                    Modifier.layout { words, room -> words.measure(room.copy(minWidth = 0, minHeight = 0)).let { layout(0, 0) { it.place(-it.width / 2, 0) } } }
                        .clearAndSetSemantics { }.pointerInput(Unit) { detectTapGestures { hatch() } }.padding(start = Scale.s8, top = with(density) { pixel.toDp() }, end = Scale.s8, bottom = Scale.s8),
                )
            }
        }
        if (!still) Air(
            meadow.air, { pixel.toFloat() }, meadow.turf - HILLS, listOf(meadow.stand - ART / 2 until meadow.stand + ART / 2), playing, Modifier.matchParentSize(),
            corner = { IntOffset(-cut.left * pixel, -cut.top * pixel) },
        )
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = Scale.s12).size(width = 32.dp, height = Scale.s4)
                .background(if (meadow.night) Color.White.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.4f), CircleShape),
        )
    }
}

/** From the middle of the buddy to the far side of a bubble beside it. */
private val ONE_BESIDE = 160.dp

/** How many pixels of its own a buddy's picture has across: the meadow's are as large. */
private const val ART = 32
