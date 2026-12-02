package com.silencelen.huginn.share

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.Shares
import java.nio.ByteBuffer

/**
 * The phone's frame rules, free of Android so they can be held to: a long edge
 * of at most the cap (the shape kept, never enlarged), JPEG at ~0.8, and a frame
 * over the byte cap made again smaller (a lower quality, then three quarters of
 * the size) until it fits. A frame that cannot be made to fit is no frame.
 */
object FrameFit {
    /** Below this long edge a frame is not worth sending: give up instead. */
    private const val MIN_EDGE = 200

    /** The qualities tried at the first size; a smaller size starts lower, so each try is smaller than the last. */
    private val FIRST = floatArrayOf(Shares.QUALITY, 0.6f, 0.45f)
    private val SMALLER = floatArrayOf(0.6f, 0.45f)

    /** [w]x[h] scaled so its long edge is at most [longEdge]. */
    fun size(w: Int, h: Int, longEdge: Int): Pair<Int, Int> {
        val cw = w.coerceAtLeast(1)
        val ch = h.coerceAtLeast(1)
        if (maxOf(cw, ch) <= longEdge) return cw to ch
        return if (cw >= ch) longEdge to (ch.toLong() * longEdge / cw).toInt().coerceAtLeast(1)
        else (cw.toLong() * longEdge / ch).toInt().coerceAtLeast(1) to longEdge
    }

    /**
     * The JPEG of a [w]x[h] picture that fits: [encode] makes the bytes at a size
     * and quality (null: it cannot). Long edge at most [longEdge], at most [maxBytes].
     */
    fun fit(w: Int, h: Int, longEdge: Int, maxBytes: Int, encode: (w: Int, h: Int, quality: Float) -> ByteArray?): EncodedFrame? {
        var edge = longEdge.coerceAtMost(Shares.LONG_EDGE)
        var qualities = FIRST
        while (edge >= MIN_EDGE) {
            val (fw, fh) = size(w, h, edge)
            for (q in qualities) {
                val bytes = encode(fw, fh, q) ?: return null
                if (bytes.size in 1..maxBytes) return EncodedFrame(bytes, "image/jpeg", fw, fh)
            }
            edge = edge * 3 / 4
            qualities = SMALLER
        }
        return null
    }

}

/**
 * The change hash of one look, taken straight from ImageReader's RGBA_8888
 * plane: the desktop's 64-bit hash of every pixel exactly ([Shares.thumbHash]),
 * so the same pixels give the same hash on both clients, an identical screen
 * keeps its hash, and any changed pixel changes it.
 *
 * Row y starts at `y * rowStride`; a pixel is `pixelStride` bytes, R, G, B, A
 * first, and its R, G and B are hashed (alpha is not: the screen is opaque and
 * the JPEG has none). The padding after a row is never read, and the plane's
 * position is left where it was (the Bitmap copy reads it after this). One
 * instance per projection: its row buffers are kept from one look to the next.
 */
class PlaneHash {
    private var row = ByteArray(0)
    private var rgb = IntArray(0)

    fun of(plane: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int): Long {
        var hash = Shares.hashStart(width, height)
        if (width <= 0 || height <= 0) return hash
        // Up to the last pixel's B: the bytes after it may be the end of the plane.
        val bytes = (width - 1) * pixelStride + 3
        if (row.size < bytes) row = ByteArray(bytes)
        if (rgb.size < width) rgb = IntArray(width)
        val b = plane.duplicate()
        for (y in 0 until height) {
            b.position(y * rowStride)
            b.get(row, 0, bytes)
            var i = 0
            for (x in 0 until width) {
                rgb[x] = ((row[i].toInt() and 0xFF) shl 16) or ((row[i + 1].toInt() and 0xFF) shl 8) or (row[i + 2].toInt() and 0xFF)
                i += pixelStride
            }
            hash = Shares.hashPixels(hash, rgb, 0, width)
        }
        return hash
    }
}
