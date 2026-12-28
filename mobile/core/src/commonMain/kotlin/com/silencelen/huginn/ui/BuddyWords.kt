package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.notify.BuddyCall

/** The words beside a buddy: how it feels, what it said, what it made. */
object BuddyWords {
    /** Something it said is a speech bubble for this long, and gone after. */
    const val SAID_FOR_MS = 10 * 60_000L

    /** While the egg opens. Who it is comes after the shell. */
    const val HATCHING = "It is hatching…"

    const val BRINGS = "Huginn brings an egg"
    const val EGG_WAITS = "An egg is waiting"
    const val EGG_RESTS = "An egg is resting"

    /** The egg that is there: it waits for somebody, or rests a while before it does. */
    fun egg(view: BuddyView): String = if (view.canHatch) EGG_WAITS else EGG_RESTS

    /** When one that rests can hatch. Null: it can, or this server does not say. */
    fun hatches(view: BuddyView, nowMs: Long, fmt: TimeFormat): String? = view.egg?.hatchesAt?.takeIf { !view.canHatch && it > 0 }?.let {
        "It can hatch " + if (it > nowMs) TimeWords.ready(it, nowMs, fmt) else "any moment now"
    }

    /** That somebody has told it to be quiet, and until when. Null: nobody has, or that is over. */
    fun quiet(view: BuddyView, nowMs: Long, fmt: TimeFormat): String? = view.hush?.until?.takeIf { it > nowMs }?.let { until ->
        // For the rest of the day is until about midnight.
        if (TimeWords.dayDelta(until + ABOUT_MS, nowMs, fmt) == 1L && TimeWords.dayDelta(until - ABOUT_MS, nowMs, fmt) == 0L) "It is quiet for today"
        else "It is quiet until " + TimeWords.ready(until, nowMs, fmt).removePrefix("today at ")
    }
    private const val ABOUT_MS = 90_000L

    /** What it made is worth mentioning for this long. */
    const val MADE_FOR_MS = 30 * 60_000L

    /** The daemon's word for a mood, where a person would say it another way. */
    private val MOODS = mapOf(
        "content" to "calm",
        "waiting" to "waiting for you",
        "huddled" to "keeping its head down",
        "resting" to "worn out",
        "sleeping" to "asleep",
        "anxious" to "worried about the tests",
        "travelling" to "on a journey",
    )

    fun mood(word: String): String = MOODS[word] ?: word

    /** Why it wears its helmet. Null: it wears none. */
    fun trouble(m: BuddyMood): String? = if (m.outfit != BuddyMood.HELMET) null else when (m.weather) {
        GardenPicture.STORM -> "server can't keep up"
        GardenPicture.FOG -> "disk nearly full"
        else -> "server in trouble"
    }

    /**
     * `calm · 64% · disk nearly full`: how it feels, its energy, which is the room left in the
     * five-hour window, and [why] it wears its helmet. With its sign up, what the sign counts is all it says.
     *
     * On a trip there is where it is first, and what it does there, as long as it feels like that: `by the sea, fishing · 64%`. So
     * there is while it builds something at home: `at its vegetable patch, watering · 64%`; and while it is in one of its houses:
     * `in its library, painting · 64%`.
     */
    fun state(b: Buddy, on: BuddyOuting? = null, why: Boolean = true, busy: BuddyBusy? = null): String {
        val m = b.mood ?: return b.stage
        val waiting = m.sign ?: 0
        if (m.mood == "waiting" && waiting > 0) return if (waiting == 1) "1 prompt waiting" else "$waiting prompts waiting"
        return listOfNotNull(feels(m, on, busy).ifEmpty { null }, m.energy?.let { "$it%" }, if (why) trouble(m) else null).joinToString(" · ")
    }

    /**
     * What there is to say of it while nobody asks how it is: how many wait for an answer, or where it is and what it does there, and
     * what is wrong on the server. Null: nothing.
     */
    fun rest(view: BuddyView): String? {
        val b = view.buddy ?: return null
        val m = b.mood ?: return b.stage.ifEmpty { null }
        if (m.mood == "waiting" && (m.sign ?: 0) > 0) return state(b, view.outing, busy = view.busy)
        return listOfNotNull(if (place(view) == null) null else feels(m, view.outing, view.busy).ifEmpty { null }, trouble(m)).joinToString(" · ").ifEmpty { null }
    }

    /** The same in fewer words each time, for where there is little room: without what it does there, and what is wrong by itself. */
    fun rests(view: BuddyView): List<String> {
        val all = rest(view) ?: return emptyList()
        val wrong = view.buddy?.mood?.let(::trouble)
        val at = place(view)?.takeIf { it != all && all.startsWith(it) }
        return listOfNotNull(all, at?.let { listOfNotNull(it, wrong).joinToString(" · ") }, wrong ?: at).distinct()
    }

    /** What is left for all that is done here, and for its treats. Null: nobody knows. */
    fun left(m: BuddyMood?): String? = m?.energy?.let { if (it > 0) "$it% of the plan is left." else null }

    /** `calm`, `taking a nap`, `by the sea, fishing`, `by the sea, waiting for you`. */
    internal fun feels(m: BuddyMood, on: BuddyOuting?, busy: BuddyBusy?): String {
        val there = on?.let(::place) ?: return busy?.let { atHome(m, it) } ?: if (m.pose == BuddyMood.NAPPING) NAPS else mood(m.mood)
        val does = if (m.pose != BuddyMood.IDLE) mood(m.mood) else if (on.comes) "" else if (on.does == INSIDE) outOf(m) else DOES[on.does] ?: mood(m.mood)
        return listOf(there, does).filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** Where it is on its trip. Null: at home. */
    fun place(on: BuddyOuting): String? = if (!on.isOut) null else if (on.comes) "on its way home" else GardenWords.isAt(on.to)

    /** `on its lookout, looking at the stars`, `on its lookout, delighted`. Null: this client has no word for what it does. */
    private fun atHome(m: BuddyMood, busy: BuddyBusy): String? {
        val (there, does) = atIt(busy) ?: return null
        val at = does.isNotEmpty() && (m.pose == BuddyMood.IDLE || m.pose == POSES[busy.does])
        return listOf(there, if (at) does else mood(m.mood)).filter { it.isNotEmpty() }.joinToString(", ")
    }

    /** Where it is at home while it is at something there, or what that is. Null: this client has no word for it. */
    fun place(busy: BuddyBusy): String? = atIt(busy)?.let { (there, does) -> there.ifEmpty { does } }

    /** The same of all that [view] says it is at: on its trip, at home, or in a nap. */
    fun place(view: BuddyView): String? = view.outing?.let(::place) ?: view.busy?.let(::place) ?: NAPS.takeIf { view.buddy?.mood?.pose == BuddyMood.NAPPING }

    /** Where it does that and what it is, either of them empty where there is no word for it. In one of its houses that is where, unless what it does says so already. */
    private fun atIt(busy: BuddyBusy): Pair<String, String>? {
        val known = AT_HOME[busy.does]
        val house = busy.inside?.takeIf { known?.first.isNullOrEmpty() } ?: return known
        return "in its ${GardenWords.house(house).lowercase()}" to known?.second.orEmpty()
    }

    private const val PATCH = "at its vegetable patch"
    private const val BUILDS = "builds"
    private const val NAPS = "taking a nap"

    /** How it looks as it does each of those, where that is not as it stands there. */
    private val POSES = mapOf(
        BUILDS to "hammering", GardenBusy.PLAYS to "humming", "reads" to "reading", "paints" to "painting", "hums" to "humming", "naps" to BuddyMood.NAPPING, GardenBusy.LOOKS to "spyglass",
    )

    /** Where it does each of those, by the server's word for it, and what that is. It builds in two places, and which of them it is there the server does not say here. */
    private val AT_HOME = mapOf(
        "digs" to (PATCH to "digging"), "sows" to (PATCH to "sowing"), "waters" to (PATCH to "watering"), "picks" to (PATCH to "picking what is ripe"),
        BUILDS to ("" to "building something"), "stars" to ("on its lookout" to "looking at the stars"), GardenBusy.TALKS to ("with Huginn" to "telling each other about the day"),
        // What the weather of its town makes it do.
        GardenBusy.WATCHES to ("at a window of its library" to "watching the rain"), "splashes" to ("" to "jumping into the puddles"), "snowman" to ("" to "building a snowman"), "skates" to ("on the pond" to "skating"),
        "shelters" to ("under the oak" to "waiting for the rain to stop"),
        GardenBusy.PLAYS to ("by the music hall" to "playing music"),
        // What it gets up to by itself.
        "swings" to ("under the oak" to "on its swing"), "leaps" to ("under the oak" to "jumping into the leaves"), "boats" to ("by the pond in the woods" to "sailing paper boats"),
        "gazes" to ("in the grass" to "looking at the clouds"), "shadow" to ("by its lamp" to "playing with its shadow"), "rainmusic" to ("in the rain" to "listening to its pots"),
        "angel" to ("in the snow" to "making an angel"), "tea" to ("by its snowman" to "having tea"), "books" to ("" to "setting up all its books"), "hideout" to ("" to "reading under its blankets"),
        "cart" to ("" to "building a cart"), "rides" to ("" to "out in its cart"), "balloon" to ("" to "sewing something large"), "floats" to ("" to "up in its balloon"),
        "box" to ("" to "burying a box"), "unearths" to ("" to "digging something up"),
        // In one of its houses: which of them that is the server says beside this.
        "reads" to ("" to "reading"), "paints" to ("" to "painting"), "hums" to ("" to "humming a tune"), "naps" to ("" to NAPS), GardenBusy.LOOKS to ("" to "looking through its spyglass"),
    )

    /** It has packed there, and is up. */
    private val BuddyOuting.comes: Boolean get() = phase == GardenOuting.BACK && does != GardenOuting.SLEEPS && does != INSIDE
    private const val INSIDE = "inside"

    /**
     * What it is in its shelter for. A storm is something wrong on the server, whatever the weather of the town is; and a server that says
     * nothing of the weather knows of no rain.
     */
    private fun outOf(m: BuddyMood): String = if (m.outfit == BuddyMood.HELMET || m.weather.isEmpty() || m.weather == GardenPicture.STORM) "out of the storm" else "out of the rain"

    /** What it does there, by the server's word for it. */
    private val DOES = mapOf(
        "fire" to "sitting by the fire", "fish" to "fishing", "castle" to "building a castle", "paint" to "painting", "look" to "looking for things", "stars" to "looking at the stars",
        "guitar" to "playing its guitar", "kite" to "flying its kite", "surf" to "surfing", "ski" to "skiing",
    )

    /** The bubble: the last thing it said, while it is fresh. A clock behind the server's still shows it. */
    fun said(view: BuddyView, nowMs: Long): BuddyLine? =
        view.lines.lastOrNull()?.takeIf { it.text.isNotBlank() && nowMs - it.at < SAID_FOR_MS }

    /** The last thing it said, for a day, and how long ago that was: `5m ago: “All green.”`. Null: nothing since then. */
    fun last(view: BuddyView, nowMs: Long): String? =
        view.lines.lastOrNull()?.takeIf { it.text.isNotBlank() && nowMs - it.at < LAST_FOR_MS }?.let { "${TimeWords.agoMs(it.at, nowMs)}: “${it.text}”".removePrefix(": ") }
    private const val LAST_FOR_MS = 24 * 60 * 60_000L

    /** The one line about its treat: being made, just made, or gone wrong. Null once it is old news, and where nobody waits for anything. */
    fun treat(t: BuddyTreat?, nowMs: Long): String? = when (t?.state) {
        "cooking" -> "making something…"
        "done" -> t.work?.takeIf { nowMs - t.doneAt < MADE_FOR_MS }?.let { "made a ${it.kind}: ${it.title}" }
        "failed" -> if (!t.own && nowMs - t.doneAt < SAID_FOR_MS) "made nothing this time" else null
        else -> null
    }

    /** The same in fewer words, without what that is called. */
    fun treatInBrief(t: BuddyTreat?, nowMs: Long): String? = if (t?.state == "done") treat(t, nowMs)?.let { "made a ${t.work?.kind}" } else treat(t, nowMs)

    /** That line with the reason it made nothing, where the server gave one. Null: the line says it all. */
    fun treatWithReason(t: BuddyTreat?, nowMs: Long): String? =
        treat(t, nowMs)?.takeIf { t?.state == "failed" && !t.error.isNullOrBlank() }?.let { "$it: ${t?.error}" }

    /** What the egg means for the buddy that is alive, for a yes before it hatches. Null: there is none. */
    fun leaving(view: BuddyView): String? =
        view.buddy?.let { "${it.name} moves to the garden for good, and the one in the egg lives here from then on." }

    /** What there is to be seen in the garden. Null: nothing they have not seen, or nothing this client knows of. */
    fun waits(view: BuddyView): String? = when (view.waits) {
        BuddyView.GOODBYE -> "An old one waits in the garden to say goodbye"
        BuddyView.PARTY -> "There is a party in the garden"
        BuddyView.CAKE -> "There is a cake in the garden"
        BuddyView.LANTERNS -> "It wants to light the lanterns in the garden"
        BuddyView.LEAVING -> "It is about to go ${GardenWords.goesTo(view.outing?.to.orEmpty())}"
        BuddyView.COMING -> "It comes home ${GardenWords.comesFrom(view.outing?.to.orEmpty())}"
        BuddyView.STORY -> "It wants to tell you about its trip"
        BuddyView.ROCKETS -> "It has rockets for you in the garden"
        BuddyView.TELLING -> "An old one wants to tell you something"
        else -> null
    }

    /** What the card is called on which it asks. */
    fun idea(view: BuddyView?): String = idea(view?.buddy?.name.orEmpty())
    private fun idea(name: String): String = "$name has an idea".trim()

    /** What its face says at the edge of a window that it is not in, while it asks something. */
    fun wants(view: BuddyView?): String = "${view?.buddy?.name.orEmpty().ifEmpty { "It" }} would like to ask you something"

    /** What it calls its person for, and what else there is to say of that. */
    fun call(c: BuddyCall): Pair<String, String?> = when (c.kind) {
        BuddyCall.Kind.EGG -> "${c.name}'s egg can hatch" to null
        BuddyCall.Kind.MADE -> "${c.name} has ${HAS_MADE[c.work?.kind] ?: "made something"}" to c.work?.title?.ifBlank { null }
        BuddyCall.Kind.IDEA -> idea(c.name) to c.says
    }

    private val HAS_MADE = mapOf("painting" to "painted something", "tune" to "written a tune", "text" to "written something", "postcard" to "written a postcard")

    /** What a screen reader says for the picture, and for its place while it is [out] of it. */
    fun picture(view: BuddyView, out: Boolean = false): String {
        val b = view.buddy ?: return "An egg"
        val feels = if (out) "out for a walk" else b.mood?.let { feels(it, view.outing, view.busy) }.orEmpty()
        val wears = if (b.mood?.outfit == BuddyMood.HELMET) "with a helmet on" else ""
        return listOf(b.name, feels, wears).filter { it.isNotEmpty() }.joinToString(", ")
    }
}
