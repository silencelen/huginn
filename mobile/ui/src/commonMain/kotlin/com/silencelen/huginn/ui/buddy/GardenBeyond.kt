package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.ui.GardenTreetops

/** The land, and what there is of it where its picture ends: over it the top of the woods, under it more of its ground. */
@Composable
internal fun GardenView.Land(scene: Painting) {
    val tops = remember(scene) { scene.tops?.let { Treetops(it) } }
    // All in one picture, its sky goes on over it as well.
    val alone = scene.back == null
    Canvas(Modifier.fillMaxSize()) {
        draw(scene.image, 0, scene.image.width, 0, scene.image.width, this@Land, more = alone)
        if (!alone) ground(scene.image, this@Land)
        tops?.run { draw(scene.image, this@Land) }
    }
}

/** Its lowest rows once more, and once more, each time some way along, so that nobody sees that it is the same. */
private fun DrawScope.ground(image: ImageBitmap, view: GardenView) {
    val tall = GROUND.coerceAtMost(image.height)
    var y = image.height
    var n = 0
    while (view.down(y) < size.height) {
        for (x in intArrayOf(0, ALONG[n++ % ALONG.size])) drawImage(
            image,
            srcOffset = IntOffset(0, image.height - tall), srcSize = IntSize(image.width, tall),
            dstOffset = IntOffset(view.across(x), view.down(y)), dstSize = IntSize(view.across(x + image.width) - view.across(x), view.down(y + tall) - view.down(y)),
            filterQuality = view.softly,
        )
        y += tall
    }
}

/** The top of the woods, cut out of the leaves there are in the picture. */
private class Treetops(private val of: GardenTreetops) {
    /** Its edge goes along the pixels of the picture. */
    private val edge = Path().apply {
        moveTo(of.from.toFloat(), 0f)
        for (k in of.over.indices) for (x in k..k + 1) lineTo((of.from + x).toFloat(), -of.over[k].toFloat())
        for (k in of.under.indices.reversed()) for (x in intArrayOf(k + 1, k)) lineTo((of.from + x).toFloat(), of.under[k].toFloat())
        close()
    }

    fun DrawScope.draw(image: ImageBitmap, view: GardenView) {
        if (view.down(of.low) <= 0) return
        val some = IntSize(of.leaves.wide, of.leaves.tall)
        // The first row of the land is there: over that they go up from it.
        val (left, foot) = view.across(0).toFloat() to view.down(0)
        val (top, end) = foot - view.long(of.high) to foot + view.long(some.height - of.high)
        withTransform({
            translate(left, foot.toFloat())
            scale(view.fit.pixel, view.fit.pixel, Offset.Zero)
            clipPath(edge)
            scale(1 / view.fit.pixel, 1 / view.fit.pixel, Offset.Zero)
            translate(-left, -foot.toFloat())
        }) {
            for (n in 0..of.over.size / some.width) {
                // Each begins on the screen's pixel on which the one before it ends: nothing shines through between them.
                val (from, until) = (of.from + n * some.width).let { view.across(it) to view.across(it + some.width) }
                // Every other one the other way round: so one goes over into the next.
                scale(if (n % 2 == 0) 1f else -1f, 1f, Offset((from + until) / 2f, 0f)) {
                    drawImage(image, IntOffset(of.leaves.x, of.leaves.y), some, IntOffset(from, top), IntSize(until - from, end - top), filterQuality = view.softly)
                }
            }
        }
    }
}

private const val GROUND = 40
private val ALONG = intArrayOf(-41, 31, -19, 53)
