package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.system.HouseDialog
import com.silencelen.huginn.ui.system.Scale

/** What a person can do with the buddy, on any client. */
class BuddyVerbs(
    val hatch: () -> Unit,
    val poke: () -> Unit,
    /** Gives it a treat of this size. */
    val treat: (String) -> Unit,
    /** Quiet for so many minutes, or talking again when null. */
    val hush: (Int?) -> Unit,
    /** Puts on something of its wardrobe, or takes it off when null. */
    val dress: (String?) -> Unit,
    /** Answers what it would like to make: that it goes on, or not now. */
    val idea: (Boolean) -> Unit,
    /** Goes to its garden to play this with it. Null: there is none here to go to, or nothing is to move. */
    val play: ((GardenGame.Kind) -> Unit)? = null,
    /** What has to be answered before one of those is done. Null: nothing, or whoever made these asks it. */
    val question: BuddyConfirm? = null,
) {
    /** The same, and [before] is told when its idea is answered. */
    internal fun answering(before: () -> Unit) = BuddyVerbs(hatch, poke, treat, hush, dress, { before(); idea(it) }, play, question)
    /** The same, for whoever is in its garden already. */
    internal fun playing(play: ((GardenGame.Kind) -> Unit)?) = BuddyVerbs(hatch, poke, treat, hush, dress, idea, play, question)
    /** The same, and [before] is told when something else is put on. */
    internal fun dressing(before: () -> Unit) = BuddyVerbs(hatch, poke, treat, hush, { before(); dress(it) }, idea, play, question)
}

/**
 * Something that has to be answered first: what it is ([title]), what there is to know of it ([words]), and the two answers. [size] is that of the
 * treat it is about, if it is about one.
 */
class BuddyConfirm(val title: String, val words: String, val yes: String, val no: String, val size: String?, val onYes: () -> Unit, val onNo: () -> Unit)

/**
 * What somebody is being asked before something is done: what a treat costs, or whether its egg may hatch.
 *
 * A client whose screen is made anew when a phone is turned keeps this beside it, and goes on asking. It is for that
 * client to [drop] it when nobody is there to answer any more: it would come up over something else, minutes later.
 */
class BuddyQuestions {
    /**
     * Each is about one very buddy. On another server, or after another device hatched the egg, it is not asked, and
     * not again either should that one be there once more.
     */
    internal data class About(val family: String, val generation: Int?)
    internal data class Treat(val about: About, val size: String, val warning: String)
    internal data class Idea(val about: About, val seq: Long, val warning: String)

    internal var treat by mutableStateOf<Treat?>(null)
    internal var idea by mutableStateOf<Idea?>(null)
    internal var leaving by mutableStateOf<About?>(null)

    /** The idea whose answer is on its way to the server: there is no second one to it. */
    internal var answered: Long? = null

    internal fun only(about: About) {
        if (treat?.about != about) treat = null
        if (idea?.about != about) idea = null
        if (leaving != about) leaving = null
    }

    fun drop() { treat = null; idea = null; leaving = null }
}

/**
 * The verbs of [view]'s buddy, and the questions some of them ask first.
 *
 * @param act does a verb and says what went wrong with it, on a scope that outlives the screen: what was asked
 *   for goes through even if the buddy goes from it
 * @param play as in [BuddyVerbs.play]
 * @param dialogs what has to be answered first is asked where this is called, each in a window of its own. False: it is for
 *   whoever has these to ask that ([BuddyVerbs.question]), and what is still asked there as this becomes true has had its no.
 */
@Composable
fun buddyVerbs(
    keeper: BuddyKeeper,
    view: BuddyView,
    act: (suspend () -> String?) -> Unit,
    asked: BuddyQuestions = remember { BuddyQuestions() },
    play: ((GardenGame.Kind) -> Unit)? = null,
    dialogs: Boolean = true,
): BuddyVerbs {
    val about = BuddyQuestions.About(view.family, view.buddy?.generation)
    LaunchedEffect(asked, about) { asked.only(about) }
    // Whoever closes the place where they are asked over its head has said no to them there. What is asked after that, such as a price that
    // only the server's answer has, comes in a dialog.
    val overHead = remember(asked) { booleanArrayOf(false) }
    if (dialogs && overHead[0]) asked.drop()
    overHead[0] = !dialogs

    fun give(size: String, confirmed: Boolean) = act {
        val (answer, failed) = keeper.treat(size, confirmed)
        if (answer?.needsConfirm == true) asked.treat = BuddyQuestions.Treat(about, size, answer.warning.orEmpty())
        failed
    }

    fun answer(seq: Long, go: Boolean, confirmed: Boolean = false) {
        if (asked.answered == seq) return
        asked.answered = seq
        act {
            val (answer, failed) = try { keeper.idea(seq, go, confirmed) } finally { asked.answered = null }
            if (answer?.needsConfirm == true) asked.idea = BuddyQuestions.Idea(about, seq, answer.warning.orEmpty())
            failed
        }
    }

    val question = asked.idea?.takeIf { it.about == about && it.seq == view.idea?.seq }?.let { q ->
        BuddyConfirm(
            "Shall it go on?", q.warning, yes = "Go on",
            // "Not now" is the other answer to the idea itself, and this is none: it asks on.
            no = "Back", size = null, onYes = { asked.idea = null; answer(q.seq, go = true, confirmed = true) }, onNo = { asked.idea = null },
        )
    } ?: asked.treat?.takeIf { it.about == about }?.let { q ->
        BuddyConfirm(
            "Give ${view.buddy?.name.orEmpty()} a ${q.size}?", q.warning, yes = "Give it", no = "Not now", size = q.size,
            onYes = { asked.treat = null; give(q.size, confirmed = true) }, onNo = { asked.treat = null },
        )
    } ?: BuddyWords.leaving(view)?.takeIf { asked.leaving == about && view.canHatch }?.let { what ->
        BuddyConfirm("Hatch the egg?", what, yes = "Hatch it", no = "Not now", size = null, onYes = { asked.leaving = null; act { keeper.hatch() } }, onNo = { asked.leaving = null })
    }
    if (dialogs && question != null) HouseDialog(
        title = question.title, onDismiss = question.onNo, confirmLabel = question.yes, onConfirm = question.onYes, dismissLabel = question.no,
    ) { Text(question.words, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Scale.s4)) }

    return BuddyVerbs(
        hatch = { if (view.buddy == null) act { keeper.hatch() } else asked.leaving = about },
        poke = { act { keeper.poke() } },
        treat = { size ->
            val warning = view.warnings?.get(size)
            if (warning == null) give(size, confirmed = false) else asked.treat = BuddyQuestions.Treat(about, size, warning)
        },
        hush = { minutes -> act { keeper.hush(minutes) } },
        dress = { outfit -> act { keeper.dress(outfit) } },
        idea = { go ->
            view.idea?.let { idea ->
                val warning = view.warnings?.get(idea.size)
                if (go && warning != null) asked.idea = BuddyQuestions.Idea(about, idea.seq, warning) else answer(idea.seq, go)
            }
        },
        play = play, question = question.takeIf { !dialogs },
    )
}

/** The parts of what it is offered, each under its title where a client gives one. */
enum class BuddyPart(val title: String?) { ITSELF(null), QUIET(null), PLAY("Play"), TREATS("Treats"), CLOTHES("Clothes") }

/**
 * One thing that can be done with it now: what its row says ([words]), and what a press on it does.
 *
 * @property id the same for as long as it does that
 * @property name what stands under it as a bubble, and [picture] the one in that ([Bubble])
 */
class BuddyOffer(val part: BuddyPart, val words: String, val id: String, val name: String, val picture: String, val press: () -> Unit)

/** How it is when nobody can play with it: it sleeps, or is on a journey. */
private val AT_NOTHING = setOf("asleep", "away")

/**
 * What can be done with [view]'s buddy now, in the order it is shown. A treat is offered only while it can be
 * made: not while another is, and not when its words have no route to come from. It plays while it is awake, at home or on its
 * trip, where there are other games.
 * Nothing for an egg.
 */
fun buddyOffers(view: BuddyView, verbs: BuddyVerbs, minutesLeftToday: Int, games: List<GardenGame.Kind>? = null): List<BuddyOffer> = buildList {
    val b = view.buddy ?: return@buildList
    fun offer(part: BuddyPart, words: String, id: String, name: String, picture: String, press: () -> Unit) = add(BuddyOffer(part, words, id, name, picture, press))
    if (view.canHatch) offer(BuddyPart.ITSELF, "Hatch the egg", "hatch", "Hatch it", "egg", verbs.hatch)
    offer(BuddyPart.ITSELF, "Poke", "poke", "Poke", "finger", verbs.poke)
    if (view.hush == null) {
        offer(BuddyPart.QUIET, "Quiet for an hour", "quiet", "Quiet 1 hour", "hush") { verbs.hush(60) }
        if (minutesLeftToday > 60) offer(BuddyPart.QUIET, "Quiet for today", "today", "Quiet today", "moon") { verbs.hush(minutesLeftToday) }
    } else {
        offer(BuddyPart.QUIET, "Let it talk again", "talk", "Let it talk", "talk") { verbs.hush(null) }
    }
    val play = verbs.play
    val out = view.outing?.takeIf { it.isOut }
    // In one of its houses nobody plays with it out there. One that naps and does not feel like it looks at a ball, but does not hide.
    if (play != null && b.mood?.pose !in AT_NOTHING && !(out == null && games == null && view.busy?.staysInside == true)) for (kind in GardenGame.Kind.entries) {
        if (kind == GardenGame.Kind.HIDE && b.mood?.keen == false) continue
        if (if (games != null) kind in games else if (out == null) !kind.away else kind.away && kind.wire in out.plays) offer(BuddyPart.PLAY, GardenWords.play(kind), kind.wire, GardenWords.game(kind), pictureOf(kind)) { play(kind) }
    }
    if (view.ready && view.treat?.state != "cooking") {
        for ((size, picture) in TREATS) offer(BuddyPart.TREATS, "Give a $size", size, GardenWords.called(size), picture) { verbs.treat(size) }
    }
    for (id in b.wardrobe) if (id != b.dressed) offer(BuddyPart.CLOTHES, "Wear ${GardenWords.piece(id)}", "wear.$id", GardenWords.called(id), "wear $id") { verbs.dress(id) }
    b.dressed?.let { offer(BuddyPart.CLOTHES, "Take off ${GardenWords.piece(it)}", "off", GardenWords.TAKE_OFF, "hanger") { verbs.dress(null) } }
}

internal val TREATS = listOf("snack" to "cookie", "meal" to "soup", "feast" to "cake")

/** What goes in the bubble of that game. */
internal fun pictureOf(game: GardenGame.Kind): String = when (game) {
    GardenGame.Kind.BALL -> "ball"
    GardenGame.Kind.HIDE -> "tree"
    GardenGame.Kind.LIFT -> "hand"
    GardenGame.Kind.KITE -> "kite"
    GardenGame.Kind.ROAST -> "fire"
    GardenGame.Kind.STONES -> "stones"
    GardenGame.Kind.TREASURE -> "chest"
}
