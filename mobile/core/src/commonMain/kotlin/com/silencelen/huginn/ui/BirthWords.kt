package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Birth
import com.silencelen.huginn.data.BirthPart
import com.silencelen.huginn.data.BirthTrait
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The words on a birth certificate. They say what somebody is to know of the buddy, and never more than is true: how likely
 * something was is only said of what came by chance.
 */
object BirthWords {
    const val TITLE = "Birth certificate"
    const val FIRST = "The first of its family"
    const val NEW = "New in the family"
    const val MADE_OF = "What it is made of"
    const val IS_LIKE = "What it is like"
    const val SHIMMERS = "And it shimmers. Very few do."
    /** While it is on its way, and when it does not come. */
    const val COMES = "It is being fetched…"
    const val AGAIN = "Try again"
    const val PUT_AWAY = "Put it away"

    /**
     * What there is to say once it has been saved, of all a device says to that: `Saved to Downloads`, for that a file has a name is of
     * no use to anybody here. What went wrong is said as it is.
     */
    fun saved(said: String): String {
        val where = said.removePrefix(SAVED_TO).takeIf { it != said } ?: return said
        val folders = where.split('/', '\\').filter { it.isNotBlank() }
        return SAVED_TO + if (folders.size > 1) folders[folders.size - 2] else where.substringBefore(" as ")
    }
    private const val SAVED_TO = "Saved to "

    /** What it is called as a picture that is kept. */
    fun file(name: String): String = if (name.isBlank()) TITLE else "$TITLE of $name"

    /** `Hatched on 27 December 2026`. With its year always: it is kept for longer than one. Null: the server did not say. */
    fun hatched(birth: Birth): String? = TimeWords.date(birth.day)?.let { "Hatched on $it" }

    /** Whose child it is: `The second of its family, child of Tisail`. */
    fun family(birth: Birth): String? = when {
        birth.isFirst -> FIRST
        birth.generation < 1 -> null
        else -> "The ${GardenWords.nth(birth.generation)} of its family" + birth.parent?.name?.takeIf { it.isNotBlank() }?.let { ", child of $it" }.orEmpty()
    }

    private val TIERS = mapOf("common" to "common", "uncommon" to "uncommon", "rare" to "rare", "epic" to "very rare", "legendary" to "legendary")

    /** `very rare`. One this client does not know is called by the server's own word. */
    fun rarity(tier: String): String = TIERS[tier] ?: plain(tier)

    /** The same as what it is altogether: `Very rare`. */
    fun type(birth: Birth): String = capital(rarity(birth.rarity))

    /** How likely that very part was, where it came by chance and the server says so: `one in twelve`, `three in ten`. */
    fun odds(part: BirthPart): String? {
        val hundred = part.odds?.takeIf { it > 0 && it < 100 } ?: return null
        val (one, tens) = 100 / hundred to hundred / 10
        fun Double.isWhole() = abs(this - roundToInt()) < 0.01 * this
        return when {
            one.isWhole() -> "one in ${number(one.roundToInt())}"
            tens.isWhole() -> "${number(tens.roundToInt())} in ten"
            else -> "about one in ${number(one.roundToInt())}"
        }
    }

    private val SLOTS = mapOf("palette" to "Colour")

    /** `Ears`. */
    fun slot(slot: String): String = SLOTS[slot] ?: capital(plain(slot))

    /** `two leaves`. */
    fun part(part: BirthPart): String = part.name.ifBlank { plain(part.id) }

    /** All that is said of one part, for whoever has it read to them: `Ears: two leaves, rare, one in ten`. */
    fun whole(part: BirthPart): String = listOfNotNull("${slot(part.slot)}: ${part(part)}", rarity(part.tier).ifEmpty { null }, odds(part)).joinToString(", ")

    /** From this tier on something is worth a word of its own. */
    private val REMARKABLE = listOf("rare", "epic", "legendary")

    /**
     * What is rare in it, however common it is altogether: `with one legendary thing: its wings`, and where not all of them are as rare as
     * each other that is said of each, the rarest last: `with two rare things: its tail and its legendary wings`. Where they are too many to
     * name: `with four rare things, one of them legendary`. Null: there is nothing like that.
     */
    fun remark(birth: Birth): String? {
        val rare = birth.parts.filter { it.tier in REMARKABLE }.sortedBy { REMARKABLE.indexOf(it.tier) }
        val rarest = rare.lastOrNull()?.tier ?: return null
        val such = rare.count { it.tier == rarest }
        val all = "with ${number(rare.size)} ${rarity(if (such == rare.size) rarest else REMARKABLE.first())} ${if (rare.size == 1) "thing" else "things"}"
        if (rare.size <= MOST_NAMED) return "$all: " + list(
            rare.map { listOfNotNull("its", rarity(it.tier).takeIf { _ -> such < rare.size && it.tier != REMARKABLE.first() }, slot(it.slot).lowercase()).joinToString(" ") },
        )
        return if (such == rare.size) all else "$all, ${number(such)} of them ${rarity(rarest)}"
    }

    /** What nobody in its family had before it, and what it has from its parent. Neither is known of a first one. */
    fun news(birth: Birth): List<BirthPart> = birth.parts.filter { it.from == BirthPart.NEW }
    fun handedDown(birth: Birth): List<BirthPart> = birth.parts.filter { it.from == BirthPart.PARENT }

    /** What its parent did not have and somebody before that did: by whom, the last of them first, as `Back from Tisail`. */
    fun back(birth: Birth): List<Pair<String, List<BirthPart>>> = birth.parts.filter { it.from == BirthPart.EARLIER }
        .groupBy { it.earlier }.toList().sortedByDescending { it.first?.generation ?: 0 }
        .map { (whom, parts) -> (whom?.name?.takeIf { it.isNotBlank() }?.let { "Back from $it" } ?: "Back in the family") to parts }

    /** `From Tisail`. */
    fun from(birth: Birth): String = "From ${birth.parent?.name?.takeIf { it.isNotBlank() } ?: "its parent"}"

    /** The two words a trait is between: `bold` and `shy`. */
    fun ends(trait: BirthTrait): Pair<String, String> =
        trait.axis.substringBefore('-').trim() to trait.axis.substringAfter('-', "").replace('-', ' ').trim()

    /** Those of them that can be shown: with two words, and a place between them. */
    fun traits(birth: Birth): List<BirthTrait> = birth.traits.filter { t -> lit(t) != null && ends(t).let { it.first.isNotEmpty() && it.second.isNotEmpty() } }

    /** So many lights hang between them. */
    const val LIGHTS = 5

    /** Which of them is lit, from 0. Null: the server says something this client cannot show. */
    fun lit(trait: BirthTrait): Int? = (trait.value - 1).takeIf { it in 0 until LIGHTS }

    /** That in words: `bold`, `rather bold`, `between bold and shy`, `rather shy`, `shy`. */
    fun trait(trait: BirthTrait): String {
        val (one, other) = ends(trait)
        return when (lit(trait)) { 0 -> one; 1 -> "rather $one"; 2 -> "between $one and $other"; 3 -> "rather $other"; 4 -> other; else -> "" }
    }

    /** `It loves a good feast and clear skies.` */
    fun loves(birth: Birth): String? = birth.likes.map { it.name }.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { "It loves ${list(it)}." }

    fun dislikes(birth: Birth): String? = birth.dislike?.name?.takeIf { it.isNotBlank() }?.let { "It does not like $it." }

    /** `Most of all it is drawn to the stars, and now and then to music.` */
    fun drawn(birth: Birth): String? {
        val main = birth.leanings?.main?.name?.takeIf { it.isNotBlank() } ?: return null
        return "Most of all it is drawn to $main" + birth.leanings.minor?.name?.takeIf { it.isNotBlank() }?.let { ", and now and then to $it" }.orEmpty() + "."
    }

    /** Its picture and that of its parent, as somebody tells of them. */
    fun picture(birth: Birth): String = "${birth.name.ifBlank { "It" }} on the day it hatched"
    fun parentPicture(birth: Birth): String = "${itsParent(birth)}, old by then"
    /** `Tisail, its parent`. */
    fun itsParent(birth: Birth): String = birth.parent?.name?.takeIf { it.isNotBlank() }?.let { "$it, its parent" } ?: "Its parent"

    private const val MOST_NAMED = 3
    private val NUMBERS = listOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
        .withIndex().associate { (n, word) -> n to word } + mapOf(15 to "fifteen", 20 to "twenty", 25 to "twenty-five", 50 to "fifty", 100 to "a hundred")

    private fun number(n: Int): String = NUMBERS[n] ?: "$n"
    private fun plain(code: String) = code.replace('-', ' ').trim()
    private fun capital(word: String) = word.replaceFirstChar { it.uppercase() }
    private fun list(all: List<String>) = if (all.size < 2) all.joinToString("") else "${all.dropLast(1).joinToString(", ")} and ${all.last()}"
}
