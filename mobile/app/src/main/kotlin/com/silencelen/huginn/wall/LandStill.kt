package com.silencelen.huginn.wall

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenWay
import com.silencelen.huginn.ui.on
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.steps
import kotlinx.serialization.Serializable
import kotlin.math.abs

/*
 * The land the buddy lives in, as the phone's wallpaper has it: what of it is kept, and how the server is asked for that.
 * When it is asked is [Lands]'s, how it fills a screen [LandArt]'s, and Android's part of it [LandWallpaper]'s.
 */

/** The land as it was seen last, by day, with a red sky and by night: whichever of them there has been. */
@Serializable
internal data class LandStill(
    /** When the server said so. */
    val at: Long = 0,
    /** Whose land it is ([Lands.markOf]). */
    val of: String = "",
    /** This server has no buddy, or no garden for it: an older one, or switched off. */
    val none: Boolean = false,
    /** What the server said then of all that is in the picture but the buddy itself ([newsOf]). */
    val news: String = "",
    /** It was dark there, or its sky was [red]. */
    val dark: Boolean = false,
    val day: LandPicture? = null,
    val night: LandPicture? = null,
    val red: Boolean = false,
    val dusk: LandPicture? = null,
    /** Null: nothing is known here of the sun there. */
    val evening: LandEvening? = null,
) {
    val light: LandLight get() = if (dark) LandLight.NIGHT else if (red) LandLight.DUSK else LandLight.DAY

    /** And how light it is [then], if nothing else is known: a red sky is dark after half an hour. */
    fun lightAt(then: Long): LandLight = if (light == LandLight.DUSK && then - at >= LandHours.DUSK_MS) LandLight.NIGHT else light

    /** The picture of when it was seen last. */
    val last: LandPicture? get() = when (light) { LandLight.NIGHT -> night; LandLight.DUSK -> dusk; LandLight.DAY -> day }

    /** That for such a [light], or another one where there has been none. But a red sky is seen at no other hour, not even where there has been nothing else. */
    fun of(light: LandLight): LandPicture? = when (light) { LandLight.NIGHT -> night ?: day; LandLight.DUSK -> dusk ?: day ?: night; LandLight.DAY -> day ?: night }
}

/**
 * The part of the land where the buddy was in one light, and all that is there with it, in the order it is painted: what is
 * [behind] the buddy, that itself, and what it has before it.
 */
@Serializable
internal data class LandPicture(
    /** So many columns of it as any screen shows, from column [from] of the [all] that the server's picture has. All else in here is counted from there. */
    val land: GardenPicture = GardenPicture(),
    val from: Int = 0,
    val all: Int = 0,
    val behind: List<LandThing> = emptyList(),
    /** The buddy, or its egg, by this [clip]. Null: nobody sees it. */
    val its: BuddySheet? = null,
    val clip: String = BuddyClips.NOW,
    /** Where its feet are, and whether it looks to the right. */
    val at: List<Int> = emptyList(),
    val right: Boolean = false,
    val front: List<LandThing> = emptyList(),
    /** The column in the middle of a screen: where it is, or the house it is in. */
    val middle: Int = 0,
)

/** Something that stands still in the land: the one picture of [sheet] it has there, which is the first of its [clip], with its foot [at] a place. */
@Serializable
internal data class LandThing(
    val sheet: BuddySheet, val clip: String, val at: List<Int>, val right: Boolean = false,
    /** The buddy has it with it: where that goes, this goes too. */
    val held: Boolean = false,
)

/** So many columns of the land are kept, and so far from where they would begin for a buddy that has moved they will do for that as well. */
internal const val LAND_WIDE = 640
private const val NEAR = 100

/** What the server says of the land in few words. The same ones: the same land, with the same things in it, and the buddy at the same place. Null: it does not say. */
internal fun newsOf(view: BuddyView): String? = view.sheets.meadow?.let { "${view.family} $it ${view.lies} ${view.outing} ${view.busy} ${view.buddy?.mood?.own} ${BuddyState(view = view).asleep}" }

/** The picture of the egg that lies in the land. The first one is not there before Huginn has brought it. */
private val BuddyView.lies: String? get() = sheets.egg.takeIf { comes == null }

/**
 * Asks the server how the land is where the buddy is now: no visit, as nobody looks at the buddy for that. What [last] has
 * already is not fetched again, and where there is nothing new but the buddy itself not even the garden is asked for: then this
 * is one small question. Throws when there is no answer, or not all of it.
 */
internal suspend fun lookAtLand(client: HuginnClient, last: LandStill?, at: Long): LandStill {
    val view = client.buddy(null) ?: return LandStill(at, none = true)
    val news = newsOf(view)
    val was = last?.last
    if (last != null && was != null && news != null && last.news == news) {
        val key = view.sheets.buddy
        val same = was.its == null || was.its.key == (key ?: view.sheets.egg)
        // In the middle of something it gets up to by itself it goes on with that.
        val now = if (same) was else client.buddySheet("buddy").let { its -> if (was.clip != BuddyClips.NOW && was.clip in its.clips) was.copy(its = its) else was.copy(its = its, clip = BuddyClips.NOW, right = view.looksRight) }
        return last.copy(at = at).with(now)
    }
    val none = LandStill(at, none = true, news = news.orEmpty())
    val garden = client.garden() ?: return none
    val seen = LandAsker(client, listOfNotNull(last?.day, last?.dusk, last?.night)).picture(view, garden) ?: return none
    // How far the sun has gone down is counted from the answer. Where the sky has turned red only since that, it is dark in half an hour.
    val evening = garden.sunset?.let { LandEvening(at + it.from, at + it.to) } ?: if (seen.land.dusk) LandEvening(at, at + LandHours.DUSK_MS) else last?.evening
    return (last ?: LandStill()).copy(at = at, none = false, news = news.orEmpty(), dark = seen.land.night, red = seen.land.dusk, evening = evening).with(seen)
}

private fun LandStill.with(picture: LandPicture): LandStill = when (light) { LandLight.NIGHT -> copy(night = picture); LandLight.DUSK -> copy(dusk = picture); LandLight.DAY -> copy(day = picture) }

/** Puts a picture together. What one of [had] has is not asked for again. */
private class LandAsker(private val client: HuginnClient, private val had: List<LandPicture>) {

    suspend fun picture(view: BuddyView, garden: Garden): LandPicture? {
        val outing = garden.outing?.takeIf { it.isOut && !it.now }
        val hides = BuddyState(view = view).asleep || outing?.inside == true
        // At home it is where it builds something, while it does.
        val busy = garden.busy?.takeIf { outing == null && !hides && it.at?.place() != null }
        // What it gets up to by itself is seen in the middle of that, in place of what an older app has for it.
        val scene = busy?.scene?.takeIf { it.room == null }
        val spot = busy?.let(GardenWay::of)?.takeIf { scene != null && it.isNotEmpty() }?.let { GardenWay(it, right = busy.right).at(scene?.still ?: 0) }
        val does = spot?.let { it.x to it.y } ?: busy?.at?.place()
        val key = garden.sheets.garden
        val whole = had.firstOrNull { it.land.key == key }?.takeIf { abs(it.begins(it.from + it.home(outing?.shelter, hides, does)) - it.from) <= NEAR }
            ?: client.gardenLand().takeIf { it.paintable() }?.let { land -> LandPicture(land, all = land.wide).let { it.cut(it.begins(it.home(outing?.shelter, hides, does))) } } ?: return null
        val land = whole.land
        val stand = does?.let { (x, y) -> x - whole.from to y } ?: land.stand.place() ?: (land.wide / 2 to land.line)
        fun inIt(at: List<Int>) = at.place()?.let { (x, y) -> x - whole.from to y }?.takeIf { it.first in 0 until land.wide }
        val behind = ArrayList<LandThing>()
        // Its clothes on their line, right over the land. Of the one it wears there are the pegs, and those are in the land itself.
        for (one in garden.clothes?.pieces.orEmpty()) if (!one.worn) inIt(one.at)?.let { behind.add(one.sheet, BuddyClips.NOW, it) { client.gardenHanging(one.id) } }
        for (one in garden.moving) inIt(one.at)?.let { behind.add(one.sheet, one.clip, it) { client.gardenMoving(one.id) } }
        // The nest of one that has not climbed up yet is empty.
        for (nest in land.places) if (nest.of == GardenPlace.ELDER && nest.generation != garden.handover) garden.sheets.elders["${nest.generation}"]?.let { sheet ->
            behind.add(sheet, BuddyClips.NOW, nest.x + nest.wide / 2 to nest.y + nest.tall - 1) { client.gardenElder(nest.generation) }
        }
        // Huginn on its roof, with its lantern beside it. As long as it is still to come it is not there.
        garden.huginn?.takeIf { !it.now }?.let { raven ->
            inIt(raven.lamp.at)?.let { behind.add(raven.lamp.sheet, BuddyClips.NOW, it) { client.gardenSheet("huginn-lamp") } }
            inIt(raven.at)?.let { behind.add(raven.sheet, BuddyClips.NOW, it) { client.gardenSheet("huginn") } }
        }
        val front = ArrayList<LandThing>()
        val egg = view.lies?.let { it to (land.egg.place() ?: return@let null) }
        if (egg != null) {
            val first = view.buddy == null
            if (!first) behind.add(egg.first, BuddyClips.WAITING, egg.second) { client.buddySheet("egg") }
            garden.sheets.cosy?.let { (if (first) front else behind).add(it, BuddyClips.NOW, egg.second) { client.gardenSheet("cosy") } }
            if (first) return whole.copy(behind = behind, its = its(egg.first, "egg"), clip = BuddyClips.WAITING, at = egg.second.toList(), right = false, front = front, middle = egg.second.first)
        }
        val right = spot?.mirrored ?: view.looksRight
        // What it has left there, and what it has with it for what it is at.
        for (one in garden.left) if (one.room == null) inIt(one.at)?.let { behind.add(one.sheet, BuddyClips.NOW, it) { client.gardenOutside(one.id) } }
        for (thing in scene?.things.orEmpty()) {
            val at = thing.at.place()?.let { (x, y) -> if (thing.goes) stand.first + x to stand.second + y else x - whole.from to y } ?: continue
            (if (thing.front) front else behind).add(thing.sheet, BuddyClips.NOW, at, held = thing.only || thing.goes, on = scene?.still ?: 0) { client.gardenOutside(thing.id) }
        }
        for (thing in (outing?.things ?: busy?.things?.takeIf { scene == null }).orEmpty().takeIf { !hides }.orEmpty()) {
            // Where it goes along a way it stands at the beginning of that, with what it has with it there.
            if (thing.rides.isNotEmpty() && 0 !in thing.rides) continue
            val at = thing.at.place() ?: continue
            val with = thing.rides.isNotEmpty()
            val foot = if (with) stand.first + (if (right) -at.first else at.first) to stand.second + at.second else at.first - whole.from to at.second
            (if (thing.front) front else behind).add(thing.sheet, BuddyClips.NOW, foot, with && right, held = with || thing.held || foot == stand) { client.gardenOutside(thing.id) }
        }
        // Its umbrella is right behind it.
        garden.over?.takeIf { !hides }?.let { over ->
            over.at.place()?.let { (x, y) -> behind.add(over.sheet, BuddyClips.NOW, stand.first + (if (right) -x else x) to stand.second + y, right) { client.gardenSheet("over") } }
        }
        val its = view.sheets.buddy?.takeIf { !hides }?.let { its(it, "buddy") }
        return whole.copy(
            behind = behind, its = its, clip = spot?.clip?.takeIf { its != null && it in its.clips } ?: BuddyClips.NOW, at = listOf(stand.first, stand.second - (spot?.up ?: 0)), right = right, front = front,
            middle = whole.home(outing?.shelter, hides, does),
        )
    }

    /**
     * Where it is: the column it stands in, or the middle of the house or the [shelter] it is in, once nobody sees it any more. Where
     * it [does] something at home, that is a place in all of the land.
     */
    private fun LandPicture.home(shelter: String?, hides: Boolean, does: Pair<Int, Int>?): Int {
        val house = land.places.firstOrNull { if (shelter == null) it.of == GardenPlace.SILO else it.of == GardenPlace.SHELTER && it.shelter == shelter }
        return if (hides && house != null) house.x + house.wide / 2 else does?.let { it.first - from } ?: land.stand.firstOrNull() ?: (land.wide / 2)
    }

    /** The first column of what is kept, with [middle] in the middle of that or as near to it as the land goes. */
    private fun LandPicture.begins(middle: Int): Int = (middle - LAND_WIDE / 2).coerceIn(0, (all - LAND_WIDE).coerceAtLeast(0))

    /** So much of the land as is kept. */
    private fun LandPicture.cut(from: Int): LandPicture {
        val wide = land.wide.coerceAtMost(LAND_WIDE)
        fun List<Int>.moved() = mapIndexed { i, n -> if (i == 0) n - from else n }
        return copy(
            from = from,
            land = GardenPicture(
                key = land.key, night = land.night, dusk = land.dusk, flies = land.flies, wide = wide, tall = land.tall, line = land.line, stand = land.stand.moved(), egg = land.egg.moved(), shade = land.shade, weather = land.weather, air = land.air,
                places = land.places.filter { it.of in KEPT && it.x + it.wide > from && it.x < from + wide }.map { GardenPlace(of = it.of, generation = it.generation, shelter = it.shelter, x = it.x - from, y = it.y, wide = it.wide, tall = it.tall) },
                palette = land.palette, rows = land.rows.map { if (from < it.length) it.substring(from, minOf(from + wide, it.length)) else "" },
            ),
        )
    }

    private suspend fun its(key: String, of: String): BuddySheet = had.firstNotNullOfOrNull { p -> p.its?.takeIf { it.key == key } } ?: client.buddySheet(of)

    /** One more of them, as it is so long after it has begun, unless there is nothing to be seen of it. */
    private suspend fun MutableList<LandThing>.add(key: String, clip: String, at: Pair<Int, Int>, right: Boolean = false, held: Boolean = false, on: Long = 0, call: suspend () -> BuddySheet) {
        val sheet = asked[key] ?: held(key, clip) ?: call().also { asked[key] = it }
        val first = sheet.takeIf { it.paintable() }?.steps(clip)?.takeIf { it.isNotEmpty() }?.let { it[it.on(on).first] } ?: return
        val one = BuddySheet(sheet.key, sheet.size, sheet.palette, listOf(sheet.frames[first.frame]), mapOf(clip to listOf(listOf(0.0, first.ms.toDouble(), first.dx.toDouble(), first.dy.toDouble()))), sheet.foot)
        add(LandThing(one, clip, at.toList(), right, held))
    }

    private val asked = HashMap<String, BuddySheet>()
    private fun held(key: String, clip: String): BuddySheet? = had.firstNotNullOfOrNull { p -> (p.behind + p.front).firstOrNull { it.sheet.key == key && it.clip == clip }?.sheet }

    private companion object { val KEPT = setOf(GardenPlace.SILO, GardenPlace.SHELTER, GardenPlace.ELDER) }
}
