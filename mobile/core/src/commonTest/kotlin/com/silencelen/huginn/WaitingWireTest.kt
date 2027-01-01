package com.silencelen.huginn

import com.silencelen.huginn.data.PlanPending
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.data.WholePlan
import com.silencelen.huginn.ui.SendQueue
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a server says of those that wait: the messages it holds, a plan that is cut, what is asked and what is allowed for good. And one that says none of it. */
class WaitingWireTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    @Test fun heldMessages() {
        val t = json.decodeFromString<TypingState>(
            """{"queued":2,"blockedBy":"modal","held":[{"id":"0123456789ab","text":"half","textLength":9000,"textCut":true,"sentAt":1800000000000,"attachments":1,"canChange":true},
              {"id":"ba9876543210","text":"x","textLength":1,"sentAt":1800000000001,"attachments":0,"canChange":false,"unsure":true}],"heldMore":3}""",
        )
        val (a, b) = t.held!!
        assertEquals(listOf("0123456789ab", "half", 9000, true, 1_800_000_000_000L, 1, true, false, false), listOf(a.id, a.text, a.textLength, a.textCut, a.sentAt, a.attachments, a.canChange, a.typing, a.unsure))
        assertTrue(b.unsure && !b.canChange)
        assertEquals(3, t.heldMore)
        val gone = json.decodeFromString<QueueEditResult>("""{"ok":false,"result":"unknown","reason":"taken-back","error":"e"}""")
        assertEquals(listOf("unknown", "taken-back", null), listOf(gone.result, gone.reason, gone.text))
        assertEquals("all of it", json.decodeFromString<QueueEditResult>("""{"ok":true,"result":"deleted","text":"all of it"}""").text)
    }

    @Test fun whetherToTrustAFolderIsAQuestionToo() {
        val note = { why: String -> SendQueue.note(TypingState(queued = 1, blockedBy = why)) }
        assertEquals(note("modal"), note("trust"))
        assertTrue("dialog" in note("trust")!!, note("trust"))
    }

    @Test fun aPlanThatIsCutAndWhatIsAllowed() {
        val q = json.decodeFromString<SessionQuestion>(
            """{"id":"p","kind":"plan","input":{"plan":"# P"},"planCut":true,"planLength":23456,"always":{"known":true,"lead":"L","lines":["one","two"]},"waitsUntil":7}""",
        )
        assertEquals(listOf(true, 23456, "L", listOf("one", "two"), true, 7L), listOf(q.planCut, q.planLength, q.always!!.lead, q.always!!.lines, q.always!!.known, q.waitsUntil))
        assertEquals(23456, json.decodeFromString<PlanPending>("""{"plan":"# P","planCut":true,"planLength":23456}""").planLength)
        val w = json.decodeFromString<WholePlan>("""{"id":"p","fingerprint":"f","plan":"# P and more","planLength":12,"planCut":false}""")
        assertEquals(listOf("f", "# P and more", 12, false), listOf(w.fingerprint, w.plan, w.planLength, w.planCut))
    }

    @Test fun whyItAsks() {
        val q = json.decodeFromString<SessionQuestion>("{\"id\":\"p\",\"kind\":\"permission\",\"toolName\":\"Bash\",\"note\":\"Allow it only if you asked Claude to do this.\"}")
        assertEquals("Allow it only if you asked Claude to do this.", q.note)
        assertNull(json.decodeFromString<SessionQuestion>("{\"id\":\"p\",\"kind\":\"permission\"}").note)
    }

    @Test fun theQuestionOnTheRow() {
        val s = json.decodeFromString<Session>("""{"name":"alex","state":"attention","asks":{"text":"Wants to run a command: npm test","since":5,"waitsUntil":9}}""")
        assertEquals(listOf("Wants to run a command: npm test", 5L, 9L), listOf(s.asks!!.text, s.asks!!.since, s.asks!!.waitsUntil))
    }

    @Test fun anOlderServerSaysNoneOfIt() {
        val t = json.decodeFromString<TypingState>("""{"queued":1}""")
        assertNull(t.held)
        assertEquals(0, t.heldMore)
        val q = json.decodeFromString<SessionQuestion>("""{"id":"p","kind":"plan"}""")
        assertEquals(listOf(false, null, null, null), listOf(q.planCut, q.planLength, q.always, q.waitsUntil))
        assertNull(json.decodeFromString<Session>("""{"name":"alex"}""").asks)
        assertNull(json.decodeFromString<QueueEditResult>("""{"ok":true,"result":"deleted"}""").text)
    }
}
