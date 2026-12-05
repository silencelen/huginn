package com.silencelen.huginn

import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.data.AgentsInfo
import com.silencelen.huginn.ui.StreamPicker
import com.silencelen.huginn.ui.StreamPicker.Fit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * E14 hostile check (pure half): the one-row decision, the by-run grouping, the
 * labels, and the new `description` field on the wire model.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class StreamPickerStripChecksTest {

    private val now = 1_800_000_000L

    private fun run(i: Int, wf: String?, description: String? = "Check part $i", active: Boolean = true) = AgentRun(
        id = "a" + i.toString().padStart(7, '0') + "ff",
        description = description,
        active = active,
        updatedAt = if (active) now - 30 else now - 5_000,
        startedAt = now - 1_000 + i,
        workflowId = wf,
        agentType = "general-purpose",
    )

    // ------------------------------------------------------------ the decision

    @Test
    fun `fit - exact fit, one pixel over, at both boundaries`() {
        val main = 50
        val all = listOf(100, 100, 100)
        val byRun = listOf(120)
        val tail = listOf(30)
        val gap = 6
        val wA = main + 3 * (gap + 100) + gap + 30
        val wD = main + gap + 120 + gap + 30
        assertEquals(Fit.ALL, StreamPicker.fit(main, all, byRun, tail, gap, wA))
        assertEquals(Fit.BY_RUN, StreamPicker.fit(main, all, byRun, tail, gap, wA - 1))
        assertEquals(Fit.BY_RUN, StreamPicker.fit(main, all, byRun, tail, gap, wD))
        assertEquals(Fit.BY_RUN_SCROLLS, StreamPicker.fit(main, all, byRun, tail, gap, wD - 1))
        assertEquals(Fit.BY_RUN_SCROLLS, StreamPicker.fit(main, all, byRun, tail, gap, 0))
        assertEquals(Fit.ALL, StreamPicker.fit(main, emptyList(), emptyList(), emptyList(), gap, main), "Main alone, exact")
    }

    @Test
    fun `fit - huge widths never wrap negative and fit`() {
        val big = List(200) { Int.MAX_VALUE / 2 }
        assertEquals(Fit.BY_RUN_SCROLLS, StreamPicker.fit(Int.MAX_VALUE / 2, big, big, big, Int.MAX_VALUE / 2, Int.MAX_VALUE - 1))
    }

    // ------------------------------------------------------------ the grouping

    @Test
    fun `byRun - two running members make a run chip, one does not`() {
        val two = StreamPicker.strip(StreamPicker.items(listOf(run(0, "wf_x"), run(1, "wf_x")), now))
        assertEquals(1, two.byRun.size)
        assertTrue(two.byRun.single().isRun)
        assertEquals("Run x · 2 running", two.byRun.single().item.label)

        val one = StreamPicker.strip(StreamPicker.items(listOf(run(0, "wf_x"), run(1, "wf_x", active = false)), now))
        assertTrue(one.byRun.none { it.isRun }, "a run with one running member is that member's chip")
        assertEquals(1, one.byRun.size, "the finished member is folded behind the pill")
    }

    @Test
    fun `byRun - the held-open selected member rides in its run's chip, uncounted, and leaves with it`() {
        val agents = listOf(run(0, "wf_x"), run(1, "wf_x"), run(2, "wf_x", active = false))
        val s = StreamPicker.strip(StreamPicker.items(agents, now, selectedKey = "a0000002ff"))
        val chip = s.byRun.single { it.isRun }
        assertEquals("Run x · 2 running", chip.item.label)
        assertEquals(listOf("a0000000ff", "a0000001ff", "a0000002ff"), chip.members.map { it.agentId }, "running first, the held one last")
        assertTrue(s.all.any { it.agentId == "a0000002ff" && it.finished }, "A shows it too, finished")

        // The run's last running member stops: the run is one running member plus the held one.
        val after = StreamPicker.strip(
            StreamPicker.items(listOf(run(0, "wf_x"), run(1, "wf_x", active = false), run(2, "wf_x", active = false)), now, "a0000002ff"),
        )
        assertTrue(after.byRun.none { it.isRun }, "no run chip for one running member")
        assertTrue(after.byRun.any { it.item.agentId == "a0000002ff" }, "the selected agent keeps a chip of its own")
    }

    @Test
    fun `strip - keys stay unique across Main, chips, run chips and the pill`() {
        val agents = (0 until 40).map { run(it, if (it % 6 == 5) null else "wf_r" + (it / 6)) } +
            (0 until 200).map { run(1000 + it, null, active = false) }
        val s = StreamPicker.strip(StreamPicker.items(agents, now))
        val keys = listOf(s.main.key) + s.byRun.map { it.item.key } + listOfNotNull(s.pill?.key)
        assertEquals(keys.size, keys.toSet().size, "duplicate keys: $keys")
        assertTrue(s.byRun.all { c -> !c.isRun || c.item.agentId == null }, "a run chip is never an agent")
        assertEquals(200, s.pill?.count)
        assertTrue(s.folded.isEmpty(), "collapsed: nothing folded is composed")
    }

    // ------------------------------------------------------------ the labels

    private fun labelOf(a: AgentRun): String = StreamPicker.items(listOf(a), now).single { it.agentId == a.id }.label

    @Test
    fun `labels - description first, type and id without one, equal descriptions told apart`() {
        assertEquals("Auth smoke test", labelOf(run(0, null, "Auth smoke test")))
        assertEquals("general-purpose · a0000000", labelOf(run(0, null, null)))
        val twins = StreamPicker.items(listOf(run(0, null, "Same words"), run(1, null, "Same words")), now)
            .filter { it.agentId != null }.map { it.label }
        assertEquals(2, twins.toSet().size, "two chips read the same: $twins")
        val long = labelOf(run(0, null, "x".repeat(120)))
        assertTrue(long.length <= StreamPicker.LABEL_MAX, long)
    }

    private fun wellFormed(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false
                i += 2
                continue
            }
            if (c.isLowSurrogate()) return false
            i++
        }
        return true
    }

    @Test
    fun `labels - a description whose emoji straddles the chip budget is never cut in half`() {
        // 26 letters, then emoji: the cut at LABEL_MAX - 1 = 27 UTF-16 units lands inside the first pair.
        val chip = labelOf(run(0, null, "a".repeat(26) + "\uD83D\uDE00\uD83D\uDE00 done"))
        assertTrue(wellFormed(chip), "a chip carries half a character: " + chip.map { it.code.toString(16) })
        // And the disambiguated cut, at LABEL_MAX - ID_TAIL.
        val twin = StreamPicker.items(
            listOf(run(0, null, "b".repeat(15) + "\uD83D\uDE00 x"), run(1, null, "b".repeat(15) + "\uD83D\uDE00 x")), now,
        ).first { it.agentId != null }.label
        assertTrue(wellFormed(twin), "a disambiguated chip carries half a character: " + twin.map { it.code.toString(16) })
    }

    // ------------------------------------------------------------ the wire

    /** The /agents decoder's own settings (HuginnClient.kt `json`). */
    private val client = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** The row as a client from BEFORE the field decodes it. */
    @Serializable
    private data class OldAgentRun(
        val id: String = "",
        val workflow: String? = null,
        val task: String? = null,
        val agentType: String? = null,
        val status: String? = null,
        val depth: Int? = null,
    )

    @Serializable
    private data class OldAgentsInfo(val agents: List<OldAgentRun> = emptyList())

    @Test
    fun `wire - present, null and absent all decode, and an older client ignores the field`() {
        val body = """{"agents":[
            {"id":"a1","agentType":"general-purpose","description":"Auth smoke test","depth":0},
            {"id":"a2","agentType":"general-purpose","description":null,"depth":0},
            {"id":"a3","agentType":"general-purpose","depth":0}
        ],"active":3,"serverTime":1}"""
        val rows = client.decodeFromString(AgentsInfo.serializer(), body).agents
        assertEquals("Auth smoke test", rows[0].description)
        assertNull(rows[1].description)
        assertNull(rows[2].description)
        val old = client.decodeFromString(OldAgentsInfo.serializer(), body).agents
        assertEquals(listOf("a1", "a2", "a3"), old.map { it.id })
        assertFalse(old.any { it.agentType == null })
    }
}
