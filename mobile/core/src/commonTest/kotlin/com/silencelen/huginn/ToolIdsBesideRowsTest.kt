package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.TranscriptGroups
import com.silencelen.huginn.ui.mergeTranscriptPage
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

/** The server names the calls that still wait, and the outputs that come later, beside a page's rows and by their numbers there. */
class ToolIdsBesideRowsTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun page(source: String) = json.decodeFromString<TranscriptPage>(source).withToolIds()
    private fun rows(page: TranscriptPage) = TranscriptGroups.group(page.events).map { row -> (row as TranscriptGroups.Row.Single).event.let { "${it.kind} ${it.input} -> ${it.result}" } }
    private fun call(seq: Int, input: String) = TranscriptEvent(seq = seq, kind = "tool", name = "Bash", ts = 100, input = input)
    private fun out(seq: Int, result: String) = TranscriptEvent(seq = seq, kind = "tool_result", ts = 101, result = result, ok = true)
    private fun shown(vararg events: TranscriptEvent) = TranscriptGroups.group(events.toList()).map { row -> (row as TranscriptGroups.Row.Single).event.let { "${it.input} -> ${it.result}" } }

    @Test
    fun `two calls at once have their own outputs whichever comes first`() {
        val first = page("""{"events":[{"seq":1,"kind":"user","text":"go"},{"seq":2,"kind":"tool","name":"Bash","input":"make"},{"seq":3,"kind":"tool","name":"Bash","input":"ls"}],"toolIds":{"2":"t1","3":"t2"}}""")
        val next = page("""{"events":[{"seq":1,"kind":"tool_result","result":"a.txt","ok":true},{"seq":2,"kind":"tool_result","result":"built","ok":true}],"toolIds":{"1":"t2","2":"t1"}}""")
        assertEquals(listOf("user null -> null", "tool make -> built", "tool ls -> a.txt"), rows(mergeTranscriptPage(first, next)))
    }

    @Test
    fun `the app asks for them with every page, and they stand on the rows`() = runTest {
        val asked = mutableListOf<String>()
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            asked += "${request.url.encodedPath} ${request.headers["X-Huginn-Tool-Ids"]}"
            respond("""{"events":[{"seq":4,"kind":"tool","input":"make"}],"toolIds":{"4":"t1"}}""", HttpStatusCode.OK, headersOf("Content-Type", listOf("application/json")))
        })
        val pages = listOf(client.sessionTranscript("s"), client.chatTranscript("c"), client.agentTranscript("s", "agent-1"), client.archiveTranscript("a")!!)
        assertEquals(List(4) { "t1" }, pages.map { it.events.single().toolId })
        client.sessionTranscriptIndex("s")
        assertEquals(listOf("1", "1", "1", "1", "null"), asked.map { it.substringAfterLast(' ') }, "$asked")
    }

    @Test
    fun `an older server says nothing of it, and an unknown row is no error`() {
        assertEquals(null, page("""{"events":[{"seq":1,"kind":"tool","input":"make"}]}""").events.single().toolId)
        assertEquals(null, page("""{"events":[{"seq":1,"kind":"tool","input":"make"}],"toolIds":{"9":"t1"}}""").events.single().toolId)
    }

    @Test
    fun `without ids no output is put into a call it may not be of`() {
        // The third call began while one of the first two was still at work.
        assertEquals(
            listOf("a -> null", "b -> null", "null -> B", "c -> null", "null -> A", "null -> C", "d -> D"),
            shown(call(1, "a"), call(2, "b"), out(3, "B"), call(4, "c"), out(5, "A"), out(6, "C"), call(7, "d"), out(8, "D")),
        )
        assertEquals(listOf("a -> null", "b -> null", "null -> A", "c -> null", "null -> B"), shown(call(1, "a"), call(2, "b"), out(3, "A"), call(4, "c"), out(5, "B")))
    }
}
