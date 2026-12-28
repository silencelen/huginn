package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import com.silencelen.huginn.data.GardenStory
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SentFile
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.data.saidAs
import com.silencelen.huginn.ui.BirthWords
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
 * What there is to say of whatever somebody has touched in the garden: in a speech bubble at that, or, where it is something to look at
 * or to read, held up before them.
 */

/** What is said of something out there, in the speech bubble at it ([Speech]): its [name] and [words], and what there is besides, which can be longer than there is room. */
@Composable
private fun Told(name: String, words: String, onClose: () -> Unit, of: Any?, below: (@Composable () -> Unit)? = null, all: (@Composable ColumnScope.() -> Unit)? = null) = OnPaper {
    val down = remember(of) { ScrollState(0) }
    ReadByKey(down)
    Column(Modifier.padding(start = Scale.s16, bottom = if (all == null && below == null) Scale.s4 else Scale.s12)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f, fill = false).padding(top = 14.dp, bottom = Scale.s8)) { Titled(name, words) }
            SaidAway("$GARDEN_TAG.card.close", onPress = onClose)
        }
        if (all != null) Column(Modifier.weight(1f, fill = false).padding(end = Scale.s16).verticalScroll(down), content = all)
        below?.invoke()
    }
}

/** One of the family: who it was, and what it wrote to its [child]. */
@Composable
internal fun ElderCard(kin: GardenKin, child: String?, todayMs: Long, onClose: () -> Unit, onBook: () -> Unit) {
    // It begins with the name it gives it.
    val letter = listOfNotNull(kin.heir?.takeIf { it.isNotBlank() }?.let(GardenWords::names), kin.letter?.takeIf { it.isNotBlank() }).joinToString("\n\n")
    val birth = birthPress(kin.generation)
    Told(
        GardenWords.who(kin), GardenWords.life(kin, todayMs, localTimeFormat(kin.bornAt)), onClose, of = kin.generation,
        below = if (kin.hasBook || birth != null) { {
            Answers {
                if (kin.hasBook) SaidButton(GardenWords.BOOK, "$GARDEN_TAG.card.book", first = false, onPress = onBook)
                if (birth != null) SaidButton(BirthWords.TITLE, "$GARDEN_TAG.card.birth", first = false, onPress = birth)
            }
        } } else null,
        all = if (letter.isEmpty()) null else { {
            Text(GardenWords.letterTo(child), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = Scale.s4))
            Text(letter, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("$GARDEN_TAG.card.letter"))
        } },
    )
}

/** What puts away whatever is held up. */
private fun away(onClose: () -> Unit) = Bubble("close", "Close", "away", press = onClose)

/** All that one of them has made, bound: its cover, with the name on that, and what can be done with it. */
@Composable
internal fun BookCard(kin: GardenKin, keeper: GardenKeeper, making: Making, still: Boolean, onClose: () -> Unit) {
    val (does, said) = keeping("${GardenWords.book(kin.name)}.pdf".let { SentFile(id = it, name = it, mime = "application/pdf") }, making, waits = GardenWords.BINDS, missing = GardenWords.NO_BOOK) { keeper.book(kin.generation) }
    Held(GardenWords.book(kin.name), GardenWords.inBook(kin), does + away(onClose), onClose, of = "book ${kin.generation}", still, paper = false, said = said) { room ->
        val cover by produceState<GardenPicture?>(null, keeper, kin.generation) {
            for (wait in COVER_WAITS_MS) { delay(wait); value = keeper.cover(kin.generation) ?: continue; break }
        }
        // As large as it will be, also before it is here. Its pixels are whole ones, but where there is not even one of the screen's for each.
        val (across, down) = cover?.let { it.wide to it.tall } ?: (COVER.width to COVER.height)
        val pixel = with(LocalDensity.current) { minOf(room.height.toPx() / down, room.width.toPx() / across).let { if (it < 1) it else minOf(COVER_PIXEL.toPx().roundToInt().coerceAtLeast(1), it.toInt()).toFloat() } }
        val (wide, tall) = with(LocalDensity.current) { (across * pixel).toDp() to (down * pixel).toDp() }
        Box(Modifier.size(wide, tall).testTag("$GARDEN_TAG.card.cover"), contentAlignment = Alignment.TopCenter) {
            cover?.let { it ->
                val image = remember(it) { bitmapOf(it.pixels(), it.wide, it.tall) }
                Canvas(Modifier.fillMaxSize().shadow(8.dp)) { drawImage(image, dstSize = IntSize((it.wide * pixel).roundToInt(), (it.tall * pixel).roundToInt()), filterQuality = if (pixel < 1) FilterQuality.Medium else FilterQuality.None) }
            }
        }
    }
}

/** One of the cover's pixels, and how many of them there are across it and down. */
private val COVER_PIXEL = 4.dp
private val COVER = IntSize(100, 142)

/** It is asked for at once, and so long after each time it could not be had. The book is to be had without it. */
private val COVER_WAITS_MS = longArrayOf(0, 2_000, 8_000)

/** Something that was brought home: what it is, and by whom and when. */
@Composable
internal fun ThingCard(thing: GardenThing, nowMs: Long, onClose: () -> Unit) =
    Told(GardenWords.thing(thing), GardenWords.brought(thing, dayName(thing.day, nowMs)), onClose, of = thing.thing)

/** Something it brought from a trip: what it is, and by whom and where it was found. */
@Composable
internal fun FindCard(find: GardenFind, nowMs: Long, onClose: () -> Unit) =
    Told(GardenWords.find(find), GardenWords.found(find, dayName(find.day, nowMs)), onClose, of = find.n)

/** Something it has built itself: what it is, and what there is to say of that by now. */
@Composable
internal fun BuildCard(built: GardenBuilt, onClose: () -> Unit) = Told(built.name, built.says, onClose, of = built.id)

/** Something in the room it has on its trips. */
@Composable
internal fun KeptCard(on: GardenCard.Kept, onClose: () -> Unit) = Told(on.name, on.words, onClose, of = on.place)

/** What it has left lying there, and what that is. */
@Composable
internal fun LiesCard(on: GardenCard.Lies, onClose: () -> Unit) = Told(on.say, "", onClose, of = on.id)

/** The picture somebody has just taken: it is theirs, to keep or to show to somebody. */
@Composable
internal fun PrintCard(print: GardenPrint, making: Making, still: Boolean, onClose: () -> Unit) {
    val (does, said) = keeping(print.file, making, opens = false) { withContext(Dispatchers.Default) { pngOf(print.image) } }
    Held(GardenWords.picture(print.name), print.day, does + away(onClose), onClose, of = print, still, paper = false, said = said) { room ->
        // All of it at once: whoever has taken it looks whether it is as they wanted it.
        val shape = print.image.width / print.image.height.toFloat()
        val wide = minOf(PRINT_MOST, room.width, room.height * shape)
        Image(print.image, contentDescription = null, filterQuality = FilterQuality.Medium, contentScale = ContentScale.FillBounds, modifier = Modifier.size(wide, wide / shape).shadow(8.dp).testTag("$GARDEN_TAG.card.print"))
    }
}

/** As wide as that is a picture at the most: it has been taken in the pixels of a window. */
private val PRINT_MOST = 560.dp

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
 * What can be done with a [file] that is made here, as bubbles: it is kept where this device keeps such, shown to somebody, or it
 * [opens] in whatever there is for that here. And what there is to say of the last of those.
 *
 * @param waits what is said while it is made
 * @param missing what is said where the server does not know of such
 * @param done what is said of what this device says once it is kept
 * @param bytes makes it, once it is needed
 */
@Composable
internal fun keeping(file: SentFile, making: Making, opens: Boolean = true, waits: String? = null, missing: String? = null, done: (String) -> String = { it }, bytes: suspend () -> ByteArray): Pair<List<Bubble>, String?> {
    val host = LocalSentFiles.current ?: return emptyList<Bubble>() to null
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
    fun bubble(name: String, picture: String, what: suspend (ByteArray) -> String?) = Bubble(name.lowercase(), name, picture, on = !busy) { does(what) }
    return listOfNotNull(
        bubble("Open", "book") { all -> host.open(file, all)?.let { GardenWords.NOT_OPENED } }.takeIf { opens },
        bubble("Save", "save") { done(host.download(file, it)) },
        bubble("Share", "share") { host.share(file, it) }.takeIf { host.shares },
    ) to (said ?: waits?.takeIf { busy })
}

/** What it tells of its trip. */
@Composable
internal fun StoryCard(story: GardenStory, onClose: () -> Unit) = Told(GardenWords.STORY, GardenWords.called(GardenWords.comesFrom(story.to)), onClose, of = story.seq) {
    Text(story.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.evenly().testTag("$GARDEN_TAG.card.story"))
}

/** What an old one has told of a day: which that was is in its name. */
@Composable
internal fun TellingCard(telling: GardenTelling, nowMs: Long, onClose: () -> Unit) = Told(GardenWords.tells(telling, dayOf(telling, nowMs)), "", onClose, of = telling.day) {
    Text(telling.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.evenly().testTag("$GARDEN_TAG.card.telling"))
}
internal fun dayOf(telling: GardenTelling, nowMs: Long): String = if (telling.of.isEmpty()) "" else dayName(telling.of, nowMs)

/** What the buddy has its rockets for. */
@Composable
internal fun RocketsCard(rockets: GardenRockets, onClose: () -> Unit) = Told(GardenWords.ROCKETS, GardenWords.why(rockets), onClose, of = rockets.day)

/** So many of the glass's pixels one of the paper's takes at least. */
private val PAPER_PIXEL = 3.dp

/** What Huginn and the buddy have told each other: in words, and the signs for that, from [signs]. */
@Composable
internal fun HuginnCard(told: GardenHuginn, signs: Map<String, GardenPicture>, onClose: () -> Unit) = Told(GardenWords.HUGINN, "", onClose, of = told.day) {
    Words(told.says)
    val density = LocalDensity.current
    val pixel = with(density) { PAPER_PIXEL.roundToPx() }.coerceAtLeast(1)
    // The words are about the first of each.
    val shown = told.talk.distinctBy { it.who }.take(2).mapNotNull { said -> signs[saidAs(said.id)]?.let { said.id to it } }
    if (shown.isNotEmpty()) Row(Modifier.padding(top = Scale.s12), horizontalArrangement = Arrangement.spacedBy(Scale.s16)) {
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

/** What it has written of its days, as in a book: the last of them last, which is where it opens. A press on a day opens that. */
@Composable
internal fun DiaryCard(days: List<GardenDay>, state: BuddyState, playing: StateFlow<Boolean>, nowMs: Long, still: Boolean, visit: GardenVisit) = Held(
    GardenWords.DIARY, words = state.view?.buddy?.calls?.let(GardenWords::calls).orEmpty(), listOf(away(visit::close)), onClose = visit::close, of = GardenCard.Diary, still, paper = true,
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
internal fun DayCard(on: GardenCard.Day, days: List<GardenDay>, nowMs: Long, still: Boolean, visit: GardenVisit, credit: List<BuddyCredit>) {
    val n = days.indexOfFirst { it.day == on.day }
    val day = days.getOrNull(n)
    fun to(by: Int) { days.getOrNull(n + by)?.takeIf { n >= 0 }?.let { visit.show(on.copy(day = it.day)) } }
    Held(
        dayName(on.day, nowMs), day?.let { GardenWords.special(it) ?: GardenWords.kindOfDay(it.kind) }.orEmpty(),
        listOfNotNull(
            Bubble("previous", "Previous", "back", "Previous day", on = n > 0) { to(-1) }, Bubble("diary", "Diary", "book", "Back to its diary") { visit.back() }.takeIf { on.diary },
            Bubble("next", "Next", "next", "Next day", on = n in 0 until days.lastIndex) { to(1) }, away(visit::close),
        ),
        onClose = visit::close, of = on.day, still, paper = true, onStep = ::to,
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
    val down = remember(idea.seq) { ScrollState(0) }
    ReadByKey(down)
    OnPaper {
        Column(Modifier.testTag(BUDDY_ASKS_TAG).padding(start = Scale.s20, end = Scale.s20, top = Scale.s16, bottom = Scale.s8)) {
            Text(
                idea.text, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f, fill = false).verticalScroll(down).evenly().semantics { liveRegion = LiveRegionMode.Polite }.testTag("$BUDDY_ASKS_TAG.words"),
            )
            Answers(Modifier.padding(top = Scale.s4)) {
                SaidButton("Go on", "$BUDDY_ASKS_TAG.go", first = true) { if (meant()) onAnswer(true) }
                SaidButton("Not now", "$BUDDY_ASKS_TAG.notNow", first = false) { if (meant()) { visit.close(); onAnswer(false) } }
            }
        }
    }
}

/**
 * A work, close: all there is of it, and the way to those beside it.
 *
 * @param hangs all that hangs in the garden: with something new there, the one that was the newest has one after it
 * @param new nobody has seen it before
 * @param onListen plays one that is a tune
 */
@Composable
internal fun WorkCard(on: GardenCard.Work, keeper: GardenKeeper, visit: GardenVisit, hangs: Any?, new: Boolean, todayMs: Long, still: Boolean, onListen: (GardenWork) -> Unit) {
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
    val tunes = visit.tunes?.takeIf { work?.kind == TUNE }
    val plays = tunes?.on == work?.id
    Held(
        work?.title ?: on.title, GardenWords.by(work?.maker ?: on.maker, work?.at, todayMs, localTimeFormat(work?.at ?: todayMs)),
        // The wall is not the other way round for somebody who reads from the right, and neither is the way along it.
        listOfNotNull(
            Bubble("previous", "Previous", "back", "Previous work", on = here?.before != null) { step(-1) },
            Bubble("listen", if (plays) "Stop" else "Listen", if (plays) "stop" else "listen") { if (plays) tunes?.stop() else work?.let(onListen) }.takeIf { tunes != null },
            Bubble("next", "Next", "next", "Next work", on = here?.after != null) { step(1) }, away(visit::close),
        ),
        onClose = visit::close, of = work?.id, still, paper = work != null && work.kind != PAINTING && work.kind != TUNE, snug = true, late = late, onStep = step,
    ) { room -> if (work != null) Close(work, room, tunes) }
}

private const val PAINTING = "painting"
private const val TUNE = "tune"

/** A work itself, by its kind, as large as there is [room] for it. Of one this client does not know there is what is on its sign. */
@Composable
private fun ColumnScope.Close(work: GardenWork, room: DpSize, tunes: GardenTunes?) {
    when (work.kind) {
        PAINTING -> Painting(work, room)
        TUNE -> {
            val on = tunes?.on == work.id
            Score(work.bars(), Modifier.widthIn(max = minOf(SCORE_MOST, (room.height - 24.dp) * SCORE_SHAPE)), beat = { if (on) tunes?.beat ?: -1 else -1 })
            GardenWords.playedOn(work.instrument)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White, modifier = Modifier.padding(top = Scale.s8).testTag("$GARDEN_TAG.card.instrument")) }
            if (tunes?.silent == work.id) {
                Text(
                    "Nothing can be heard here just now", style = MaterialTheme.typography.bodySmall, color = Color.White,
                    modifier = Modifier.padding(top = Scale.s8).semantics { liveRegion = LiveRegionMode.Polite }.testTag("$GARDEN_TAG.card.silent"),
                )
            }
        }
        "postcard" -> {
            work.picture?.takeIf { it.small() }?.let { Postcard(it, work.title, room) }
            Spacer(Modifier.height(Scale.s12))
            Words(work.tale)
        }
        else -> Words(work.body)
    }
}

@Composable
private fun Words(words: String, colour: Color = Color.Unspecified) = Text(words, style = MaterialTheme.typography.bodyLarge, color = colour, modifier = Modifier.fillMaxWidth().testTag("$GARDEN_TAG.card.text"))

/** The front of a postcard: the place it is from, with the white edge such a card has. Its words are under it, and seen as well. */
@Composable
private fun Postcard(of: GardenPicture, title: String, room: DpSize) {
    val picture = remember(of) { bitmapOf(of.pixels(), of.wide, of.tall) }
    val density = LocalDensity.current
    val pixel = with(density) { minOf((room.width - Scale.s16).toPx() / of.wide, (room.height * 0.72f).toPx() / of.tall) }.toInt().coerceAtLeast(1)
    Canvas(
        Modifier.shadow(3.dp).background(PAPER).padding(Scale.s8)
            .size(with(density) { (of.wide * pixel).toDp() }, with(density) { (of.tall * pixel).toDp() })
            .semantics { contentDescription = "The postcard $title" }.testTag("$GARDEN_TAG.card.postcard"),
    ) { drawImage(picture, dstSize = IntSize(of.wide * pixel, of.tall * pixel), filterQuality = FilterQuality.None) }
}

/** The mat a painting lies on in its frame, and the paper of a score. */
internal val PAPER = Color(0xFFFFFAF0)
private val FRAME = Color(0xFFC98A35)
private val FRAME_LIGHT = Color(0xFFE2AE5C)
private val FRAME_SHADE = Color(0xFF8A5A22)

/** The wood round a painting, and the mat inside that. */
private val WOOD = 10.dp
private val MAT = 10.dp

/** In its frame, as large as there is room for it in whole pixels. */
@Composable
private fun Painting(work: GardenWork, room: DpSize) {
    val wide = work.rows.maxOfOrNull { it.length } ?: 0
    val tall = work.rows.size
    if (wide == 0) return
    val picture = remember(work.id) { bitmapOf(work.paintingPixels(), wide, tall) }
    val density = LocalDensity.current
    val edge = (WOOD + MAT) * 2
    val pixel = with(density) { minOf((room.width - edge).toPx() / wide, (room.height - edge).toPx() / tall) }.toInt().coerceAtLeast(1)
    Canvas(
        Modifier.shadow(14.dp).border(WOOD, FRAME).border(2.dp, FRAME_SHADE).padding(WOOD - 2.dp).border(2.dp, FRAME_LIGHT).padding(2.dp).background(PAPER).padding(MAT)
            .size(with(density) { (wide * pixel).toDp() }, with(density) { (tall * pixel).toDp() })
            .semantics { contentDescription = "The painting ${work.title}" }.testTag("$GARDEN_TAG.card.painting"),
    ) { drawImage(picture, dstSize = IntSize(wide * pixel, tall * pixel), filterQuality = FilterQuality.None) }
}

/** The colours of notes, by their pitch, as on the wall of the music hall. */
private val INKS = listOf(0xFFE2544C, 0xFFF2A33A, 0xFFD9A514, 0xFF5A9A3C, 0xFF3F86B8, 0xFF7D5CC0).map(::Color)
private val LINES = Color(0xFFE7DCC6)
internal fun inkOf(pitch: Int): Color = INKS[pitch.mod(INKS.size)]

/** What is round a note while it is heard, and how much is seen of one that comes later. */
internal val RIM = Color(0xFF10202C)
internal const val NOT_YET = 0.28f

/** So wide is a sheet of notes at the most, and so many times as wide as high. */
private val SCORE_MOST = 720.dp
private const val SCORE_SHAPE = 2.6f

/** The notes of a tune over five lines, from its first to its last: the higher, the higher up. While it plays, up to the [beat]. */
@Composable
private fun Score(notes: List<TuneBar>, modifier: Modifier = Modifier, beat: () -> Int = { -1 }) {
    if (notes.isEmpty()) return
    Canvas(
        modifier.fillMaxWidth().aspectRatio(SCORE_SHAPE).shadow(8.dp).background(PAPER).border(3.dp, Color(0xFF9A5E33)).padding(3.dp + Scale.s12)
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
