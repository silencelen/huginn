package com.silencelen.huginn

import com.silencelen.huginn.data.Shares
import java.text.Normalizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * P2: "No combining mark of any plane stacks more than 2 deep in a name or reason."
 *
 * words() counted combining code points after a base, but a precomposed letter
 * already carries its own marks: U+01D8 is u + diaeresis + acute (canonically
 * u, U+0308, U+0301). Two more combining marks were kept after it, so four
 * marks stacked on one letter. words() now counts in NFD and hands back NFC.
 * Strings are built from code units, never raw characters.
 */
class ShareWordsPrecomposedTest {

    /** The deepest run of combining marks on one base, measured canonically (NFD). */
    private fun deepest(s: String): Int {
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        var max = 0
        var run = 0
        var i = 0
        while (i < nfd.length) {
            val cp = nfd.codePointAt(i)
            when (Character.getType(cp)) {
                Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(),
                Character.COMBINING_SPACING_MARK.toInt() -> { run++; if (run > max) max = run }
                else -> run = 0
            }
            i += Character.charCount(cp)
        }
        return max
    }

    private fun nfd(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD)
    private fun ch(vararg cps: Int) = buildString { cps.forEach { appendCodePoint(it) } }

    private val acute = ch(0x0301)
    private val eAcute = ch(0x00E9)
    private val nTilde = ch(0x00F1)
    private val uUmlaut = ch(0x00FC)

    /** Vietnamese e with circumflex and dot below: two marks on one letter. */
    private val eCircumflexDot = ch(0x1EC7)

    @Test
    fun `a precomposed letter that already carries two marks takes no more`() {
        val raw = buildString {
            append(0x01D8.toChar())
            repeat(40) { append(0x0301.toChar()) }
        }
        val out = Shares.words(raw)
        assertTrue(deepest(out) <= 2, "marks stack ${deepest(out)} deep on one letter of a reason or name")
    }

    @Test
    fun `a letter with two marks of its own keeps them and takes no more`() {
        assertEquals(eCircumflexDot + "t", Shares.words(eCircumflexDot + acute.repeat(5) + "t"))
        assertEquals(ch(0x01D8) + "x", Shares.words(ch(0x01D8) + acute.repeat(40) + "x"))
        // Marks of another class (dot below) are ordered first in NFD; they still count against the same two.
        assertEquals(2, deepest(Shares.words(ch(0x01D8) + ch(0x0323).repeat(7))))
    }

    @Test
    fun `a letter with one mark of its own keeps it and takes one more at most`() {
        val out = Shares.words(eAcute + acute.repeat(9) + "x")
        assertEquals(eAcute + acute + "x", out)
        assertEquals(2, deepest(out))
    }

    @Test
    fun `real words keep their accents and come back composed`() {
        for (w in listOf(eAcute, nTilde, uUmlaut, eCircumflexDot)) assertEquals(w, Shares.words(w))
        val line = "caf" + eAcute + " ma" + nTilde + "ana " + uUmlaut + "ber Vi" + eCircumflexDot + "t"
        assertEquals(line, Shares.words(line))
        assertEquals(line, Shares.words(nfd(line)), "the same words typed decomposed come back composed")
        val hangul = ch(0xD55C, 0xAD6D, 0xC5B4) // its syllables decompose into letters, not marks
        assertEquals(hangul, Shares.words(hangul))
    }

    @Test
    fun `the words come back in NFC whatever came in`() {
        val inputs = listOf(
            "a" + acute.repeat(150),
            nfd("caf" + eAcute + " Vi" + eCircumflexDot + "t"),
            ch(0x01D8) + acute.repeat(40),
            "x" + ch(0x0323, 0x0302, 0x0301, 0x0300),
        )
        for (raw in inputs) {
            val out = Shares.words(raw)
            assertTrue(Normalizer.isNormalized(out, Normalizer.Form.NFC), "not NFC: ${out.map { it.code }}")
            assertTrue(deepest(out) <= 2, "marks stack ${deepest(out)} deep")
        }
    }

    @Test
    fun `at most 200 characters, counted composed`() {
        assertEquals(eAcute.repeat(200), Shares.words(eAcute.repeat(300)))
        assertEquals(eAcute.repeat(200), Shares.words(nfd(eAcute.repeat(300))))
    }

    @Test
    fun `a lone surrogate is still dropped`() {
        assertEquals("ab", Shares.words("a" + 0xD800.toChar() + "b"))
        assertEquals("ab", Shares.words("a" + 0xDC00.toChar() + "b"))
    }
}
