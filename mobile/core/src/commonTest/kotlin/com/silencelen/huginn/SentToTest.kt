package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.InFlight
import com.silencelen.huginn.data.SentTo
import com.silencelen.huginn.data.Session
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals

/** A name is not a session: until a message goes, the one that it is for may be called something else, and another one have its name. */
class SentToTest {
    private fun rows(vararg them: Pair<String, Long>) = them.map { (name, since) -> Session(name = name, createdAt = since) }

    @Test
    fun `it is the one that began when it did, whatever that is called`() {
        val before = rows("orchard" to 7, "meadow" to 7, "play" to 8); val orchard = SentTo.of("orchard", before)
        fun SentTo.among(vararg them: Pair<String, Long>) = nameIn(rows(*them))
        assertEquals("orchard", orchard.among("orchard" to 7, "garden" to 7), "its name is still its own")
        assertEquals("garden", orchard.among("garden" to 7, "meadow" to 7, "play" to 8))
        assertEquals(null, orchard.among("garden" to 7, "play" to 8), "one of the two is over, and the other one is called that now")
        assertEquals("garden", orchard.among("orchard" to 9, "garden" to 7, "meadow" to 7), "the next one has its name, and it another")
        assertEquals(null, orchard.among("orchard" to 9, "play" to 8), "the next one has its name")
        assertEquals(null, orchard.among("meadow" to 7), "one that began in the same second was there before")
        assertEquals(null, orchard.among("garden" to 7, "field" to 7), "either of them may be it")
        assertEquals(listOf(false, true, false, false), listOf(rows("orchard" to 7), rows("orchard" to 9, "garden" to 7), rows("garden" to 7), rows("orchard" to 0)).map(orchard::nameTaken), "another one has its name")
        // Where nobody knows when it began there is only the name.
        val unknown = SentTo.of("field", before); assertEquals("field, null, null, false", "${unknown.among("field" to 9)}, ${unknown.among("garden" to 7)}, ${SentTo.of("old", rows("old" to 0)).born}, ${unknown.nameTaken(rows("field" to 9))}")
    }

    /** What the server was asked to type, and what came of it: [has] is what it has once the message comes, and [says] what it answers for a session that is there. */
    private suspend fun sent(vararg has: Pair<String, Long>, waited: Boolean = true, lists: Boolean = true, says: Pair<Int, String> = 200 to """{"ok":true}""", named: String? = null): String {
        val asked = ArrayList<String>(); val to = SentTo.of("orchard", rows("orchard" to 7, "meadow" to 7))
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport("t") { r ->
            val name = r.url.encodedPath.removePrefix("/v1/sessions").trim('/').substringBefore("/"); val since = r.url.parameters["createdAt"]
            if (name.isEmpty()) { asked += "list"; if (!lists) throw IOException("away"); return@mockTransport respond("""{"sessions":[${has.joinToString { (n, at) -> """{"name":"$n","attached":false,"windows":1,"createdAt":$at,"activity":2,"state":"idle"}""" }}]}""", HttpStatusCode.OK) }
            r.body.toByteArray(); asked += name + if (since == null) "" else "@$since"; if (named != null) to.name = named
            val at = has.toMap()[name]
            val (code, body) = if (at == null) 404 to """{"error":"no such session"}""" else if (since != null && since != "$at") 409 to """{"error":"another one","reason":"replaced"}""" else says
            respond(body, HttpStatusCode.fromValue(code))
        })
        val end = runCatching { to.sends(client, waited) { name, since -> client.sendKeys(name, text = "pears", createdAt = since) } }.fold({ "there" }, { it.message })
        return "$asked ${to.name}: $end"
    }

    @Test
    fun `it goes once, and once more where its name is another one now`() = runTest {
        assertEquals("[orchard@7] orchard: there", sent("orchard" to 7)); assertEquals("[orchard] orchard: there", sent("orchard" to 7, waited = false), "nobody is asked when it began where it goes at once")
        for (waited in listOf(true, false)) assertEquals("[orchard${if (waited) "@7" else ""}, list, garden@7] garden: there", sent("garden" to 7, "meadow" to 7, waited = waited))
        assertEquals("[orchard@7, list, garden@7] garden: there", sent("orchard" to 9, "garden" to 7, "meadow" to 7), "the next one with the name gets nothing of it")
        assertEquals("[orchard@7, list] orchard: another one", sent("orchard" to 9, "meadow" to 7)); assertEquals("[orchard@7, list] orchard: no such session", sent("meadow" to 7))
        assertEquals("[orchard@7, list] orchard: no such session", sent("garden" to 7, lists = false))
    }

    @Test
    fun `nothing that may have been typed goes twice`() = runTest {
        val asleep = 409 to """{"error":"that machine is asleep"}"""
        assertEquals("[orchard@7] orchard: that machine is asleep", sent("orchard" to 7, says = asleep))
        assertEquals("[orchard@7, list, garden@7] garden: that machine is asleep", sent("garden" to 7, "meadow" to 7, says = asleep), "it is known by its name then")
        assertEquals("[orchard@7, list] orchard: no such page", sent("orchard" to 7, says = 404 to """{"error":"no such page"}"""), "what is not there is a page")
        assertEquals("[orchard@7] orchard: broken", sent("orchard" to 7, says = 502 to """{"error":"broken"}"""))
        // The server had it, and its session went before it was typed: some of it may have been.
        assertEquals("[orchard@7] orchard: it has ended", sent("orchard" to 7, says = 410 to """{"error":"it has ended"}"""))
    }

    /** A list that is on its way can be from before the rename. Whoever looks for the new name has one from after that. */
    @Test
    fun `the list that is asked for after a change is not from before it`() = runTest {
        val lists = InFlight<String>(backgroundScope); var name = "orchard"; val slow = CompletableDeferred<Unit>()
        val poll = async { lists.get { name.also { slow.await() } } }; runCurrent(); name = "garden"
        val looks = async { lists.settles(); lists.get { name } }; runCurrent(); slow.complete(Unit)
        assertEquals("orchard garden", "${poll.await()} ${looks.await()}")
    }

    /** The rename is answered before the message is, and the app calls it by its new name already. */
    @Test
    fun `it goes once more where this app has renamed it meanwhile`() = runTest {
        assertEquals("[orchard, list, garden@7] garden: there", sent("garden" to 7, waited = false, named = "garden"))
        assertEquals("[orchard, list] garden: no such session", sent("meadow" to 7, waited = false, named = "garden"))
    }
}
