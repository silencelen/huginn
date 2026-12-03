package com.silencelen.huginn.desktop

import com.silencelen.huginn.desktop.ui.common.Frame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The composer on a narrow window: one line tall, the clip inside the box, one
 * combined control on the right, and the list that folds by itself. Every rule
 * here is pure arithmetic on dp, asserted because a wrong layout does not throw.
 */
class ComposerShapeTest {

    // ---------------------------------------------------------------- shapes

    @Test
    fun `three shapes by composer width with the named breakpoints`() {
        assertEquals(560f, ComposerLayout.COMPACT_BELOW_DP)
        assertEquals(360f, ComposerLayout.INTERRUPT_INSIDE_BELOW_DP)
        assertEquals(ComposerLayout.FULL, ComposerLayout.of(560f))
        assertEquals(ComposerLayout.COMPACT, ComposerLayout.of(559.9f))
        assertEquals(ComposerLayout.COMPACT, ComposerLayout.of(360f), "360 is still the icon pill")
        assertEquals(ComposerLayout.NARROW, ComposerLayout.of(359.9f))
        assertEquals(ComposerLayout.NARROW, ComposerLayout.of(280f))
    }

    @Test
    fun `every width from 0 to 1600 has exactly one shape and they only narrow`() {
        var last = ComposerLayout.NARROW.ordinal
        var w = 0f
        while (w <= 1600f) {
            val now = ComposerLayout.of(w).ordinal
            // Ordinals are NARROW, COMPACT, FULL by width: never goes back down.
            assertTrue(now >= last, "shape went the wrong way at $w")
            last = now
            w += 1f
        }
        assertEquals(ComposerLayout.FULL, ComposerLayout.of(1600f))
    }

    @Test
    fun `words only in the full shape`() {
        assertTrue(Composer.wordsInPill(ComposerLayout.FULL))
        assertFalse(Composer.wordsInPill(ComposerLayout.COMPACT))
        assertFalse(Composer.wordsInPill(ComposerLayout.NARROW))
    }

    @Test
    fun `the hint placeholder only at full width`() {
        assertEquals("M  (h)", Composer.placeholder("M", "h", ComposerLayout.FULL))
        assertEquals("M", Composer.placeholder("M", "h", ComposerLayout.COMPACT))
        assertEquals("M", Composer.placeholder("M", "h", ComposerLayout.NARROW))
    }

    // ------------------------------------------------------- the one-line box

    @Test
    fun `the box is one line tall by default and the control fits inside it`() {
        assertEquals(40f, Composer.FIELD_MIN_DP)
        assertTrue(Composer.CONTROL_DP <= Composer.FIELD_MIN_DP)
        assertEquals(4f, Composer.controlInset())
    }

    // ----------------------------------------------------------- the paperclip

    @Test
    fun `one line centres the clip, two or more put it top left, back to one centres again`() {
        assertEquals(AttachAnchor.CENTER, Composer.attachAnchor(0), "a box not measured yet")
        assertEquals(AttachAnchor.CENTER, Composer.attachAnchor(1))
        assertEquals(AttachAnchor.TOP, Composer.attachAnchor(2), "typed, pasted or Shift+Enter")
        assertEquals(AttachAnchor.TOP, Composer.attachAnchor(9))
        assertEquals(AttachAnchor.CENTER, Composer.attachAnchor(1), "back to one line")
    }

    @Test
    fun `the clip's offset from the top is the centre for one line and a fixed inset after`() {
        assertEquals(4f, Composer.attachTop(40f, 1), "40 dp box, 32 dp clip: 4 above and 4 below")
        assertEquals(8f, Composer.attachTop(48f, 1), "a taller one-line box (big text) still centres")
        assertEquals(4f, Composer.attachTop(100f, 3), "grown: pinned to the top, not drifting to the middle")
        assertEquals(4f, Composer.attachTop(160f, 8))
    }

    // ----------------------------------------------------- the combined control

    @Test
    fun `interrupt never turns into send and send never into interrupt`() {
        for (layout in ComposerLayout.values()) for (show in listOf(true, false)) for (can in listOf(true, false)) {
            val plan = Composer.controls(layout, show, can)
            val all = plan.inBox + plan.outside
            val sends = all.filter { it.verb == Verb.SEND }
            val stops = all.filter { it.verb == Verb.INTERRUPT }
            assertEquals(1, sends.size, "exactly one Send ($layout show=$show can=$can)")
            assertEquals(can, sends.single().enabled, "Send is enabled exactly when it can send")
            assertEquals(if (show) 1 else 0, stops.size, "Interrupt only when it is offered")
            assertTrue(stops.all { it.enabled }, "Interrupt is never disabled")
        }
    }

    @Test
    fun `send is always last, outside the box, on the right`() {
        for (layout in ComposerLayout.values()) {
            val plan = Composer.controls(layout, showInterrupt = true, canSend = true)
            assertEquals(Verb.SEND, plan.outside.last().verb)
            assertTrue(plan.inBox.none { it.verb == Verb.SEND })
        }
    }

    @Test
    fun `interrupt joins send in one pill until the window is narrower than 360`() {
        val full = Composer.controls(ComposerLayout.FULL, true, true)
        assertEquals(listOf(Verb.INTERRUPT, Verb.SEND), full.outside.map { it.verb })
        assertTrue(full.outside.all { it.words }, "words in the wide pill")
        assertTrue(full.pill)
        val icons = Composer.controls(ComposerLayout.COMPACT, true, true)
        assertEquals(listOf(Verb.INTERRUPT, Verb.SEND), icons.outside.map { it.verb })
        assertTrue(icons.outside.none { it.words })
        assertTrue(icons.pill)
        val narrow = Composer.controls(ComposerLayout.NARROW, true, true)
        assertEquals(listOf(Verb.INTERRUPT), narrow.inBox.map { it.verb })
        assertEquals(listOf(Verb.SEND), narrow.outside.map { it.verb })
        assertFalse(narrow.pill, "Send alone is a circle, not a pill")
    }

    @Test
    fun `nothing to interrupt means no interrupt anywhere`() {
        for (layout in ComposerLayout.values()) {
            val plan = Composer.controls(layout, false, true)
            assertTrue(plan.inBox.isEmpty())
            assertEquals(listOf(Verb.SEND), plan.outside.map { it.verb })
        }
    }

    @Test
    fun `the session offers interrupt only while working with an empty box`() {
        assertTrue(Composer.sessionInterrupt(working = true, draftBlank = true))
        assertFalse(Composer.sessionInterrupt(working = true, draftBlank = false), "text means Send")
        assertFalse(Composer.sessionInterrupt(working = false, draftBlank = true))
    }

    // --------------------------------------------------------------- the fold

    @Test
    fun `the rail constant is the real rail`() {
        assertEquals(Frame.railWidth.value, Responsive.RAIL_DP)
    }

    @Test
    fun `the fold threshold is rail plus list plus a usable conversation`() {
        val t = Responsive.foldBelow(320f)
        assertEquals(Responsive.RAIL_DP + 320f + Responsive.MIN_CONVERSATION_DP, t)
        assertTrue(Responsive.compact(t - 1f, 320f))
        assertFalse(Responsive.compact(t, 320f))
        // the conversation left at the threshold is wide enough for the icon pill
        assertTrue(Responsive.MIN_CONVERSATION_DP - 24f >= ComposerLayout.INTERRUPT_INSIDE_BELOW_DP)
    }

    @Test
    fun `a wider list folds sooner, a narrower one later, never below the phone's 700`() {
        assertTrue(Responsive.foldBelow(560f) > Responsive.foldBelow(320f))
        assertEquals(Responsive.COMPACT_BELOW_DP, Responsive.foldBelow(Splitter.MIN), "floor")
        assertEquals(Responsive.foldBelow(Splitter.MAX), Responsive.foldBelow(9000f), "persisted is clamped")
        assertEquals(Responsive.foldBelow(Splitter.DEFAULT), Responsive.foldBelow(Float.NaN))
    }

    @Test
    fun `the owner's snapped window folds`() {
        assertTrue(Responsive.compact(650f, Splitter.DEFAULT))
        assertTrue(Responsive.compact(480f, Splitter.DEFAULT))
        assertFalse(Responsive.compact(1100f, Splitter.DEFAULT))
    }

    @Test
    fun `a manual open is kept while the width stays narrow and dropped on crossing`() {
        assertTrue(Responsive.keepReveal(revealed = true, wasCompact = true, nowCompact = true))
        assertFalse(Responsive.keepReveal(revealed = true, wasCompact = true, nowCompact = false))
        assertFalse(Responsive.keepReveal(revealed = true, wasCompact = false, nowCompact = true),
            "entering narrow from wide is not a choice made while narrow")
        assertFalse(Responsive.keepReveal(revealed = false, wasCompact = true, nowCompact = true))
    }

    @Test
    fun `a manual collapse on a wide window survives the fold coming and going`() {
        // persisted shut, wide: shut. narrow: shut. wide again: still shut.
        assertTrue(Responsive.listCollapsed(persisted = true, compact = false, revealed = false))
        assertTrue(Responsive.listCollapsed(persisted = true, compact = true, revealed = false))
        assertTrue(Responsive.listCollapsed(persisted = true, compact = false, revealed = false))
    }
}
