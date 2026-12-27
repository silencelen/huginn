package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLaunch
import com.silencelen.huginn.ui.GardenMusic
import com.silencelen.huginn.ui.GardenParty
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.brow
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.on
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/*
 * What the family does together: an old one comes down of an evening and tells of a day they had, the buddy lights its rockets when
 * something large is done, and on Sundays it plays music with two of the old ones.
 */

// ------------------------------------------------------------ of an evening

/** The cloud over the head of the old one that tells, as [on] has them, one after the other as far as it has come [now]. [old] is how all of them look. */
@Composable
internal fun GardenView.Tells(on: GardenTelling, old: Map<Int, BuddySheet>, tales: Map<String, GardenPicture>, now: State<GardenParty.Moment?>) {
    val sheet = old[on.by] ?: return
    val high = remember(sheet) { sheet.ground() - sheet.brow() }
    Telling(on.clouds, tales, now, remember(now, on.by) { { now.value?.old?.get(on.by) } }, high)
}

/** All of the garden that this is seen in, with its foot [at] that place. */
internal fun BuddySheet.placed(at: Pair<Int, Int>): GardenPlace? {
    val of = extent(BuddyClips.NOW) ?: return null
    val (x, y) = foot.place() ?: (size / 2 to ground())
    return GardenPlace(x = at.first - x + of.left, y = at.second - y + of.top, wide = of.right - of.left, tall = of.bottom - of.top)
}

/** The clip in which its rockets burn and are gone, one after the other, once. */
private const val BURNS = "lit"

/** Its rockets on the grass [at] their place: they stand there, or it has lit them, and each is there until it goes up ([Bursts]). */
@Composable
internal fun GardenView.Rockets(sheet: BuddySheet, at: Pair<Int, Int>, now: State<GardenLaunch.Moment?>, playing: StateFlow<Boolean>) {
    val burns by remember(now) { derivedStateOf { now.value?.lit != null } }
    if (!burns) return Standing(sheet, BuddyClips.NOW, at, playing, Modifier.testTag("$GARDEN_TAG.rockets.now"))
    val steps = remember(sheet) { sheet.steps(BURNS) }
    val long = remember(steps) { steps.sumOf { it.ms } }
    val there by remember(now, long) { derivedStateOf { now.value?.lit?.let { it < long } == true } }
    if (!there) return
    val pictures = remember(sheet) { Pictures(sheet) }
    val (x, y) = sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())
    val size = with(LocalDensity.current) { (sheet.size * fit.pixel).toDp() }
    // ⚠ BY THE SAME CLOCK as what goes up from there: by its own it would stand there still as that is on its way.
    Canvas(Modifier.offset { IntOffset(across(at.first - x), down(at.second - y)) }.requiredSize(size).testTag("$GARDEN_TAG.rockets.lit")) {
        val step = now.value?.lit?.let { steps[steps.on(it).first] } ?: return@Canvas
        drawImage(pictures[step.frame], dstSize = IntSize(sheet.size * fit.pixel, sheet.size * fit.pixel), filterQuality = FilterQuality.None)
    }
}

/**
 * This [ground], or for as long as the old ones are down there with it, or its rockets burn, that on which this has begun: all of them
 * go to its end there, and only then the buddy has something else to do.
 */
@Composable
internal fun GardenStroll.ends(ground: GardenGround): GardenGround {
    val once by remember(this) { combine(feast, rockets) { feast, rockets -> feast != null || rockets != null }.distinctUntilChanged() }.collectAsState(feast.value != null || rockets.value != null)
    val last = remember(this) { arrayOf(ground) }
    if (!once) last[0] = ground
    return last[0]
}

// ------------------------------------------------------------ on Sundays

/** The generation of the old one that this is, of those who play with the buddy. Null: it is something else. */
internal val GardenWith.old: Int? get() = if (id.startsWith(OLD)) id.removePrefix(OLD).toIntOrNull() else null
private const val OLD = "old-"

/** One of the old ones that play, and [at] which place. */
internal class Player(val generation: Int, val at: Pair<Int, Int>, val sheet: BuddySheet)

/**
 * The buddy and those who play music with it. They stay at that whatever somebody does with the buddy meanwhile, and wherever that is put
 * down.
 *
 * @param players those whose pictures are here, and [all] the columns of all of them, which are known before that
 */
internal class Band(val there: There, val players: List<Player>, val all: IntRange)

/** Null: there is none. */
internal fun GardenState.band(): Band? {
    val on = garden?.busy?.takeIf { it.does == GardenBusy.PLAYS && whereabouts() == Whereabouts.Home } ?: return null
    val at = on.at?.place() ?: return null
    val old = on.things.mapNotNull { thing -> Triple(thing.old ?: return@mapNotNull null, thing.at.place() ?: return@mapNotNull null, things[thing.id]) }
    val columns = old.map { (_, place) -> place.first } + at.first
    return Band(
        There(on, at, things), old.mapNotNull { (generation, place, sheet) -> sheet?.let { Player(generation, place, it) } },
        columns.min() - GardenStroll.BODY..columns.max() + GardenStroll.BODY,
    )
}

/** The old ones who play, [all] of them, each where it stands. A press pets one, and [onPress] hears which that was. */
@Composable
internal fun GardenView.Players(all: List<Player>, name: (Int) -> String, shade: String, ring: Color, playing: StateFlow<Boolean>, onPress: (Int) -> Unit) {
    for (one in all) key(one.generation) {
        val at = remember(one.at) { { GardenSpot(one.at.first, one.at.second) } }
        Old(one.sheet, at, name(one.generation), waits = true, shade, ring, playing, tag = "$GARDEN_TAG.with.$OLD${one.generation}") { onPress(one.generation) }
    }
}

/** What is heard of the [tune] they play, once it is here. Null: nothing yet, or they play none. */
@Composable
internal fun heardOf(tune: String?, keeper: GardenKeeper, visit: GardenVisit): GardenMusic? {
    LaunchedEffect(tune, keeper, visit) {
        if (tune == null || visit.music?.id == tune) return@LaunchedEffect
        keeper.work(tune)?.work?.let { work -> withContext(Dispatchers.Default) { GardenMusic.of(work) } }?.let { visit.music = it }
    }
    return visit.music?.takeIf { it.id == tune }
}
