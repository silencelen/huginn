package com.silencelen.huginn.ui

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The geometry of the conversation ruler on a long session (D3c; variant A of the
 * owner's mockup "Ruler on long sessions"): the ruler shows a STRETCH of the
 * person's messages at a usable spacing, and scrolls back for more.
 *
 * A message's ORDER is its number among the person's messages: message k is at
 * order k, a byte between two messages runs straight from one to the next, and
 * the end of the conversation is at order [count]. A stretch is [size] messages
 * from order `s` (fractional while it moves). A byte's place on it blends where
 * it lies in the stretch's bytes with where it lies in its order, half each
 * ([BLEND]): two messages always stand at least half a slot apart, however close
 * their bytes, and long gaps still read as gaps.
 *
 * @param at the messages' bytes, oldest first ([com.silencelen.huginn.data.PersonMark.at]).
 * @param total the bytes the ruler stands for ([RulerMarks.total]).
 */
class RulerStretch(private val at: List<Long>, val total: Long) {

    /** How many messages the ruler knows. */
    val count: Int get() = at.size

    /** The byte of message [k]. */
    fun byteOfMessage(k: Int): Long = at[k]

    /** The order of byte [b]: k at message k, straight between two, [count] at the end; before the first message, 0. */
    fun orderOf(b: Double): Double {
        val m = at.size
        if (m == 0 || b <= at[0]) return 0.0
        if (b >= total) return m.toDouble()
        var lo = 0
        var hi = m - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (at[mid] <= b) lo = mid else hi = mid - 1
        }
        val next = if (lo + 1 < m) at[lo + 1] else total
        return lo + (b - at[lo]) / max(1L, next - at[lo])
    }

    /**
     * The byte at order [x], straight between two messages. A stretch from the
     * very start (order 0) takes in what comes before the first message too.
     */
    fun byteOf(x: Double): Double {
        val m = at.size
        if (m == 0 || x <= 0.0) return 0.0
        if (x >= m) return total.toDouble()
        val k = floor(x).toInt()
        val next = if (k + 1 < m) at[k + 1] else total
        val from = if (k == 0) 0L else at[k]
        return from + (next - from) * (x - k)
    }

    /** The furthest a stretch of [size] can start: it then ends at the newest message. */
    fun maxStart(size: Int): Double = max(0, at.size - size).toDouble()

    /**
     * Where byte [b] sits, in pixels from the top, on a ruler [height] tall with
     * [pad] at each end that shows [size] messages from order [s]. Outside 0 to
     * [height] when it lies beyond the stretch.
     */
    fun y(b: Double, s: Double, size: Int, height: Float, pad: Float): Float {
        val n = max(1, size)
        val lo = byteOf(s)
        val hi = byteOf(s + n)
        val place = (1 - BLEND) * (b - lo) / max(1.0, hi - lo) + BLEND * (orderOf(b) - s) / n
        return (pad + (height - 2 * pad) * place).toFloat()
    }

    /** The messages worth drawing or touching for a stretch: its own and one beyond each end. */
    fun range(s: Double, size: Int): IntRange =
        max(0, floor(s).toInt() - 1)..min(at.size - 1, ceil(s + size).toInt() + 1)

    companion object {
        /** How much order (rather than bytes) places a tick: half, so a burst keeps half a slot. */
        const val BLEND = 0.5

        /**
         * How many messages a ruler [height] tall shows: as many as fit [slot]
         * apart between its [pad]s, at least 4, at most all [count].
         */
        fun size(height: Float, pad: Float, slot: Float, count: Int): Int =
            min(count, max(4, floor((height - 2 * pad) / slot).toInt()))

        /**
         * Where a stretch of [size] starts so the rows on screen (orders [top] to
         * [bottom]) stay inside it, a few messages from its ends: [base] when they
         * already are. Rows taller than the stretch keep their top in view.
         */
        fun follow(base: Double, top: Double, bottom: Double, size: Int, maxStart: Double): Double {
            val m = min(3.0, size / 5.0)
            var t = base
            if (bottom - top > size - 2 * m || top < t + m) {
                t = top - m
            } else if (bottom > t + size - m) {
                t = bottom - size + m
            }
            return t.coerceIn(0.0, maxStart)
        }

        /**
         * How fast a finger held at [y] rolls the stretch on a ruler [height]
         * tall: 0 away from the ends, rising to -1 at the top (back in time) and
         * 1 at the bottom over an end [zone].
         */
        fun edgeSpeed(y: Float, height: Float, zone: Float): Float = when {
            zone <= 0f || height <= 0f -> 0f
            y < zone -> -(1f - y / zone)
            y > height - zone -> 1f - (height - y) / zone
            else -> 0f
        }
    }
}
