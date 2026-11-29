package com.silencelen.huginn.ui.pair

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A QR code as square modules on a white plate, from rows of '0'/'1' that
 * already carry their quiet zone (huginn core's `qr.rows`, the pairing contract).
 *
 * No QR library on this side: the core encodes, this draws. What drawing gets
 * wrong is what scanners are fussy about, so each rule is a test:
 * - dark modules BLACK on a WHITE plate in both themes. A themed QR (light ink on
 *   a dark card) is the inverse most phone scanners refuse.
 * - a whole number of pixels per module, at least [QR_MIN_MODULE_PX]: a module of
 *   8.48 px smears an edge across two pixels on every row.
 * - the quiet zone is empty, or the rows are refused: without the margin a
 *   scanner cannot find the finder patterns against the card around it.
 */

/** Modules of empty margin each side, part of [QrMatrix]'s rows. */
const val QR_QUIET: Int = 4

/** The smallest module this draws; below it, it draws nothing rather than a blur. */
const val QR_MIN_MODULE_PX: Int = 4

/** Version 1 (21) and version 40 (177), each with the quiet zone both sides. */
private const val MIN_SIDE = 21 + 2 * QR_QUIET
private const val MAX_SIDE = 177 + 2 * QR_QUIET

/** A checked N×N grid of modules, quiet zone included. */
class QrMatrix private constructor(val size: Int, private val ink: BooleanArray) {
    fun dark(x: Int, y: Int): Boolean = ink[y * size + x]

    override fun toString(): String = "QrMatrix(${size}x$size)"

    companion object {
        /**
         * Null for anything that is not a QR this can draw honestly: rows that are
         * not [size] strings of [size], a character other than '0'/'1', ink in the
         * quiet zone, or a size no QR version has.
         */
        fun parse(size: Int, rows: List<String>): QrMatrix? {
            if (size !in MIN_SIDE..MAX_SIDE || rows.size != size) return null
            val ink = BooleanArray(size * size)
            for ((y, row) in rows.withIndex()) {
                if (row.length != size) return null
                for ((x, c) in row.withIndex()) {
                    val on = when (c) { '1' -> true; '0' -> false; else -> return null }
                    val margin = x < QR_QUIET || y < QR_QUIET || x >= size - QR_QUIET || y >= size - QR_QUIET
                    if (on && margin) return null
                    ink[y * size + x] = on
                }
            }
            return QrMatrix(size, ink)
        }
    }
}

/** One dark module: its grid place and where it is drawn, in pixels from the plate's corner. */
data class QrModule(val x: Int, val y: Int, val leftPx: Int, val topPx: Int)

/** Everything a canvas needs, in whole pixels. [cells] counts every module, light ones included. */
data class QrDrawSpec(
    val modulePx: Int,
    val sidePx: Int,
    val cells: Int,
    val plate: Color,
    val ink: Color,
    val darkModules: List<QrModule>,
)

/**
 * The largest whole-pixel module that fits [maxSidePx], or null when that is
 * under [QR_MIN_MODULE_PX]. [darkTheme] is taken and ignored on purpose: the
 * plate is white and the ink black whatever the app's theme (the test says so).
 */
@Suppress("UNUSED_PARAMETER")
fun qrDrawSpec(m: QrMatrix, maxSidePx: Int, darkTheme: Boolean): QrDrawSpec? {
    val px = maxSidePx / m.size
    if (px < QR_MIN_MODULE_PX) return null
    val dark = ArrayList<QrModule>()
    for (y in 0 until m.size) for (x in 0 until m.size) {
        if (m.dark(x, y)) dark += QrModule(x, y, x * px, y * px)
    }
    return QrDrawSpec(px, px * m.size, m.size * m.size, Color.White, Color.Black, dark)
}

/**
 * [matrix] drawn at most [maxSide] across, snapped down to whole-pixel modules.
 * Draws nothing when even [QR_MIN_MODULE_PX] does not fit — the caller sizes it.
 */
@Composable
fun QrPlate(matrix: QrMatrix, modifier: Modifier = Modifier, maxSide: Dp = 280.dp) {
    val density = LocalDensity.current
    val maxPx = with(density) { maxSide.roundToPx() }
    val spec = remember(matrix, maxPx) { qrDrawSpec(matrix, maxPx, darkTheme = false) } ?: return
    val side = with(density) { spec.sidePx.toDp() }
    Canvas(modifier.size(side).semantics { contentDescription = "QR code for pairing a phone" }) {
        val m = spec.modulePx.toFloat()
        drawRect(spec.plate, Offset.Zero, Size(spec.sidePx.toFloat(), spec.sidePx.toFloat()))
        for (d in spec.darkModules) {
            drawRect(spec.ink, Offset(d.leftPx.toFloat(), d.topPx.toFloat()), Size(m, m))
        }
    }
}
