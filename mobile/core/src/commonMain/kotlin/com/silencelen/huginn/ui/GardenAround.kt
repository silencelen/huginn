package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenWork

/**
 * The lands of the garden, from the left to the right. A picture does not say where one of them ends, but where the buddy has its
 * [shelter] in it: each begins so many columns [before] that.
 */
enum class GardenLand(internal val shelter: String, internal val before: Int) { HOME("", 0), WOODS("tent", 201), MOUNTAINS("cabin", 218), SEA("hut", 251) }

/**
 * How it is round whoever is in the garden, as far as that can be heard ([GardenSound]).
 *
 * @param lands how much of what they see is each of them, all together 1. None: they are in a room, where nothing is heard of those.
 * @param winter there is snow on all of it
 * @param weather [GardenPicture.weather]
 * @param fire one burns in what they see
 * @param bare it is winter without any snow ([GardenPicture.BARE])
 * @param window they are in a room, before the window that the buddy looks out of: the rain is heard through that
 * @param music what is played there. Null: nothing.
 */
data class GardenAround(
    val lands: Map<GardenLand, Float> = emptyMap(), val night: Boolean = false, val winter: Boolean = false, val weather: String? = null, val fire: Boolean = false, val bare: Boolean = false, val window: Boolean = false,
    val music: GardenMusic? = null,
) {
    /** There is nothing to be heard. */
    val silent: Boolean get() = !fire && music == null && lands.values.none { it > 0 } && !(window && wet > 0)

    /** So much of what comes down there is rain: in a storm all of it is, but where it is white that is snow. */
    internal val wet: Double get() = when (weather) {
        GardenPicture.RAIN -> 1.0
        GardenPicture.SHOWER -> 0.5
        GardenPicture.STORM -> if (winter) 0.0 else 1.0
        else -> 0.0
    }

    internal fun of(land: GardenLand): Double = lands[land]?.toDouble()?.takeIf { it > 0 }?.coerceAtMost(1.0) ?: 0.0
}

/** A tune that is played in the garden, again and again: the [id] of the work it is, and the [samples] of it once. */
class GardenMusic(val id: String, internal val samples: ShortArray) {
    override fun equals(other: Any?): Boolean = other is GardenMusic && other.id == id
    override fun hashCode(): Int = id.hashCode()

    companion object {
        /** This tune, as the buddy plays it on its guitar. Null: there is not a note in it. */
        fun of(work: GardenWork): GardenMusic? = GardenMusic(work.id, TuneSound.samples(work.bars(), TuneVoice.GUITAR)).takeIf { it.samples.isNotEmpty() }
    }
}

/** The lands of this picture, and the column that each of them begins at. */
internal fun GardenPicture.lands(): List<Pair<GardenLand, Int>> {
    val doors = places.filter { it.of == GardenPlace.SHELTER }.associate { it.shelter to (it.door.place()?.first ?: (it.x + it.wide / 2)) }
    return GardenLand.entries.filter { it == GardenLand.HOME || it.shelter in doors }.map { land -> land to (doors[land.shelter]?.let { it - land.before } ?: 0) }
}

/** How it is there for whoever sees the columns [seen] of this picture, with a [fire] in them or without. */
fun GardenPicture.around(seen: IntRange, fire: Boolean): GardenAround {
    val (there, from) = lands().unzip()
    val many = (seen.last - seen.first + 1).coerceAtLeast(1)
    val lands = there.withIndex().associate { (i, land) ->
        // What is over the edges of the picture is more of what is at them.
        val (first, last) = (if (i == 0) seen.first else maxOf(from[i], seen.first)) to (if (i == there.lastIndex) seen.last else minOf(from[i + 1] - 1, seen.last))
        land to (last - first + 1).coerceAtLeast(0) / many.toFloat()
    }.filterValues { it > 0 }
    return GardenAround(lands, night, winter = season == GardenPicture.WINTER, weather, fire, bare = season == GardenPicture.BARE)
}
