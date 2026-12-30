package com.silencelen.huginn

import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.LinkWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkWordsTest {
    @Test
    fun `a cause of the network's becomes a sentence, through the core and without it`() {
        for ((raw, said) in listOf(
            "reaching huginn: GET /v1/sessions: dial tcp 192.0.2.10:8787: connect: connection refused" to LinkWords.AWAY,
            "Failed to connect to /192.0.2.10:8787: Connection refused" to LinkWords.AWAY,
            "reaching huginn: GET /v1/chats: dial tcp: lookup huginn.example.net: no such host" to LinkWords.NO_WAY,
            "reaching huginn: GET /v1/chats: dial tcp 192.0.2.10:8787: connect: no route to host" to LinkWords.NO_WAY,
            "Failed to connect to /192.0.2.10:8787" to LinkWords.NO_WAY,
            "reaching huginn: GET /v1/chats: dial tcp 192.0.2.10:8787: i/o timeout" to LinkWords.SLOW,
            "reaching huginn: GET /v1/chats: context deadline exceeded" to LinkWords.SLOW,
            "Connect timeout has expired [url=https://192.0.2.10:8787/v1/status]" to LinkWords.SLOW,
            "reaching huginn: GET /v1/chats: EOF" to LinkWords.BROKE,
            "reaching huginn: read tcp 192.0.2.1:50000->192.0.2.10:8787: connection reset by peer" to LinkWords.BROKE,
            "reaching huginn: something new" to LinkWords.NOT_REACHED,
        )) {
            assertEquals(said, LinkWords.said(raw), raw)
            assertEquals(said, LinkWords.plain(raw), raw)
        }
    }

    @Test
    fun `no address and no path is left in it`() {
        val said = LinkWords.plain("reaching huginn: GET /v1/sessions: dial tcp 192.0.2.10:8787: connect: connection refused")
        assertTrue("192" !in said && "/v1" !in said, said)
    }

    @Test
    fun `what somebody has written already stays as it is`() {
        for (raw in listOf("", "no such session", "answer the waiting question first, then archive the session",
            HuginnClient.NOT_REACHED_SENT, HuginnClient.BROKE_OFF_SENT, HuginnClient.UNREADABLE, HuginnClient.NO_ANSWER_SENT)) {
            assertNull(LinkWords.said(raw), raw)
            assertEquals(raw, LinkWords.plain(raw))
        }
    }

    @Test
    fun `that somebody may be in between is said whole`() {
        val said = LinkWords.said("reaching huginn: " + DaemonTls.INTERCEPTED + " (if the token was changed recently, check it first)").orEmpty()
        assertTrue("intercepting" in said && "check it first" in said && said.first().isUpperCase(), said)
        assertEquals(said, LinkWords.said(DaemonTls.INTERCEPTED + " (if the token was changed recently, check it first)"))
    }
}
