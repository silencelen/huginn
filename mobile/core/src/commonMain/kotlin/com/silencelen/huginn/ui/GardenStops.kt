package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace

/*
 * The places of the garden that have a name: where they are in its picture, what the line at the top says, and what is on the map. Pure.
 */

/** They are beside each other in this order. */
enum class GardenStop { HOME, HOUSES, PATCH, WOODS, MOUNTAINS, SEA }

/**
 * Where one of them is in this garden.
 *
 * @param from the first column of it, and [until] the first one of the next
 * @param at the column somebody flies to
 * @param cut the columns of it that are its picture on the map: that is as high as it is wide
 */
data class GardenStopAt(val stop: GardenStop, val from: Int, val until: Int, val at: Int, val cut: IntRange)

/** The lowest row in their pictures on the map: some of the ground is, too. */
const val STOP_GROUND = 244

/** The ones that are there in this garden, from the left to the right. A young one has fewer. */
fun GardenPicture.stops(): List<GardenStopAt> {
    val lands = lands().toMap()
    fun shelter(land: GardenLand) = places.firstOrNull { it.of == GardenPlace.SHELTER && it.shelter == land.shelter }
    val some = ArrayList<GardenStopAt>()
    fun add(stop: GardenStop, from: Int, at: Int, cut: Int, wide: Int) { some += GardenStopAt(stop, from, this.wide, at, cut.coerceIn(0, (this.wide - wide).coerceAtLeast(0)).let { it until it + wide }) }
    val silo = places.firstOrNull { it.of == GardenPlace.SILO }
    // ⚠ A LIGHT IS ALL IN A PICTURE OR NOT IN IT: half of one looks like half a moon. So the bed is there without the lamp of the lookout beside it, and the hut at the sea without the lighthouse.
    // Between the tree and its silo.
    (silo?.let { it.x - 37 } ?: stand.place()?.first ?: 0).let { add(GardenStop.HOME, 0, it, it - 37, 120) }
    val houses = places.filter { it.of == GardenPlace.HOUSE }.sortedBy { it.x }
    if (houses.isNotEmpty()) houses[(houses.size - 1) / 2].let { mid -> (mid.x + mid.wide / 2).let { add(GardenStop.HOUSES, houses.first().x - 6, it, it - 65, 130) } }
    places.firstOrNull { it.of == GardenPlace.BUILD && it.build == PATCH }?.let { add(GardenStop.PATCH, it.x - 14, it.x + it.wide * 3 / 5, it.x + it.wide / 2 - 65, 126) }
    shelter(GardenLand.WOODS)?.let { add(GardenStop.WOODS, lands.getValue(GardenLand.WOODS), it.x + 29, it.x - 33, 120) }
    shelter(GardenLand.MOUNTAINS)?.let { add(GardenStop.MOUNTAINS, lands.getValue(GardenLand.MOUNTAINS), it.x + 42, it.x - 20, 130) }
    shelter(GardenLand.SEA)?.let { add(GardenStop.SEA, lands.getValue(GardenLand.SEA), it.x - 8, it.x - 26, 140) }
    some.sortBy { it.from }
    return some.mapIndexed { n, it -> it.copy(until = some.getOrNull(n + 1)?.from ?: this.wide) }
}

/**
 * The place that column [x] is in. At a border it is the one it [was] for some columns more, so that it is not one and then the other while somebody
 * goes a little this way and that.
 */
fun List<GardenStopAt>.at(x: Float, was: GardenStop? = null): GardenStop? =
    firstOrNull { it.stop == was && x >= it.from - SLACK && x < it.until + SLACK }?.stop ?: (lastOrNull { x >= it.from } ?: firstOrNull())?.stop

/** The one that somebody is at with column [x] in the middle of what they see, which is so many columns [across]. Null: they have more of the garden before them than one place. */
fun List<GardenStopAt>.seen(x: Float, across: Float, wide: Int, was: GardenStop? = null): GardenStop? = if (size > 1 && (across >= STOPS_SEEN || across >= wide)) null else at(x, was)

/** So many columns are more than one place. */
const val STOPS_SEEN = 1_000

/** So far over a border somebody goes before they are somewhere else. */
private const val SLACK = 12
private const val PATCH = "patch"
