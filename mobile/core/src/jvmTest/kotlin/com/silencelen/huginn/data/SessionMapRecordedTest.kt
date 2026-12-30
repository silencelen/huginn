package com.silencelen.huginn.data

import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.OverviewFacts
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assume

/**
 * What the app holds of a session against the server's own map library: server/appd/test/map-recording.js plays a session
 * and writes what each of four clients was answered, and beside it the map that a walk from the start gives at that moment.
 * The answers go through the app's own client and [SessionMap]; whatever is on the screen then has to be that map.
 */
class SessionMapRecordedTest {
    private val loose = Json { ignoreUnknownKeys = true }

    private class Look(val step: Int, val what: String, val every: Int, val now: Long, val asks: JsonObject?, val answer: JsonObject, val whole: JsonObject)

    private companion object { val plays = HashMap<Pair<Int, Int>, List<Look>>() }

    private fun played(seed: Int, steps: Int): List<Look> = plays.getOrPut(seed to steps) { play(seed, steps) }

    private fun play(seed: Int, steps: Int): List<Look> {
        val appd = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "server/appd") }.first { it.isDirectory }
        val node = runCatching { ProcessBuilder("node", "--version").start().waitFor() }.getOrDefault(1)
        Assume.assumeTrue("no node here", node == 0)
        val out = File.createTempFile("map-recording", ".jsonl")
        try {
            val p = ProcessBuilder("node", File(appd, "test/map-recording.js").path, "$seed", "$steps").redirectOutput(out).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            assertTrue(p.waitFor(240, TimeUnit.SECONDS) && p.exitValue() == 0, "the play did not end well")
            return out.readLines().map { l ->
                val o = loose.parseToJsonElement(l).jsonObject
                fun text(k: String) = o.getValue(k).jsonPrimitive.content
                Look(text("step").toInt(), text("what"), text("every").toInt(), text("now").toLong(), o["asks"].takeUnless { it == null || it is JsonNull }?.jsonObject, o.getValue("answer").jsonObject, o.getValue("whole").jsonObject)
            }
        } finally {
            out.delete()
        }
    }

    /** A map as it is compared: what is drawn of it and told from it. Its runs in the order of their ids: theirs means nothing. */
    private fun drawn(g: SessionGraph) = g.copy(name = "", generatedAt = 0, rev = null, meta = null, cursor = g.cursor.copy(rev = null), workflows = g.workflows.sortedBy { it.id })

    /** Every client of the play, look by look, with what it holds then. */
    private fun follow(looks: List<Look>, see: (Look, SessionMap, SessionGraph) -> Unit) = runBlocking {
        for ((_, own) in looks.groupBy { it.every }) {
            lateinit var now: Look
            val asked = ArrayList<String>()
            val client = HuginnClient(
                baseUrlProvider = { "https://appd.test" }, tokenProvider = { "t" },
                transport = mockTransport("t") { r ->
                    asked += r.url.toString().substringAfter("/v1/")
                    respond((if (r.url.parameters["size"] == null && now.asks != null) JsonObject(now.whole + ("name" to loose.parseToJsonElement("\"alex\""))) else now.answer).toString(), HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
                },
            )
            val map = SessionMap(MapShelf(), { now.now }, EmptyCoroutineContext)
            map.open("alex", null)
            for (look in own) {
                now = look
                asked.clear()
                map.map("alex", { client.sessionGraph("alex", map.graph.value?.cursor) }, { client.sessionGraph("alex") })
                val where = "step ${look.step} (${look.what}), asking every ${look.every}"
                assertEquals(1, asked.size, "$where: the whole was asked for as well: $asked")
                look.asks?.let { a -> assertEquals("sessions/alex/graph?size=${a["size"]}&agentBytes=${a["agentBytes"]}&since=${a["since"]?.jsonPrimitive?.content}&progress=1", asked.single(), where) }
                see(look, map, loose.decodeFromJsonElement(SessionGraph.serializer(), look.whole as JsonElement))
            }
        }
    }

    private fun kind(l: Look) = when { "pending" in l.answer -> "pending"; "unchanged" in l.answer -> "unchanged"; "delta" in l.answer -> "delta"; else -> "whole" }

    @Test
    fun `after every answer that brings news the app holds the map that a walk from the start gives`() {
        val seen = HashMap<String, Int>()
        val wrong = ArrayList<String>()
        for (seed in 1..6) follow(played(seed, 160)) { look, map, whole ->
            val kind = kind(look)
            seen.merge(kind, 1, Int::plus)
            if (kind != "delta" && kind != "whole") return@follow
            val held = drawn(map.graph.value!!)
            val should = drawn(whole)
            if (held != should) wrong += "seed $seed, step ${look.step} (${look.what}), every ${look.every}, $kind: " + differs(held, should)
        }
        println("looks: $seen; wrong: ${wrong.size}")
        assertTrue(seen.getValue("delta") > 500 && seen.getValue("whole") > 100, "the play was too tame: $seen")
        assertEquals(emptyList(), wrong.take(5), "${wrong.size} maps differ from the whole one")
    }

    /** "Unchanged" is said by the bytes alone; whether a session or an agent works is a matter of time as well. */
    @Test
    fun `a session that has come to rest is not told as one that works`() {
        var rested = 0
        val wrong = ArrayList<String>()
        for (seed in 1..4) follow(played(seed, 160)) { look, map, whole ->
            if (kind(look) != "unchanged") return@follow
            rested++
            val facts = OverviewFacts.of(null, map.graph.value, map.standing.value, Session("alex", state = "idle"), null)
            if (facts.hasPace && !whole.rate.activeRecently) wrong += "seed $seed, step ${look.step}, every ${look.every}: a pace, ${(look.now / 1000 - (whole.rate.lastActivityTs ?: 0)) / 60} minutes after its last word"
        }
        println("looks at a session that has not grown: $rested; wrong: ${wrong.size}")
        assertTrue(rested > 5)
        assertEquals(emptyList(), wrong.take(5), "${wrong.size} of $rested")
    }

    @Test
    fun `an agent that has stalled is not told as one that runs`() {
        val wrong = ArrayList<String>()
        for (seed in 1..4) follow(played(seed, 160)) { look, map, whole ->
            if (kind(look) != "unchanged") return@follow
            val live = OverviewFacts.of(null, map.graph.value, map.standing.value, null, null).agentsNow
            if (live != whole.totals.activeAgents) wrong += "seed $seed, step ${look.step}, every ${look.every}: \"$live live\", and there are ${whole.totals.activeAgents}"
        }
        println("wrong: ${wrong.size}")
        assertEquals(emptyList(), wrong.take(5), "${wrong.size} in all")
    }

    private fun differs(a: SessionGraph, b: SessionGraph): String = buildList {
        if (a.totals != b.totals) add("totals ${a.totals} / ${b.totals}")
        if (a.rate != b.rate) add("rate")
        if (a.cursor != b.cursor) add("cursor")
        if (a.workflows != b.workflows) add("workflows")
        if (a.nodes.size != b.nodes.size) add("${a.nodes.size} blocks for ${b.nodes.size}")
        else a.nodes.indices.firstOrNull { a.nodes[it] != b.nodes[it] }?.let { add("block ${a.nodes[it]} / ${b.nodes[it]}") }
        if (a.agents.map { it.id } != b.agents.map { it.id }) add("agents' order or number ${a.agents.size}/${b.agents.size}")
        else a.agents.indices.firstOrNull { a.agents[it] != b.agents[it] }?.let { add("agent ${a.agents[it]} / ${b.agents[it]}") }
    }.joinToString("; ").take(600)
}
