package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.ui.BubbleBox

/** Where so many bubbles go round the buddy at [body], in the [room] there is: for whoever makes a window as large as they are. */
fun Density.placesRound(body: BubbleBox, count: Int, room: BubbleBox): List<BubbleBox> = ringOf(1f).places(count, body, room)

/**
 * The [bubbles], each of them at one of these [places], in a window that has nothing else in it.
 *
 * @param pictures what is in them. Null: this server has none, or they are not here yet.
 * @param dark all is dark behind them
 */
@Composable
fun BubblesAlone(bubbles: List<Bubble>, places: List<BubbleBox>, pictures: BubblePictures?, still: Boolean, dark: Boolean, modifier: Modifier = Modifier) = AsDrawn {
    CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty(), LocalNames provides 1f) {
        Layout({ bubbles.forEachIndexed { n, it -> SoapBubble(it, nth = n, still = still, dark = dark) } }, modifier.fillMaxSize()) { all, room ->
            val put = all.map { it.measure(Constraints(maxWidth = (BUBBLE_WIDE + 8.dp).roundToPx())) }
            layout(room.maxWidth, room.maxHeight) { for ((it, at) in put.zip(places)) it.place(at.left + (at.wide - it.width) / 2, at.top) }
        }
    }
}
