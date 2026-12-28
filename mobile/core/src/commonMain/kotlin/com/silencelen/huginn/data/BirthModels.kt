package com.silencelen.huginn.data

import kotlinx.serialization.Serializable

/**
 * `GET /v1/garden/birth`: what the birth certificate of one of the family says. Only of one that has hatched: of who is in an
 * egg the server says nothing. What it is made of comes in the server's own words, as a newer one knows parts this client does not;
 * how rare that is, and what it is like, by words this client says in its own way (BirthWords).
 */
@Serializable
data class Birth(
    val generation: Int = 0,
    val name: String = "",
    /** The day it hatched on, as `2026-12-27`: one of its garden. */
    val day: String = "",
    /** How rare it is altogether: `common`, `uncommon`, `rare`, `epic`, `legendary`. */
    val rarity: String = "",
    val shimmer: Boolean = false,
    val parts: List<BirthPart> = emptyList(),
    val traits: List<BirthTrait> = emptyList(),
    val likes: List<BirthThing> = emptyList(),
    val dislike: BirthThing? = null,
    val leanings: BirthLeanings? = null,
    /** Null: it is the first of its family, or nobody knows any more. */
    val parent: BirthParent? = null,
) {
    val isFirst: Boolean get() = generation == 1
}

/** One of the things it is made of: what it has for [slot], `ears`, by a short [name] that goes after that. */
@Serializable
data class BirthPart(
    val slot: String = "",
    val id: String = "",
    val tier: String = "",
    val name: String = "",
    /** Whom in its family it has that from: [PARENT], [EARLIER] or [NEW]. Null for the first of a family, and where the server does not know. */
    val from: String? = null,
    /** The last one before its parent who had it, where that is [EARLIER]. */
    val earlier: BirthParent? = null,
    /** In how many of a hundred that very part comes to be. Only of what came by chance, and not from anybody. */
    val odds: Double? = null,
) {
    companion object {
        const val PARENT = "parent"
        const val EARLIER = "earlier"
        const val NEW = "new"
    }
}

/** Where it is between two words, [axis] `bold-shy`: 1 is the first of them, 5 the second, and 3 between. */
@Serializable
data class BirthTrait(val axis: String = "", val value: Int = 0)

@Serializable
data class BirthThing(val id: String = "", val name: String = "")

/** What it is drawn to most, and what now and then. */
@Serializable
data class BirthLeanings(val main: BirthThing? = null, val minor: BirthThing? = null)

@Serializable
data class BirthParent(val generation: Int = 0, val name: String = "")

/**
 * Somebody has pressed an egg open on this device, and whoever came out of it is to be introduced to them there: that one of its [family]
 * whose [generation] this is.
 */
@Serializable
data class Newborn(val family: String = "", val generation: Int = 0)

/** Where a device keeps whom it has to introduce, so that this outlives the app: one of them, or nobody. */
interface NewbornNote {
    suspend fun read(): Newborn?
    suspend fun write(whom: Newborn?)
}

/** A birth certificate with its pictures: [own], as it was on the day it hatched, and its parent as that was then. Null: they are not here yet, or cannot be had just now. */
data class BirthCertificate(val birth: Birth, val own: BuddySheet? = null, val parent: BuddySheet? = null) {
    /** With every picture that belongs to it. */
    val whole: Boolean get() = own != null && (parent != null || birth.parent == null)
}
