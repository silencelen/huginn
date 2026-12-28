package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BirthWords
import com.silencelen.huginn.ui.BuddyNotNow
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenWords

/*
 * What can be done with the buddy, as the bubbles that come up round it.
 */

/** Which of them are there. Null for this is the first ones; each of these leads back to where it came [from]. */
enum class BubblePart(val from: BubblePart? = null) {
    PLAY, TREAT, CLOTHES, THINGS, FAMILY(THINGS), MORE
}

/**
 * Something that is for this device alone, such as whether its sounds are heard here: all it says in [words], and in a word or two
 * the [name] that stands under its [picture].
 */
class BuddyOwn(val words: String, val name: String, val picture: String, val press: () -> Unit)

/**
 * All of the bubbles there are for [view]'s buddy now, by the part they are in. The first ones are always the same five, in their
 * order, whatever it is at: what is not possible now is there too, and says why ([Bubble.whyNot]).
 *
 * @param go to another part of them
 * @param done they have done their work, and go
 * @param asks what it would like to know, and [news] something it has just made, for a look at that
 * @param things what is its own and can be looked at from here, and [family] those who were before it
 * @param clothes what else there is for its clothes, and [more] for all the rest
 * @param here what is this device's own, or leads to that
 * @param games what there is to be played with it where it is, for whoever knows that better than [view]
 * @param noPlay why nobody can play with it on this device at all. Null: they can.
 * @param garden the way to its garden, for whoever is not there. Its egg has a button of its own there.
 */
fun buddyBubbles(
    view: BuddyView, verbs: BuddyVerbs, minutesLeftToday: Int, go: (BubblePart?) -> Unit, done: () -> Unit,
    asks: Bubble? = null, news: Bubble? = null, things: List<Bubble> = emptyList(), family: List<Bubble> = emptyList(), clothes: List<Bubble> = emptyList(), more: List<Bubble> = emptyList(),
    here: List<BuddyOwn> = emptyList(), games: List<GardenGame.Kind>? = null, noPlay: String? = null, garden: Bubble? = null,
): Map<BubblePart?, List<Bubble>> {
    val buddy = view.buddy ?: return mapOf(null to emptyList())
    val offers = buddyOffers(view, verbs, minutesLeftToday, games)
    // It can be petted and dressed again and again. After all else there is something to be seen of it, and nothing in the way of that.
    fun of(vararg parts: BuddyPart, stays: Boolean = false) = offers.filter { it.part in parts }.map { Bubble(it.id, it.name, it.picture, it.words) { if (!stays) done(); it.press() } }
    val hatch = of(BuddyPart.ITSELF).filter { it.id == HATCH }
    val poke = of(BuddyPart.ITSELF, stays = true).filter { it.id != HATCH }
    val own = here.mapIndexed { n, it -> Bubble("here.$n", it.name, it.picture, it.words) { done(); it.press() } }
    // One that naps looks at a ball, and does not hide: that is there, for later.
    val hide = GardenGame.Kind.HIDE
    val play = of(BuddyPart.PLAY).let { all ->
        if (all.none { it.id == GardenGame.Kind.BALL.wire } || all.any { it.id == hide.wire } || games != null) all
        else all.take(1) + Bubble(hide.wire, GardenWords.game(hide), pictureOf(hide), GardenWords.play(hide), whyNot = BuddyNotNow.TIRED) {} + all.drop(1)
    }
    val full = BuddyNotNow.treat(view)
    val treats = TREATS.map { (size, picture) -> Bubble(size, GardenWords.called(size), picture, "Give a $size", whyNot = full) { if (view.warnings?.get(size) == null) go(null); verbs.treat(size) } }
    // All it has, always in the same place. What it wears comes off with a press.
    val pieces = (buddy.wardrobe + listOfNotNull(buddy.dressed)).distinct().map { id ->
        val on = id == buddy.dressed
        Bubble("wear.$id", GardenWords.called(id), "wear $id", (if (on) "Take off " else "Wear ") + GardenWords.piece(id), worn = on) { verbs.dress(id.takeIf { !on }) }
    }
    val parts = mapOf(
        BubblePart.PLAY to play,
        BubblePart.TREAT to treats,
        BubblePart.CLOTHES to pieces + clothes,
        BubblePart.FAMILY to family,
        BubblePart.THINGS to things + listOfNotNull(Bubble("family", "Family", "heart", "Those who were before it") { go(BubblePart.FAMILY) }.takeIf { family.isNotEmpty() }),
        BubblePart.MORE to more + of(BuddyPart.QUIET) + poke + own,
    ).filterValues { it.isNotEmpty() }
    fun leads(to: BubblePart, name: String, picture: String, says: String, why: String?) = Bubble(to.name.lowercase(), name, picture, says, whyNot = why ?: BuddyNotNow.OVER.takeIf { to !in parts }) { go(to) }
    val first = listOf(
        leads(BubblePart.PLAY, "Play", "ball", "Play with it", (noPlay ?: BuddyNotNow.play(view)).takeIf { play.isEmpty() }),
        leads(BubblePart.TREAT, "Treat", "cookie", "Give it a treat", full),
        leads(BubblePart.CLOTHES, "Clothes", (buddy.dressed ?: buddy.wardrobe.firstOrNull())?.let { "wear $it" } ?: "hanger", "Its clothes", BuddyNotNow.NO_CLOTHES.takeIf { BubblePart.CLOTHES !in parts }),
        leads(BubblePart.THINGS, "Its things", "picture", "Its things", BuddyNotNow.NOTHING_YET.takeIf { BubblePart.THINGS !in parts }),
        leads(BubblePart.MORE, "More", "dots", "More", null),
    ) + listOfNotNull(garden, asks, news, hatch.firstOrNull().takeIf { garden == null })
    return mapOf<BubblePart?, List<Bubble>>(null to first) + parts.mapValues { (part, all) -> listOf(Bubble(BACK, "Back", "back") { go(part.from) }) + all }
}

/** Why something in that [part] of them is not possible any more: what the way there says now. */
internal fun Map<BubblePart?, List<Bubble>>.over(part: BubblePart?): String = this[null]?.firstOrNull { it.id == part?.name?.lowercase() }?.whyNot ?: BuddyNotNow.OVER

/**
 * What it has made, by the [houses] that is in, and its diary (null), for whoever is somewhere else: a press goes [to] that. Null: the
 * server has not said yet which there are. Then each has its place, and is possible as soon as it is known to be there.
 */
fun itsThings(houses: Set<String>?, to: (house: String?) -> Unit): List<Bubble> =
    HOUSES.filter { (house) -> houses == null || house in houses }.map { (house, name, picture) -> Bubble(house, name, picture, "Its ${name.lowercase()}", whyNot = BuddyNotNow.LOOKS.takeIf { houses == null }) { to(house) } } + Bubble("diary", "Diary", "book", GardenWords.DIARY) { to(null) }

/** The way to its birth certificate, for a buddy that has one. */
fun birthBubble(press: () -> Unit): Bubble = Bubble("birth", "Birth", "birth", BirthWords.TITLE, press = press)

/** The houses with something of its own in them: what that is, and the picture for it. */
internal val HOUSES = listOf(
    Triple("art-museum", "Paintings", "painting"), Triple("library", "Texts", "page"), Triple("music-hall", "Tunes", "tune"), Triple("travel-museum", "Postcards", "postcard"),
)

private const val HATCH = "hatch"
