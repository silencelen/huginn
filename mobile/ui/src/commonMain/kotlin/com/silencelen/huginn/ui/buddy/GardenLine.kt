package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenClothes
import com.silencelen.huginn.data.GardenPiece
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenDressing
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.place
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/*
 * The buddy's washing line: what it can wear hangs there, and nothing of what it wears just now. The posts, the rope and the
 * pegs are in the picture of the garden.
 */

/** What they press on for one of them goes halfway to the next one and no further than this, in pixels of the picture. It is so high, and begins so far over the rope. */
private const val WIDE = 9
private const val TALL = 26
private const val OVER = 4

/** With something else to do it does not come for longer than this, and has it on all the same. */
private const val WAITS_MS = 7_000L

/**
 * A press on something there has the buddy come and put it on, and one on the empty place of what it wears has that hung up
 * again. Whoever chooses twice has the second one put on.
 *
 * @param worn what it wears, by the server's word for that. Null: nothing.
 * @param comes it is here, and can walk. Where it cannot it has that on at once, wherever it is.
 */
@Composable
internal fun GardenView.Clothes(
    clothes: GardenClothes, sheets: Map<String, BuddySheet>, worn: String?, visit: GardenVisit, comes: Boolean, ring: Color, playing: StateFlow<Boolean>, onDress: (String?) -> Unit,
) {
    val at = clothes.at.place()
    val all = clothes.pieces.mapNotNull { piece -> piece.at.place()?.let { piece to it } }
    val columns = all.map { (_, place) -> place.first }
    for ((piece, place) in all) key(piece.id) {
        Hangs(piece, place, columns.around(place.first), sheets[piece.id], worn = piece.id == worn, chosen = visit.wears?.let { it.piece == piece.id || it.piece == null && piece.id == worn } == true, ring, playing) {
            val wish = piece.id.takeIf { it != worn }
            if (comes && at != null) visit.wears = GardenDressing(wish, at) else onDress(wish)
        }
    }
    val wish = visit.wears
    LaunchedEffect(wish, comes) {
        if (wish == null) return@LaunchedEffect
        if (comes) delay(WAITS_MS)
        if (visit.wears == wish) { visit.wears = null; onDress(wish.piece) }
    }
}

/** From halfway to the one before column [x] to halfway to the one after it. */
private fun List<Int>.around(x: Int): IntRange =
    maxOf(x - WIDE, filter { it < x }.maxOrNull()?.let { (it + x + 1) / 2 } ?: (x - WIDE))..minOf(x + WIDE, filter { it > x }.minOrNull()?.let { (it + x - 1) / 2 } ?: (x + WIDE))

/** One of them [at] its place, which can be pressed [across] these columns. Where it is [worn] there is only that place. */
@Composable
private fun GardenView.Hangs(piece: GardenPiece, at: Pair<Int, Int>, across: IntRange, sheet: BuddySheet?, worn: Boolean, chosen: Boolean, ring: Color, playing: StateFlow<Boolean>, onPress: () -> Unit) {
    if (!worn && sheet != null) Standing(sheet, BuddyClips.NOW, at, playing)
    Touch(
        GardenPlace(x = across.first, y = at.second - OVER, wide = across.last - across.first + 1, tall = TALL),
        if (worn) GardenWords.worn(piece.id) else GardenWords.called(GardenWords.piece(piece.id)), if (worn) GardenWords.TAKE_OFF else GardenWords.PUT_ON,
        ring, "$GARDEN_TAG.hangs.${piece.id}", chosen = chosen, onPress = onPress,
    )
}
