package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.TimeWords
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.cut
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.shaded
import com.silencelen.huginn.ui.system.HouseMenu
import com.silencelen.huginn.ui.system.HouseMenuButton
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.under
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

const val BUDDY_PAGE_TAG = "buddy.page"

/** How far below the first grass it stands, and how much of the meadow is below that, in the meadow's own rows. */
private const val UNDER_THE_TURF = 23
private const val BELOW_IT = 12

/** While Huginn sits up on a roof there its picture may take so many times as much of the page. */
private const val HIGHER = 1.2f

/** An old buddy's egg stands this far right of it. */
private const val EGG_BESIDE = 24

/** What it stands in until the meadow is here: the same places, and nothing drawn. */
private val BARE = BuddyMeadow(wide = 260, tall = 96, turf = 61, stand = 110)

/**
 * The buddy in its meadow: all of a phone's page for it, in a sheet over whatever was on screen before.
 * A tap on it pets it, and treats, clothes and quiet are under the three buttons.
 *
 * @param tallest how much of the page its picture may take at most, but for the evenings on which Huginn is in it ([HIGHER])
 * @param playing false while nobody can see it ([BuddySprite])
 * @param still nothing is to move here, whoever sees it: then there is nothing in the air
 * @param here this phone's own rows of its menu
 * @param onNotNow the first egg's other answer
 * @param wrong why the last thing asked of it did not happen
 * @param onWork goes to something it has just made
 * @param onGarden goes to what waits for them in its garden
 */
@Composable
fun BuddyPage(
    state: BuddyState,
    nowMs: Long,
    minutesLeftToday: Int,
    playing: StateFlow<Boolean>,
    verbs: BuddyVerbs,
    onPet: () -> Unit,
    onActed: (Long) -> Unit,
    here: List<HouseMenuItem>,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
    tallest: Dp = Dp.Infinity,
    still: Boolean = false,
    wrong: String? = null,
    onWork: ((BuddyWork) -> Unit)? = null,
    onGarden: (() -> Unit)? = null,
) {
    val view = state.view ?: return
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag(BUDDY_PAGE_TAG)) {
        AsDrawn { Meadow(state, view, playing, still, tallest, onPet, verbs.hatch.takeIf { view.canHatch }, onActed) }
        BuddyInWords(state, nowMs, minutesLeftToday, verbs, here, onNotNow, wrong, Modifier.padding(horizontal = Scale.s20).padding(top = Scale.s12, bottom = Scale.s20), onWork, state.meadow?.weather, onGarden = onGarden)
    }
}

/**
 * The buddy in words, and all that can be done with it: what is under its picture on its page, and on the card of
 * its silo in the garden, where the picture is all around.
 *
 * @param onWork goes to something it has just made. Null: there is no way there from here.
 * @param weather what it is like where it is, when that is not the season's
 * @param talks what it said last is shown here
 * @param onGarden goes to what waits for them in its garden. Null: there is no way there, or they are there.
 * @param today what this day is called, where that is not told all around
 * @param close a button at the end of its first line, where this has to be closed by one
 */
@Composable
fun BuddyInWords(
    state: BuddyState,
    nowMs: Long,
    minutesLeftToday: Int,
    verbs: BuddyVerbs,
    here: List<HouseMenuItem>,
    onNotNow: () -> Unit,
    wrong: String?,
    modifier: Modifier = Modifier,
    onWork: ((BuddyWork) -> Unit)? = null,
    weather: String? = null,
    talks: Boolean = true,
    onGarden: (() -> Unit)? = null,
    today: String? = null,
    close: @Composable () -> Unit = {},
) {
    val view = state.view ?: return
    val opening = state.opening != null
    val buddy = view.buddy?.takeIf { !opening }
    val falls = if (buddy == null) null else GardenWords.town(weather, view.settings.place?.name)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Scale.s12)) {
        if (buddy == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (opening) BuddyWords.HATCHING else BuddyWords.EGG_WAITS, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                close()
            }
            if (wrong != null) Wrong(wrong)
            if (!opening) Row(horizontalArrangement = Arrangement.spacedBy(Scale.s8)) {
                Button(verbs.hatch, Modifier.heightIn(min = 48.dp).testTag("$BUDDY_PAGE_TAG.hatch")) { Text("Hatch it") }
                TextButton(onNotNow, Modifier.heightIn(min = 48.dp).testTag("$BUDDY_PAGE_TAG.notNow")) { Text("Not now") }
            }
        } else {
            val offers = buddyOffers(view, verbs, minutesLeftToday)
            fun rows(part: BuddyPart) = offers.filter { it.part == part }.map { HouseMenuItem(it.words, onClick = it.press) }
            val making = BuddyWords.treat(view.treat, nowMs)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Scale.s4)) {
                    Text(buddy.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                    if (wrong != null) Wrong(wrong) else Text(
                        // Where the weather is told, that says already what is wrong.
                        BuddyWords.treatWithReason(view.treat, nowMs) ?: making ?: BuddyWords.state(buddy, view.outing, why = GardenWords.weather(weather) == null, view.busy),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("$BUDDY_PAGE_TAG.state"),
                    )
                }
                HouseMenuButton("More for ${buddy.name}", rows(BuddyPart.ITSELF) + here)
                close()
            }
            // Said above, for as long as it is news.
            val made = view.treat?.takeIf { it.state == "done" && making != null }?.work?.takeIf { it.id.isNotEmpty() && it.building.isNotEmpty() }
            if (made != null && onWork != null) TextButton({ onWork(made) }, Modifier.testTag("$BUDDY_PAGE_TAG.made")) { Text("Look at it") }
            if (onGarden != null) BuddyWords.waits(view)?.let { waits -> TextButton(onGarden, Modifier.testTag("$BUDDY_PAGE_TAG.garden")) { Text(waits) } }
            if (today != null) Text(today, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("$BUDDY_PAGE_TAG.today"))
            GardenWords.weather(weather)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("$BUDDY_PAGE_TAG.weather")) }
                ?: falls?.let { TownWeather(it, view.town?.credit.orEmpty()) }
            // What it asks is the last thing it has said, more often than not.
            val idea = view.idea?.takeIf { talks }
            if (talks && view.lines.lastOrNull()?.text != idea?.text) LastWords(view, nowMs)
            if (idea != null) Said { BuddyAsks(idea, verbs.idea) }
            // While it makes something it takes no other treat, and asleep it plays nothing: the button waits with it, and does not go away.
            val pills = listOfNotNull(
                Offered("Play", rows(BuddyPart.PLAY)).takeIf { verbs.play != null },
                Offered("Give a treat", rows(BuddyPart.TREATS)).takeIf { view.ready },
                Offered("Clothes", rows(BuddyPart.CLOTHES)).takeIf { buddy.wardrobe.isNotEmpty() || buddy.dressed != null },
                if (view.hush == null) Offered("Quiet", rows(BuddyPart.QUIET)) else Offered("Let it talk", emptyList()) { verbs.hush(null) },
            )
            val (measure, style) = rememberTextMeasurer() to MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // All of them stand beside each other where each has room for its words on one line. Else it is two and two, or one under the other.
                val widest = with(LocalDensity.current) { pills.maxOf { measure.measure(it.words, style, maxLines = 1).size.width + 1 }.toDp() } + PILL_SIDE * 2
                val across = listOf(pills.size, 2, 1).first { it == 1 || (maxWidth - Scale.s8 * (it - 1)) / it >= widest }
                Column(verticalArrangement = Arrangement.spacedBy(Scale.s8)) {
                    for (some in pills.chunked(across)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Scale.s8)) { for (it in some) Pill(it) }
                }
            }
            if (view.canHatch) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(BuddyWords.EGG_WAITS, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                TextButton(verbs.hatch, Modifier.testTag("$BUDDY_PAGE_TAG.hatch")) { Text("Hatch it") }
            } else if (view.egg != null) Text(
                listOfNotNull(BuddyWords.EGG_RESTS, BuddyWords.hatches(view, nowMs, localTimeFormat(nowMs))).joinToString(". "),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("$BUDDY_PAGE_TAG.rests"),
            )
        }
        // Whose data the sky of its town is. While something falls out of that it stands there, and else at the end: no button makes room for it.
        if (falls == null) BuddyCredits(view.town?.credit.orEmpty())
    }
}

/** In the place of how it is, right under its name: on a phone on its side the end of the page is under the edge. */
@Composable
private fun Wrong(words: String) = Text(
    words, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("$BUDDY_PAGE_TAG.wrong"),
)

/** The last thing it said, and how long ago once that is no longer news. */
@Composable
private fun LastWords(view: BuddyView, nowMs: Long) {
    val line = view.lines.lastOrNull()?.takeIf { it.text.isNotBlank() } ?: return
    Said {
        Text(line.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("$BUDDY_PAGE_TAG.said"))
        if (BuddyWords.said(view, nowMs) == null) {
            Text(TimeWords.agoMs(line.at, nowMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Said(words: @Composable () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(Scale.radiusSheet), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = Scale.s12, vertical = Scale.s8), verticalArrangement = Arrangement.spacedBy(Scale.s4)) { words() }
}

const val BUDDY_ASKS_TAG = "buddy.asks"

/**
 * What it would like to make, in its own words, and the two answers to that.
 *
 * @param byItself this has come up without anybody having asked for it, and has only so much room: a screen reader says
 *   so, and words that are longer than that go up under the answers, which stay in view
 * @param close a button at the end of its first line, where this can be put away
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BuddyAsks(idea: BuddyIdea, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier, byItself: Boolean = false, close: @Composable () -> Unit = {}) {
    val meant = meant(idea.seq)
    val down = rememberScrollState()
    if (byItself) ReadByKey(down)
    Column(modifier.testTag(BUDDY_ASKS_TAG), verticalArrangement = Arrangement.spacedBy(Scale.s8)) {
        Row(if (byItself) Modifier.weight(1f, fill = false) else Modifier, verticalAlignment = if (byItself) Alignment.Top else Alignment.CenterVertically) {
            Text(
                idea.text, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f).then(if (byItself) Modifier.verticalScroll(down).semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
                    .padding(vertical = if (byItself) Scale.s12 else Scale.s4).testTag("$BUDDY_ASKS_TAG.words"),
            )
            close()
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Scale.s8)) {
            Button({ if (meant()) onAnswer(true) }, Modifier.heightIn(min = 48.dp).testTag("$BUDDY_ASKS_TAG.go")) { Text("Go on", maxLines = 1) }
            TextButton({ if (meant()) onAnswer(false) }, Modifier.heightIn(min = 48.dp).testTag("$BUDDY_ASKS_TAG.notNow")) { Text("Not now", maxLines = 1) }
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

/** What one of the buttons says: it opens these [rows], or does that at once. */
private class Offered(val words: String, val rows: List<HouseMenuItem>, val onPress: (() -> Unit)? = null)

/** Beside the words of each. */
private val PILL_SIDE = Scale.s8

/** One of the buttons, all of them as wide as each other. */
@Composable
private fun RowScope.Pill(of: Offered) {
    val (words, rows, onPress) = Triple(of.words, of.rows, of.onPress)
    var open by remember { mutableStateOf(false) }
    Box(Modifier.weight(1f)) {
        FilledTonalButton(
            onClick = onPress ?: { open = true },
            enabled = onPress != null || rows.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            contentPadding = PaddingValues(horizontal = PILL_SIDE, vertical = Scale.s4),
        ) { Text(words, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
        HouseMenu(expanded = open, onDismiss = { open = false }, items = rows)
    }
}

/** As much of the meadow as is wide enough, with the buddy or its egg in it, and the sheet's handle over the sky. */
@Composable
private fun Meadow(
    state: BuddyState,
    view: BuddyView,
    playing: StateFlow<Boolean>,
    still: Boolean,
    tallest: Dp,
    onPet: () -> Unit,
    onHatch: (() -> Unit)?,
    onActed: (Long) -> Unit,
) {
    val meadow = state.meadow ?: BARE
    val density = LocalDensity.current
    val picture = remember(meadow) { bitmapOf(meadow.pixels(), meadow.wide, meadow.tall) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val pixel = with(density) { buddyPixel(BUDDY_SIZE.toPx(), ART) }
        val under = meadow.under ?: UNDER_THE_TURF
        val all = meadow.turf + under + BELOW_IT
        val some = if (tallest == Dp.Infinity) all else with(density) { tallest.toPx() / pixel }.toInt()
        val most = with(density) { tallest.toPx() * HIGHER / pixel }.toInt().coerceAtMost(all)
        // Huginn is higher up than all else there. Where there is not room for all of it even so, the grass at the buddy's feet is left out first.
        // On a phone on its side there is none for both, and it is as on any other evening.
        val higher = view.busy?.does == GardenBusy.TALKS && some < all && most > all * 2 / 3
        val rows = if (higher) most else some
        val below = if (higher) (BELOW_IT - (all - most)).coerceAtLeast(1) else BELOW_IT
        val across = (constraints.maxWidth + pixel - 1) / pixel
        val cut = remember(meadow, across, rows, below) { meadow.cut(across, rows, under, below) }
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
        state.atHome?.let { sheet ->
            BuddyStanding(
                state, sheet, if (buddy != null) BuddyClips.NOW else BuddyClips.WAITING, playing, onActed,
                feet = { IntOffset(cut.x * pixel, cut.y * pixel) },
                hand = Modifier.semantics { contentDescription = if (opening) BuddyWords.HATCHING else BuddyWords.picture(view) }
                    .then(if (opening) Modifier else if (buddy != null) Modifier.pressable("Pet ${buddy.name}", ring, onPet) else onHatch?.let { Modifier.pressable("Hatch it", ring, it) } ?: Modifier)
                    .testTag("$BUDDY_PAGE_TAG.it"),
                // It looks at what it does, on a trip or at home.
                mirrored = !opening && view.looksRight, air = ring,
            )
        }
        val egg = state.egg?.takeIf { buddy != null }
        if (egg != null) BuddyStanding(
            BuddyState(view = BuddyView(), egg = egg), egg, BuddyClips.WAITING, playing, onActed = {},
            feet = { IntOffset((cut.x + EGG_BESIDE) * pixel, cut.y * pixel) },
            hand = Modifier.semantics { contentDescription = BuddyWords.egg(view) }.then(onHatch?.let { Modifier.pressable("Hatch it", ring, it) } ?: Modifier).testTag("$BUDDY_PAGE_TAG.egg"),
        )
        if (!still) Air(
            meadow.air, pixel, meadow.turf - HILLS, listOf(meadow.stand - ART / 2 until meadow.stand + ART / 2), playing, Modifier.matchParentSize(),
            corner = { IntOffset(-cut.left * pixel, -cut.top * pixel) },
        )
        Box(
            Modifier.align(Alignment.TopCenter).padding(top = Scale.s12).size(width = 32.dp, height = Scale.s4)
                .background(if (meadow.night) Color.White.copy(alpha = 0.5f) else Color.Black.copy(alpha = 0.4f), CircleShape),
        )
    }
}

/** How many pixels of its own a buddy's picture has across: the meadow's are as large. */
private const val ART = 32
