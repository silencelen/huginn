package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.GardenGame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What there is round the buddy: everything that can be done with it, and nothing else. */
class BuddyBubblesTest {
    private val did = mutableListOf<String>()
    private var part: BubblePart? = null
    private val verbs = BuddyVerbs(
        hatch = { did += "hatch" }, poke = { did += "poke" }, treat = { did += "treat $it" }, hush = { did += "hush $it" }, dress = { did += "dress $it" }, idea = {}, play = { did += "play $it" },
    )
    private val calm = BuddyView(hatched = true, buddy = Buddy(name = "Skaii", wardrobe = listOf("bow", "hat"), dressed = "hat"))
    private val own = listOf(BuddyOwn("No sounds from it", "No sounds", "stop") { did += "no sounds" }, BuddyOwn("Hide the buddy", "Hide it", "away") { did += "hide" })
    private fun more(id: String) = listOf(Bubble(id, id, "star") { did += id })

    private fun all(view: BuddyView = calm, verbs: BuddyVerbs = this.verbs, games: List<GardenGame.Kind>? = null) = buddyBubbles(
        view, verbs, 600, go = { part = it }, done = { did += "done" }, asks = more("asks").single(), news = more("made").single(), things = more("diary"), family = more("kin.1"), clothes = more("line"), more = more("picture"),
        here = own, games = games,
    )

    /** Every one that can be come to from the first ones, by what is said of it. */
    private fun reached(of: Map<BubblePart?, List<Bubble>>): Map<String, Bubble> {
        val found = LinkedHashMap<String, Bubble>()
        val seen = mutableSetOf<BubblePart?>()
        fun look(at: BubblePart?) {
            if (!seen.add(at)) return
            for (bubble in of.getValue(at)) {
                val was = did.size
                part = at
                if (bubble.id in PARTS && !bubble.can) assertTrue(!bubble.whyNot.isNullOrBlank(), "${bubble.id} says why")
                else if (bubble.id in PARTS) { bubble.press(); check(did.size == was) { "${bubble.id} does something" }; look(part) } else if (bubble.id != "back") found[bubble.says] = bubble
            }
        }
        look(null)
        return found
    }

    @Test
    fun `everything that can be done with it can be come to`() {
        for (view in listOf(calm, calm.copy(hush = BuddyHush(5)), calm.copy(canHatch = true), calm.copy(buddy = calm.buddy!!.copy(dressed = null)), calm.copy(ready = false), calm.copy(outing = BuddyOuting(seq = 1, to = "sea", phase = "there", plays = listOf("kite", "stones"))))) {
            val there = reached(all(view))
            for (offer in buddyOffers(view, verbs, 600)) assertNotNull(there[offer.words], "${offer.words} of $view")
            for (words in own.map { it.words } + listOf("asks", "made", "diary", "kin.1", "line", "picture")) assertNotNull(there[words], words)
        }
    }

    @Test
    fun `a no that comes at once is still there to be read`() {
        val rise = BuddyRise().apply { open(); part = BubblePart.TREAT }
        val refused = BuddyVerbs(hatch = {}, poke = {}, treat = { rise.failed("It is starting") }, hush = {}, dress = {}, idea = {}, play = {})
        buddyBubbles(calm, refused, 600, go = { rise.part = it }, done = rise::close).getValue(BubblePart.TREAT).single { it.id == "snack" }.press()
        assertEquals(null to "It is starting", rise.part to rise.told)
    }

    @Test
    fun `each is out of the way and does what it says, so that nothing that comes of it at once goes with the bubbles`() {
        val there = reached(all())
        did.clear()
        fun press(words: String): List<String> { did.clear(); there.getValue(words).press(); return did.toList() }
        assertEquals(listOf("done", "play BALL"), press("Throw it the ball"))
        assertEquals(listOf("done", "hush 60"), press("Quiet for an hour"))
        assertEquals(listOf("done", "no sounds"), press("No sounds from it"))
        // Its clothes can be tried on one after the other, and it can be poked again.
        assertEquals(listOf("dress bow"), press("Wear the bow"))
        assertEquals(listOf("dress null"), press("Take off the hat"))
        assertEquals(listOf("poke"), press("Poke"))
    }

    @Test
    fun `after a treat the first ones are there again, but not before what it costs has been answered`() {
        val view = calm.copy(warnings = mapOf("feast" to "It costs much.", "snack" to null))
        val treats = all(view).getValue(BubblePart.TREAT).associateBy { it.id }
        part = BubblePart.TREAT
        treats.getValue("feast").press()
        assertEquals(listOf("treat feast") to BubblePart.TREAT, did.toList() to part)
        treats.getValue("snack").press()
        assertEquals(listOf("treat feast", "treat snack") to null, did.toList() to part)
    }

    @Test
    fun `what is not possible now is there all the same, and says why`() {
        fun first(view: BuddyView) = all(view).getValue(null).filter { it.id in FIRST }
        fun why(view: BuddyView) = first(view).filter { !it.can }.associate { it.id to it.whyNot }
        val bare = calm.copy(buddy = Buddy(name = "Skaii"))
        assertEquals(emptyMap(), why(calm))
        fun its(mood: BuddyMood) = bare.copy(buddy = Buddy(name = "Skaii", wardrobe = listOf("bow"), mood = mood))
        assertEquals(mapOf("play" to "It is asleep."), why(its(BuddyMood(pose = "asleep"))))
        assertEquals(emptyMap(), why(bare), "without clothes there is its washing line still")
        // Out on a trip it is not where its toys are. With its bundle packed it still is.
        for (phase in listOf("there", "back")) assertEquals("It is on a trip.", why(calm.copy(outing = BuddyOuting(seq = 1, to = "sea", phase = phase)))["play"])
        assertEquals(emptyMap(), why(calm.copy(outing = BuddyOuting(seq = 1, to = "sea", phase = "packed"))))
        assertEquals(mapOf("treat" to "It is still at its meal."), why(calm.copy(treat = BuddyTreat(1, "meal", "cooking"))))
        assertEquals(mapOf("treat" to "It cannot make anything now."), why(calm.copy(ready = false)))
        for (view in listOf(calm, bare, its(BuddyMood(pose = "asleep")), calm.copy(ready = false))) assertEquals(FIRST, first(view).map { it.id }, "always the same, in their places")
        // Whoever sees what it has with it there knows better than the view what can be played.
        assertEquals("It does not feel like it now.", all(games = emptyList()).getValue(null).first().whyNot)
        assertEquals(listOf("back", "kite"), all(games = listOf(GardenGame.Kind.KITE)).getValue(BubblePart.PLAY).map { it.id })
        // Where it has nothing at all: nothing leads to an empty place.
        val nothing = buddyBubbles(bare.copy(ready = false), verbs, 600, go = {}, done = {}, noPlay = "There is no garden to play in.")
        assertEquals(listOf("There is no garden to play in.".takeIf { BubblePart.PLAY !in nothing }, "It cannot make anything now.", "It has no clothes yet.", "It has nothing to show yet.", null), nothing.getValue(null).map { it.whyNot })
        for (bubble in nothing.getValue(null)) if (bubble.can) { part = null; go(nothing, bubble.id); assertTrue(part in nothing.keys, bubble.id) }
    }
    private fun go(of: Map<BubblePart?, List<Bubble>>, id: String) = of.getValue(null).first { it.id == id }.press()

    @Test
    fun `its clothes stay where they are, whatever it wears`() {
        val pieces = listOf("bow", "hat", "monocle")
        val places = listOf(null, "bow", "hat", "monocle").map { on ->
            val all = all(calm.copy(buddy = Buddy(name = "Skaii", wardrobe = pieces, dressed = on))).getValue(BubblePart.CLOTHES)
            assertEquals(listOfNotNull(on), all.filter { it.worn }.map { it.id.removePrefix("wear.") }, "the one it wears is marked")
            did.clear()
            all.firstOrNull { it.worn }?.let { it.press(); assertEquals(listOf("dress null"), did, "a press on that takes it off") }
            all.map { it.id }
        }
        assertEquals(listOf(listOf("back", "wear.bow", "wear.hat", "wear.monocle", "line")), places.distinct())
        // One it wears without having it is still one that can be taken off.
        assertTrue(all(calm.copy(buddy = Buddy(name = "Skaii", dressed = "hat"))).getValue(BubblePart.CLOTHES).single { it.id == "wear.hat" }.worn)
    }

    @Test
    fun `one that naps can be thrown the ball, and does not hide`() {
        val dozes = calm.copy(buddy = calm.buddy!!.copy(mood = BuddyMood(pose = "napping", keen = false)))
        val play = all(dozes).getValue(BubblePart.PLAY)
        assertEquals(all().getValue(BubblePart.PLAY).map { it.id }, play.map { it.id }, "in the same places")
        assertEquals(mapOf("hide" to "It does not feel like it now."), play.filter { !it.can }.associate { it.id to it.whyNot })
    }

    @Test
    fun `the first of every other part leads back to where it came from`() {
        val parts = all()
        for ((at, bubbles) in parts) if (at != null) {
            part = at
            assertEquals("back", bubbles.first().id)
            bubbles.first().press()
            assertEquals(at.from, part, "$at")
            assertTrue(bubbles.size > 1, "$at")
        }
    }

    @Test
    fun `no two of one part are the same, and all have a name and a picture`() {
        for ((at, bubbles) in all()) {
            assertEquals(bubbles.size, bubbles.map { it.id }.toSet().size, "$at")
            for (it in bubbles) assertTrue(it.name.isNotBlank() && it.name.length <= 14 && it.picture.isNotBlank(), "$at: ${it.name}")
        }
    }

    private companion object {
        val PARTS = setOf("play", "treat", "clothes", "things", "family", "more")
        val FIRST = listOf("play", "treat", "clothes", "things", "more")
    }

    /** The same where its garden is not all around: the way there is one of them. */
    private fun outside(view: BuddyView = calm) = buddyBubbles(
        view, verbs, 600, go = { part = it }, done = { did += "done" }, things = itsThings(setOf("library", "music-hall")) { did += "to $it" }, more = more("settings"), garden = more("garden").single(),
    )

    @Test
    fun `under a list there are the same five, and the way to its garden`() {
        assertEquals(FIRST + "garden", outside().getValue(null).map { it.id })
        // An egg has a button of its own there, and changes nothing about them.
        assertEquals(6, outside(calm.copy(canHatch = true)).getValue(null).size)
        for (view in listOf(calm, calm.copy(hush = BuddyHush(5)), calm.copy(ready = false))) {
            val there = reached(outside(view))
            for (offer in buddyOffers(view, verbs, 600)) assertNotNull(there[offer.words], "${offer.words} of $view")
            for (words in listOf("garden", "settings", "Its texts", "Its tunes")) assertNotNull(there[words], words)
        }
        assertEquals(listOf("back", "library", "music-hall", "diary"), outside().getValue(BubblePart.THINGS).map { it.id })
        assertTrue("settings" in outside().getValue(BubblePart.MORE).map { it.id })
        did.clear()
        outside().getValue(BubblePart.THINGS).filter { it.id in listOf("library", "diary") }.forEach { it.press() }
        assertEquals(listOf("to library", "to null"), did)
    }

    @Test
    fun `what does what now is there once`() {
        // Quiet for the rest of a day that has less than an hour is what the other one is.
        fun quiet(view: BuddyView, left: Int) = buddyBubbles(view, verbs, left, go = {}, done = {}).getValue(BubblePart.MORE).map { it.says }.filter { "uiet" in it || "talk" in it }
        assertEquals(listOf("Quiet for an hour", "Quiet for today"), quiet(calm, 600))
        assertEquals(listOf("Quiet for an hour"), quiet(calm, 45))
        assertEquals(listOf("Let it talk again"), quiet(calm.copy(hush = BuddyHush(5)), 600))
        assertEquals(listOf("Back", "Wear the bow", "Take off the hat", "Wear monocle"), buddyBubbles(calm.copy(buddy = Buddy(name = "Skaii", wardrobe = listOf("bow", "hat", "monocle"), dressed = "hat")), verbs, 600, go = {}, done = {}).getValue(BubblePart.CLOTHES).map { it.says })
        assertEquals(mapOf<BubblePart?, List<Bubble>>(null to emptyList()), buddyBubbles(BuddyView(canHatch = true), verbs, 600, go = {}, done = {}))
    }
}
