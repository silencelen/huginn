package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting

/** How the buddy is, in a line under it: that ([how]), and why. [brief] is that without where it is and what it does there, for where there is little room. */
class BuddyFeels(val how: String, val why: String? = null, val brief: String = how)

/**
 * `Skaii is worried`, and under that `A session is almost full.` The reasons are the server's ([BuddyMood.why]): one it does not
 * name, or this app has no words for, is not there, and then there is only how it is.
 */
object BuddyMoodWords {
    fun of(buddy: Buddy, on: BuddyOuting? = null, busy: BuddyBusy? = null): BuddyFeels {
        val m = buddy.mood ?: return BuddyFeels(buddy.name)
        // The helmet says that something is wrong with the server, whatever else it feels.
        val why = BuddyWords.trouble(m)?.let { TROUBLE[it] } ?: WHY[if (m.why.startsWith("working-")) "working" else m.why.removePrefix("liked-").removePrefix("disliked-")]?.let { it(m) }
        fun line(feels: String) = listOf(buddy.name, "is $feels").filter { it.isNotEmpty() }.joinToString(" ")
        return BuddyFeels(line(BuddyWords.feels(m, on, busy)), why, line(BuddyWords.mood(m.mood)))
    }

    private val TROUBLE = mapOf("server can't keep up" to "The server can't keep up.", "disk nearly full" to "The server's disk is nearly full.", "server in trouble" to "Something is wrong on the server.")

    private fun said(words: String): (BuddyMood) -> String = { words }
    private val WHY: Map<String, (BuddyMood) -> String> = mapOf(
        "back-at-last" to said("You are back, after a long time."),
        "person-back" to said("You are back."),
        "usage-empty" to said("The plan has nothing left just now."),
        "usage-low" to said("Little is left of the plan just now."),
        "fresh-room" to said("The plan has plenty of room again."),
        "night" to said("It is past its bedtime."),
        "poked-awake" to said("Somebody woke it up."),
        "outage" to said("Something is wrong on the server."),
        "prompt-waiting" to { m -> (m.sign ?: 1).let { if (it > 1) "$it sessions wait for an answer." else "A session waits for an answer." } },
        "context-full" to said("A session is almost full."),
        "red-tests" to said("Some tests are failing."),
        "green-tests" to said("The tests are green."),
        "just-up" to said("It has just got up."),
        "played" to said("You played with it."),
        "well-fed" to said("A lot got done today."),
        "calm" to said("All is well."),
        "working" to said("The sessions are at work."),
        // What it likes, and what it does not.
        "mornings" to said("It is morning."),
        "evenings" to said("It is evening."),
        "clear-skies" to said("Nothing is wrong on the server."),
        "storms" to said("The server has a lot to do."),
        "busy-days" to said("There is a lot going on today."),
        "quiet-days" to said("It is a quiet day."),
        "feasts" to said("It had a feast."),
        "being-petted" to said("You petted it."),
        "being-poked" to said("Somebody poked it."),
        "new-sessions" to said("A new session has begun."),
        "red-streaks" to said("Tests fail again and again."),
        "long-waits" to said("A session has waited long for an answer."),
        "compactions" to said("A session got full, and was made shorter."),
    )
}
