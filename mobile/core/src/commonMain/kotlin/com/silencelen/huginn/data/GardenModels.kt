package com.silencelen.huginn.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/*
 * The garden (`/v1/garden`): everybody this server's buddies have been, and what they have made.
 *
 * Painted by the server like the buddy itself, and read here in the same way: every field defaulted, and the
 * words the daemon picks from kept as strings. A house or a kind of work this client has never heard of still
 * stands where it stands, and only has no words of its own here.
 */

@Serializable
data class Garden(
    /** The eldest first. The last one is the buddy itself, once it has hatched. */
    val family: List<GardenKin> = emptyList(),
    /** What was made and has not been seen in its house yet, the oldest first. */
    val news: List<GardenNews> = emptyList(),
    /** Its last days, the eldest first. The one that goes on now has no kind yet. */
    val days: List<GardenDay> = emptyList(),
    /** What the family has found and brought home, the first first. */
    val home: List<GardenThing> = emptyList(),
    /** The trip the buddy is on. Null: it is at home. */
    val outing: GardenOuting? = null,
    /** What it is at at home. Null: nothing, or this server has no word of it. */
    val busy: GardenBusy? = null,
    /** What lies there of what it has got up to by itself, or stands there from one day to the next. */
    val left: List<GardenLeft> = emptyList(),
    /** What it has over it for as long as it rains, wherever it is out on the grass. Null: nothing. */
    val over: GardenOver? = null,
    /** What it has built there, or has begun to. */
    val builds: List<GardenBuilt> = emptyList(),
    /** What it brought home from those, the eldest first. */
    val finds: List<GardenFind> = emptyList(),
    /** What it has to tell of the last one, and nobody has heard yet. */
    val story: GardenStory? = null,
    /** What moves out there by itself just now. */
    val moving: List<GardenMoving> = emptyList(),
    /** What is on the buddy's mind today, by the names of their pictures. */
    val thoughts: List<String> = emptyList(),
    val egg: GardenEgg? = null,
    /** The generation that has just handed over to its child, and is down there with it until somebody has seen it climb to its nest. */
    val handover: Int? = null,
    /** The buddy has grown, and nobody has seen that here yet. */
    val party: GardenGrowth? = null,
    /** They met on this day of the year, and have not had the cake for that yet. */
    val cake: GardenYears? = null,
    /** There are lanterns for the buddy to light now. */
    val lights: Boolean = false,
    val guests: List<GardenGuest> = emptyList(),
    /** What there is on its washing line. Null: it has no clothes yet. */
    val clothes: GardenClothes? = null,
    val today: GardenToday = GardenToday(),
    /** In how many milliseconds from this answer there are fireworks, and in how many they are over. Null: there are none soon. */
    val fireworks: List<Long>? = null,
    /** The sun goes down. Null: it is up still or it is dark, or nobody can see it for the weather. */
    val sunset: GardenSunset? = null,
    /** Stars fall tonight. Null: it is not dark, nobody can see them for the weather, or it is a night like any other. */
    val falling: GardenFalling? = null,
    /** Who looks in this evening. Null: nobody, or they have left. */
    val huginn: GardenHuginn? = null,
    /** An old one can tell something now. */
    val telling: GardenTelling? = null,
    /** What the buddy has to light for something large that was done. */
    val rockets: GardenRockets? = null,
    val sheets: GardenKeys = GardenKeys(),
    /** What is behind the doors, by house, by shelter, and up the ladder in a house. What is not here cannot be gone into. */
    val rooms: Map<String, GardenRoom> = emptyMap(),
)

/** One [day] of its life, such as `2026-12-22`: what there was of each of these, and what [kind] of day that made it. */
@Serializable
data class GardenDay(
    val day: String = "",
    val kind: String? = null,
    val turns: Double = 0.0,
    val sessions: Double = 0.0,
    /** Test runs that failed, and how often tests passed that had. */
    val reds: Double = 0.0,
    val mends: Double = 0.0,
    val visits: Double = 0.0,
    val pets: Double = 0.0,
    val late: Double = 0.0,
    /** What was played with it: the ball, hide and seek, and that it was picked up; and the treats it was given. */
    val balls: Double = 0.0,
    val finds: Double = 0.0,
    val lifts: Double = 0.0,
    val fed: Double = 0.0,
    /** The same where it was on a trip: its kite flown, something roasted, stones skipped, and treasures found. */
    val kites: Double = 0.0,
    val roasts: Double = 0.0,
    val stones: Double = 0.0,
    val digs: Double = 0.0,
    /** So often the best of those stones hopped, and so many of the sweets were golden, and burnt. */
    val hops: Double = 0.0,
    val golden: Double = 0.0,
    val burnt: Double = 0.0,
    val works: Double = 0.0,
    /** What its person has finished, and put away. */
    val projects: Double = 0.0,
    val feasts: Double = 0.0,
    val births: Double = 0.0,
    /** In minutes. */
    val storm: Double = 0.0,
    val fog: Double = 0.0,
    /** The same of the weather in the town the garden is in. */
    val rain: Double = 0.0,
    val snow: Double = 0.0,
    /** What the buddy wrote of it in its diary, and the name of the one that did where that was not the one there is now. */
    val line: String? = null,
    val by: String? = null,
    /** What a special day is called, such as `Christmas Day`, and how many years before it they had met, if that was on this day. */
    val name: String? = null,
    val years: Int = 0,
    /** On this day it made up its mind to go on a trip, and on this one it told of the last. */
    val goes: GardenGoes? = null,
    val story: String? = null,
)

/** Where [to] it was going to go, by the server's word for that, and [why], in its own words. */
@Serializable
data class GardenGoes(val to: String = "", val why: String? = null)

/**
 * Its clothes on the line.
 *
 * @property at where the buddy stands when it puts something on
 * @property pieces all it has, in the order in which they hang
 */
@Serializable
data class GardenClothes(val at: List<Int> = emptyList(), val pieces: List<GardenPiece> = emptyList())

/** One of them, by the server's word for it: its place [at] the rope, and the key of its [sheet]. The one that is [worn] does not hang there, and has its place still. */
@Serializable
data class GardenPiece(val id: String = "", val at: List<Int> = emptyList(), val sheet: String = "", val worn: Boolean = false)

/** What today is called, where it is a special day, and how many years ago today they met: 0 on any other day. */
@Serializable
data class GardenToday(val name: String? = null, val years: Int = 0)

/** So many [years] ago they met. There is a cake for that: the generations that come down for it, the youngest first, and whether it is time for it [now]. */
@Serializable
data class GardenYears(val years: Int = 0, val old: List<Int> = emptyList(), val now: Boolean = false)

/** Something that was brought home on [day], [by] the one of that [generation]: its [name] in words, such as `a lantern`, and whether it is in its corner. */
@Serializable
data class GardenThing(val thing: String = "", val name: String = "", val day: String = "", val generation: Int = 0, val by: String? = null, val placed: Boolean = false)

/**
 * A trip of its own: on foot to another land, where it stays for some days.
 *
 * @property seq which one it is
 * @property to the land, by the server's word for it, and [shelter] the room it has there
 * @property why it goes, in its own words
 * @property day which day of it this is, from 1 on. 0: it has not left yet.
 * @property now it can be seen leaving at this moment, or coming home
 * @property does what it does there just now. Null: it is not there, or it can be seen coming home.
 * @property inside it is in its room there: it sleeps, or a storm goes over
 * @property at where it does that, and whether it looks to the [right]. [things] are there with it, in the order they are painted.
 * @property wind how much there is of that, from 0 to 2, and the [tune] it plays on its guitar, by the id of that work
 * @property way where it goes along by itself, over and over, as with its surfboard or on its skis. None: it stays at its place.
 * @property games what somebody who is there with it can play with it now
 */
@Serializable
data class GardenOuting(
    val seq: Long = 0, val to: String = "", val shelter: String = "", val phase: String = "", val why: String? = null, val day: Int = 0, val now: Boolean = false,
    val does: String? = null, val inside: Boolean = false, val at: List<Int>? = null, val right: Boolean = false, val things: List<GardenWith> = emptyList(),
    val wind: Int = 0, val tune: String? = null, val way: List<GardenLeg> = emptyList(), val games: List<GardenToy> = emptyList(),
) {
    /** It is away from home: not while it stands there still with its bundle. */
    val isOut: Boolean get() = phase != PACKED

    companion object {
        const val PACKED = "packed"
        const val THERE = "there"
        const val BACK = "back"

        /** It goes about and looks for things. All else it [does] in one place. */
        const val LOOKS = "look"
        const val SLEEPS = "sleep"
    }
}

/**
 * What the buddy is at at home, where it builds something: all of that as on a trip ([GardenOuting]). It is there and nowhere else
 * meanwhile.
 *
 * @property does what that is, by the server's word for it
 * @property by the foot of a ladder, on the grass: it goes there first, and straight up that to where it is [at], and comes down
 *   the same way. Null: there is none.
 * @property inside where it is in one of its houses: then [at] is before the door of that. Null: it is out of doors.
 * @property tune the work it plays there. Null: none.
 * @property scene how that goes, where it is something it gets up to by itself: that is to be seen then in place of its [things] and
 *   its [way]. Null: it is something else.
 */
@Serializable
data class GardenBusy(
    val does: String = "", val at: List<Int>? = null, val right: Boolean = false, val by: List<Int>? = null,
    val things: List<GardenWith> = emptyList(), val way: List<GardenLeg> = emptyList(), val inside: GardenInside? = null, val tune: String? = null,
    val scene: GardenScene? = null,
) {
    /** It is at a window of the house it is in, and hears what is out there. Else it is on a rug in there. */
    val atWindow: Boolean get() = does == WATCHES || does == LOOKS

    companion object {
        /** It plays music with the old ones: each of those is one of its [things]. */
        const val PLAYS = "plays"

        /** It tells Huginn about the day, and listens to it ([GardenHuginn.talk]). */
        const val TALKS = "talks"

        /** It looks out of a window of its library while it rains. */
        const val WATCHES = "watches"

        /** It looks out of a window of one of its houses with its spyglass. */
        const val LOOKS = "looks"

        /** What it gets up to by itself in one of its houses: all its books in a row, and a tent of its blankets. It leaves that for whoever would like to play with it. */
        val LEAVES = setOf("books", "hideout")
    }
}

/**
 * Its place in a [room] ([Garden.rooms]): its feet are [at] a column, counted from the left end of all the parts of that, and a row. What it
 * [thinks] of there is in a cloud over its head, by the name of that picture.
 */
@Serializable
data class GardenInside(val room: String = "", val at: List<Int> = emptyList(), val thinks: String? = null)

/**
 * Its umbrella, by the key of its [sheet]: that has a clip for a buddy that stands and one for a buddy that walks. Its foot goes [at] so many
 * columns and rows from the buddy's feet, while that looks to the left, and it is behind the buddy.
 */
@Serializable
data class GardenOver(val sheet: String = "", val at: List<Int> = emptyList())

/**
 * Huginn, an old raven, looks in for an evening: it sits there beside its lantern, and it and the buddy tell each other about the day.
 *
 * @property day the evening that is
 * @property now it comes only as soon as somebody looks. Else it sits there.
 * @property at where its feet are then, and its [lamp] stands
 * @property talk what the two say, one after the other, and what that [says] in words
 * @property sheet the key of its pictures, and [far] that of those of it far off
 */
@Serializable
data class GardenHuginn(
    val day: String = "", val now: Boolean = false, val at: List<Int> = emptyList(), val lamp: GardenLamp = GardenLamp(), val talk: List<GardenSaid> = emptyList(), val says: String = "",
    val sheet: String = "", val far: String = "",
)

/** Its lantern, with its foot [at] a place of the garden: the key of its [sheet]. */
@Serializable
data class GardenLamp(val at: List<Int> = emptyList(), val sheet: String = "")

/** What one of the two says, by the server's word for [who] that is: the sign for it, by the [id] of its picture. */
@Serializable
data class GardenSaid(val who: String = "", val id: String = "") {
    companion object {
        const val HUGINN = "huginn"
        const val BUDDY = "buddy"
    }
}

/**
 * The sky has turned red [from] so many milliseconds before this answer on, as less than nothing, and it is dark [to] so many after it.
 * Meanwhile the sun goes down, in more than one place of the garden: the key of its [sheet].
 */
@Serializable
data class GardenSunset(val from: Long = 0, val to: Long = 0, val suns: List<GardenSun> = emptyList(), val sheet: String = "")

/** Where its middle is [at] as the sky turns red, and how many rows further [down] once it is dark. */
@Serializable
data class GardenSun(val at: List<Int> = emptyList(), val down: Int = 0)

/** Stars fall, those of [name]: from one to the next it is as long as [every] says, at least and at most, in milliseconds. The key of their [sheet]. */
@Serializable
data class GardenFalling(val name: String = "", val every: List<Long> = emptyList(), val sheet: String = "")

/** Something it builds at home: its [name], such as `Its lookout`, and what there is to say of that by now, in a sentence or two. */
@Serializable
data class GardenBuilt(val id: String = "", val name: String = "", val says: String = "")

/**
 * Something that is there with it, with its foot [at] a place of the garden, in [front] of it or behind it: the key of its [sheet].
 *
 * @property held it has that in its hands: it is only there while the buddy is at its place
 * @property rides the stretches of its way (the first is 0) on which this goes along with it, and is there only then. [at] is
 *   so far from its feet, while it looks to the left. None: this stands where it stands.
 */
@Serializable
data class GardenWith(val id: String = "", val at: List<Int> = emptyList(), val front: Boolean = false, val held: Boolean = false, val rides: List<Int> = emptyList(), val sheet: String = "") {
    companion object {
        /** Something burns there, in a ring of stones or in a hearth. */
        const val FIRE = "fire"
    }
}

/**
 * Something the buddy gets up to by itself. Nobody can start that: whoever looks comes upon it.
 *
 * All of it goes by the time of its [way], which it goes along over and over: each of its [things] keeps time with that.
 *
 * @property seq another one each time: whoever has come upon it once does not come upon it again
 * @property still where nothing is to move all of it is as it is so many milliseconds after its beginning
 * @property room the house it is in: all places are columns and rows of that room then ([GardenInside.at]). Null: it is out of doors.
 */
@Serializable
data class GardenScene(
    val seq: Long = 0, val still: Long = 0, val room: String? = null, val way: List<GardenLeg> = emptyList(), val things: List<GardenProp> = emptyList(), val found: GardenFound? = null,
)

/**
 * What it has with it for that, by the key of its [sheet], with its foot [at] a column and a row. It is painted over the buddy, or not ([front]).
 *
 * @property only it is there only while the buddy is at that, such as its shadow: not while that is found, or somewhere else
 * @property goes its place is told from the one where the buddy is on the ground
 */
@Serializable
data class GardenProp(val id: String = "", val at: List<Int> = emptyList(), val front: Boolean = false, val only: Boolean = false, val goes: Boolean = false, val sheet: String = "")

/** What it does once when somebody comes upon it: it goes this [way], and [says] that, or nothing. Its things are as at [rest] meanwhile, and from there it goes on. */
@Serializable
data class GardenFound(val says: String? = null, val rest: Long = 0, val way: List<GardenLeg> = emptyList())

/** What lies there still, by the key of its [sheet], with its foot [at] a column and a row of the garden, or of a [room] ([GardenScene.room]). What that is it [says] in words. */
@Serializable
data class GardenLeft(val id: String = "", val at: List<Int> = emptyList(), val room: String? = null, val says: String = "", val sheet: String = "")

/** A stretch of the way it goes along by itself: from [at] it is where the next one begins after [ms], and in the middle of that so many pixels [up] in the air. By this [clip]. */
@Serializable
data class GardenLeg(val at: List<Int> = emptyList(), val ms: Long = 0, val up: Int = 0, val clip: String = "now", val high: Int = 0, val right: Boolean? = null)

/**
 * What somebody can play with it on its trip, by the server's word for that game ([id]), with the keys of the [sheets] it takes.
 *
 * @property at where the buddy is for that, and whether it looks to the [right]. [things] are there then.
 * @property roam the columns it can run along
 * @property hops where a stone can touch the water, one after the other
 * @property area the columns and the rows in which there is something to be dug up
 */
@Serializable
data class GardenToy(
    val id: String = "", val at: List<Int> = emptyList(), val right: Boolean = false, val roam: List<Int> = emptyList(), val hops: List<List<Int>> = emptyList(), val area: List<List<Int>> = emptyList(),
    val things: List<GardenWith> = emptyList(), val sheets: Map<String, String> = emptyMap(),
)

/** Something that moves out there by itself, such as the sails of the mill or a boat: with its foot [at] a place of the garden it plays this [clip] of its [sheet] over and over. */
@Serializable
data class GardenMoving(val id: String = "", val clip: String = "now", val at: List<Int> = emptyList(), val sheet: String = "")

/** Something it found on its trip number [n] and brought home: its [name] in words, such as `a shell`, [by] whom it was found, and whether it is in its place. */
@Serializable
data class GardenFind(
    val n: Long = 0, val find: String = "", val name: String = "", val to: String = "", val day: String = "", val generation: Int = 0, val by: String? = null, val placed: Boolean = false,
)

/**
 * What it has to tell of its trip number [seq]: in words, and in [clouds] over its head, by the names of their pictures. The
 * generations that come down from the tree to listen, the youngest first, and whether it is time for it [now].
 */
@Serializable
data class GardenStory(val seq: Long = 0, val to: String = "", val text: String = "", val clouds: List<String> = emptyList(), val old: List<Int> = emptyList(), val now: Boolean = false)

/** The egg that lies there. It can hatch from [hatchesAt] on, and until then its parent tells it of these works, the last one last. */
@Serializable
data class GardenEgg(val laidAt: Long = 0, val hatchesAt: Long = 0, val told: List<String> = emptyList())

/**
 * The buddy has grown [from] one stage [to] another ([Buddy.stage]), and there is a party for that: the generations that
 * come down from the tree for it, the youngest first, and whether it is time for it [now]. Until then it is as small out
 * there as it was.
 */
@Serializable
data class GardenGrowth(val from: String = "", val to: String = "", val old: List<Int> = emptyList(), val now: Boolean = false)

/** Somebody who comes by: about the column [x] and the row [y] of the garden, by a clip of its [kind]. */
@Serializable
data class GardenGuest(val kind: String = "", val x: Int = 0, val y: Int = 0)

@Serializable
data class GardenKin(
    val generation: Int = 0,
    val name: String = "",
    val living: Boolean = false,
    val bornAt: Long = 0,
    val retiredAt: Long? = null,
    /** How many things it has made, and how many days there are in its diary. */
    val works: Int = 0, val diary: Int = 0,
    /** What it wrote to the one that came after it. Null: it is there itself still, or left none. */
    val letter: String? = null,
    /** The name it gave that one. Null: it is there itself still, or left that to the egg. */
    val heir: String? = null,
) {
    /** There is something in a book of it. */
    val hasBook: Boolean get() = works > 0 || diary > 0
}

/** A work nobody has seen in its house yet. Once the buddy has [carried] it there a flag is up on that. From a [trip] it comes home with it. */
@Serializable
data class GardenNews(val id: String = "", val building: String = "", val carried: Boolean = false, val trip: Boolean = false)

/**
 * The names of the pictures to show now, as in [BuddySheetKeys]: the garden's, a flag's, each elder's by its generation,
 * that of what is round the egg, the guests' and that of the one that hands over. For a party: the buddy as it was
 * [before] it grew, and the [old] ones down on the grass. What it has over its shoulder when it comes home from a journey.
 * The [cake], a [lantern] that is lit, and its [rockets]. And what it is played with: its [ball], a [bush], and the buddy itself as
 * somebody has [lifted] it. And of the rooms it has on its trips: it in its [bed] there, and the [fire] that burns in one.
 * Null: there is no use for it now.
 */
@Serializable
data class GardenKeys(
    val garden: String = "", val flag: String = "", val elders: Map<String, String> = emptyMap(), val cosy: String? = null, val guests: String? = null, val parent: String? = null,
    val before: String? = null, val old: Map<String, String> = emptyMap(), val bundle: String? = null,
    val cake: String? = null, val lantern: String? = null, val ball: String? = null, val bush: String? = null, val lifted: String? = null,
    val bed: String? = null, val fire: String? = null, val rockets: String? = null,
)

/** A room: pictures side by side, known by their keys, from the eldest work to the newest. */
@Serializable
data class GardenRoom(
    /** The columns of each of them. */
    val wide: Int = 0,
    /** The number of the first of its [parts], which each of them keeps for good: the eldest of a house go up into its attic. */
    val from: Int = 0,
    val parts: List<String> = emptyList(),
    /** The column of the newest work, counted from the first part's left, and the one the room is walked to. */
    val newest: Int = 0,
    val end: Int = 0,
)

/**
 * What a garden in layers has behind it (`?of=garden&layers=1`), the furthest away first. Its pictures are in the garden's own pixels;
 * where they go is for [com.silencelen.huginn.ui.goes] and its like.
 */
@Serializable
data class GardenBehind(
    /** A few columns of the sky from the top of the garden down to the grass, which go on beside themselves. */
    val sky: GardenPicture = GardenPicture(),
    val stars: GardenStars? = null,
    /** One of these at most, with its light round it, and its middle at its foot. */
    val moon: GardenPicture? = null,
    val sun: GardenPicture? = null,
    /** A rainbow: its foot is under the middle of it. */
    val bow: GardenPicture? = null,
    val clouds: GardenClouds? = null,
    /** Hills, mountains and the sea. */
    val far: List<GardenFar> = emptyList(),
    /** The way of the moon on the water. */
    val way: GardenPicture? = null,
)

/** The stars over [wide] columns, after which they come again: for each colour the column and the row of each, one after the other. */
@Serializable
data class GardenStars(val wide: Int = 0, val at: Map<String, List<Int>> = emptyMap())

/** The clouds over [wide] columns, after which they come again. */
@Serializable
data class GardenClouds(
    val wide: Int = 0,
    /** So many columns they go on in a second by themselves, and by such a share of the way somebody goes along they stay behind the land. */
    val goes: Float = 0f,
    val lags: Float = 0f,
    val pictures: List<GardenPicture> = emptyList(),
    /** The number of its picture, and the column and the row of its foot. */
    val at: List<List<Int>> = emptyList(),
)

/** Something that is far off: [rows] are [tall] strings of [wide] letters, more columns of it than one sees at a time. */
@Serializable
data class GardenFar(
    /** Its first column is this one of the garden, and its first row that one, while column [rests] is in the middle of a view. */
    val from: Int = 0,
    val top: Int = 0,
    val rests: Int = 0,
    /** It stays behind the land by such a share of the way from there. */
    val lags: Float = 0f,
    /** The columns of the garden, from and to, of which a view shows none without it. */
    val covers: List<Int> = emptyList(),
    /** From and to which column of the garden it is to be seen, from the third of these, a row, on down. */
    val seen: List<Int> = emptyList(),
    /** It goes no further to the left than this. */
    val least: Int? = null,
    /** Where there is water in it, the first row of that in the garden, or 0, for each of its columns. */
    val water: List<Int> = emptyList(),
    /** Of what [moves][Garden.moving] in the garden these are on it, by their ids: they go along with it, and not with the land. */
    val carries: List<String> = emptyList(),
    val wide: Int = 0,
    val tall: Int = 0,
    val palette: Map<String, String> = emptyMap(),
    val rows: List<String> = emptyList(),
)

/** The same thing in another shape: what is not as in the [GardenPicture] it comes with. */
@Serializable
data class GardenKind(val palette: Map<String, String> = emptyMap(), val rows: List<String> = emptyList(), val leaves: List<String> = emptyList())

/**
 * `GET /v1/buddy/sheet?of=garden` and `?of=room`: a picture somebody goes along, and what in it is where.
 * [rows] are [tall] strings of [wide] letters, each a colour of [palette]. A small one, such as that of a postcard,
 * has no more than those.
 */
@Serializable
data class GardenPicture(
    val key: String = "",
    val night: Boolean = false,
    /** Its sky is red: the sun goes down. */
    val dusk: Boolean = false,
    /** `spring`, `summer`, `autumn`, [WINTER], or [BARE]. */
    val season: String = "",
    val wide: Int = 0,
    val tall: Int = 0,
    /** The first row of the ground. */
    val line: Int = 0,
    /** So many rows stay at the top of a view, whatever it leaves out below them. */
    val crown: Int = 0,
    /** A column of a room's part with nothing before the wall and the floor: what there is to show of one that is not here yet. */
    val bare: Int = 0,
    /** The first row and the last one that have to be seen. */
    val seen: List<Int> = emptyList(),
    /** Up to this row there is something to be seen in the air now and then: a view that is high enough has that in it. Null: this server does not say. */
    val flies: Int? = null,
    /** The columns a view goes along, and the rows the buddy walks on, both from and to. */
    val walk: List<Int> = emptyList(),
    val floor: List<Int> = emptyList(),
    /** Where the buddy is when it has not gone anywhere, and where an egg lies: the column, and the row of its feet. */
    val stand: List<Int> = emptyList(),
    /** The columns it goes about in on a trip, from and to. */
    val roam: List<Int> = emptyList(),
    val egg: List<Int> = emptyList(),
    /** Where its ball lies. */
    val ball: List<Int> = emptyList(),
    /** The foot of the tree that has the nest of the youngest elder. */
    val tree: List<Int> = emptyList(),
    /** There are flags up for a party. */
    val party: GardenSeats? = null,
    /** There is a cake to be had. */
    val cake: GardenSeats? = null,
    /** Where it tells of its trips, and those who listen sit. */
    val tells: GardenSeats? = null,
    /** The other way round: where it sits when an old one tells something, and that one, the first, and those who listen with it. */
    val hears: GardenSeats? = null,
    /** Those that hang there and are to be lit, from the left to the right. */
    val lanterns: List<GardenLantern> = emptyList(),
    /** Of a bush: the light and the dark colour of its leaves. */
    val leaves: List<String> = emptyList(),
    /** Of a bush too: others to stand beside it. They are as large, and have their foot where it has its own. */
    val more: List<GardenKind> = emptyList(),
    /** Of a cloud over somebody's head: the pixel of it that goes there. Of a thing: the one that stands on the ground. */
    val foot: List<Int> = emptyList(),
    /** Where the foot of each thing goes that is not in its corner yet, and of what it brought from its trips, by [GardenFind.n]. */
    val corners: Map<String, List<Int>> = emptyMap(),
    val finds: Map<String, List<Int>> = emptyMap(),
    /** Of a part of a room: where the fire burns in it. */
    val fire: List<Int> = emptyList(),
    /** Of a part with books: each kind of binding in it, large, for the one that somebody takes out. */
    val covers: Map<String, GardenPicture> = emptyMap(),
    /** The colour of the plain ground, one for words on it, and one for the ground under its feet. */
    val ground: String = "",
    val ink: String = "",
    val shade: String = "",
    /** [STORM] or [FOG] while there is something wrong on the server. Else one of the others is what it is like in the town the garden is in. Null: what the season brings. */
    val weather: String? = null,
    val air: List<GardenAir> = emptyList(),
    /** The row in which its sky ends, for each column: what is in the sky is behind all that stands there. None by day, or where the weather hides it. */
    val sky: List<Int> = emptyList(),
    val places: List<GardenPlace> = emptyList(),
    val palette: Map<String, String> = emptyMap(),
    val rows: List<String> = emptyList(),
    /** What is painted behind it, where there is nothing in it: the sky, and what is far off. Null: all of that is in it. */
    val behind: GardenBehind? = null,
) {
    companion object {
        /** It lies under snow. A winter without any is [BARE]: the trees are, and the grass is brown. */
        const val WINTER = "winter"
        const val BARE = "bare"
        const val STORM = "storm"
        const val FOG = "fog"
        const val RAIN = "rain"

        /** It rains while the sun is out. */
        const val SHOWER = "shower"
        const val SNOW = "snow"
        const val MIST = "mist"

        /** There are clouds, and nothing comes of them. */
        const val GREY = "grey"

        /** It rains in the town the garden is in. A [STORM] is something else: there something is wrong on the server. */
        fun rains(weather: String?): Boolean = weather == RAIN || weather == SHOWER
    }
}

/**
 * Where the buddy stands [at] its party, and where those who come down for that sit, the first of them first. Of a cake it
 * is where that goes, and the buddy has its [stand] beside it.
 */
@Serializable
data class GardenSeats(val at: List<Int> = emptyList(), val seats: List<List<Int>> = emptyList(), val stand: List<Int> = emptyList())

/** A lantern that hangs from the column [x] and the row [y], by the word for its [colour]. */
@Serializable
data class GardenLantern(val x: Int = 0, val y: Int = 0, val colour: String = "")

/**
 * What falls or drifts over a picture, the furthest away first: a small picture that goes on beside itself in every
 * direction. A colour of it can have two more digits, how much it covers.
 *
 * @param by how far it goes in a second, along and down
 * @param sway how far it swings to each side of that, and the milliseconds there and back take
 * @param every more than 0: it is a stroke of lightning, there for a moment about every so many milliseconds
 */
@Serializable
data class GardenAir(
    val wide: Int = 0,
    val tall: Int = 0,
    val palette: Map<String, String> = emptyMap(),
    val rows: List<String> = emptyList(),
    val by: List<Double> = emptyList(),
    val sway: List<Double> = emptyList(),
    val every: Long = 0,
)

/**
 * Something in a picture that can be touched: the [SILO], a [HOUSE], an [ELDER] in its nest, a [THING] in its corner, the [FLOWER] of a day,
 * a [WORK], or a [LADDER]. What it has built itself: a [BUILD]. And of its trips a [SHELTER], a [FIND], and in the shelter's room a
 * [TOY] and the [BED].
 */
@Serializable
data class GardenPlace(
    val of: String = "",
    /** The house itself, or the room a ladder leads to. */
    val house: String = "",
    val generation: Int = 0,
    val id: String = "",
    val title: String = "",
    val maker: String = "",
    val x: Int = 0,
    val y: Int = 0,
    val wide: Int = 0,
    val tall: Int = 0,
    /** Of a house: the column and row where somebody goes in, and those of the roof that the pole of a flag stands on. */
    val door: List<Int> = emptyList(),
    /** What opens of that door: its first column and row, how wide and how high it is, and how high its round top. None: nothing does, or it stands open. */
    val opens: List<Int> = emptyList(),
    val flag: List<Int> = emptyList(),
    /** Of an elder: the foot of the tree its nest is in. */
    val tree: List<Int> = emptyList(),
    /** And where its name goes: the column in the middle of that, and its first row. */
    val sign: List<Int> = emptyList(),
    /** Of a tune: where each of its notes that sound is on the wall, as column, row and how many columns. They are two rows high. */
    val notes: List<List<Int>> = emptyList(),
    /** Of a book: where it is itself in its place, as column, row, how wide and how high; how it is bound ([GardenPicture.covers]); and whether it is a [POEM] or a story. */
    val book: List<Int> = emptyList(),
    val cover: String = "",
    val form: String = "",
    /** Of a flower: its day ([GardenDay.day]). */
    val day: String = "",
    val thing: String = "",
    /** The room somebody goes into there ([Garden.rooms]). */
    val shelter: String = "",
    /** At home the number of the trip it is from ([GardenFind.n]), and on a shelf its number there. */
    val n: Long = 0,
    val find: String = "",
    val toy: String = "",
    /** Which one of [Garden.builds] it is. */
    val build: String = "",
    /** Of a bed: where the foot of the picture goes of whoever sleeps in it. */
    val at: List<Int> = emptyList(),
) {
    companion object {
        const val SILO = "silo"
        const val HOUSE = "house"
        const val ELDER = "elder"
        const val WORK = "work"
        const val THING = "thing"
        const val FLOWER = "flower"
        const val LADDER = "ladder"
        const val SHELTER = "shelter"
        const val FIND = "find"
        const val TOY = "toy"
        const val BED = "bed"
        const val BUILD = "build"
        const val POEM = "poem"
    }
}

/** `GET /v1/garden/works/<id>`: a work, those next to it in its house, and the [room] of that it is in, with which part of it. */
@Serializable
data class GardenWorkView(val work: GardenWork = GardenWork(), val before: String? = null, val after: String? = null, val room: String = "", val part: Int? = null)

/** Something the family made, whole. What there is of it goes by its [kind]. */
@Serializable
data class GardenWork(
    val id: String = "",
    val at: Long = 0,
    val kind: String = "",
    val title: String = "",
    val building: String = "",
    val generation: Int = 0,
    val maker: String = "",
    /** A `text`. */
    val body: String = "",
    /** A `painting`: rows of the numbers of its colours, `.` for none. */
    val palette: List<String> = emptyList(),
    val rows: List<String> = emptyList(),
    /** A `tune`: each a pitch such as `C#4`, or `rest`, and how many sixteenths it lasts; and what it is played on. */
    val notes: List<List<JsonPrimitive>> = emptyList(),
    val instrument: String = "",
    /** A `postcard`: the journey it is from, and what it saw there. */
    val tale: String = "",
    val picture: GardenPicture? = null,
)

/** The small pictures that go in the bubbles round the buddy, by their names: `GET /v1/buddy/sheet?of=bubbles`. The [key] says which these are. */
@Serializable
data class BubblePictures(val key: String = "", val pictures: Map<String, GardenPicture> = emptyMap())
