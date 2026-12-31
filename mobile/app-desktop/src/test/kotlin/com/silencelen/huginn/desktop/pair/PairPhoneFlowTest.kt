package com.silencelen.huginn.desktop.pair

import com.silencelen.huginn.desktop.core.CoreClient
import com.silencelen.huginn.desktop.core.CorePairQr
import com.silencelen.huginn.desktop.core.PairPhone
import com.silencelen.huginn.ui.pair.QR_QUIET
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.SerializationException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Settings → Host → "Pair a phone": the state behind the dialog. Every
 * refusal is a sentence and never a QR; a code past its time is never drawn;
 * a double click mints once.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class PairPhoneFlowTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterTest
    fun stop() = scope.cancel()

    private var now = 1_000L
    private val code = "ABCDEFGHJKMNPQRSTVWXYZ01"
    private val fp = "ab12cd34" + "0".repeat(56)

    private fun rows(n: Int = 29): List<String> = (0 until n).map { y ->
        (0 until n).joinToString("") { x ->
            val inside = x in QR_QUIET until n - QR_QUIET && y in QR_QUIET until n - QR_QUIET
            if (inside && (x * y) % 3 == 0) "1" else "0"
        }
    }

    private fun answer(
        c: String = code,
        expiresAt: Long = now + 600,
        size: Int = 29,
        rows: List<String> = rows(29),
        fingerprint: String = fp,
        link: String = "huginn://pair?v=1&c=$c&fp=$fingerprint&u=https%3A%2F%2F192.0.2.10%3A8787",
        hosts: List<String> = listOf("192.0.2.10:8787"),
    ) = PairPhone(code = c, expiresAt = expiresAt, fp = fingerprint, link = link, hosts = hosts, qr = CorePairQr(size, rows))

    private fun flow(mint: suspend () -> PairPhone) = PairPhoneFlow(scope, nowSec = { now }, mint = mint)

    @Test
    fun `a live answer shows the QR, the grouped code, the hosts and the short fingerprint`() {
        val f = flow { answer() }
        f.newCode()
        val s = assertIs<PairPhoneFlow.State.Showing>(f.state.value)
        assertEquals("ABCD-EFGH-JKMN-PQRS-TVWX-YZ01", s.groupedCode)
        assertEquals("ab12 cd34", s.fpShort)
        assertEquals(listOf("192.0.2.10:8787"), s.hosts)
        assertEquals(29, s.qr.size)
        assertEquals("expires in 10:00", f.countdown())
        now += 19
        assertEquals("expires in 9:41", f.countdown())
    }

    @Test
    fun `not paired is the sentence, and no QR`() {
        val f = flow { throw CoreClient.CoreError(409, "this computer's huginn core is not paired with a server yet: pair it first") }
        f.newCode()
        val s = assertIs<PairPhoneFlow.State.Failed>(f.state.value)
        assertEquals("Pair this computer with the server first", s.message)
    }

    @Test
    fun `a 502 is the core's own sentence, verbatim`() {
        val said = "huginn-appd 3.20.0 is older than 3.22.0, the first that mints pairing codes: update the server"
        val f = flow { throw CoreClient.CoreError(502, said) }
        f.newCode()
        assertEquals(said, assertIs<PairPhoneFlow.State.Failed>(f.state.value).message)
    }

    @Test
    fun `a malformed answer is Couldn't make a code, and no QR`() {
        val bad = listOf(
            "rows not square" to answer(rows = rows().dropLast(1)),
            "size disagrees" to answer(size = 31),
            "a char other than 0 or 1" to answer(rows = rows().mapIndexed { i, r -> if (i == 12) r.replaceRange(12, 13, "x") else r }),
            "no rows" to answer(size = 0, rows = emptyList()),
            "code too short" to answer(c = "ABCD"),
            "code not base32" to answer(c = "ABCDEFGHJKMNPQRSTVWXYZ0U"),
            "fingerprint not hex" to answer(fingerprint = "zz" + fp.drop(2)),
            "fingerprint short" to answer(fingerprint = fp.take(40)),
            "not a pairing link" to answer(link = "https://example.com/?c=$code"),
            "already expired" to answer(expiresAt = now - 1),
        )
        for ((why, a) in bad) {
            val f = flow { a }
            f.newCode()
            val s = assertIs<PairPhoneFlow.State.Failed>(f.state.value, why)
            assertEquals(PairPhoneFlow.MALFORMED, s.message, why)
        }
    }

    @Test
    fun `an answer that does not decode says Couldn't make a code without repeating it`() {
        // kotlinx.serialization quotes the input it choked on: that input holds the code.
        val f = flow { throw SerializationException("Unexpected JSON token at offset 9: {\"code\":\"$code\"") }
        f.newCode()
        val s = assertIs<PairPhoneFlow.State.Failed>(f.state.value)
        assertEquals(PairPhoneFlow.MALFORMED, s.message)
        assertFalse(code in s.message)
    }

    @Test
    fun `a core that does not answer says so`() {
        val f = flow { throw java.io.IOException("connect failed") }
        f.newCode()
        val s = assertIs<PairPhoneFlow.State.Failed>(f.state.value)
        assertTrue(s.message.startsWith("huginn core, the background service on this computer, did not answer. Try again."), s.message)
    }

    @Test
    fun `at zero the QR is gone, and New code replaces it`() {
        var n = 0
        val f = flow { n++; answer(c = if (n == 1) code else "ZYXWVTSRQPNMKJHGFEDCBA98") }
        f.newCode()
        assertIs<PairPhoneFlow.State.Showing>(f.state.value)
        now += 599
        f.tick()
        assertEquals("expires in 0:01", f.countdown())
        assertIs<PairPhoneFlow.State.Showing>(f.state.value)
        now += 1
        f.tick()
        assertIs<PairPhoneFlow.State.Expired>(f.state.value, "a dead QR is never shown")
        assertEquals(null, f.countdown())
        f.newCode()
        val s = assertIs<PairPhoneFlow.State.Showing>(f.state.value)
        assertEquals("ZYXW-VTSR-QPNM-KJHG-FEDC-BA98", s.groupedCode)
        assertEquals(2, n)
    }

    @Test
    fun `the countdown is never longer than the ten minutes a code lives`() {
        // A server clock far ahead of this one must not keep a QR up past its life here.
        val f = flow { answer(expiresAt = now + 100_000) }
        f.newCode()
        assertEquals("expires in 10:00", f.countdown())
    }

    @Test
    fun `a double click on New code mints once`() {
        var mints = 0
        val gate = CompletableDeferred<PairPhone>()
        val f = flow { mints++; gate.await() }
        f.newCode()
        f.newCode()
        assertIs<PairPhoneFlow.State.Minting>(f.state.value)
        gate.complete(answer())
        assertIs<PairPhoneFlow.State.Showing>(f.state.value)
        assertEquals(1, mints)
        // And once it has landed, a second press is a second code.
        f.newCode()
        assertEquals(2, mints)
    }

    @Test
    fun `neither the answer nor the state prints the code or the link`() {
        val a = answer()
        assertFalse(code in a.toString() || "huginn://" in a.toString(), a.toString())
        val f = flow { a }
        f.newCode()
        val s = f.state.value.toString()
        assertFalse(code in s || "ABCD-EFGH" in s || "huginn://" in s, s)
    }
}
