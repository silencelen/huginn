package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenRoom

/**
 * The window of a [room] ([Garden.rooms]) that the buddy looks out of, or the rug on which it does something else in there.
 *
 * @property part the one of its parts that this is in, by the number which that keeps for good, and the [key] of its picture
 * @property x the column its feet are in and [y] the row, counted from where part 0 begins, or began
 * @property right it looks that way
 * @property thinks what is in a cloud over its head there, by the name of that picture
 */
data class GardenWindow(val room: String, val part: Int, val key: String, val x: Int, val y: Int, val right: Boolean = false, val thinks: String? = null)

/** The one it is at now ([GardenBusy.inside]). Null: it is at none, or at one in a room, or in a part of one, that is not there to be seen ([newestParts]). */
fun Garden.window(): GardenWindow? {
    val inside = busy?.inside ?: return null
    val room = rooms[inside.room] ?: return null
    val seen = room.newestParts() ?: return null
    val (x, y) = inside.at.place()?.takeIf { it.first >= 0 } ?: return null
    val n = x / room.wide
    val key = room.parts.getOrNull(n)?.takeIf { room.from + n >= seen.from } ?: return null
    return GardenWindow(inside.room, room.from + n, key, room.from * room.wide + x, y, busy.right, inside.thinks)
}
