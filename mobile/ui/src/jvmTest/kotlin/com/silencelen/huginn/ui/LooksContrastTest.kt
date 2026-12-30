package com.silencelen.huginn.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.silencelen.huginn.ui.theme.DarkLook
import com.silencelen.huginn.ui.theme.Faint
import com.silencelen.huginn.ui.theme.HuginnLook
import com.silencelen.huginn.ui.theme.LightLook
import com.silencelen.huginn.ui.theme.PaperLook
import com.silencelen.huginn.ui.theme.stripGround
import kotlin.math.cbrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every text colour on every ground it can stand on, from the theme's own values: 4.5:1 for text, 3:1 for signs and strokes. A colour that is
 * changed until it is pretty is measured here again.
 */
class LooksContrastTest {

    private fun ratio(ink: Color, ground: Color): Float {
        val a = ink.compositeOver(ground).luminance()
        val b = ground.luminance()
        return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
    }

    private fun lightness(c: Color): Double = c.luminance().toDouble().let { if (it > 0.008856) 116 * cbrt(it) - 16 else 903.3 * it }

    private class Measured(val what: String, val ratio: Float, val least: Float)

    /** The grounds text stands on: the tiers up to that of a dialog, and a row that is selected or that is being pointed at. */
    private fun grounds(l: HuginnLook): Map<String, Color> = with(l.scheme) {
        mapOf(
            "background" to background, "lowest" to surfaceContainerLowest, "low" to surfaceContainerLow, "container" to surfaceContainer, "high" to surfaceContainerHigh,
            "a selected row" to primary.copy(alpha = 0.13f).compositeOver(background),
        )
    }

    private fun inks(l: HuginnLook): Map<String, Color> = mapOf(
        "onSurface" to l.scheme.onSurface, "onSurfaceVariant" to l.scheme.onSurfaceVariant, "primary" to l.scheme.primary, "secondary" to l.scheme.secondary, "tertiary" to l.scheme.tertiary, "error" to l.scheme.error,
        "working" to l.colors.stateWorking, "needs you" to l.colors.stateAttention, "ok" to l.colors.stateSuccess, "failed" to l.colors.stateError, "info" to l.colors.stateInfo,
    )

    private fun text(l: HuginnLook): List<Measured> = buildList {
        for ((n, ink) in inks(l)) for ((g, ground) in grounds(l)) add(Measured("$n on $g", ratio(ink, ground), 4.5f))
        // A dot nearly everywhere; as a word it is only in the phone's widget.
        add(Measured("waiting", ratio(l.colors.stateIdle, l.scheme.background), 4.5f))
        with(l.scheme) {
            // What is on the topmost tier: a menu's row that is pointed at, a chip in a dialog.
            for ((n, ink) in mapOf("onSurface" to onSurface, "onSurfaceVariant" to onSurfaceVariant, "a verb that deletes" to onErrorContainer, "primary" to primary)) add(Measured("$n on highest", ratio(ink, surfaceContainerHighest), 4.5f))
            for ((n, ink) in mapOf("onSurfaceVariant" to onSurfaceVariant, "primary" to primary)) add(Measured("$n, asked for, on background", ratio(ink.copy(alpha = Faint.ASKED), background), 4.5f))
            add(Measured("onPrimary", ratio(onPrimary, primary), 4.5f))
            add(Measured("onSecondary", ratio(onSecondary, secondary), 4.5f))
            add(Measured("onError", ratio(onError, error), 4.5f))
            add(Measured("onPrimaryContainer", ratio(onPrimaryContainer, primaryContainer), 4.5f))
            add(Measured("onErrorContainer", ratio(onErrorContainer, errorContainer), 4.5f))
            // On a breath of its own colour: a banner, a link, the switch that is on.
            for ((n, ink) in mapOf("primary" to primary, "error" to error, "needs you" to l.colors.stateAttention)) for ((g, under) in mapOf("background" to background, "low" to surfaceContainerLow)) {
                add(Measured("$n on its own tint over $g", ratio(ink, ink.copy(alpha = 0.12f).compositeOver(under)), 4.5f))
            }
        }
        with(l.syntax) {
            for ((n, ink) in mapOf("keyword" to keyword, "string" to string, "number" to number, "comment" to comment, "function" to function, "meta" to meta, "added" to added, "removed" to removed)) add(Measured("code: $n", ratio(ink, l.scheme.surfaceContainerLowest), 4.5f))
        }
    }

    /** What came with the cards, the menus and Ctrl K: more grounds than the tiers. */
    private fun pieces(l: HuginnLook): List<Measured> = buildList {
        val strip = stripGround(l.scheme)
        for ((n, ink) in mapOf("needs you" to l.colors.stateAttention, "onSurface" to l.scheme.onSurface)) add(Measured("$n on the strip over a card's foot", ratio(ink, strip), 4.5f))
        for ((n, ink) in mapOf("onSurface" to l.scheme.onSurface, "onSurfaceVariant" to l.scheme.onSurfaceVariant)) {
            add(Measured("$n on a block of what was said", ratio(ink, l.scheme.primary.copy(alpha = 0.16f).compositeOver(l.scheme.background)), 4.5f))
        }
    }

    private fun signs(l: HuginnLook): List<Measured> = buildList {
        val all = grounds(l) + ("highest" to l.scheme.surfaceContainerHighest)
        for ((g, ground) in all) {
            // An edge is seen against what it stands on; nothing with an edge stands on the topmost tier.
            if (g != "highest") add(Measured("outline on $g", ratio(l.scheme.outline, ground), 3f))
            for ((n, ink) in inks(l) + ("waiting" to l.colors.stateIdle)) add(Measured("a dot, $n, on $g", ratio(ink, ground), 3f))
        }
        add(Measured("the knob of a switch that is off", ratio(l.scheme.onSurfaceVariant, l.scheme.surfaceContainerHighest), 3f))
        for ((g, ground) in mapOf("background" to l.scheme.background, "low" to l.scheme.surfaceContainerLow)) {
            add(Measured("a scroll bar on $g", ratio(l.scheme.onSurfaceVariant.copy(alpha = Faint.THUMB), ground), 3f))
            add(Measured("a mark on the ruler over $g", ratio(l.scheme.primary.copy(alpha = Faint.TICK), ground), 3f))
        }
        for ((g, ground) in all) {
            // The line round what has the keyboard, on whatever can stand there; in a filled button it is of the button's own ink.
            add(Measured("the keyboard's line on $g", ratio(l.scheme.primary, ground), 3f))
            add(Measured("the keyboard's line round a switch on $g", ratio(l.scheme.onSurface, ground), 3f))
        }
        add(Measured("the keyboard's line in a filled button", ratio(l.scheme.onPrimary, l.scheme.primary), 3f))
        for ((g, ground) in mapOf("low" to l.scheme.surfaceContainerLow, "container" to l.scheme.surfaceContainer, "background" to l.scheme.background)) {
            // The day as a picture: work, waiting and helpers stand on the page; round a block of the map in which something has failed is an edge.
            for ((n, ink) in mapOf("work" to l.scheme.primary, "waiting" to l.scheme.outline, "helpers" to l.scheme.secondary)) add(Measured("the day's $n on $g", ratio(ink, ground), 3f))
            add(Measured("an edge of what has failed on $g", ratio(l.scheme.error.copy(alpha = Faint.FAILED), ground), 3f))
        }
        // Not to be had now, and still to be read: with the reason under it, and with the keyboard on it.
        for ((g, ground) in mapOf("a menu" to l.scheme.surfaceContainerHigh, "its lit row" to l.scheme.surfaceContainerHighest)) {
            add(Measured("a verb that cannot be done, in $g", ratio(l.scheme.onSurface.copy(alpha = Faint.NOT_NOW), ground), 3f))
        }
    }

    private fun missed(all: List<Measured>) = all.filter { it.ratio < it.least }.map { "%s %.2f".format(it.what, it.ratio) }

    @Test
    fun `everything can be read on paper`() {
        assertEquals(emptyList(), missed(text(PaperLook)))
        assertEquals(emptyList(), missed(pieces(PaperLook)))
        assertEquals(emptyList(), missed(signs(PaperLook)))
    }

    @Test
    fun `everything can be read in the dark`() {
        assertEquals(emptyList(), missed(text(DarkLook)))
        assertEquals(emptyList(), missed(pieces(DarkLook)))
        assertEquals(emptyList(), missed(signs(DarkLook)))
    }

    @Test
    fun `everything can be read in the phone's light`() {
        assertEquals(emptyList(), missed(text(LightLook)))
        assertEquals(emptyList(), missed(pieces(LightLook)))
        assertEquals(emptyList(), missed(signs(LightLook)))
    }

    /** For whoever does not tell these colours apart, and for a grey printout: working, waiting and needs you are not equally dark. */
    @Test
    fun `needs you says it, and is not as dark as working`() {
        for (l in listOf(DarkLook, PaperLook)) {
            val apart = lightness(l.colors.stateAttention) - lightness(l.colors.stateWorking)
            assertTrue(apart >= 12, "${l.name}: $apart")
        }
        // Amber: a colour, not a dark brown that is taken for black.
        val it = PaperLook.colors.stateAttention
        assertTrue(it.red - it.blue > 0.5f, "$it")
        assertTrue(lightness(it) > 38, "${lightness(it)}")
    }

    /** The band on the ruler beside a conversation, as a scroll bar's thumb: on nothing at all it stands about by itself. */
    @Test
    fun `the ruler has a track by day and by night`() {
        for (l in listOf(DarkLook, PaperLook)) {
            val track = rulerTrack(touch = false, l.scheme)
            assertTrue(lightness(l.scheme.background) - lightness(track) >= 1.5, "${l.name}: a shade darker than the conversation, not lighter: ${lightness(track)}")
            assertTrue(ratio(l.scheme.primary.copy(alpha = Faint.TICK), track) >= 3f, "${l.name}: a message's mark on it")
        }
        for (l in listOf(DarkLook, LightLook)) assertEquals(l.scheme.surface, rulerTrack(touch = true, l.scheme), "a phone's has none")
    }
}
