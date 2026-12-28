package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenFind
import com.silencelen.huginn.data.GardenKin
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.data.GardenTelling
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.data.GardenToday
import kotlin.math.roundToInt

/** The words in the garden: what its houses are called, who lived there when, and who has made what. */
object GardenWords {
    const val TITLE = "Garden"
    const val DIARY = "Its diary"
    const val NO_DIARY = "Nothing is written in it yet."

    /** Over what an old one wrote to its child, as that is called. */
    fun letterTo(child: String?): String = "Its letter to ${child?.takeIf { it.isNotBlank() } ?: "its child"}"

    /** Whose line it is, where that is not the one there is now. */
    fun writtenBy(day: GardenDay): String? = day.by?.takeIf { it.isNotBlank() }?.let { "written by $it" }

    private val HOUSES = mapOf(
        "library" to "Library", "art-museum" to "Art museum", "music-hall" to "Music hall", "travel-museum" to "Travel museum",
        "tent" to "Tent in the woods", "cabin" to "Cabin in the mountains", "hut" to "Hut by the sea",
    )

    /** `Art museum`; a house a newer server has built is called by the server's own word. */
    fun house(house: String): String = HOUSES[house] ?: house.replace('-', ' ').trim().replaceFirstChar { it.uppercase() }

    private val NTH = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth", "eleventh", "twelfth")

    fun nth(n: Int): String = NTH.getOrNull(n - 1) ?: "$n" + when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    /** `Wauvimi, the first`. */
    fun who(kin: GardenKin): String = "${kin.name}, the ${nth(kin.generation)}"

    fun works(n: Int): String = when (n) { 0 -> "no works"; 1 -> "1 work"; else -> "$n works" }

    /** What there is in the book of one: `4 works, and 7 days in its diary`. */
    fun inBook(kin: GardenKin): String {
        val days = when (kin.diary) { 0 -> return works(kin.works); 1 -> "1 day in its diary"; else -> "${kin.diary} days in its diary" }
        return if (kin.works == 0) days else "${works(kin.works)}, and $days"
    }

    /** One of its clothes, by the server's word for it, as somebody says what they do with that: `the bow`. */
    private val CLOTHES = listOf("bow", "scarf", "hat", "cap", "spectacles", "cloak", "heirloom", "circlet").associateWith { "the $it" }
    fun piece(id: String): String = CLOTHES[id] ?: id

    /** What a press on one of them does, on the line, and on the empty place of what it wears; and the way there. */
    const val PUT_ON = "Put it on"
    const val TAKE_OFF = "Take it off"

    /** What is said of the piece it has on, among all it has. */
    const val WORN = "It is wearing this"
    const val LINE = "Its washing line"
    fun worn(id: String): String = "${called(piece(id))}, which it wears"

    /** All it has made, and its diary, bound as a book: what leads to that, and what it is called. */
    const val BOOK = "Its book"
    const val BINDS = "It is being bound…"
    const val NO_BOOK = "This server binds no books. A newer huginn server does."
    /** This device has nothing that shows it. Save is the button beside that. */
    const val NOT_OPENED = "Nothing here opens it. Save keeps it."
    fun book(name: String): String = "The book of $name"

    /** `September to November · 14 works`: when it lived here, and what is left of that. */
    fun life(kin: GardenKin, nowMs: Long, fmt: TimeFormat): String =
        TimeWords.months(kin.bornAt, kin.retiredAt ?: nowMs, nowMs, fmt) + " · " + works(kin.works)

    /** `Veneiu, 9 June`. Who made it, and when; the day comes with the work itself. */
    fun by(maker: String, atMs: Long?, nowMs: Long, fmt: TimeFormat): String =
        listOfNotNull(maker.ifEmpty { null }, atMs?.takeIf { it > 0 }?.let { TimeWords.day(it, nowMs, fmt) }).joinToString(", ")

    /** `On a game console`: what a tune is played on, by the server's word for that. Null: it says nothing. */
    fun playedOn(instrument: String): String? =
        if (instrument.isBlank()) null else "On a " + if (instrument == "console") "game console" else instrument

    /** Why it is not the season's weather. Null: it is, or a newer server has weather this client has no words for. */
    fun weather(weather: String?): String? = when (weather) {
        GardenPicture.STORM -> "There is a storm: the server can't keep up."
        GardenPicture.FOG -> "There is fog: the server's disk is nearly full."
        else -> null
    }

    /**
     * `It is raining in Oslo.`: what it is like in the [town] the garden is in, by the same word. Null: there is nothing to say of it, or it
     * is in none. Where something is wrong on the server that is said instead ([weather]).
     */
    fun town(weather: String?, town: String?): String? = when (weather) {
        GardenPicture.RAIN, GardenPicture.SHOWER -> "It is raining"
        GardenPicture.SNOW -> "It is snowing"
        else -> null
    }?.let { falls -> town?.takeIf { it.isNotBlank() }?.let { "$falls in $it." } }

    /** `A lantern`: what was brought home. */
    fun thing(thing: GardenThing): String = thing.name.ifEmpty { thing.thing }.replaceFirstChar { it.uppercase() }

    /** `Wauvimi brought it home on Tuesday 22 December`. */
    fun brought(thing: GardenThing, day: String): String = (thing.by?.let { "$it brought it home" } ?: "It was brought home") + if (day.isEmpty()) "" else " on $day"

    /** A land by the server's word for it: where somebody goes, where they are, and where they come from. */
    private val LANDS = mapOf("woods" to listOf("to the woods", "in the woods", "from the woods"), "mountains" to listOf("to the mountains", "in the mountains", "from the mountains"), "sea" to listOf("to the sea", "by the sea", "from the sea"))
    fun goesTo(land: String): String = LANDS[land]?.get(0) ?: "on a trip"
    fun isAt(land: String): String = LANDS[land]?.get(1) ?: "on a trip"
    fun comesFrom(land: String): String = LANDS[land]?.get(2) ?: "from its trip"

    /**
     * `Tovi is by the sea. “I want to hear the waves.”`: what there is to be seen of its trip as somebody comes.
     *
     * @param weather what it is like there ([GardenPicture.weather])
     */
    fun outing(name: String, on: GardenOuting, weather: String? = null): String {
        val who = name.ifEmpty { "It" }
        return when {
            on.now && on.phase == GardenOuting.BACK -> "$who comes home ${comesFrom(on.to)}."
            on.now -> "$who goes ${goesTo(on.to)}."
            on.inside && on.does == GardenOuting.SLEEPS -> "$who sleeps in its ${on.shelter} ${isAt(on.to)}."
            on.inside -> "$who waits in its ${on.shelter} until the ${if (GardenPicture.rains(weather)) "rain" else "storm"} is over."
            else -> "$who is ${isAt(on.to)}."
        } + (on.why?.takeIf { it.isNotBlank() && on.phase != GardenOuting.BACK && !on.inside }?.let { " “$it”" } ?: "")
    }

    /** `Tovi found it by the sea, on Tuesday 22 December`: something it brought from there. */
    fun found(find: GardenFind, day: String): String = (find.by?.let { "$it found it" } ?: "It was found") + " ${isAt(find.to)}" + if (day.isEmpty()) "" else ", $day"

    /** `A shell`. */
    fun find(find: GardenFind): String = called(find.name.ifEmpty { find.find })
    fun called(name: String): String = name.replaceFirstChar { it.uppercase() }

    /** What there is to play with in one of its shelters, by the server's word for it: what it is, and when it is used. */
    private val TOYS = mapOf(
        "kite" to ("A kite" to "For a day with wind."), "game" to ("A game by the fire" to "For a long evening."), "guitar" to ("A guitar" to "For the evenings by the tent."),
    )
    fun toy(toy: String): Pair<String, String> = TOYS[toy] ?: (called(toy) to "")

    /** On the button that takes somebody to it, from far away, and on the one that takes them home from there. */
    fun to(name: String): String = "To ${name.ifEmpty { "it" }}"
    const val HOME = "Home"

    /** The map of the garden: what opens it, and what is on it. */
    const val MAP = "Map"
    const val OPENS_MAP = "Open the map"
    const val SHUTS_MAP = "Put the map away"
    const val GARDEN_MAP = "Map of the garden"
    fun stop(stop: GardenStop): String = when (stop) {
        GardenStop.HOME -> HOME
        GardenStop.HOUSES -> "Houses"
        GardenStop.PATCH -> "Vegetable patch"
        GardenStop.WOODS -> "Woods"
        GardenStop.MOUNTAINS -> "Mountains"
        GardenStop.SEA -> "Sea"
    }

    /** `Woods, the buddy is here, something new`: one of its places, for whoever does not see it. */
    fun onMap(stop: GardenStop, buddy: Boolean, new: Boolean, here: Boolean): String =
        listOfNotNull(stop(stop), "you are here".takeIf { here }, "the buddy is here".takeIf { buddy }, "something new".takeIf { new }).joinToString(", ")

    /** What there is to play with it, as a person says it: at home, and where it is on a trip. */
    fun play(game: GardenGame.Kind): String = when (game) {
        GardenGame.Kind.BALL -> "Throw it the ball"
        GardenGame.Kind.HIDE -> "Hide and seek"
        GardenGame.Kind.LIFT -> "Pick it up"
        GardenGame.Kind.KITE -> "Fly its kite"
        GardenGame.Kind.ROAST -> "Roast something sweet"
        GardenGame.Kind.STONES -> "Skip stones"
        GardenGame.Kind.TREASURE -> "Look for treasure"
    }

    /** The same in a word or two, under the bubble for that. */
    fun game(game: GardenGame.Kind): String = when (game) {
        GardenGame.Kind.BALL -> "Ball"
        GardenGame.Kind.HIDE -> "Hide & seek"
        GardenGame.Kind.LIFT -> "Pick it up"
        GardenGame.Kind.KITE -> "Kite"
        GardenGame.Kind.ROAST -> "Roast"
        GardenGame.Kind.STONES -> "Skip stones"
        GardenGame.Kind.TREASURE -> "Treasure"
    }

    /** What can be pressed while they play that. */
    const val GIVE_BACK = "Give it back"
    const val TAKE_OUT = "Take it out"
    const val THROW = "Throw a stone"
    const val DIG = "Dig here"
    const val ENOUGH = "Done"
    const val PLAY = "Play"

    /** A ball has come to rest near it, and it did not feel like playing. */
    fun glances(name: String): String = "${name.ifEmpty { "It" }} looks at the ball, and lies down again."

    /** The button that takes a picture of the garden, and that picture. */
    const val TAKE = "Take a picture"
    const val PRINT = "Your picture"
    fun picture(name: String): String = "A picture of $name"
    fun failed(why: String?): String = "That did not work" + why?.takeIf { it.isNotBlank() }?.let { ": ${it.take(120)}" }.orEmpty()
    const val SOON = "As soon as it is back"

    /** How something sweet looks over the fire, and how it came out of that. */
    fun sweet(done: GardenRoast.Done): String = when (done) {
        GardenRoast.Done.WHITE -> "Still white"
        GardenRoast.Done.GOLDEN -> "Golden"
        GardenRoast.Done.BROWN -> "A little too brown"
        GardenRoast.Done.BURNT -> "Burnt"
    }

    /** How near it has dug to what is in the ground. */
    fun near(near: GardenDig.Near): String = when (near) {
        GardenDig.Near.COLD -> "Cold"
        GardenDig.Near.WARM -> "Warm"
        GardenDig.Near.HOT -> "Hot"
        GardenDig.Near.HERE -> "There it is"
    }

    /** `4 hops`: how often a stone has done that. */
    fun hops(n: Int): String = if (n == 1) "1 hop" else "$n hops"

    const val BED = "Its bed"
    const val STORY = "Its story"

    /** `Tavupath tells of Wednesday 14 October`: an old one, on an evening, of that [day]. */
    fun tells(on: GardenTelling, day: String): String = "${on.name?.takeIf { it.isNotBlank() } ?: "An old one"} tells of ${day.ifEmpty { "an old day" }}"

    /** What the buddy has to light when something large is done, and what that was, by the server's word for it. */
    const val ROCKETS = "Its rockets"
    fun why(on: GardenRockets): String = when (on.why) {
        GardenRockets.PROJECT -> "A project is finished."
        GardenRockets.DAY -> "That was a very long day."
        else -> "Something large is done."
    }

    /** What there is at the other end of the ladder that leads to [room]. */
    fun ladder(room: String): String = if (isAttic(room)) "Up to the attic" else "Down to the ${house(room).lowercase()}"

    /** `I call you Tovi.`: how a letter to its child begins. */
    fun names(name: String): String = "I call you $name."

    /** What it calls its person. */
    fun calls(name: String): String = "It calls you $name"

    /** `Christmas Eve · 1 year since you met`: what today is called. Null: it is a day like any other. */
    fun today(today: GardenToday): String? = called(today.name, today.years)

    /** The same for a [day] of its life. */
    fun special(day: GardenDay): String? = called(day.name, day.years)

    private fun called(name: String?, years: Int): String? =
        listOfNotNull(name?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() }, if (years > 0) "${if (years == 1) "1 year" else "$years years"} since you met" else null)
            .joinToString(" · ").ifEmpty { null }

    /** What kind of day it was, by the server's word for that. Null: it goes on still. */
    fun kindOfDay(kind: String?): String = when (kind) {
        null -> "Today, so far"
        "special" -> "A special day"
        "stormy" -> "A stormy day"
        "busy" -> "A busy day"
        "quiet" -> "A quiet day"
        else -> "A day like most"
    }

    /** What there was of [day], in a few sentences. */
    fun happened(day: GardenDay): String {
        fun n(of: Double) = of.roundToInt()
        fun times(of: Double) = when (n(of)) { 1 -> "once"; 2 -> "twice"; else -> "${n(of)} times" }
        fun both(one: String?, other: String?): String? = listOfNotNull(one, other).joinToString(", and ").ifEmpty { null }?.let { it.replaceFirstChar { c -> c.uppercase() } + "." }
        return listOfNotNull(
            if (n(day.births) > 0) "An egg hatched." else null,
            day.goes?.let { "It made up its mind to go ${goesTo(it.to)}." },
            when (n(day.feasts)) { 0 -> null; 1 -> "There was a feast."; else -> "There were ${n(day.feasts)} feasts." },
            when (n(day.projects)) { 0 -> null; 1 -> "A project was finished."; else -> "${n(day.projects)} projects were finished." },
            when (n(day.works)) { 0 -> null; 1 -> "Something new was made."; else -> "${n(day.works)} new things were made." },
            both(
                if (n(day.turns) > 0) "Claude answered ${times(day.turns)}" else null,
                when (n(day.sessions)) { 0 -> null; 1 -> "a session began"; else -> "${n(day.sessions)} sessions began" },
            ),
            both(if (n(day.reds) > 0) "tests failed ${times(day.reds)}" else null, if (n(day.mends) > 0) "passed again ${times(day.mends)}" else null)
                ?.let { if (n(day.reds) > 0) it else "Tests ${it.replaceFirstChar { c -> c.lowercase() }}" },
            both(if (n(day.visits) > 0) "you came by ${times(day.visits)}" else null, if (n(day.pets) > 0) "petted it ${times(day.pets)}" else null)
                ?.let { if (n(day.visits) > 0) it else "You ${it.replaceFirstChar { c -> c.lowercase() }}" },
            listOfNotNull(
                if (n(day.balls) > 0) "threw it the ball ${times(day.balls)}" else null,
                if (n(day.finds) > 0) "found it ${times(day.finds)} at hide and seek" else null,
                if (n(day.lifts) > 0) "picked it up ${times(day.lifts)}" else null,
                if (n(day.kites) > 0) "flew its kite" else null,
                if (n(day.roasts) > 0) "roasted something sweet" else null,
                if (n(day.stones) > 0) "skipped stones" else null,
                when (n(day.digs)) { 0 -> null; 1 -> "found a treasure"; else -> "found ${n(day.digs)} treasures" },
            ).takeIf { it.isNotEmpty() }?.let { all -> "You " + (if (all.size < 3) all.joinToString(" and ") else all.dropLast(1).joinToString(", ") + ", and " + all.last()) + "." },
            listOfNotNull(if (n(day.golden) > 0) "golden ${times(day.golden)}" else null, if (n(day.burnt) > 0) "burnt ${times(day.burnt)}" else null)
                .takeIf { it.isNotEmpty() }?.let { "What you held over the fire was ${it.joinToString(", and ")}." },
            if (n(day.hops) > 1) "The best of the stones hopped ${times(day.hops)}." else null,
            when (n(day.fed)) { 0 -> null; 1 -> "You gave it a treat."; else -> "You gave it ${n(day.fed)} treats." },
            if (n(day.late) > 0) "You were up late." else null,
            if (day.storm > 0) "There was a storm for ${long(day.storm)}." else null,
            if (day.fog > 0) "There was fog for ${long(day.fog)}." else null,
            if (day.rain > 0) "It rained for ${long(day.rain)}." else null,
            if (day.snow > 0) "It snowed." else null,
        ).joinToString(" ").ifEmpty { "Nothing much happened." }
    }

    /** `a moment`, `40 minutes`, `2 hours`. */
    private fun long(minutes: Double): String = when (val n = minutes.roundToInt()) {
        0 -> "a moment"
        1 -> "a minute"
        in 2..90 -> "$n minutes"
        else -> "${(n / 60.0).roundToInt()} hours"
    }

    /** Who looks in for an evening, and what a press on it does. */
    const val HUGINN = "Huginn"
    const val LISTENS = "Listen to Huginn"

    /** `Huginn, on the roof of the library`: what a screen reader says of it, by the house it sits [on]. Null: on none. */
    fun huginn(on: String?): String = "$HUGINN, on the " + (on?.let { "roof of the ${house(it).lowercase()}" } ?: "fence")

    /** What is in a book. Null: nobody has said. */
    fun form(form: String, new: Boolean): String? = when (form) { "" -> null; GardenPlace.POEM -> if (new) "a new poem" else "a poem"; else -> if (new) "a new story" else "a story" }

    /** What a screen reader says of a house, with something [new] in it or not. */
    fun inside(house: String, new: Boolean): String = if (new) "${house(house)}, with something new" else house(house)
}
