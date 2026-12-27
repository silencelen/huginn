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
) {
    /** The same, and [before] is told when its idea is answered. */
    internal fun answering(before: () -> Unit) = BuddyVerbs(hatch, poke, treat, hush, dress, { before(); idea(it) }, play)
    /** The same, and [before] is told when something else is put on. */
    internal fun dressing(before: () -> Unit) = BuddyVerbs(hatch, poke, treat, hush, { before(); dress(it) }, idea, play)
}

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
 * The verbs of [view]'s buddy, and the questions some of them ask first, which are drawn where this is called.
 *
 * @param act does a verb and says what went wrong with it, on a scope that outlives the screen: what was asked
 *   for goes through even if the buddy goes from it
 * @param play as in [BuddyVerbs.play]
 */
@Composable
fun buddyVerbs(
    keeper: BuddyKeeper,
    view: BuddyView,
    act: (suspend () -> String?) -> Unit,
    asked: BuddyQuestions = remember { BuddyQuestions() },
    play: ((GardenGame.Kind) -> Unit)? = null,
): BuddyVerbs {
    val about = BuddyQuestions.About(view.family, view.buddy?.generation)
    LaunchedEffect(asked, about) { asked.only(about) }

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

    asked.idea?.takeIf { it.about == about && it.seq == view.idea?.seq }?.let { q ->
        HouseDialog(
            title = "Shall it go on?",
            onDismiss = { asked.idea = null },
            confirmLabel = "Go on",
            onConfirm = { asked.idea = null; answer(q.seq, go = true, confirmed = true) },
            // "Not now" is the other answer to the idea itself, and this is none: it asks on.
            dismissLabel = "Back",
        ) {
            Text(q.warning, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Scale.s4))
        }
    }

    asked.treat?.takeIf { it.about == about }?.let { q ->
        HouseDialog(
            title = "Give ${view.buddy?.name.orEmpty()} a ${q.size}?",
            onDismiss = { asked.treat = null },
            confirmLabel = "Give it",
            onConfirm = { asked.treat = null; give(q.size, confirmed = true) },
            dismissLabel = "Not now",
        ) {
            Text(q.warning, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Scale.s4))
        }
    }

    BuddyWords.leaving(view)?.takeIf { asked.leaving == about && view.canHatch }?.let { what ->
        HouseDialog(
            title = "Hatch the egg?",
            onDismiss = { asked.leaving = null },
            confirmLabel = "Hatch it",
            onConfirm = { asked.leaving = null; act { keeper.hatch() } },
            dismissLabel = "Not now",
        ) {
            Text(what, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Scale.s4))
        }
    }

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
        play = play,
    )
}

/** The parts of what it is offered, each under its title where a client gives one. */
enum class BuddyPart(val title: String?) { ITSELF(null), QUIET(null), PLAY("Play"), TREATS("Treats"), CLOTHES("Clothes") }

/** One thing that can be done with it now: what its row says, and what a press on it does. */
class BuddyOffer(val part: BuddyPart, val words: String, val press: () -> Unit)

/** How it is when nobody can play with it: it sleeps, or is on a journey. */
private val AT_NOTHING = setOf("asleep", "away")

/**
 * What can be done with [view]'s buddy now, in the order it is shown. A treat is offered only while it can be
 * made: not while another is, and not when its words have no route to come from. It plays while it is awake, at home or on its
 * trip, where there are other games.
 * Nothing for an egg.
 */
fun buddyOffers(view: BuddyView, verbs: BuddyVerbs, minutesLeftToday: Int): List<BuddyOffer> = buildList {
    val b = view.buddy ?: return@buildList
    fun offer(part: BuddyPart, words: String, press: () -> Unit) = add(BuddyOffer(part, words, press))
    if (view.canHatch) offer(BuddyPart.ITSELF, "Hatch the egg", verbs.hatch)
    offer(BuddyPart.ITSELF, "Poke", verbs.poke)
    if (view.hush == null) {
        offer(BuddyPart.QUIET, "Quiet for an hour") { verbs.hush(60) }
        if (minutesLeftToday > 60) offer(BuddyPart.QUIET, "Quiet for today") { verbs.hush(minutesLeftToday) }
    } else {
        offer(BuddyPart.QUIET, "Let it talk again") { verbs.hush(null) }
    }
    val play = verbs.play
    val out = view.outing?.takeIf { it.isOut }
    // In one of its houses nobody plays with it out there. One that naps and does not feel like it looks at a ball, but does not hide.
    if (play != null && b.mood?.pose !in AT_NOTHING && !(out == null && view.busy?.isInside == true)) for (kind in GardenGame.Kind.entries) {
        if (kind == GardenGame.Kind.HIDE && b.mood?.keen == false) continue
        if (if (out == null) !kind.away else kind.away && kind.wire in out.plays) offer(BuddyPart.PLAY, GardenWords.play(kind)) { play(kind) }
    }
    if (view.ready && view.treat?.state != "cooking") {
        for (size in listOf("snack", "meal", "feast")) offer(BuddyPart.TREATS, "Give a $size") { verbs.treat(size) }
    }
    for (id in b.wardrobe) if (id != b.dressed) offer(BuddyPart.CLOTHES, "Wear ${GardenWords.piece(id)}") { verbs.dress(id) }
    b.dressed?.let { offer(BuddyPart.CLOTHES, "Take off ${GardenWords.piece(it)}") { verbs.dress(null) } }
}
