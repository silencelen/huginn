package com.silencelen.huginn

import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareClient
import com.silencelen.huginn.data.Shares
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The words a share card and banner show. The reason is the SESSION's words:
 * a labelled line of them, never quoted and never huginn's own sentence, with
 * nothing in it that can steer the line (controls, bidi, separators).
 */
class ShareTextTest {

    @Test
    fun `the reason is a labelled line of the session's words, never quoted`() {
        val line = Shares.reasonLine("to check the build output")
        assertEquals("Its reason: to check the build output", line)
        assertFalse(line.any { it == '"' || it == '“' || it == '”' }, "no quote marks of ours")
        assertEquals("main wants to see your screen", Shares.cardTitle("main"))
    }

    @Test
    fun `controls, bidi and separators never reach the card`() {
        val raw = "ok\u0007\u001b[31m red\u202Eevil\u2066x\u2069\nnext\u2028line\u200Bzw\u0000"
        val w = Shares.words(raw)
        assertTrue(w.none { it.isISOControl() || it in "\u202E\u2066\u2069\u2028\u200B" }, "got: $w")
        assertEquals("ok[31m redevilx next linezw", w)
    }

    @Test
    fun `a reason is at most 200 characters, and blank is no reason`() {
        assertEquals(200, Shares.words("x".repeat(500)).length)
        assertEquals("", Shares.words("\u200B\u2060 \t"))
        assertEquals("Its reason: (none given)", Shares.reasonLine("\u200B"))
    }

    // Combining marks, built from their code points so no raw mark sits in this file.
    private val acute = Char(0x0301) // non-spacing (Mn)
    private val circle = Char(0x20DD) // enclosing (Me)
    private val visarga = Char(0x0903) // spacing combining (Mc)
    private fun marks(c: Char, n: Int) = c.toString().repeat(n)

    // The words are counted decomposed and come back composed (NFC): "a" and the
    // first acute after it are the one letter U+00E1, "n" and one acute U+0144.
    private val aAcute = Char(0x00E1)
    private val nAcute = Char(0x0144)

    /** C2-fix2 8(a): a stack of marks grows up and down out of its line ("zalgo" text). */
    @Test
    fun `a base character keeps at most two combining marks`() {
        assertEquals("$aAcute$acute", Shares.words("a" + marks(acute, 150)))
        assertEquals("a$circle$visarga", Shares.words("a" + "$circle$visarga$acute".repeat(50)), "every kind of mark counts")
        assertEquals("$aAcute$acute" + "b$acute$acute", Shares.words("a" + marks(acute, 9) + "b" + marks(acute, 9)), "each base has its own two")
        assertEquals("$acute$acute", Shares.words(marks(acute, 150)), "marks with no base: two at most still")
        // A character the words drop (zero-width, bidi) is not a new base: the count goes on.
        val zw = Char(0x200B)
        val rlo = Char(0x202E)
        assertEquals("$aAcute$acute b", Shares.words("a" + "$acute$zw$rlo".repeat(60) + " b"))
        // A line break becomes a space, which is a base of its own.
        assertEquals("$aAcute$acute $acute$acute", Shares.words("a" + marks(acute, 5) + "\n" + marks(acute, 5)))
    }

    @Test
    fun `real words keep their marks`() {
        val viet = "e" + Char(0x0323) + Char(0x0302) + "t" // two marks on one letter
        assertEquals(Char(0x1EC7) + "t", Shares.words(viet), "the same word, composed")
        val deva = String(charArrayOf(Char(0x0915), Char(0x094D), Char(0x0937), Char(0x093F))) // Mn and Mc after consonants
        assertEquals(deva, Shares.words(deva))
    }

    @Test
    fun `the session's name is capped the same way, on the card and the banner`() {
        val name = "main" + marks(acute, 150)
        assertEquals("mai$nAcute$acute wants to see your screen", Shares.cardTitle(name))
        assertEquals("Its reason: x$acute$acute", Shares.reasonLine("x" + marks(acute, 150)))
        val live = Share(id = "a", session = name, kind = "watch", reason = "r", state = "live", client = ShareClient("desk-1"))
        assertEquals("Sharing your screen with mai$nAcute$acute", Shares.bannerLine(live, "desk-1"))
        val other = live.copy(client = ShareClient("phone-1", name = "phone" + marks(visarga, 40)))
        assertEquals("Sharing a screen with mai$nAcute$acute, from phone$visarga$visarga", Shares.bannerLine(other, "desk-1"))
    }

    @Test
    fun `cards are the offered shares, banners the accepted and live ones, of any client`() {
        fun s(id: String, state: String, client: String? = null) =
            Share(id = id, session = "main", kind = "watch", reason = "r", state = state, client = client?.let { ShareClient(it) })
        val all = listOf(s("a", "offered"), s("b", "accepted", "desk-1"), s("c", "live", "phone-1"), s("d", "ended", "desk-1"))
        assertEquals(listOf("a"), Shares.offers(all).map { it.id })
        assertEquals(listOf("b", "c"), Shares.banners(all).map { it.id })
        assertEquals(emptyList(), Shares.offers(null), "an older daemon: nothing")
        assertEquals("Sharing your screen with main", Shares.bannerLine(all[1], "desk-1"))
        assertEquals("Sharing a screen with main, from phone", Shares.bannerLine(all[2].copy(client = ShareClient("phone-1", name = "phone")), "desk-1"))
    }
}
