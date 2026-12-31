package com.silencelen.huginn.notify

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import kotlin.math.ceil

/**
 * What a notice has room for. How large one becomes no app is told: this goes by a box that is smaller than what the system gives an open one with
 * a large text on a narrow phone, whatever the phone is like, and lays the words out in it in the size that its person has chosen.
 *
 * ⚠ IT IS READ WHERE THE PHONE IS THEN: one that lies on its side is turned back, and one that is open is folded up. So it goes by the narrowest.
 *
 * @param face the buddy's face stands beside its words, and takes its part of them
 */
internal class NoticeRoom(context: Context, face: Boolean) {
    /** How wide its title, its text and the row of its buttons are, and how high the words, in dp. */
    private class Box(val title: Int, val text: Int, val row: Int, val high: Int)

    private val px = context.resources.displayMetrics
    private val box = narrowest(context.resources.configuration).let { wide ->
        val less = NARROW_DP - wide.coerceAtMost(NARROW_DP)
        // Before Android 12 the system gives an open one 294 dp of the shade, and 358 since.
        val low = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) 64 else 0
        if (face) Box(title = 160 - less, text = 220 - less, row = 260 - less, high = 162 - low) else Box(title = wide - 120, text = wide - 120, row = wide - 64, high = 192 - low)
    }
    private val pen = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    private val bold = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = sp(TEXT_SP); typeface = Typeface.DEFAULT_BOLD }
    private fun dp(n: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n.toFloat(), px)
    private fun sp(n: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, n, px)

    private fun rows(words: String, size: Float, wide: Int): StaticLayout {
        pen.textSize = sp(size)
        return StaticLayout.Builder.obtain(words, 0, words.length, pen, dp(wide).toInt().coerceAtLeast(1)).setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            // The rows of Chinese, Hindi or Thai are higher than those of the letters here, and the system counts them so.
            .setUseLineSpacingFromFallbacks(true).build()
    }

    /** Whether all of [text] can be read in it, under its [title]: a long one takes its rows from the text, but no more than two. */
    fun holds(title: String, text: String): Boolean {
        val above = rows(title, TITLE_SP, box.title).let { it.getLineBottom(minOf(it.lineCount, 2) - 1) }
        return above + rows(text, TEXT_SP, box.text).height <= dp(box.high)
    }

    fun isOneRow(text: String): Boolean = rows(text, TEXT_SP, box.text).lineCount <= 1

    /** The row of its buttons. */
    val row: Int get() = dp(box.row).toInt()

    /** What a button with these [words] takes of that. Some phones have them in capitals. */
    fun wide(words: String): Int = ceil(maxOf(bold.measureText(words), bold.measureText(words.uppercase())) + dp(BUTTON_DP)).toInt()

    private companion object {
        /** A phone as wide as the first has no more room beside the face when it is wider, and one as wide as the second none at all. */
        const val NARROW_DP = 360
        const val PHONE_DP = 411
        /** What is as wide as the first whichever way it is held is no phone, or one that is open: closed it may be as narrow as the second. */
        const val OPEN_DP = 480
        const val CLOSED_DP = 320

        fun narrowest(screen: Configuration): Int = screen.smallestScreenWidthDp.takeIf { it > 0 }.let { least ->
            minOf(screen.screenWidthDp, least ?: PHONE_DP, if (least != null && least >= OPEN_DP) CLOSED_DP else PHONE_DP)
        }
        const val TITLE_SP = 16f
        const val TEXT_SP = 14f
        const val BUTTON_DP = 32
    }
}
