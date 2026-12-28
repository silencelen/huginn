package com.silencelen.huginn

import com.silencelen.huginn.data.Birth
import com.silencelen.huginn.data.BirthLeanings
import com.silencelen.huginn.data.BirthParent
import com.silencelen.huginn.data.BirthPart
import com.silencelen.huginn.data.BirthThing
import com.silencelen.huginn.data.BirthTrait
import com.silencelen.huginn.ui.BirthWords
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a birth certificate says, and that it never says more than is true. */
class BirthWordsTest {
    private fun part(slot: String, tier: String, name: String = "small", from: String? = null, earlier: BirthParent? = null, odds: Double? = null) =
        BirthPart(slot, "x", tier, name, from, earlier, odds)

    @Test
    fun `how rare something is has a word of its own, and its chance is said where it came by that`() {
        assertEquals(listOf("common", "uncommon", "rare", "very rare", "legendary"), listOf("common", "uncommon", "rare", "epic", "legendary").map(BirthWords::rarity))
        fun odds(hundred: Double?) = BirthWords.odds(part("ears", "rare", odds = hundred))
        // Every chance a server gives a part as its catalogue is now.
        assertEquals(
            listOf("three in ten", "one in four", "one in five", "one in eight", "one in twelve", "one in ten", "one in twenty", "one in twenty-five", "one in a hundred"),
            listOf(30.0, 25.0, 20.0, 12.5, 8.33, 10.0, 5.0, 4.0, 1.0).map(::odds),
        )
        // And some of another one.
        assertEquals(listOf("six in ten", "one in three", "one in fifteen", "one in 40", "about one in seven", "one in 200"), listOf(60.0, 33.33, 6.67, 2.5, 15.0, 0.5).map(::odds))
        assertEquals(listOf(null, null, null), listOf(null, 0.0, 100.0).map(::odds), "what it has from somebody was not rolled")
        assertEquals("Very rare", BirthWords.type(Birth(rarity = "epic")))
        assertEquals("Moon touched", BirthWords.type(Birth(rarity = "moon-touched")), "a newer server's word is said as it is")
    }

    @Test
    fun `a part is read with its place, its name and how rare it is`() {
        assertEquals("Ears: two leaves, rare, one in ten", BirthWords.whole(part("ears", "rare", "two leaves", odds = 10.0)))
        assertEquals("Colour: sage green, common", BirthWords.whole(part("palette", "common", "sage green", from = BirthPart.PARENT)))
        assertEquals("Back fin: long", BirthWords.whole(BirthPart(slot = "back-fin", id = "long")), "one this client does not know, without a name")
    }

    @Test
    fun `what is rare in it is named, however common it is altogether`() {
        fun of(vararg tiers: Pair<String, String>) = BirthWords.remark(Birth(parts = tiers.map { part(it.first, it.second) }))
        assertNull(of("body" to "common", "ears" to "uncommon"))
        assertEquals("with one rare thing: its feet", of("body" to "common", "feet" to "rare"))
        assertEquals("with one very rare thing: its colour", of("palette" to "epic"))
        assertEquals("with two legendary things: its eyes and its wings", of("eyes" to "legendary", "wings" to "legendary"))
        assertEquals("with three rare things: its feet, its very rare tail and its legendary head", of("head" to "legendary", "tail" to "epic", "feet" to "rare"), "the rarest is said, and last")
        assertEquals("with two rare things: its wings and its very rare colour", of("palette" to "epic", "wings" to "rare", "body" to "uncommon"))
        assertEquals("with two rare things: its very rare tail and its legendary wings", of("tail" to "epic", "wings" to "legendary"))
        assertEquals("with three rare things: its ears, its eyes and its feet", of("ears" to "rare", "eyes" to "rare", "feet" to "rare"))
        assertEquals("with four rare things", of("head" to "rare", "tail" to "rare", "wings" to "rare", "eyes" to "rare"))
        assertEquals("with four rare things, one of them legendary", of("head" to "rare", "tail" to "rare", "wings" to "epic", "eyes" to "legendary"))
        assertEquals("with five rare things, two of them very rare", of("head" to "epic", "tail" to "rare", "wings" to "epic", "eyes" to "rare", "feet" to "rare"))
        assertEquals("with four very rare things", of("head" to "epic", "tail" to "epic", "wings" to "epic", "eyes" to "epic"))
    }

    @Test
    fun `whose child it is, and what it has from whom`() {
        val child = Birth(generation = 3, parent = BirthParent(2, "Tisail"), parts = listOf(part("ears", "rare", from = BirthPart.PARENT), part("eyes", "rare", from = BirthPart.NEW), part("tail", "rare")))
        assertEquals("The third of its family, child of Tisail", BirthWords.family(child))
        assertEquals("From Tisail", BirthWords.from(child))
        assertEquals(listOf("eyes") to listOf("ears"), BirthWords.news(child).map { it.slot } to BirthWords.handedDown(child).map { it.slot })
        assertTrue(BirthWords.back(child).isEmpty())
        assertEquals("The second of its family", BirthWords.family(Birth(generation = 2)), "its parent is not known any more")
        assertEquals("From its parent", BirthWords.from(Birth(generation = 2)))
        assertEquals("Its parent" to "Its parent, old by then", BirthWords.itsParent(Birth(generation = 2)) to BirthWords.parentPicture(Birth(generation = 2)))
        assertEquals("Tisail, its parent" to "Tisail, its parent, old by then", BirthWords.itsParent(child) to BirthWords.parentPicture(child))
        assertEquals("The first of its family", BirthWords.family(Birth(generation = 1)))
        assertNull(BirthWords.family(Birth()))
    }

    @Test
    fun `what skipped somebody is back from whoever had it last`() {
        val (rasa, pilo) = BirthParent(1, "Rasa") to BirthParent(3, "Pilo")
        fun back(slot: String, of: BirthParent?) = part(slot, "rare", from = BirthPart.EARLIER, earlier = of)
        val fifth = Birth(generation = 5, parent = BirthParent(4, "Tisail"), parts = listOf(back("body", rasa), part("ears", "rare", from = BirthPart.PARENT), back("tail", pilo), back("palette", rasa)))
        assertEquals(listOf("Back from Pilo" to listOf("tail"), "Back from Rasa" to listOf("body", "palette")), BirthWords.back(fifth).map { (words, parts) -> words to parts.map { it.slot } })
        assertEquals(emptyList<String>() to listOf("ears"), BirthWords.news(fifth).map { it.slot } to BirthWords.handedDown(fifth).map { it.slot })
        assertEquals(listOf("Back in the family"), BirthWords.back(Birth(parts = listOf(back("body", null)))).map { it.first })
    }

    @Test
    fun `that it has been saved is said in few words, and without the name of a file`() {
        assertEquals("Saved to Downloads", BirthWords.saved("Saved to Downloads as Birth certificate of Skaii.png"))
        assertEquals("Saved to Downloads", BirthWords.saved("Saved to /home/somebody/Downloads/Birth certificate of Skaii (2).png"))
        assertEquals("Saved to Pictures", BirthWords.saved("""Saved to C:\Users\somebody\Pictures\Birth certificate of Skaii.png"""))
        assertEquals("Could not save it: the disk is full", BirthWords.saved("Could not save it: the disk is full"))
    }

    @Test
    fun `a light between two words is read as what it means`() {
        assertEquals(
            listOf("bold", "rather bold", "between bold and shy", "rather shy", "shy"),
            (1..5).map { BirthWords.trait(BirthTrait("bold-shy", it)) },
        )
        assertEquals(listOf(0, 4, null, null), listOf(1, 5, 0, 6).map { BirthWords.lit(BirthTrait("bold-shy", it)) })
        val odd = Birth(traits = listOf(BirthTrait("bold-shy", 9), BirthTrait("bold", 2), BirthTrait("chatty-quiet", 3)))
        assertEquals(listOf("chatty-quiet"), BirthWords.traits(odd).map { it.axis }, "what cannot be shown is left out")
    }

    @Test
    fun `what it loves, what not, and what it is drawn to`() {
        val birth = Birth(
            likes = listOf(BirthThing("feasts", "a good feast"), BirthThing("storms", "storms")), dislike = BirthThing("being-poked", "being poked"),
            leanings = BirthLeanings(BirthThing("stars", "the stars"), BirthThing("music", "music")),
        )
        assertEquals("It loves a good feast and storms.", BirthWords.loves(birth))
        assertEquals("It does not like being poked.", BirthWords.dislikes(birth))
        assertEquals("Most of all it is drawn to the stars, and now and then to music.", BirthWords.drawn(birth))
        assertEquals(listOf(null, null, null), listOf(BirthWords.loves(Birth()), BirthWords.dislikes(Birth()), BirthWords.drawn(Birth())))
    }

    @Test
    fun `its day always has its year, and is the same wherever it is read`() {
        assertEquals("Hatched on 27 December 2026", BirthWords.hatched(Birth(day = "2026-12-27")))
        assertNull(BirthWords.hatched(Birth()))
        assertNull(BirthWords.hatched(Birth(day = "soon")))
    }

    /** What a server sends, with what this client does not know in it, and without what it does. */
    @Test
    fun `an answer of a newer server or a poorer one can still be read`() {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }
        val newer = json.decodeFromString<Birth>(
            """{"generation":2,"name":"Pilo","rarity":"mythic","sign":"owl","parts":[{"slot":"fins","id":"long","tier":"mythic","name":"long fins","from":"aunt","odds":null}],"traits":[{"axis":"early-late","value":2}],"parent":null,"dislike":null}""",
        )
        assertEquals("Mythic", BirthWords.type(newer))
        assertEquals("Fins: long fins, mythic", BirthWords.whole(newer.parts.single()))
        assertTrue(BirthWords.news(newer).isEmpty() && BirthWords.handedDown(newer).isEmpty() && BirthWords.back(newer).isEmpty())
        assertEquals("rather early", BirthWords.trait(newer.traits.single()))
        assertEquals(Birth(), json.decodeFromString<Birth>("{}"))
    }
}
