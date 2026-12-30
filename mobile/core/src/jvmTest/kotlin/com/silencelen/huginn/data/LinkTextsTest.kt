package com.silencelen.huginn.data

import com.silencelen.huginn.notify.DeliveryCopy
import com.silencelen.huginn.ui.CauseLog
import com.silencelen.huginn.ui.LinkWords
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a person reads for each text huginn core really hands over: shared/core-link-texts.json, which the core's own test makes. */
class LinkTextsTest {
    private data class Text(val case: String, val kind: String, val text: String)

    private val texts: List<Text> = run {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/core-link-texts.json").isFile }
        Json.parseToJsonElement(File(root, "shared/core-link-texts.json").readText()).jsonObject.getValue("cases").jsonArray.map {
            fun of(key: String) = it.jsonObject.getValue(key).jsonPrimitive.content
            Text(of("case"), of("kind"), of("text"))
        }
    }

    private val sentences = mapOf(
        "the token is another one" to DaemonTls.INTERCEPTED + DaemonTls.TOKEN_HINT,
        "somebody in between" to DaemonTls.INTERCEPTED,
        "somebody in between who has no proof" to DaemonTls.INTERCEPTED,
        "somebody in between who does not answer TLS" to DaemonTls.INTERCEPTED,
        "a server without TLS" to DaemonTls.TOO_OLD + DaemonTls.TOO_OLD_HINT,
        "a server without the proof" to DaemonTls.TOO_OLD + DaemonTls.TOO_OLD_HINT,
        "a server with a newer proof" to LinkWords.NEWER,
        "something else, a page" to HuginnClient.NOT_HUGINN,
        "something else, an error" to HuginnClient.NOT_HUGINN,
        "off, or starting again" to LinkWords.AWAY,
        "no answer in time" to LinkWords.SLOW,
        "cut off" to LinkWords.BROKE,
        "no token" to LinkWords.NO_TOKEN,
        "not paired" to LinkWords.NOT_CONNECTED,
        "by hand: a server without TLS, on another computer" to DaemonTls.TOO_OLD + DaemonTls.TOO_OLD_HINT,
        "by hand: the VPN is off" to LinkWords.SLOW,
        "by hand: no answer to the challenge" to LinkWords.SLOW,
        "by hand: no such name" to LinkWords.NO_WAY,
        "by hand: no way there" to LinkWords.NO_WAY,
    ).mapValues { (_, said) -> said.replaceFirstChar { it.uppercaseChar() } }

    @AfterTest fun quiet() { LinkWords.log = null }

    @Test
    fun `each text of the core's is said as what it is, with its kind and without`() {
        assertEquals(sentences.keys, texts.map { it.case }.toSet())
        for (t in texts) {
            assertEquals(sentences[t.case], LinkWords.plain(t.text), t.case)
            val answer = HuginnClient.HuginnException(if (t.kind == "unpaired") 503 else 502, t.text, kind = t.kind)
            assertEquals(sentences[t.case], LinkWords.of(answer, "Not saved."), t.case)
        }
    }

    /** The three that need something else of a person than a server that is off. */
    @Test
    fun `none of them reads like a server that is off, whatever stands in front of it`() {
        val off = setOf(LinkWords.AWAY, LinkWords.SLOW, LinkWords.NO_WAY, LinkWords.BROKE, LinkWords.NOT_REACHED)
        for (refusal in listOf(DaemonTls.INTERCEPTED, DaemonTls.INTERCEPTED + DaemonTls.TOKEN_HINT, DaemonTls.TOO_OLD))
            for (front in listOf("", "reaching huginn: ", "reaching huginn: https://192.0.2.10:8787: ", "reaching huginn: https://[2001:db8::1]:8787: ",
                "reaching huginn: POST /v1/chats/a?x=1: https://huginn.example.net: ", "GET /v1/status: ", "https://192.0.2.10:8787: ", "one new word: "))
                for (after in listOf("", " (certificate ${"0".repeat(64)} changed again after it was proved)", ": connection refused, i/o timeout")) {
                    for (said in listOf(LinkWords.plain(front + refusal + after), LinkWords.of(DaemonTlsException(DaemonTlsException.Kind.INTERCEPTED, front + refusal + after), "x"))) {
                        assertTrue(said !in off, "$front|$after -> $said")
                        assertTrue(refusal.drop(1).substringBefore(" (") in said, "$front|$after -> $said")
                    }
                    val phone = DeliveryCopy.trouble(front + refusal + after)
                    assertTrue(refusal.substringBefore(" (") in phone, "the phone, $front|$after -> $phone")
                }
    }

    /** What the phone's own client says when nobody is between it and the server: the three as the client itself throws them. */
    @Test
    fun `the phone's own refusals are said whole`() {
        for (own in listOf(DaemonTls.INTERCEPTED, DaemonTls.INTERCEPTED + DaemonTls.TOKEN_HINT, DaemonTls.INTERCEPTED + DaemonTls.LOOPBACK_HINT, DaemonTls.TOO_OLD + DaemonTls.TOO_OLD_HINT))
            assertEquals(own, DeliveryCopy.trouble(own))
    }

    @Test
    fun `a token that is not taken is said as that, and an answer of the server's stays what it is`() {
        assertEquals(LinkWords.TOKEN_REFUSED, LinkWords.of(HuginnClient.HuginnException(401, "unauthorized"), "x"))
        assertEquals(LinkWords.TOKEN_REFUSED, LinkWords.plain("unauthorized"))
        assertEquals(LinkWords.NO_TOKEN, LinkWords.of(HuginnClient.HuginnException(401, HuginnClient.NO_TOKEN), "x"))
        for (own in listOf("Connection refused by the terminal", "read tcp settings first", "the session could not be started: error connecting to /tmp/x (Connection refused)"))
            assertEquals(own, LinkWords.of(HuginnClient.HuginnException(500, own), "x"))
        assertEquals("Not saved.", LinkWords.of(IllegalStateException(), "Not saved."))
        assertEquals("Not saved.", LinkWords.of(IllegalStateException("  "), "Not saved."))
    }

    /** A name that cannot be looked up is all the text there is in Java's own exception: only its kind says that it is the network's. */
    @Test
    fun `what the network throws is said as the network's, and its address is not shown`() {
        assertEquals(LinkWords.NOT_REACHED, LinkWords.of(IOException("huginn.example.net"), "x"))
        assertEquals(LinkWords.NO_WAY, LinkWords.of(IOException("Unable to resolve host \"huginn.example.net\": No address associated with hostname"), "x"))
        val broke = HuginnClient.BrokeOffException(HuginnClient.BROKE_OFF_SENT, IOException("EOF"))
        assertEquals(HuginnClient.BROKE_OFF_SENT, LinkWords.of(broke, "x"))
    }

    @Test
    fun `the cause is there for the tip, and what the server said has none`() {
        val raw = "reaching huginn: GET /v1/rounds: dial tcp 192.0.2.10:8787: connect: connection refused"
        val said = LinkWords.of(HuginnClient.HuginnException(502, raw, kind = "unreachable"), "x")
        assertEquals(raw, LinkWords.causeOf(said))
        assertEquals(raw, LinkWords.causeOf("Could not stop this: $said"))
        assertNull(LinkWords.causeOf("no such session"))
        assertNull(LinkWords.causeOf(null))
        val between = "reaching huginn: https://192.0.2.10:8787: ${DaemonTls.INTERCEPTED}"
        LinkWords.of(HuginnClient.HuginnException(502, between, kind = "tls"), "x")
        LinkWords.of(HuginnClient.HuginnException(502, between + DaemonTls.TOKEN_HINT, kind = "tls"), "x")
        assertEquals(between + DaemonTls.TOKEN_HINT, assertNotNull(LinkWords.causeOf(LinkWords.plain(between + DaemonTls.TOKEN_HINT))))
    }

    @Test
    fun `the log has each cause once, and again when it comes back`() {
        var now = 0L
        val lines = mutableListOf<String>()
        LinkWords.log = CauseLog({ now }) { lines += it }
        fun off(path: String, port: Int) = LinkWords.of(HuginnClient.HuginnException(502, "reaching huginn: GET $path: read tcp 192.0.2.1:$port->192.0.2.10:8787: connection refused"), "x")
        repeat(200) { n -> off(if (n % 2 == 0) "/v1/chats" else "/v1/sessions?all=1", 50000 + n); now += 5_000 }
        assertEquals(1, lines.size, lines.joinToString("\n"))
        LinkWords.of(HuginnClient.HuginnException(502, "reaching huginn: connecting to 192.0.2.10:8787 did not finish within 20s"), "x")
        assertEquals(2, lines.size)
        now += CauseLog.QUIET_MS
        off("/v1/chats", 1)
        assertEquals(3, lines.size, "it is off again")
        LinkWords.of(HuginnClient.HuginnException(409, "answer the waiting question first"), "x")
        LinkWords.of(HuginnClient.HuginnException(401, "unauthorized"), "x")
        assertEquals(4, lines.size, "what the server says stands on the screen; that the token is not taken is worth a line")
        assertTrue(lines.none { "?" in it }, "nothing behind a question mark: $lines")
    }

    @Test
    fun `the log does not grow without end over causes that are never the same`() {
        var written = 0
        val log = CauseLog({ 0L }) { written++ }
        repeat(1000) { log.heard("reaching huginn: certificate $it") }
        assertEquals(1000, written)
        log.heard("reaching huginn: certificate 999")
        assertEquals(1000, written)
    }
}
