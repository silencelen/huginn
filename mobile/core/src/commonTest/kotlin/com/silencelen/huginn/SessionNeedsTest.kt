package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.notify.Fleet
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.SessionNeeds
import com.silencelen.huginn.ui.WrapUpWatch
import com.silencelen.huginn.ui.mergeTranscriptPage
import com.silencelen.huginn.ui.prependTranscriptPage
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * A session that Claude Code stopped over its sign-in needs somebody, like one that asks something: the server's `needs`
 * beside the state tells the two apart, and every place that puts the state into words says why. Mostly the server is signed in
 * to another account by then, but a sign-in can be refused for other reasons as well: the words are true of each.
 */
class SessionNeedsTest {
    private val why = "stopped: it could not go on with its sign-in"

    private fun client(answer: String) = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport("t") { respond(answer, HttpStatusCode.OK) },
    )

    private suspend fun session(row: String): Session = client("""{"sessions":[$row]}""").sessions().single()
    private suspend fun page(json: String): TranscriptPage = client(json).sessionTranscript("build")
    private suspend fun digest(json: String): Watch = client(json).watch(knownHash = null, waitMs = 0)

    @Test
    fun `a stop over the account has its reason and nothing else has it`() {
        assertEquals(why, SessionNeeds.why("attention", "account"))
        // An older server says nothing, a newer one something this app does not know yet: it needs somebody, as before.
        assertNull(SessionNeeds.why("attention", null))
        assertNull(SessionNeeds.why("attention", "a newer word"))
        // It goes on, and the word is a moment older than the state.
        for (state in listOf("running", "idle", null)) assertNull(SessionNeeds.why(state, "account"), "$state")
    }

    @Test
    fun `one line about one session says it too`() {
        assertEquals("build $why", SessionNeeds.line("build", "attention", "account"))
        assertEquals("build needs you", SessionNeeds.line("build", "attention", null))
        assertEquals("build needs you", SessionNeeds.line("build", "attention", "a newer word"))
    }

    @Test
    fun `the list and the conversation carry it`() = runTest {
        assertEquals("account", session("""{"name":"build","state":"attention","needs":"account"}""").needs)
        assertNull(session("""{"name":"build","state":"attention"}""").needs)
        assertNull(session("""{"name":"build","state":"attention","needs":null}""").needs)
        assertEquals("account", page("""{"events":[],"state":"attention","needs":"account"}""").needs)
        assertNull(page("""{"events":[],"state":"attention"}""").needs)
    }

    @Test
    fun `the digest carries it by name`() = runTest {
        val sessions = """"sessions":{"build":"attention","docs":"attention"}"""
        assertEquals(mapOf<String, String?>("build" to "account"), digest("""{"hash":"h",$sessions,"needs":{"build":"account"}}""").needs)
        assertEquals(emptyMap(), digest("""{"hash":"h",$sessions}""").needs)
        assertEquals(emptyMap(), digest("""{"hash":"h",$sessions,"needs":null}""").needs)
    }

    /** The digest leaves it the word its hook said last; an earlier server said "attention" there as well. */
    @Test
    fun `a picture of all sessions counts it among those that wait for somebody`() = runTest {
        suspend fun picture(state: String, word: String) = Fleet.snapshot(
            digest("""{"hash":"h","sessions":{"a":"running","build":"$state","c":"idle"},"needs":{"build":"$word"}}"""), atMs = 1,
        )
        for (state in listOf("idle", "running", "attention")) {
            // A reason that is not known here is one all the same: the list says "attention" for it.
            for (word in listOf("account", "a newer word")) picture(state, word).let {
                assertEquals(listOf("build" to "attention", "a" to "running", "c" to "idle"), it.sessions.map { s -> s.name to s.state }, "$state, $word")
                assertEquals(Triple(1, 1, 1), Triple(it.attention, it.running, it.quiet), "$state, $word")
            }
        }
    }

    /** A widget has room for a few of them: thirty that stopped must not push out the one that can be answered now. */
    @Test
    fun `a question comes before those that stopped`() = runTest {
        for (state in listOf("idle", "running", "attention")) {
            val picture = Fleet.snapshot(
                digest("""{"hash":"h","sessions":{"a":"$state","b":"$state","w":"running","z":"attention"},"needs":{"a":"account","b":"account"}}"""), atMs = 1,
            )
            assertEquals(listOf("z", "a", "b", "w"), picture.sessions.map { it.name }, state)
        }
    }

    /** One field that cannot be read must not cost the whole digest: nobody would hear of a question any more. */
    @Test
    fun `a digest with another shape there is still a digest`() = runTest {
        for (odd in listOf("""["build"]""", """"build"""", """{"build":{"word":"account"}}""")) {
            val watch = digest("""{"hash":"h","sessions":{"build":"attention"},"needs":$odd}""")
            assertEquals("attention", watch.sessions["build"], odd)
            assertNull(watch.needs["build"]?.takeIf { it == SessionNeeds.ACCOUNT }, odd)
        }
    }

    /** A page that brings no state leaves the last one standing, and its reason with it. */
    @Test
    fun `the reason goes with the state it belongs to`() = runTest {
        val stopped = page("""{"events":[],"state":"attention","needs":"account"}""")
        assertEquals("account", mergeTranscriptPage(stopped, page("""{"events":[]}""")).needs)
        // Its question is up now: it asks something, like any other.
        assertNull(mergeTranscriptPage(stopped, page("""{"events":[],"state":"attention"}""")).needs)
        assertNull(mergeTranscriptPage(stopped, page("""{"events":[],"state":"running"}""")).needs)
        assertEquals("account", mergeTranscriptPage(page("""{"events":[],"state":"running"}"""), stopped).needs)
        // An older page read from further up says how things were then.
        assertEquals("account", prependTranscriptPage(stopped, page("""{"events":[],"state":"running"}""")).needs)
    }

    @Test
    fun `a member of a project says it as well`() = runTest {
        suspend fun words(more: String) = client(
            """{"project":{"id":"p"},"live":[{"role":"tests","name":"shop-tests","present":true,"alive":true,"needsYou":true,"state":"attention"$more}]}""",
        ).project("p").live.single().let { ProjectRules.memberWords(it) }
        assertEquals("needs you — $why", words(""","needs":"account""""))
        assertEquals("needs you — $why", words(""","needs":"account","waitingFor":"input needed""""))
        assertEquals("needs you — input needed", words(""","waitingFor":"input needed""""))
        assertEquals("needs you", words(""))
        assertEquals("needs you", words(""","needs":"a newer word""""))
        suspend fun onDashboard(more: String) = client(
            """{"members":[{"role":"tests","name":"shop-tests","present":true,"alive":true,"needsYou":true,"state":"attention"$more}]}""",
        ).projectDashboard("p").members.single().let { ProjectRules.memberWords(it) }
        assertEquals("needs you — $why", onDashboard(""","needs":"account""""))
        assertEquals("needs you", onDashboard(""))
    }

    /** The end of a session waits while it needs somebody. This one has asked nothing. */
    @Test
    fun `a wrap-up that such a stop held does not speak of a question`() = runTest {
        assertEquals(
            "Wrap-up held — the session $why. Do what the last line of its conversation says, or end the session yourself.",
            WrapUpWatch.notice(session("""{"name":"build","state":"attention","needs":"account"}""")),
        )
        assertEquals(WrapUpWatch.NOTICE, WrapUpWatch.notice(session("""{"name":"build","state":"attention"}""")))
        assertEquals(WrapUpWatch.NOTICE, WrapUpWatch.notice(null))
    }
}
