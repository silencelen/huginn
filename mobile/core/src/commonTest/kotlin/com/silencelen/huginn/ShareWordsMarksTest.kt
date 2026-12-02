package com.silencelen.huginn

import com.silencelen.huginn.data.Shares
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * C2-fix2b item 1: at most 2 combining marks per base character. words()
 * passes every supplementary code point through uncounted, on the claim that
 * every combining block lives in the BMP. It does not: Musical Symbols
 * (U+1D165..), Glagolitic Supplement (U+1E000..), Adlam (U+1E944..) are
 * category Mn/Mc outside the BMP. The pairs are built from their code units,
 * so this file holds no raw characters.
 */
class ShareWordsMarksTest {

    private fun pair(hi: Int, lo: Int): String = Char(hi).toString() + Char(lo)

    /** U+1D167 MUSICAL SYMBOL COMBINING TREMOLO-1 (Mn). */
    private val tremolo = pair(0xD834, 0xDD67)

    /** U+1E000 COMBINING GLAGOLITIC LETTER AZU (Mn). */
    private val azu = pair(0xD838, 0xDC00)

    /** U+0301 COMBINING ACUTE ACCENT (Mn), in the BMP. */
    private val acute = Char(0x0301).toString()

    /** U+1D173 MUSICAL SYMBOL BEGIN BEAM (Cf): draws nothing. */
    private val beginBeam = pair(0xD834, 0xDD73)

    /** U+1E900 ADLAM CAPITAL LETTER ALIF (Lu) and U+1E944 ADLAM ALIF LENGTHENER (Mn). */
    private val adlamAlif = pair(0xD83A, 0xDD00)
    private val adlamLengthener = pair(0xD83A, 0xDD44)

    private fun count(of: String, `in`: String) = Regex(Regex.escape(of)).findAll(`in`).count()

    @Test
    fun `supplementary combining marks are capped like BMP ones`() {
        for (mark in listOf(tremolo, azu)) {
            val out = Shares.words("a" + mark.repeat(60))
            val kept = Regex(Regex.escape(mark)).findAll(out).count()
            assertTrue(kept <= 2, "kept $kept supplementary combining marks stacked on one letter (cap is 2)")
        }
    }

    @Test
    fun `the session name takes the same cap`() {
        val title = Shares.cardTitle("x" + tremolo.repeat(60))
        val kept = Regex(Regex.escape(tremolo)).findAll(title).count()
        assertTrue(kept <= 2, "the card's title kept $kept combining marks on one letter (cap is 2)")
    }

    @Test
    fun `marks of both planes count together on one base`() {
        val out = Shares.words("a" + (acute + tremolo).repeat(30))
        assertEquals(2, count(acute, out) + count(tremolo, out), "one base, marks of two planes: $out")
    }

    @Test
    fun `a supplementary character that draws nothing is dropped and never restarts the count`() {
        val out = Shares.words("a" + acute + acute + beginBeam + acute + acute + beginBeam + tremolo + tremolo)
        assertFalse(beginBeam in out, "an invisible supplementary character was kept")
        // The words come back composed (NFC): "a" and its first acute are the one letter U+00E1.
        assertEquals(Char(0x00E1) + acute, out, "an invisible character split one stack into more: $out")
    }

    @Test
    fun `a supplementary letter is a base of its own, so real words keep their marks`() {
        val word = (adlamAlif + adlamLengthener).repeat(3)
        assertEquals(word, Shares.words(word), "Adlam letters lost the mark each of them carries")
        assertEquals(adlamAlif + acute + acute, Shares.words(adlamAlif + acute.repeat(9)))
    }
}
