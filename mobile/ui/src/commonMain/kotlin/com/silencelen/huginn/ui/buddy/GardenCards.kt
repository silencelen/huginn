package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBuilt
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenFind
import com.silencelen.huginn.data.GardenHuginn
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenKin
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenStory
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.data.saidAs
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.LocalSentFiles
import com.silencelen.huginn.ui.SentFiles
import com.silencelen.huginn.ui.TimeWords
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.bars
import com.silencelen.huginn.ui.paintingPixels
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.small
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * What is on the card at the foot of the garden: who somebody in the tree was, and a work from the wall, close.
 */

/**
 * A card: a [name] and what there is to say of it, the way to close it with whatever [buttons] there are before that,
 * and under them all there is of it, which can be longer than the card.
 *
 * With large letters on a small phone there is no room for a name beside the buttons. It is under them then, and goes
 * along with the rest.
 *
 * @param of what it is about: each begins at its beginning, or where [down] says
 * @param foot the room under all of it
 * @param figure somebody at the head of it, before the name
 * @param below what can be done with it: that is always in view, however much there is of all the rest
 * @param all is told how much room there is for it before it has to be scrolled
 */
@Composable
private fun CardOf(
    name: String, words: String, onClose: () -> Unit, of: Any?, foot: Dp, late: Boolean = false, buttons: (@Composable () -> Unit)? = null,
    down: ScrollState = remember(of) { ScrollState(0) }, figure: @Composable () -> Unit = {},
    below: (@Composable () -> Unit)? = null, all: @Composable (room: DpSize) -> Unit = {},
) = BoxWithConstraints(Modifier.padding(start = Scale.s16, end = Scale.s4, top = Scale.s4, bottom = foot)) {
    ReadByKey(down)
    val beside = maxWidth - BUTTON * (if (buttons == null) 1 else 3) >= NAME * LocalDensity.current.fontScale
    val room = DpSize(maxWidth - Scale.s12, (maxHeight - BUTTON * (if (below == null) 1f else 2f) * LocalDensity.current.fontScale.coerceAtLeast(1f) - Scale.s16).coerceAtLeast(ROOM_LEAST))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            figure()
            if (beside) Name(name, words, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            buttons?.invoke()
            Press(Icons.Outlined.Close, "Close", onClick = onClose)
        }
        Column(Modifier.weight(1f, fill = false).fillMaxWidth().padding(end = Scale.s12).verticalScroll(down), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!beside) Name(name, words, Modifier.fillMaxWidth())
            if (late) Text(
                LATE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(bottom = Scale.s8).semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.card.late"),
            )
            all(room)
        }
        if (below != null) Column(Modifier.fillMaxWidth().padding(end = Scale.s12), horizontalAlignment = Alignment.CenterHorizontally) { below() }
    }
}

/** A button takes this much, and a name needs so much beside them, in letters of the usual size. */
private val BUTTON = 48.dp
private val NAME = 130.dp

/** With less than this nobody would know what they see: then it is scrolled. */
private val ROOM_LEAST = 96.dp

@Composable
private fun Name(name: String, words: String, modifier: Modifier) = Column(modifier.padding(vertical = Scale.s8), verticalArrangement = Arrangement.spacedBy(Scale.s4)) {
    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() }.testTag("$GARDEN_TAG.card.name"))
    if (words.isNotEmpty()) Text(words, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("$GARDEN_TAG.card.words"))
}

/** One of a card's buttons. While there is nothing for it to do it is still there, and keeps the keyboard when that is on it. */
@Composable
private fun Press(icon: ImageVector, what: String, enabled: Boolean = true, onClick: () -> Unit) = IconButton(
    { if (enabled) onClick() },
    modifier = Modifier.testTag("$GARDEN_TAG.card.${what.substringBefore(' ').lowercase()}").then(if (enabled) Modifier else Modifier.semantics { disabled() }),
) { Icon(icon, contentDescription = what, modifier = Modifier.size(Scale.iconLarge), tint = LocalContentColor.current.copy(alpha = if (enabled) 1f else NOTHING_TO_DO)) }

private const val NOTHING_TO_DO = 0.38f

/** One of the family: who it was, and what it wrote to its [child]. */
@Composable
internal fun ElderCard(kin: GardenKin, child: String?, todayMs: Long, onClose: () -> Unit, onBook: () -> Unit) {
    // It begins with the name it gives it.
    val letter = listOfNotNull(kin.heir?.takeIf { it.isNotBlank() }?.let(GardenWords::names), kin.letter?.takeIf { it.isNotBlank() }).joinToString("\n\n")
    CardOf(GardenWords.who(kin), GardenWords.life(kin, todayMs, localTimeFormat(kin.bornAt)), onClose, of = kin.generation, foot = if (letter.isEmpty()) Scale.s4 else Scale.s16) {
        if (letter.isNotEmpty()) {
            Text(
                GardenWords.letterTo(child), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(bottom = Scale.s4),
            )
            Text(letter, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().testTag("$GARDEN_TAG.card.letter"))
        }
        if (kin.hasBook) TextButton(onBook, Modifier.testTag("$GARDEN_TAG.card.book")) { Text(GardenWords.BOOK) }
    }
}

/** All that one of them has made, bound: its cover, with the name on that, and what can be done with it. */
@Composable
internal fun BookCard(kin: GardenKin, keeper: GardenKeeper, making: Making, onClose: () -> Unit) = CardOf(
    GardenWords.book(kin.name), GardenWords.inBook(kin), onClose, of = "book ${kin.generation}", foot = Scale.s8,
    below = { Keeping("${GardenWords.book(kin.name)}.pdf".let { SentFile(id = it, name = it, mime = "application/pdf") }, making, waits = GardenWords.BINDS, missing = GardenWords.NO_BOOK) { keeper.book(kin.generation) } },
) { room ->
    val cover by produceState<GardenPicture?>(null, keeper, kin.generation) {
        for (wait in COVER_WAITS_MS) { delay(wait); value = keeper.cover(kin.generation) ?: continue; break }
    }
    // As large as it will be, also before it is here. Its pixels are whole ones, but where there is not even one of the screen's for each.
    val (across, down) = cover?.let { it.wide to it.tall } ?: (COVER.width to COVER.height)
    val pixel = with(LocalDensity.current) { (room.height.toPx() / down).let { if (it < 1) it else minOf(COVER_PIXEL.toPx().roundToInt().coerceAtLeast(1), it.toInt()).toFloat() } }
    val (wide, tall) = with(LocalDensity.current) { (across * pixel).toDp() to (down * pixel).toDp() }
    Box(Modifier.size(wide, tall).testTag("$GARDEN_TAG.card.cover"), contentAlignment = Alignment.TopCenter) {
        cover?.let { it ->
            val image = remember(it) { bitmapOf(it.pixels(), it.wide, it.tall) }
            Canvas(Modifier.fillMaxSize().shadow(2.dp)) { drawImage(image, dstSize = IntSize((it.wide * pixel).roundToInt(), (it.tall * pixel).roundToInt()), filterQuality = if (pixel < 1) FilterQuality.Medium else FilterQuality.None) }
        }
    }
}

/** One of the cover's pixels, and how many of them there are across it and down. */
private val COVER_PIXEL = 1.5.dp
private val COVER = IntSize(100, 142)

/** It is asked for at once, and so long after each time it could not be had. The book is to be had without it. */
private val COVER_WAITS_MS = longArrayOf(0, 2_000, 8_000)

/** Something that was brought home: what it is, and by whom and when. */
@Composable
internal fun ThingCard(thing: GardenThing, nowMs: Long, onClose: () -> Unit) =
    CardOf(GardenWords.thing(thing), GardenWords.brought(thing, dayName(thing.day, nowMs)), onClose, of = thing.thing, foot = Scale.s4)

/** Something it brought from a trip: what it is, and by whom and where it was found. */
@Composable
internal fun FindCard(find: GardenFind, nowMs: Long, onClose: () -> Unit) =
    CardOf(GardenWords.find(find), GardenWords.found(find, dayName(find.day, nowMs)), onClose, of = find.n, foot = Scale.s4)

/** Something it has built itself: what it is, and what there is to say of that by now. */
@Composable
internal fun BuildCard(built: GardenBuilt, onClose: () -> Unit) = CardOf(built.name, built.says, onClose, of = built.id, foot = Scale.s4)

/** Something in the room it has on its trips. */
@Composable
internal fun KeptCard(on: GardenCard.Kept, onClose: () -> Unit) = CardOf(on.name, on.words, onClose, of = on.place, foot = Scale.s4)

/** The picture somebody has just taken: it is theirs, to keep or to show to somebody. */
@Composable
internal fun PrintCard(print: GardenPrint, making: Making, onClose: () -> Unit) = CardOf(
    GardenWords.picture(print.name), print.day, onClose, of = print, foot = Scale.s8,
    below = { Keeping(print.file, making, opens = false) { withContext(Dispatchers.Default) { pngOf(print.image) } } },
) { room ->
    // All of it at once: whoever has taken it looks whether it is as they wanted it.
    val shape = print.image.width / print.image.height.toFloat()
    val wide = minOf(PRINT_MOST, room.width, room.height * shape)
    Image(print.image, contentDescription = null, filterQuality = FilterQuality.Medium, contentScale = ContentScale.FillBounds, modifier = Modifier.size(wide, wide / shape).shadow(1.dp).testTag("$GARDEN_TAG.card.print"))
}

/** As wide as that is a picture on its card at the most. */
private val PRINT_MOST = 360.dp

/**
 * What is made for them here goes on also once its card is closed: which files are [busy], and what there is to say of those that are not
 * any more. Whoever opens the card again finds it at that still.
 *
 * @param scope where that goes on
 */
@Stable
internal class Making(val scope: CoroutineScope) {
    val busy = mutableStateListOf<String>()
    val said = mutableStateMapOf<String, String>()
}

/**
 * What can be done with a [file] that is made here: it is kept where this device keeps such, shown to somebody, or it
 * [opens] in whatever there is for that here.
 *
 * @param waits what is said while it is made
 * @param missing what is said where the server does not know of such
 * @param bytes makes it, once it is needed
 */
@Composable
internal fun Keeping(file: SentFile, making: Making, opens: Boolean = true, waits: String? = null, missing: String? = null, bytes: suspend () -> ByteArray) {
    val host = LocalSentFiles.current ?: return
    val busy = file.id in making.busy
    val said = making.said[file.id]
    // What came of it is said as long as the card is open.
    DisposableEffect(making, file.id) { onDispose { if (file.id !in making.busy) making.said.remove(file.id) } }
    fun says(words: String?) { if (words == null) making.said.remove(file.id) else making.said[file.id] = words }
    fun does(what: suspend (ByteArray) -> String?) {
        if (file.id in making.busy) return
        making.busy.add(file.id)
        says(null)
        making.scope.launch {
            try {
                val all = try { bytes() } catch (e: HuginnClient.HuginnException) {
                    if (e.code == 404 && missing != null) return@launch says(missing)
                    throw IllegalStateException(SentFiles.failure(e.code, e.message))
                }
                says(what(all))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                says(GardenWords.failed(e.message))
            } finally { making.busy.remove(file.id) }
        }
    }
    // ⚠ WHILE THAT GOES ON THEY SAY SO, AND ARE NOT DISABLED: a button that is has the keyboard no longer, and nobody else has it then.
    @Composable fun Does(words: String, what: suspend (ByteArray) -> String?) = TextButton(
        { does(what) }, modifier = Modifier.semantics { if (busy) disabled() }.testTag("$GARDEN_TAG.card.${words.lowercase()}"),
        colors = if (busy) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)) else ButtonDefaults.textButtonColors(),
    ) { Text(words, maxLines = 1, softWrap = false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (opens) Does("Open") { all -> host.open(file, all)?.let { GardenWords.NOT_OPENED } }
        Does("Save") { host.download(file, it) }
        if (host.shares) Does("Share") { host.share(file, it) }
    }
    (said ?: waits?.takeIf { busy })?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = Scale.s8).semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.card.said")) }
}

/** What it tells of its trip. */
@Composable
internal fun StoryCard(story: GardenStory, onClose: () -> Unit) = CardOf(GardenWords.STORY, GardenWords.called(GardenWords.comesFrom(story.to)), onClose, of = story.seq, foot = Scale.s16) {
    Text(story.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().testTag("$GARDEN_TAG.card.story"))
}

/** What an old one has told of a day: which that was is in its name. */
@Composable
internal fun TellingCard(telling: GardenTelling, nowMs: Long, onClose: () -> Unit) = CardOf(GardenWords.tells(telling, dayOf(telling, nowMs)), "", onClose, of = telling.day, foot = Scale.s16) {
    Text(telling.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().testTag("$GARDEN_TAG.card.telling"))
}
internal fun dayOf(telling: GardenTelling, nowMs: Long): String = if (telling.of.isEmpty()) "" else dayName(telling.of, nowMs)

/** What the buddy has its rockets for. */
@Composable
internal fun RocketsCard(rockets: GardenRockets, onClose: () -> Unit) = CardOf(GardenWords.ROCKETS, GardenWords.why(rockets), onClose, of = rockets.day, foot = Scale.s4)

/** So many of the glass's pixels one of the paper's takes at least, and how high the words are that are over it, in letters of the usual size. */
private val PAPER_PIXEL = 3.dp
private val TOLD_HIGH = 72.dp

/** What Huginn and the buddy have told each other: in words, and where there is room for them the signs for that, from [signs]. */
@Composable
internal fun HuginnCard(told: GardenHuginn, signs: Map<String, GardenPicture>, onClose: () -> Unit) = CardOf(GardenWords.HUGINN, "", onClose, of = told.day, foot = Scale.s16) { room ->
    Words(told.says)
    val density = LocalDensity.current
    val pixel = with(density) { PAPER_PIXEL.roundToPx() }.coerceAtLeast(1)
    // The words are about the first of each.
    val shown = told.talk.distinctBy { it.who }.take(2).mapNotNull { said -> signs[saidAs(said.id)]?.let { said.id to it } }
    val high = with(density) { ((shown.maxOfOrNull { it.second.tall } ?: 0) * pixel).toDp() } + Scale.s12
    if (shown.isNotEmpty() && room.height >= high + TOLD_HIGH * density.fontScale) Row(Modifier.padding(top = Scale.s12), horizontalArrangement = Arrangement.spacedBy(Scale.s16)) {
        for ((id, sign) in shown) key(id) {
            val image = remember(sign) { bitmapOf(sign.pixels(), sign.wide, sign.tall) }
            Canvas(Modifier.size(with(density) { (sign.wide * pixel).toDp() }, with(density) { (sign.tall * pixel).toDp() }).testTag("$GARDEN_TAG.card.said.$id")) {
                drawImage(image, dstSize = IntSize(sign.wide * pixel, sign.tall * pixel), filterQuality = FilterQuality.None)
            }
        }
    }
}

/** A day as its flower is called. */
internal fun dayName(day: String, nowMs: Long): String = TimeWords.ofDay(day, nowMs, localTimeFormat(nowMs)) ?: day

/** So large is the buddy at the head of its diary. */
private val WRITER = 48.dp

/** What it has written of its days, as in a book: the last of them last, which is where it opens. A press on a day opens the card of that. */
@Composable
internal fun DiaryCard(days: List<GardenDay>, state: BuddyState, playing: StateFlow<Boolean>, nowMs: Long, visit: GardenVisit) = CardOf(
    GardenWords.DIARY, words = state.view?.buddy?.calls?.let(GardenWords::calls).orEmpty(), onClose = visit::close, of = GardenCard.Diary, foot = Scale.s8,
    // A place in it is known only once there is something in it.
    down = if (days.isEmpty()) remember { ScrollState(0) } else visit.page,
    figure = {
        state.sheet?.let { BuddySprite(it, BuddyClips.NOW, Modifier.padding(end = Scale.s8), size = WRITER, playing = playing) }
    },
) {
    Column(Modifier.fillMaxWidth().testTag("$GARDEN_TAG.card.diary")) {
        if (days.isEmpty()) Text(GardenWords.NO_DIARY, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = Scale.s8))
        for (day in days) key(day.day) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(Scale.radiusChip)).clickable(onClickLabel = "Look at this day") { visit.show(GardenCard.Day(day.day, diary = true)) }
                    .padding(vertical = Scale.s8).testTag("$GARDEN_TAG.card.diary.${day.day}"),
                verticalArrangement = Arrangement.spacedBy(Scale.s4),
            ) {
                val line = day.line?.takeIf { it.isNotBlank() }
                val name = if (day.kind == null) null else dayName(day.day, nowMs)
                // Of one it has written nothing about there is what kind of day it was.
                Text(
                    listOfNotNull(name ?: "Today".takeIf { line != null }, GardenWords.special(day), if (line != null) GardenWords.writtenBy(day) else GardenWords.kindOfDay(day.kind).takeIf { GardenWords.special(day) == null }).joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** A day of its life: what kind of day it was, what it wrote of it, what there was, and the way to the one before and after it. */
@Composable
internal fun DayCard(on: GardenCard.Day, days: List<GardenDay>, nowMs: Long, visit: GardenVisit, credit: List<BuddyCredit>) {
    val n = days.indexOfFirst { it.day == on.day }
    val day = days.getOrNull(n)
    fun to(by: Int) { days.getOrNull(n + by)?.takeIf { n >= 0 }?.let { visit.show(on.copy(day = it.day)) } }
    CardOf(
        dayName(on.day, nowMs), day?.let { GardenWords.special(it) ?: GardenWords.kindOfDay(it.kind) }.orEmpty(), onClose = visit::close, of = on.day, foot = Scale.s16,
        buttons = {
            AsDrawn {
                Row {
                    Press(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous day", enabled = n > 0) { to(-1) }
                    Press(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next day", enabled = n in 0 until days.lastIndex) { to(1) }
                }
            }
        },
    ) {
        val line = day?.line?.takeIf { it.isNotBlank() }
        if (line != null) Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().padding(bottom = Scale.s8).testTag("$GARDEN_TAG.card.line"))
        if (line != null) GardenWords.writtenBy(day)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(bottom = Scale.s8)) }
        if (day != null) Words(GardenWords.happened(day), if (line == null) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant)
        // Rain and snow are those of the town its garden is in.
        if (day != null && (day.rain > 0 || day.snow > 0)) BuddyCredits(credit, Modifier.fillMaxWidth().padding(top = Scale.s4))
        // It told that on this day.
        day?.story?.takeIf { it.isNotBlank() }?.let {
            Text(GardenWords.STORY, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth().padding(top = Scale.s12, bottom = Scale.s4))
            Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().testTag("$GARDEN_TAG.card.told"))
        }
    }
}

/**
 * It has an idea, and asks about that. "Not now" puts it away at once. With "Go on" it stays until the idea is over: a
 * larger one says first what it takes, and whoever goes back from there finds the question where it was.
 */
@Composable
internal fun IdeaCard(idea: BuddyIdea, visit: GardenVisit, onAnswer: (Boolean) -> Unit) {
    val meant = meant(idea.seq)
    // Nor is a step back meant for it then: that would put away a question nobody has read.
    DisposableEffect(visit, idea.seq) {
        val here = { !meant() }
        visit.fresh = here
        onDispose { if (visit.fresh === here) visit.fresh = { false } }
    }
    BuddyAsks(
        idea, { go -> if (!go) visit.close(); onAnswer(go) }, Modifier.padding(start = Scale.s16, end = Scale.s4, top = Scale.s4, bottom = Scale.s12), byItself = true,
    ) { Press(Icons.Outlined.Close, "Close") { if (meant()) visit.close() } }
}

/** The buddy itself, in words: how it is, what it said last where it [talks], why there is this weather, and all that can be done with it. */
@Composable
internal fun HomeCard(
    buddy: StateFlow<BuddyState>, garden: GardenState, nowMs: Long, minutesLeftToday: Int, verbs: BuddyVerbs, here: List<HouseMenuItem>, onNotNow: () -> Unit, visit: GardenVisit, talks: Boolean,
) {
    val state by buddy.collectAsState()
    // Its flowers are for a hand. This is the way to its days for all others.
    val days = if (garden.garden?.days.isNullOrEmpty()) null else HouseMenuItem(GardenWords.DIARY) { visit.read() }
    val book = garden.garden?.family?.firstOrNull { it.living && it.hasBook }?.let { HouseMenuItem(GardenWords.BOOK) { visit.show(GardenCard.Book(it.generation)) } }
    val line = garden.garden?.clothes?.let { HouseMenuItem(GardenWords.LINE) { visit.goToLine() } }
    val down = rememberScrollState()
    ReadByKey(down)
    BuddyInWords(
        state, nowMs, minutesLeftToday, verbs.answering { visit.hear(state.view?.idea?.seq) }.dressing { visit.wears = null }, listOfNotNull(days, book, line) + here, onNotNow, wrong = null,
        Modifier.fillMaxWidth().verticalScroll(down).padding(start = Scale.s16, end = Scale.s16, top = Scale.s8, bottom = Scale.s16),
        onWork = { visit.goTo(it, state.view?.family) }, weather = garden.land?.weather, talks = talks, today = garden.garden?.today?.let(GardenWords::today),
    ) { Press(Icons.Outlined.Close, "Close", onClick = visit::close) }
}

/**
 * A work, close: all there is of it, and the way to those beside it.
 *
 * @param hangs all that hangs in the garden: with something new there, the one that was the newest has one after it
 * @param new nobody has seen it before
 * @param onListen plays one that is a tune
 */
@Composable
internal fun WorkCard(on: GardenCard.Work, keeper: GardenKeeper, visit: GardenVisit, hangs: Any?, new: Boolean, todayMs: Long, onListen: (GardenWork) -> Unit) {
    LaunchedEffect(on.id, hangs) {
        val work = keeper.work(on.id)
        // Where there is no such work, there is nothing to say of it.
        if (work != null) visit.has(work) else if ((visit.card as? GardenCard.Work)?.id == on.id) visit.close()
    }
    val here = visit.shown(on)
    val work = here?.work
    val late = late(on.id.takeIf { it != work?.id })
    val whole = work?.id == on.id
    LaunchedEffect(on.id, new, whole) { if (new && whole) keeper.seen(on.id) }
    SideEffect { visit.late = late }
    val step = { by: Int -> visit.step(by, keeper::look); Unit }
    CardOf(
        work?.title ?: on.title, GardenWords.by(work?.maker ?: on.maker, work?.at, todayMs, localTimeFormat(work?.at ?: todayMs)),
        onClose = visit::close, of = work?.id, foot = Scale.s16, late = late,
        buttons = {
            // The wall is not the other way round for somebody who reads from the right, and neither is the way along it.
            AsDrawn {
                Row {
                    Press(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous work", enabled = here?.before != null) { step(-1) }
                    Press(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next work", enabled = here?.after != null) { step(1) }
                }
            }
        },
    ) { if (work != null) Close(work, visit.tunes) { onListen(work) } }
}

/** A work itself, by its kind. Of one this client does not know there is what is on its sign. */
@Composable
private fun Close(work: GardenWork, tunes: GardenTunes?, onListen: () -> Unit) = when (work.kind) {
    "painting" -> Painting(work)
    "tune" -> Column(Modifier.widthIn(max = 520.dp)) {
        if (tunes == null) Score(work.bars()) else Tune(work, tunes, onListen)
        GardenWords.playedOn(work.instrument)?.let {
            Text(
                it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Scale.s8).testTag("$GARDEN_TAG.card.instrument"),
            )
        }
    }
    "postcard" -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Scale.s12)) {
        work.picture?.takeIf { it.small() }?.let { Postcard(it, work.title) }
        Words(work.tale)
    }
    else -> Words(work.body)
}

@Composable
private fun Words(words: String, colour: Color = Color.Unspecified) = Text(words, style = MaterialTheme.typography.bodyMedium, color = colour, modifier = Modifier.fillMaxWidth().testTag("$GARDEN_TAG.card.text"))

/** The front of a postcard: the place it is from, with the white edge such a card has. */
@Composable
private fun Postcard(of: GardenPicture, title: String) {
    val picture = remember(of) { bitmapOf(of.pixels(), of.wide, of.tall) }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.padding(top = Scale.s8)) {
        val most = with(density) { minOf(constraints.maxWidth - (Scale.s16 * 2).roundToPx(), PAINTING_SIZE.roundToPx()) }
        val pixel = (most / of.wide).coerceAtLeast(1)
        Canvas(
            Modifier.border(1.dp, CARD_EDGE).background(PAPER).padding(Scale.s8)
                .size(with(density) { (of.wide * pixel).toDp() }, with(density) { (of.tall * pixel).toDp() })
                .semantics { contentDescription = "The postcard $title" }.testTag("$GARDEN_TAG.card.postcard"),
        ) { drawImage(picture, dstSize = IntSize(of.wide * pixel, of.tall * pixel), filterQuality = FilterQuality.None) }
    }
}

private val CARD_EDGE = Color(0xFFC9B48E)

/** The mat a painting lies on in its frame, and the paper of a score. */
internal val PAPER = Color(0xFFFFFAF0)
private val FRAME = Color(0xFFF3C548)
private val FRAME_SHADE = Color(0xFFB9822A)

/** As large as it can be in whole pixels, up to this. */
private val PAINTING_SIZE = 232.dp

@Composable
private fun Painting(work: GardenWork) {
    val wide = work.rows.maxOfOrNull { it.length } ?: 0
    val tall = work.rows.size
    if (wide == 0) return
    val picture = remember(work.id) { bitmapOf(work.paintingPixels(), wide, tall) }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.padding(top = Scale.s8)) {
        val most = with(density) { minOf(constraints.maxWidth - (Scale.s24 * 2).roundToPx(), PAINTING_SIZE.roundToPx()) }
        val pixel = (most / max(wide, tall)).coerceAtLeast(1)
        Canvas(
            Modifier.border(1.dp, FRAME_SHADE).border(6.dp, FRAME).background(PAPER).padding(6.dp + Scale.s8)
                .size(with(density) { (wide * pixel).toDp() }, with(density) { (tall * pixel).toDp() })
                .semantics { contentDescription = "The painting ${work.title}" }.testTag("$GARDEN_TAG.card.painting"),
        ) { drawImage(picture, dstSize = IntSize(wide * pixel, tall * pixel), filterQuality = FilterQuality.None) }
    }
}

/** The colours of notes, by their pitch, as on the wall of the music hall. */
private val INKS = listOf(0xFFE2544C, 0xFFF2A33A, 0xFFD9A514, 0xFF5A9A3C, 0xFF3F86B8, 0xFF7D5CC0).map(::Color)
private val LINES = Color(0xFFE7DCC6)
internal fun inkOf(pitch: Int): Color = INKS[pitch.mod(INKS.size)]

/** What is round a note while it is heard, and how much is seen of one that comes later. */
internal val RIM = Color(0xFF10202C)
internal const val NOT_YET = 0.28f

/** A tune can be heard: its notes, and what plays them and stops them again. */
@Composable
private fun Tune(work: GardenWork, tunes: GardenTunes, onListen: () -> Unit) {
    val on = tunes.on == work.id
    Row(Modifier.widthIn(max = 520.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Scale.s12)) {
        FilledTonalIconButton({ if (on) tunes.stop() else onListen() }, Modifier.size(48.dp).testTag("$GARDEN_TAG.card.listen")) {
            Icon(if (on) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, contentDescription = if (on) "Stop" else "Listen")
        }
        Score(work.bars(), Modifier.weight(1f), beat = { if (on) tunes.beat else -1 })
    }
    if (tunes.silent == work.id) Text(
        "Nothing can be heard here just now", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Scale.s8).semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.card.silent"),
    )
}

/** The notes of a tune over five lines, from its first to its last: the higher, the higher up. While it plays, up to the [beat]. */
@Composable
private fun Score(notes: List<TuneBar>, modifier: Modifier = Modifier, beat: () -> Int = { -1 }) {
    if (notes.isEmpty()) return
    Canvas(
        modifier.padding(top = Scale.s8).widthIn(max = 440.dp).fillMaxWidth().aspectRatio(2.6f).border(3.dp, Color(0xFF9A5E33)).background(PAPER).padding(3.dp + Scale.s8)
            .semantics { contentDescription = "Its notes" }.testTag("$GARDEN_TAG.card.score"),
    ) {
        val bar = (size.height / 14).coerceAtLeast(3f)
        for (i in 0 until 5) drawRect(LINES, Offset(0f, (size.height - bar) * (i + 0.5f) / 5 + bar / 2), Size(size.width, (bar / 6).coerceAtLeast(1f)))
        val long = notes.maxOf { it.from + it.long }.toFloat()
        val low = notes.minOf { it.pitch }
        val span = max(5, notes.maxOf { it.pitch } - low)
        val now = beat()
        for (n in notes) {
            val at = Offset(size.width * n.from / long, ((size.height - bar) * (1 - (n.pitch - low) / span.toFloat())).roundToInt().toFloat())
            val room = Size((size.width * n.long / long - bar / 4).coerceAtLeast(2f), bar)
            if (now in n.from until n.from + n.long) {
                val rim = bar / 3
                drawRect(RIM, Offset(at.x - rim, at.y - rim), Size(room.width + 2 * rim, room.height + 2 * rim))
            }
            drawRect(inkOf(n.pitch), at, room, alpha = if (now in 0 until n.from) NOT_YET else 1f)
        }
    }
}
