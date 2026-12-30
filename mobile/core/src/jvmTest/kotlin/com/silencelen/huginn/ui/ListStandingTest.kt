package com.silencelen.huginn.ui

import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.DaemonTlsException
import com.silencelen.huginn.data.HuginnClient
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An empty list is only called empty when a server has said so. */
class ListStandingTest {
    private val all = listOf(ListStandings.SESSIONS, ListStandings.CHATS, ListStandings.ROUNDS, ListStandings.DEVICES)

    @Test
    fun `before anybody has answered no list is empty`() {
        val lists = ListStandings()
        for (l in all) assertFalse((lists.of.value[l] ?: ListStanding()).loaded)
        lists.came(ListStandings.CHATS)
        assertEquals(setOf(ListStandings.CHATS), lists.of.value.filterValues { it.loaded }.keys, "one answer is about one list")
    }

    @Test
    fun `whatever keeps the server away, the list says it in the words of the rest of the app`() {
        for (e in listOf(
            ConnectException("Failed to connect to /192.0.2.10:8787"),
            SocketTimeoutException("failed to connect to /192.0.2.10 (port 8787) after 10000ms"),
            UnknownHostException("Unable to resolve host \"example.net\": No address associated with hostname"),
            NoRouteToHostException("No route to host"),
            HuginnClient.HuginnException(502, "reaching huginn: dial tcp 192.0.2.10:8787: i/o timeout", kind = "unreachable"),
        )) {
            val lists = ListStandings().also { it.failed(ListStandings.SESSIONS, e) }
            val now = lists.of.value.getValue(ListStandings.SESSIONS)
            assertFalse(now.loaded, "$e")
            assertEquals(LinkWords.of(e, "x"), now.trouble, "$e")
            assertFalse("192.0.2" in now.trouble!! || "Exception" in now.trouble!!, "$e")
            assertFalse(now.inSettings || now.refused, "$e can be tried again")
            if (e !is HuginnClient.HuginnException) assertEquals(e.message, now.cause, "the cause is there for whoever wants it")
        }
    }

    @Test
    fun `where trying again changes nothing, the list knows it`() {
        fun after(e: Throwable) = ListStandings().also { it.failed(ListStandings.CHATS, e) }.of.value.getValue(ListStandings.CHATS)
        for (e in listOf(HuginnClient.HuginnException(401, HuginnClient.NO_TOKEN), HuginnClient.HuginnException(401, "unauthorized"), HuginnClient.HuginnException(0, HuginnClient.NO_ROUTE)))
            assertTrue(after(e).inSettings, "$e: ${after(e).trouble}")
        val between = after(DaemonTlsException(DaemonTlsException.Kind.INTERCEPTED, DaemonTls.INTERCEPTED))
        assertEquals(DaemonTls.INTERCEPTED.replaceFirstChar(Char::uppercaseChar), between.trouble)
        assertTrue(between.refused && !between.inSettings, "nobody is asked to try that again")
        assertNull(between.cause, "it is the same sentence")
        for (e in listOf(DaemonTlsException(DaemonTlsException.Kind.TOO_OLD, DaemonTls.TOO_OLD), HuginnClient.HuginnException(502, "reaching huginn: https://192.0.2.10:8787: ${DaemonTls.INTERCEPTED}", kind = "tls")))
            assertTrue(after(e).refused, "${after(e).trouble}")
        assertFalse(after(HuginnClient.HuginnException(500, "disk is full")).refused)
    }

    @Test
    fun `what a server has said stays said`() {
        val lists = ListStandings()
        lists.failed(ListStandings.SESSIONS, ConnectException("no"))
        lists.came(ListStandings.SESSIONS)
        assertEquals(ListStanding(loaded = true), lists.of.value[ListStandings.SESSIONS])
        lists.failed(ListStandings.SESSIONS, ConnectException("no"))
        assertTrue(lists.of.value.getValue(ListStandings.SESSIONS).loaded, "it was empty a moment ago, and is still what was last seen")
    }

    @Test
    fun `a request that was only called off is no trouble, and a server without such a list has none in it`() {
        val lists = ListStandings()
        lists.failed(ListStandings.SESSIONS, CancellationException("left"))
        assertNull(lists.of.value[ListStandings.SESSIONS])
        val old = HuginnClient.HuginnException(404, "not found")
        lists.failed(ListStandings.ROUNDS, old, absent = true)
        assertTrue(lists.of.value.getValue(ListStandings.ROUNDS).loaded)
        lists.failed(ListStandings.SESSIONS, old)
        assertFalse(lists.of.value.getValue(ListStandings.SESSIONS).loaded, "every server has sessions: this is another program's answer")
    }

    @Test
    fun `another address forgets the trouble, another server everything`() {
        val lists = ListStandings()
        lists.came(ListStandings.SESSIONS)
        lists.failed(ListStandings.CHATS, ConnectException("no"))
        lists.asksElsewhere()
        assertEquals(setOf(ListStandings.SESSIONS), lists.of.value.keys)
        lists.forget()
        assertTrue(lists.of.value.isEmpty())
    }
}
