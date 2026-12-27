package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.silencelen.huginn.data.BuddyCredit
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenWindow
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.houseOf
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.window
import kotlinx.coroutines.flow.StateFlow

/*
 * What the weather of its town does with the buddy in the garden: the umbrella it has over it, and the window of its library at which it
 * waits for the end of the rain. What the rain and the winter do to the land is all in the picture, and in what falls there.
 */

/** What the buddy has over it while it rains, with its foot [by] so far from the buddy's feet, for one that looks to the left. */
internal class Umbrella(val sheet: BuddySheet, val by: Pair<Int, Int>) {
    /** From the ground to the top of it. */
    val high: Int = (sheet.foot.place()?.second ?: sheet.ground()) - (sheet.extent(BuddyClips.NOW)?.top ?: 0) - by.second
}

/** The one it has now. Null: none, or its picture is not here yet. */
internal fun GardenState.umbrella(): Umbrella? = garden?.over?.at?.place()?.let { by -> over?.let { Umbrella(it, by) } }

/** Its [umbrella] over the buddy, which is where [at] says: turned round with it, and [walks] it, that sways a little. */
@Composable
internal fun GardenView.Over(umbrella: Umbrella, walks: Boolean, mirrored: Boolean, playing: StateFlow<Boolean>, at: () -> GardenSpot?) {
    val (dx, dy) = umbrella.by
    Goes(umbrella.sheet, if (walks && BuddyClips.WALK in umbrella.sheet.clips) BuddyClips.WALK else BuddyClips.NOW, playing, Modifier.testTag("$GARDEN_TAG.over"), mirrored) {
        at()?.let { (it.x + if (it.mirrored) -dx else dx).toFloat() to (it.y - it.up + dy).toFloat() }
    }
}

/** The window it looks out of now, or the rug it is on in one of its houses ([GardenWindow]). Null: it is at none, or out on a trip, or asleep, whatever the garden says still. */
internal fun GardenState.atWindow(state: BuddyState): GardenWindow? = garden?.window()?.takeIf { !state.asleep && !state.travels && whereabouts() == Whereabouts.Home }

/** Before the door of the house that [window] is in: there it goes in. Null: this picture has no such door. */
private fun GardenPicture.sill(window: GardenWindow): Pair<Int, Int>? =
    places.firstOrNull { it.of == GardenPlace.HOUSE && it.house == houseOf(window.room) }?.door?.place()?.let { (x, y) -> x to y + 1 }

/**
 * The place at which it goes in to its [window], as soon as this device has that part of the room to show it there: until then it waits
 * before the door. By another light the room has other pictures, and it stays in there meanwhile.
 */
@Composable
internal fun GardenState.doorTo(window: GardenWindow?, keeper: GardenKeeper): Pair<Int, Int>? {
    val seen = remember(window?.room) { booleanArrayOf(false) }
    if (window == null) return null
    LaunchedEffect(window.key) { keeper.part(window.room, window.part, window.key) }
    if (window.key in parts) seen[0] = true
    return if (seen[0]) land?.sill(window) else null
}

/** What it is like in its town, in [words], and under that whose data that is. */
@Composable
internal fun TownWeather(words: String, credit: List<BuddyCredit>) = Column(verticalArrangement = Arrangement.spacedBy(Scale.s4)) {
    Text(words, Modifier.testTag("$BUDDY_PAGE_TAG.weather"), style = MaterialTheme.typography.bodyMedium)
    BuddyCredits(credit)
}
