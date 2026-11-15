package com.silencelen.huginn

import com.silencelen.huginn.data.AgentsInfo
import com.silencelen.huginn.data.ChatList
import com.silencelen.huginn.data.ClaudeSettings
import com.silencelen.huginn.data.SessionContext
import com.silencelen.huginn.data.AppList
import com.silencelen.huginn.data.AppRefusal
import com.silencelen.huginn.data.DeviceList
import com.silencelen.huginn.data.Headroom
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.Project
import com.silencelen.huginn.data.ProjectDashboard
import com.silencelen.huginn.data.ProjectDetail
import com.silencelen.huginn.data.ProjectList
import com.silencelen.huginn.data.ProjectManifest
import com.silencelen.huginn.data.ProjectRefusal
import com.silencelen.huginn.data.RoundList
import com.silencelen.huginn.data.SavedAccounts
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.SendKeysResult
import com.silencelen.huginn.data.SessionList
import com.silencelen.huginn.data.SpawnResult
import com.silencelen.huginn.data.Status
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.ui.AppRules
import com.silencelen.huginn.ui.HeadroomRules
import com.silencelen.huginn.ui.PlanFormat
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.StreamPicker
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Decodes real huginn-appd responses.
 *
 * The fixtures in `src/test/resources` are live daemon bodies, scrubbed: every
 * key and every value whose shape matters (numbers, booleans, enum-like
 * strings, id formats) is untouched, and free text is replaced with a
 * placeholder of the same length class, so no session content lives in the repo.
 *
 * ⚠ THE PER-ROUTE CAPTURE LOG IS `src/test/resources/README.md` — which route
 * each file came from, which daemon version, on what date, and which two of them
 * are generated from the daemon's own modules rather than captured. It is the
 * only place that says how old any one of these is; this KDoc used to claim a
 * single date for all of them and was eight weeks stale for half the set.
 *
 * Last full refresh: **appd 3.5.1, 2026-09-19**.
 *
 * This is the only automated check that the app and the daemon still agree on
 * the wire format. A renamed server field is otherwise invisible until the app
 * silently shows an empty screen on a phone this host cannot run — and because
 * the decoder sets `ignoreUnknownKeys`, a field nothing ASSERTS is a field whose
 * disappearance nothing will notice.
 */
class ApiContractTest {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private fun fixture(name: String): String =
        javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader().readText()

    @Test
    fun `sessions decode with the v2 fields the list depends on`() {
        val list = json.decodeFromString<SessionList>(fixture("sessions.json"))
        assertTrue("expected at least one live session", list.sessions.isNotEmpty())
        val s = list.sessions.first()
        assertTrue("name must survive", s.name.isNotBlank())
        // Geometry drives the resize request; 0 would mean the field was renamed.
        assertTrue("cols must decode", s.cols > 0)
        assertTrue("rows must decode", s.rows > 0)
        assertNotNull("windowSize must decode", s.windowSize)
        assertTrue("activityAt must decode", s.activityAt > 0)
        // At least one session on the capture host had a recorded Claude state.
        assertTrue(
            "no session carried a state; the hook mapping may have broken",
            list.sessions.any { it.state != null },
        )
        assertTrue(
            "no session carried a transcript; the session view would be empty",
            list.sessions.any { it.hasTranscript },
        )
    }

    @Test
    fun `a screen decodes with geometry, hash and cursor`() {
        val s = json.decodeFromString<Screen>(fixture("screen.json"))
        assertTrue(s.width > 0)
        assertTrue(s.height > 0)
        assertEquals("one captured line per pane row", s.height, s.lines.size)
        assertNotNull("hash drives long polling", s.hash)
        assertTrue(s.cursorX >= 0 && s.cursorY >= 0)
    }

    @Test
    fun `a transcript decodes into the event kinds the renderer handles`() {
        val p = json.decodeFromString<TranscriptPage>(fixture("transcript.json"))
        assertTrue("expected events", p.events.isNotEmpty())
        assertTrue("nextOffset drives tailing", p.nextOffset > 0)
        val known = setOf("user", "assistant", "thinking", "tool", "tool_result", "system")
        p.events.forEach {
            assertTrue("unhandled event kind '${it.kind}'", it.kind in known)
        }
        // A tool event must carry its name, else the card renders blank.
        p.events.filter { it.kind == "tool" }.forEach {
            assertTrue("tool event without a name", !it.name.isNullOrBlank())
        }
    }

    @Test
    fun `status decodes the fields the status screen shows`() {
        val s = json.decodeFromString<Status>(fixture("status.json"))
        assertNotNull(s.host)
        assertNotNull(s.claude)
        assertNotNull(s.mempalace)
        assertNotNull(s.disk)
        assertTrue(s.uptimeSec > 0)
        assertTrue(s.cores > 0)
        assertEquals(3, s.load.size)
    }

    @Test
    fun `the chat list decodes even when empty`() {
        val c = json.decodeFromString<ChatList>(fixture("chats.json"))
        assertNotNull(c.chats)
    }

    @Test
    fun `an unknown future field does not fail the decode`() {
        // Forward compatibility: a newer daemon must not break an older app.
        val s = json.decodeFromString<Screen>("""{"width":80,"height":24,"somethingNew":true}""")
        assertEquals(80, s.width)
    }
    // ---------------------------------------------------------- Rounds + Devices
    //
    // ⚠ CAPTURED 2026-08-25, because until then this file's fixtures predated both
    // features. Its own KDoc says this is "the only automated check that the app
    // and the daemon still agree on the wire format" — and the two newest features,
    // the ones most likely to have a field renamed, were the two it did not cover.

    @Test
    fun `rounds decode with the fields the list and the report depend on`() {
        val list = json.decodeFromString<RoundList>(fixture("rounds.json"))
        assertTrue("expected at least one round", list.rounds.isNotEmpty())
        val r = list.rounds.first()
        assertTrue("title must survive", r.title.isNotBlank())
        // The daemon renders the cadence; the clients never re-derive it, so an
        // empty one here is a blank line under every row.
        assertTrue("cadence must decode", r.cadence.isNotBlank())
        assertNotNull("schedule must decode", r.schedule)
        assertTrue("nextRunAt drives the countdown", r.nextRunAt != null && r.nextRunAt!! > 0)

        val run = r.lastRun
        assertNotNull("a round that has run must decode its lastRun", run)
        assertTrue("status must decode", run!!.status.isNotBlank())
        assertTrue("the headline IS the notification", run.headline.isNotBlank())
        assertTrue("at is epoch SECONDS", run.at > 0)
        // Added 2026-08-25; a rename would silently take the row back to showing
        // the capped count as if it were the whole story.
        assertTrue("itemsTotal must decode", run.itemsTotal >= run.items.size)
        // Added 2026-08-25; a rename means Mark done stops sticking, with no error.
        assertNotNull("acknowledgedAt must decode", run.acknowledgedAt)
        run.items.firstOrNull()?.let {
            assertTrue("an item's next step is what Carry on is built from", it.suggest.isNotBlank())
        }
    }

    @Test
    fun `devices decode with the scope fields the controls depend on`() {
        val list = json.decodeFromString<DeviceList>(fixture("devices.json"))
        assertTrue("expected at least one device", list.devices.isNotEmpty())
        val d = list.devices.first()
        assertTrue("name must survive", d.name.isNotBlank())
        assertTrue("platform must decode", d.platform.isNotBlank())
        assertTrue("scope must decode", d.scope.isNotBlank())
        // ⚠ effectiveScope is what enables "Act here", not the enrolled scope. A
        // rename would leave the button reading the wrong field, which is the one
        // place on this screen where being wrong widens what a machine will do.
        assertTrue("effectiveScope must decode", d.effectiveScope.isNotBlank())
        assertEquals(
            "every device must report an effectiveScope",
            list.devices.size,
            list.devices.count { it.effectiveScope.isNotBlank() },
        )
        // ⚠ THE TRI-STATE, both halves. A machine whose owner turned "Keep act
        // mode while locked" on reports `locked: true` with `own`/`own`, and the
        // only thing separating it from a machine nobody has locked is this
        // field. Reading its ABSENCE as false would put "acting while locked" on
        // every row from a daemon that predates it.
        val remote = list.devices.single { it.name == "A-REMOTE-BOX" }
        assertTrue("a locked machine still reports its screen", remote.locked)
        assertEquals("own", remote.effectiveScope)
        assertEquals(true, remote.actWhileLocked)
        assertNull(
            "a row that never said must decode as null, never as false",
            list.devices.first { it.name == "A-LAPTOP" }.actWhileLocked,
        )
    }

    // ------------------------------------------------- headroom (3.0.0)
    //
    // ⚠ ALIGNED TO THE DAEMON AT c356870 + the Wave 1 fix round on 2026-09-15,
    // not captured: appd 3.0.0 is not deployed yet. They were re-derived FROM
    // THE DAEMON SOURCE rather than from `design/w1-headroom.md`, which is what
    // the first pass was written from and why fourteen fields drifted — every
    // `at` on `/v1/headroom` is milliseconds, `agents[].id` is the BARE hex,
    // `depth` and `status` can be null, `settings` is always present, and the
    // refresh vocabulary is `refreshed`/`active_skipped`/… and never `ok`.
    // RE-CAPTURE LIVE AFTER DEPLOY; until then these prove the client can decode
    // what the daemon's code emits, not that a running daemon emits it.

    @Test
    fun `a plan names the account its bars belong to`() {
        val p = json.decodeFromString<Plan>(fixture("plan.json"))
        assertTrue("limits must decode", p.limits.isNotEmpty())
        assertTrue("fetchedAt is `planCache.at = Date.now()`: millis", p.fetchedAt!! > 1_000_000_000_000L)
        assertNotNull("the whole point: whose usage this is", p.account)
        assertTrue("an email is what a person recognises", !p.account!!.email.isNullOrBlank())
        assertEquals("max_20x", p.account!!.subscriptionType)
        assertTrue("the caption is built from it", PlanFormat.accountCaption(p).contains("max_20x"))
    }

    @Test
    fun `a plan from an older daemon leaves the account null`() {
        // 2.85.0 has no `account` block. The bars must still draw, captioned
        // with the fallback rather than with the last account anyone looked at.
        val p = json.decodeFromString<Plan>(fixture("plan-legacy.json"))
        assertTrue("limits must still decode", p.limits.isNotEmpty())
        assertNull("no identity on the wire", p.account)
        assertEquals("signed-in account", PlanFormat.accountCaption(p))
    }

    @Test
    fun `headroom decodes the whole picture the Status pane draws`() {
        val h = json.decodeFromString<Headroom>(fixture("headroom.json"))
        assertEquals("red", h.mode)
        assertEquals("weekly_fable", h.worst?.window)
        assertEquals(92.0, h.worst!!.percent, 0.001)
        val laddered = h.sessions.first { it.ladder?.to == "opus" }
        assertTrue("a stalled session must decode", h.sessions.any { it.stalled })
        assertNotNull("STOP-FABLE is armed", h.sentinels["STOP-FABLE"])
        assertEquals("one spawn held by the gate", 1, h.held.size)
        assertNotNull("the arbiter's reasoning is displayed verbatim", h.arbiter)
        // The client's defaults must MIRROR the daemon's, or a settings form
        // opens showing thresholds the daemon is not using.
        assertEquals(92, h.settings!!.ladderPct)
        assertEquals(85, h.settings!!.headsUpPct)
        assertEquals(listOf("fable", "opus", "sonnet"), h.settings!!.ladder)
        assertEquals("claude-fable-5-1", h.settings!!.defaultModel)
        assertTrue("{pct}" in h.settings!!.headsUpText)

        // ⚠ EVERY CLOCK ON THIS ROUTE IS MILLISECONDS. The fixture used to carry
        // seconds beside the daemon's millis with no field-name tell, so the
        // contract test agreed with itself and with nothing else.
        assertTrue("serverTime is millis", h.serverTime > 1_000_000_000_000L)
        assertTrue("ladder.at is millis", laddered.ladder!!.at > 1_000_000_000_000L)
        assertTrue("headsUpAt is millis", laddered.headsUpAt!! > 1_000_000_000_000L)
        assertTrue("held since is millis", h.held.single().since > 1_000_000_000_000L)

        // The stall record: the clock Claude printed and the daemon's refusal.
        val stalled = h.sessions.first { it.stalled }
        val stall = stalled.stall
        assertNotNull("a stalled session carries its whole record", stall)
        assertEquals("weekly_fable", stall!!.window)
        assertTrue("stall.resetsAt is millis", stall.resetsAt!! > 1_000_000_000_000L)
        assertEquals("auto-resume is off for this session", stall.why)
        assertTrue("the limit sentence carries its own clock", stall.text!!.contains("resets 10:10pm"))
        assertEquals(
            "stopped: the daemon's own reason, not our guess at one",
            "auto-resume is off for this session",
            HeadroomRules.sessionMark(
                com.silencelen.huginn.data.SessionHeadroom(
                    family = stalled.family, autoResume = stalled.autoResume, stalled = true,
                ),
                null, 1_789_460_000_000L, stall = stall,
            ),
        )
        // Always present, both halves null when nothing was seen.
        assertNotNull("nativeSwitch is always on the row", laddered.nativeSwitch)

        // The arbiter's last action, by the names the daemon actually writes.
        val last = h.arbiter!!["lastAction"]!!.jsonObject
        assertEquals("ladder_down", last["type"]!!.jsonPrimitive.content)
        assertEquals("w1kcore", last["name"]!!.jsonPrimitive.content)
        assertEquals("opus", last["to"]!!.jsonPrimitive.content)

        val reset = h.resets.single()
        assertEquals("session", reset.window)
        assertTrue("the DUE instant stays ISO", reset.resetsAt!!.startsWith("2026-"))
        assertTrue("and the observation clock is millis", reset.at!! > 1_000_000_000_000L)
    }

    @Test
    fun `an idle daemon's headroom decodes with everything empty`() {
        val h = json.decodeFromString<Headroom>(fixture("headroom-idle.json"))
        assertEquals("ok", h.mode)
        assertTrue(h.sessions.isEmpty())
        assertTrue(h.held.isEmpty())
        assertTrue(h.resets.isEmpty())
        // ⚠ `settings` is ALWAYS emitted — `headroomPayload` has no branch that
        // omits it. The fixture used to leave it out and this line used to say so.
        assertNotNull("settings ride every answer", h.settings)
        assertEquals("claude-fable-5-1", h.settings!!.defaultModel)
        assertNull("an unarmed sentinel is null, not absent", h.sentinels["STOP"])
    }

    /**
     * ⚠ THE DECODE THAT KILLED THE WHOLE RESPONSE, and the reason there is now a
     * watch fixture at all: `normalizeHeadroomState` seeds `lastResumeAt: null`,
     * so on every host that had never resumed anything — every fresh install —
     * the explicit null failed the `/v1/watch` decode outright, taking the watch
     * loop, every notification decision and the headroom toasts with it.
     */
    @Test
    fun `the watch digest decodes both a null lastResumeAt and a zero`() {
        val never = json.decodeFromString<Watch>(fixture("watch-never-resumed.json"))
        assertNull("nothing has ever resumed; that is not the epoch", never.headroom!!.lastResumeAt)
        assertEquals("ok", never.headroom!!.mode)

        val live = json.decodeFromString<Watch>(fixture("watch.json"))
        assertEquals(java.lang.Long.valueOf(0L), live.headroom!!.lastResumeAt)
        assertEquals(listOf("promptprobe"), live.headroom!!.stalled)
        assertEquals("opus", live.headroom!!.laddered["andrev"])
        // ⚠ ISO here, unlike `/v1/headroom`'s millisecond `stall.resetsAt`: the
        // digest converts it so the notification never has to guess a unit.
        assertTrue(live.headroom!!.stalls["promptprobe"]!!.startsWith("2026-"))
        assertEquals(listOf("STOP-FABLE"), live.headroom!!.sentinels)
        assertEquals(java.lang.Long.valueOf(214L), live.pushesSent)
        // ⚠ THE FIELD NAME IS THE CONTRACT. appd 3.0.5 sends the counter's epoch
        // beside the tally; get the spelling wrong and the phone silently keeps
        // comparing counts across a host-side restart — which is exactly the bug
        // that produced "1274 of 916 pushes arrived". See PushTally.
        assertEquals("pe_01HQZ8K4", live.pushEpoch)
        // And a pre-3.0.5 daemon sends none. Null, not "", so the reconciliation
        // can tell "no epoch known" from "a new epoch called nothing".
        assertNull("an older daemon has no epoch to send", never.pushEpoch)
    }

    @Test
    fun `status carries the pill's reading`() {
        val s = json.decodeFromString<Status>(fixture("status.json"))
        val hr = s.headroom
        assertNotNull("the pill is built from this alone", hr)
        assertEquals("red", hr!!.mode)
        assertEquals(listOf("STOP-FABLE"), hr.sentinels)
        assertEquals(2, hr.paused)
        assertEquals(
            "Fable 92% · resets 2d",
            HeadroomRules.pillText(hr, 1_789_460_000_000L),
        )
    }

    @Test
    fun `status from an older daemon hides the pill instead of showing zero`() {
        val s = json.decodeFromString<Status>(fixture("status-legacy.json"))
        assertNotNull("the rest of the screen must still decode", s.host)
        assertNull("no block means no pill", s.headroom)
        assertNull(HeadroomRules.pillText(s.headroom, 1_789_460_000_000L))
    }

    @Test
    fun `session rows carry the headroom cell and the queue depth`() {
        val list = json.decodeFromString<SessionList>(fixture("sessions.json"))
        val laddered = list.sessions.first { it.headroom?.ladder != null }
        assertEquals("opus", laddered.headroom!!.ladder)
        val stalled = list.sessions.first { it.headroom?.stalled == true }
        assertFalse("auto-resume off must survive", stalled.headroom!!.autoResume)
        assertEquals(
            "stopped at the usage limit",
            HeadroomRules.sessionMark(stalled.headroom, null, 1_789_460_000_000L),
        )
        assertTrue("a queued send must decode", list.sessions.any { it.pendingSends > 0 })
        assertTrue(
            "a session with no Claude session gets a NULL cell",
            list.sessions.any { it.headroom == null },
        )
        // ⚠ ON THE RAW JSON, because a model default cannot tell an absent key
        // from a null one and the drift is exactly about presence: `pendingSends`
        // is always a number and `headroom` is always a key (null when the
        // session has no Claude session id yet).
        val rows = json.parseToJsonElement(fixture("sessions.json"))
            .jsonObject["sessions"]!!.jsonArray.map { it.jsonObject }
        rows.forEach {
            assertTrue("every row carries pendingSends", "pendingSends" in it)
            assertTrue("every row carries a headroom key", "headroom" in it)
        }
    }

    @Test
    fun `agents with all=1 carry the run id the picker groups on`() {
        val info = json.decodeFromString<AgentsInfo>(fixture("agents-all.json"))
        assertEquals(5, info.agents.size)
        assertEquals(2, info.agents.count { it.workflowId != null })

        // ⚠ THE BARE HEX. `/agents` strips the `agent-` prefix and the transcript
        // route takes it either way; a fixture carrying the prefixed form let the
        // contract test agree with a client that 400'd on every chip.
        assertTrue(
            "the list emits bare ids: ${info.agents.map { it.id }}",
            info.agents.none { it.id.startsWith("agent-") },
        )

        // The two nulls a contract test has to carry, because they are the two
        // that used to fail the decode of the WHOLE list.
        val orphan = info.agents.first { it.status == "orphan" }
        assertNull("an agent with no .meta.json has no depth", orphan.depth)
        assertNull("and no type", orphan.agentType)
        assertTrue("a cold agent has no status word at all", info.agents.any { it.status == null })
        assertTrue("a failed agent is a real row", info.agents.any { it.status == "failed" })

        // Two of the five are still writing; the other three — failed, done and
        // the orphan — fold behind the pill rather than crowding the strip.
        val now = 1_789_460_000L
        val items = StreamPicker.items(info.agents, now)
        assertEquals("main", items.first().key)
        assertEquals("only the live members earn a header", 1, items.count { it.header })
        assertEquals("keys must be unique", items.size, items.map { it.key }.toSet().size)
        assertEquals("the settled three are counted, not dropped", 3, items.single { it.overflow }.count)
        assertTrue("nothing settled has a chip of its own", items.none { it.agentId == "c0d4e8" })

        val open = StreamPicker.items(info.agents, now, expanded = true)
        assertEquals("keys stay unique across the fold", open.size, open.map { it.key }.toSet().size)
        assertTrue(
            "the picker addresses an agent by the id it was given",
            open.any { it.agentId == "af7ca864cee1939de" },
        )
    }

    @Test
    fun `an agent's own transcript is an ordinary TranscriptPage`() {
        val p = json.decodeFromString<TranscriptPage>(fixture("agent-transcript.json"))
        assertTrue("expected events", p.events.isNotEmpty())
        assertTrue("nextOffset drives the agent cursor", p.nextOffset > 0)
        assertEquals("Opus 5", p.modelDisplay)
        // The route echoes the id it VALIDATED, which is the prefixed form even
        // when the bare one was asked for — so a page can be attributed to the
        // chip it came from without the caller re-deriving anything.
        assertEquals("agent-3f9c1a", p.agentId)
        assertEquals("wf_01H9ZKQT", p.workflowId)
        val known = setOf("user", "assistant", "thinking", "tool", "tool_result", "system")
        p.events.forEach { assertTrue("unhandled event kind '${it.kind}'", it.kind in known) }
    }

    @Test
    fun `a limit stall decodes as an assistant record carrying its api error`() {
        val p = json.decodeFromString<TranscriptPage>(fixture("transcript-limit.json"))
        val last = p.events.last()
        assertEquals("the record IS an assistant record", "assistant", last.kind)
        assertEquals("only this field makes it a limit notice", 429, last.apiError)
        assertTrue("every earlier event is ordinary", p.events.dropLast(1).all { it.apiError == null })
    }

    @Test
    fun `saved accounts speak the daemon's freshness vocabulary`() {
        val saved = json.decodeFromString<SavedAccounts>(fixture("accounts.json"))
        assertTrue("expected saved logins", saved.accounts.isNotEmpty())
        val words = setOf("fresh", "expiring", "expired", "unrefreshable")
        saved.accounts.forEach {
            assertTrue("unknown freshness word '${it.freshness}'", it.freshness in words)
        }
        val expired = saved.accounts.first { it.freshness == "expired" }
        // ⚠ THE DAEMON'S WORDS. `ok` and `invalid_grant` are emitted by nothing —
        // `lib/oauth-refresh.js` writes `refreshed`, `not_needed`,
        // `active_skipped`, `refresh_token_expired`, `known_dead_refresh_token`,
        // `lock_busy`, `refresh_failed` and the rest.
        val refreshVocab = setOf(
            "refreshed", "not_needed", "active_skipped", "no_refresh_token", "not_refreshable",
            "refresh_token_expired", "known_dead_refresh_token", "account_on_hold",
            "lock_busy", "lock_timeout", "lock_error", "lock_compromised",
            "refresh_failed", "no_such_profile",
        )
        saved.accounts.forEach {
            assertTrue(
                "unknown refresh word '${it.refresh?.lastStatus}'",
                it.refresh?.lastStatus in refreshVocab,
            )
        }
        assertEquals("refresh_token_expired", expired.refresh?.lastStatus)
        assertNotNull("set once by an invalid_grant and carried forward", expired.refresh?.deadAt)
        assertNotNull("expiry drives the Refresh button", expired.expiresAt)
        assertNotNull("past this, only a re-login helps", expired.refreshTokenExpiresAt)
        // Every refresh clock is millis, in the same object as the millisecond
        // `expiresAt` it is computed from (nextAt = expiresAt − skew).
        saved.accounts.mapNotNull { it.refresh?.lastAt }.forEach {
            assertTrue("refresh.lastAt is millis", it > 1_000_000_000_000L)
        }
    }

    @Test
    fun `a send result decodes from both the queued daemon and the old one`() {
        val queued = json.decodeFromString<SendKeysResult>(
            """{"ok":true,"queued":1,"position":1,"delivered":false}""",
        )
        assertEquals(1, queued.position)
        assertFalse("still waiting for the turn to end", queued.landed)

        // ⚠ The whole compat question for this route: `sendKeys` used to return
        // Unit and the daemon answered `{"ok":true}`. That must still decode,
        // and must not read as "queued forever".
        val old = json.decodeFromString<SendKeysResult>("""{"ok":true}""")
        assertTrue(old.ok)
        assertTrue("no queue means it landed outright", old.landed)
    }

    // -------------------------------------------------- projects + apps (Wave 3)
    //
    // ⚠⚠ THESE FIXTURES ARE THE DAEMON'S OWN OUTPUT, NOT A CONTRACT WRITTEN DOWN.
    // Every one of them was generated by running `server/appd/lib/projects.js`
    // and `lib/apps.js` — projectRow, joinMembers, dashboardMemberRow,
    // aggregateDashboard, memberRow, parseManifest, appRow,
    // approvalCard — over the inputs those modules' own tests use
    // (test/projects.test.js, test/routes-projects.test.js,
    // test/apps.test.js, test/routes-apps.test.js). So a field renamed on
    // the daemon side changes these files, and the assertions below go red rather
    // than a phone going blank.
    //
    // ⚠⚠ THERE ARE TWO NAMES PER SESSION AND THEY ARE NOT INTERCHANGEABLE.
    // `name` is the TMUX name (`statusflap-db`), which is how every other route
    // on this daemon addresses a session. `claudeName` is the PEER name
    // (`statusflap/db`), which is what `--name` was given and what a peer's
    // SendMessage takes. A client that showed one where the other was meant is a
    // client whose Message control addresses nothing.
    //
    // ⚠⚠ EVERY CLOCK ON THESE TWO ROUTES IS EPOCH SECONDS, and it is asserted
    // from both directions. The headroom routes are milliseconds, the session
    // routes are seconds, and there is no field-name tell between them — which is
    // exactly how a fixture once carried seconds beside the daemon's millis and
    // the contract test agreed with itself and with nothing else.

    @Test
    fun `the project list decodes as ROWS with the daemon's own counts`() {
        val list = json.decodeFromString<ProjectList>(fixture("projects.json"))
        assertEquals("this is the ?all=1 answer, so the archived one is in it", 3, list.projects.size)
        assertEquals("the cap rides the wire so a client can say what it is", 64, list.max)

        // ⚠ THE LIST ROUTE CARRIES NO MEMBERSHIP. It is rows — counts the daemon
        // summed across three registries — and a client that expected a member
        // array here would draw every cluster as empty.
        val proposed = list.projects.first { it.id.endsWith("a1") }
        assertEquals("Sensor board", proposed.name)
        assertEquals("sensor-board", proposed.slug)
        assertEquals("hardware", proposed.kind)
        assertEquals("proposed", proposed.status)
        assertEquals(0, proposed.memberCount)
        assertEquals("sensor-board-lead", proposed.lead?.name)
        assertEquals("sensor-board/lead", proposed.lead?.claudeName)
        assertEquals(java.lang.Boolean.TRUE, proposed.lead?.present)
        assertEquals(2, proposed.manifestRev)
        assertEquals(
            "two sessions: docs writes the README, fw brings up the radio",
            proposed.manifestSummary,
        )
        assertTrue("a proposed row with a rev is a card", ProjectRules.hasProposal(proposed))

        // ⚠ THE COUNTS EXCLUDE THE LEAD, and they are the daemon's. Four members
        // on the record; the ended one's `claude -p` row is never a member, so
        // three are alive; one is busy and one needs a person.
        val active = list.projects.first { it.id.endsWith("b2") }
        assertEquals("active", active.status)
        assertEquals(4, active.memberCount)
        assertEquals(3, active.alive)
        assertEquals(1, active.busy)
        assertEquals(1, active.waiting)
        assertEquals("1 of 3 working · 1 needs you · 1 not running", ProjectRules.rollupWords(active))
        assertTrue("the untagged block is the injection signal and is carried", active.untaggedSeen)
        assertNotNull("said on the row, because only a person can fix it", ProjectRules.manifestCaution(active))
        assertFalse("an ACTIVE project is never re-proposed", ProjectRules.hasProposal(active))

        // ⚠ ARCHIVED IS TERMINAL, and the daemon says WHY in its own words.
        val over = list.projects.first { it.id.endsWith("c3") }
        assertEquals("archived", over.status)
        assertFalse(ProjectRules.live(over))
        assertEquals("the lead session is gone", over.endedReason)
        // Live first, then by name: the row you tapped is the row that is there.
        assertEquals(
            listOf("sensor-board", "statusflap", "auvik-lab"),
            ProjectRules.orderedProjects(list.projects).map { it.slug },
        )

        // ⚠ ON THE RAW JSON, because a model default cannot tell an absent key
        // from a null one, and the drift is about presence: every row carries all
        // of these, even when three of them are null.
        val rows = json.parseToJsonElement(fixture("projects.json"))
            .jsonObject["projects"]!!.jsonArray.map { it.jsonObject }
        listOf("id", "name", "slug", "kind", "status", "cwd", "memberCount", "alive", "busy", "waiting",
            "lead", "manifestRev", "spawnedRev", "manifestSummary", "untaggedSeen", "endedReason",
            "createdAt", "updatedAt", "rev")
            .forEach { key -> rows.forEach { assertTrue("every project row carries $key", key in it) } }

        // ⚠ THE REV THAT WAS CARRIED OUT, BESIDE THE ONE BEING PROPOSED.
        // `manifestRev > spawnedRev` is "this proposal is still waiting for an
        // answer", which a list could otherwise only learn by GETting every
        // project — and without it a row redrawn from a stale notification offers
        // Spawn on a cluster that is already running.
        val proposal = list.projects.first { it.slug == "sensor-board" }
        assertEquals(2, proposal.manifestRev)
        assertEquals(0, proposal.spawnedRev)
        assertFalse("rev 2 has never been spawned", ProjectRules.alreadySpawned(proposal))
        val running = list.projects.first { it.slug == "statusflap" }
        assertEquals(1, running.manifestRev)
        assertEquals(1, running.spawnedRev)
        assertTrue("rev 1 is already running", ProjectRules.alreadySpawned(running))

        // Seconds, not millis. Both directions: too small for a millisecond clock,
        // too large to be anything but an epoch.
        list.projects.forEach {
            assertTrue("createdAt is epoch SECONDS", it.createdAt in 1_000_000_000..9_999_999_999)
        }
    }

    @Test
    fun `one project decodes as the record, the row and the live join together`() {
        val text = fixture("project-detail.json")
        // ⚠ AN ENVELOPE, NOT A SPREAD RECORD, AND IT IS ONE DECODE. The route used
        // to spread the project into the top level; the day a project grew a field
        // called `row` or `live` that spread would have overwritten the daemon's
        // own with nothing to see in the diff.
        val detail = json.decodeFromString<ProjectDetail>(text)
        val p = detail.project

        assertEquals(
            "three keys, and nothing of the record beside them",
            setOf("project", "row", "live"),
            json.parseToJsonElement(text).jsonObject.keys,
        )
        assertEquals("Status page flap", p.name)
        assertEquals("statusflap", p.slug)
        assertEquals("active", p.status)
        assertTrue("the brief is the whole first message the lead got", p.brief.contains("flaps"))
        assertEquals("/root/projects/app/status-page", p.cwd)
        assertEquals(4, p.rev)

        // The membership record: names in BOTH grammars, and how each was started.
        assertEquals(4, p.members.size)
        val db = p.members.first { it.role == "db" }
        assertEquals("statusflap-db", db.name)
        assertEquals("statusflap/db", db.claudeName)
        assertEquals("opus", db.model)
        assertEquals("high", db.effort)
        assertEquals("act", db.mode)
        assertEquals("profile the checks table", db.firstPrompt)

        // ⚠ THE MANIFEST IS STRUCTURED. The daemon parsed the lead's fenced block;
        // the card renders the result and never re-reads a fence.
        val m = p.manifest!!
        assertEquals(1, m.rev)
        assertEquals("four sessions: db, web, probe and docs", m.summary)
        assertEquals(listOf("db", "web", "probe", "docs"), m.sessions.map { it.role })
        assertEquals("opus · high effort · act mode", ProjectRules.sessionWords(m.sessions.first()))
        assertEquals("the host's own defaults", ProjectRules.sessionWords(m.sessions[1]))
        assertTrue("this rev is already running", ProjectRules.alreadySpawned(m))

        // ⚠⚠ THE TAG IS NOT ON THE WIRE AT ALL ANY MORE. It is the lead's
        // anti-injection secret, stripped by [publicProject] at every send site;
        // a body that carried it would publish it to every client on this port,
        // after which a planted `huginn-project` block spawns twelve sessions
        // with prompts a stranger wrote. Swept across every fixture below.
        assertFalse(
            "the daemon strips it",
            "tag" in json.parseToJsonElement(text).jsonObject["project"]!!
                .jsonObject["manifest"]!!.jsonObject,
        )

        assertEquals("the row rides along, already summed", 3, detail.row!!.alive)
        assertEquals("the lead and its four members", 5, detail.live.size)

        // ⚠ THE LIVE JOIN IS BY SESSION ID. `sid-db`'s native row carries a `tmux`
        // label pointing at a DIFFERENT session and a stranger's row claims
        // `statusflap-db` — a join by that field reports the stranger's state on a
        // dashboard that looks entirely plausible.
        val liveDb = detail.live.first { it.role == "db" }
        assertEquals("busy", liveDb.status)
        assertEquals("statusflap/db", liveDb.nativeName)
        assertEquals("running", ProjectRules.stateWord(liveDb))

        // `waiting` + waitingFor is the needs-you, and it says what for.
        val liveWeb = detail.live.first { it.role == "web" }
        assertEquals("waiting", liveWeb.status)
        assertEquals("input needed", liveWeb.waitingFor)
        assertTrue(liveWeb.needsYou)
        assertEquals("needs you — input needed", ProjectRules.memberWords(liveWeb))

        // ⚠ AN UNKNOWN NATIVE WORD IS NULL, NOT A GUESS — and the title hook's
        // own `idle` is what is left to draw the row with.
        val liveProbe = detail.live.first { it.role == "probe" }
        assertNull("a word this daemon has never seen is not mapped onto busy", liveProbe.status)
        assertEquals("idle", ProjectRules.stateWord(liveProbe))

        // ⚠ A `claude -p` THAT REGISTERED FOR FOUR SECONDS IS NEVER A MEMBER: the
        // ended docs row joins to nothing, so it is neither alive nor marked.
        val liveDocs = detail.live.first { it.role == "docs" }
        assertFalse("entrypoint sdk-cli is never joined", liveDocs.alive)
        assertNotNull(liveDocs.endedAt)
        assertNull("an ended member keeps its row and loses its mark", ProjectRules.stateWord(liveDocs))
        assertEquals("ended", ProjectRules.memberWords(liveDocs))

        // ⚠ NEEDS-YOU FIRST, THEN THE LEAD. That order is the screen's reason to
        // exist; role breaks every tie so the rows hold still between polls.
        assertEquals(
            listOf("web", "lead", "db", "probe", "docs"),
            ProjectRules.ordered(detail.live).map { it.role },
        )

        val liveRows = json.parseToJsonElement(text).jsonObject["live"]!!.jsonArray.map { it.jsonObject }
        listOf("role", "name", "claudeName", "sessionId", "present", "alive", "status", "waitingFor",
            "needsYou", "state", "stateSince", "pendingSends", "headroom", "title", "lead")
            .forEach { key -> liveRows.forEach { assertTrue("every live row carries $key", key in it) } }
    }

    @Test
    fun `a dashboard decodes its totals, its pace and its members`() {
        val d = json.decodeFromString<ProjectDashboard>(fixture("project-dashboard.json"))
        assertEquals("Status page flap", d.project?.name)
        assertEquals("the lead and its four members", 5, d.members.size)
        // ⚠ `generatedAt`, NOT `updatedAt`: when this poll was answered, which is
        // the only honest thing to say about a rollup of five transcripts.
        assertTrue("generatedAt is epoch SECONDS", d.generatedAt in 1_000_000_000..9_999_999_999)

        val db = d.members.first { it.role == "db" }
        assertEquals("statusflap/db", db.claudeName)
        assertEquals("statusflap-db", db.name)
        // The headroom cell is the one number a twelve-session cluster needs.
        assertEquals("fable", db.headroom?.family)
        assertEquals("opus", db.headroom?.ladder)
        assertEquals(14, db.turns)
        assertEquals(41_000L, db.tokens.input)
        assertEquals(2.6, db.estCostUsd!!, 0.001)
        // ⚠ THE AGENT COUNT AND NO IDS. An agent id is scoped to the session that
        // spawned it, so a project-wide id would address nothing from here.
        assertEquals(2, db.agentCount)

        val web = d.members.first { it.role == "web" }
        assertTrue("a stalled member must decode", web.headroom!!.stalled)
        assertFalse("auto-resume off must survive", web.headroom!!.autoResume)
        assertNull("a member the daemon has not walked has no cost", web.estCostUsd)
        assertEquals(2, web.pendingSends)

        // The project-wide sums, which is what makes the shared StatsHeader usable.
        assertEquals(31, d.totals?.turns)
        assertEquals(4.18, d.totals!!.estCost!!.usd, 0.001)
        assertEquals(listOf("claude-fable-5-1", "claude-opus-5"), d.totals!!.models)
        // ⚠ WALL TIME IS A SPAN, NOT A SUM. Five sessions running for two hours
        // each took two hours, not ten.
        assertEquals(7_200_000L, d.totals!!.wallMs)

        // ⚠ TOKENS PER MINUTE, OVER A 10- OR 60-MINUTE WINDOW — the members'
        // per-minute rates added, which is still per minute. The aggregate briefly
        // spelled these `tokensPer10m`, which reads as "tokens per 10 minutes" and
        // is wrong by a factor of ten against the very line that renders it
        // ("N tokens/min over 10m").
        assertEquals(1800L, d.rate!!.tokensPerMin10)
        assertEquals(1400L, d.rate!!.tokensPerMin60)
        assertTrue(d.rate!!.activeRecently)
        val rawRate = json.parseToJsonElement(fixture("project-dashboard.json")).jsonObject["rate"]!!.jsonObject
        assertTrue("the per-minute spelling", "tokensPerMin10" in rawRate)
        assertFalse("never the per-window lie", "tokensPer10m" in rawRate)

        // The rollup on the dashboard is the SAME sentence the list row carries,
        // and it comes off the daemon's own row rather than being recounted here.
        assertEquals(
            "1 of 3 working · 1 needs you · 1 not running",
            ProjectRules.rollupWords(d.project!!),
        )
    }

    @Test
    fun `a dashboard from a daemon before 3_24 still decodes, and one with the cost figures and a budget does too`() {
        // ⚠ AN OLDER DAEMON SENDS NONE OF THE NEW FIELDS. Every one has a default:
        // one field that could not decode would cost the whole dashboard.
        val old = json.decodeFromString<ProjectDashboard>(fixture("project-dashboard.json"))
        assertEquals(5, old.members.size)
        assertNull("no budget from an older daemon", old.budget)
        for (m in old.members) {
            assertEquals(m.role, listOf(0L, 0L, 0L, 0L, 0L),
                listOf(m.requests.toLong(), m.avgContext, m.messagesIn.toLong(), m.messagesOut.toLong(), m.reportsFiled.toLong()))
            assertNull(m.role, m.spendShare)
        }

        // appd 3.24: the member's figures, a member not read yet (spendShare null),
        // and a budget whose percent is past Int (a one-cent budget overspent).
        val fresh = json.decodeFromString<ProjectDashboard>(
            """
            {"project": {"id": "p1", "name": "Costed", "slug": "costed", "status": "active", "budget": {"weeklyUsd": 0.01}},
             "generatedAt": 1764460800,
             "totals": {"turns": 3, "requests": 120, "avgContext": 250000, "messagesIn": 14, "messagesOut": 9, "reports": 3},
             "members": [
               {"role": "api", "name": "costed-api", "requests": 120, "avgContext": 412300, "messagesIn": 14,
                "messagesOut": 9, "reportsFiled": 3, "compactions": 2, "spendShare": 0.31},
               {"role": "web", "name": "costed-web", "requests": 0, "avgContext": 0, "spendShare": null}
             ],
             "budget": {"weeklyUsd": 0.01, "weekStart": 1764460800000, "spentUsd": 30000000.0, "percent": 300000000000}}
            """.trimIndent(),
        )
        val api = fresh.members.first { it.role == "api" }
        assertEquals(120, api.requests)
        assertEquals(412_300L, api.avgContext)
        assertEquals(listOf(14, 9, 3, 2), listOf(api.messagesIn, api.messagesOut, api.reportsFiled, api.compactions))
        assertEquals(0.31, api.spendShare!!, 1e-9)
        assertNull(fresh.members.first { it.role == "web" }.spendShare)
        val b = fresh.budget!!
        assertEquals(0.01, b.weeklyUsd, 1e-9)
        assertEquals(1_764_460_800_000L, b.weekStart)
        assertEquals(300_000_000_000L, b.percent)
        // Before the week's first look: the figure, and nothing measured.
        val unmeasured = json.decodeFromString<ProjectDashboard>(
            """{"budget": {"weeklyUsd": 50.0, "weekStart": null, "spentUsd": null, "percent": null}}""",
        )
        assertNull(unmeasured.budget!!.spentUsd)
        assertNull(unmeasured.budget!!.percent)
        // Fix round 2: `unpriced` and `stale` are sent only when true; absent is false.
        assertFalse(b.unpriced)
        assertFalse(b.stale)
        val flagged = json.decodeFromString<ProjectDashboard>(
            """{"budget": {"weeklyUsd": 50.0, "weekStart": 1764460800000, "spentUsd": 12.4, "percent": 24, "unpriced": true, "stale": true}}""",
        ).budget!!
        assertTrue(flagged.unpriced)
        assertTrue(flagged.stale)
        assertEquals(12.4, flagged.spentUsd!!, 1e-9)
        // Fix round 3: `incomplete` likewise, and `stale` with no figure (a ledger the daemon cannot read).
        assertFalse(b.incomplete)
        val partial = json.decodeFromString<ProjectDashboard>(
            """{"budget": {"weeklyUsd": 50.0, "weekStart": 1764460800000, "spentUsd": 12.4, "percent": 24, "incomplete": true}}""",
        ).budget!!
        assertTrue(partial.incomplete)
        assertFalse(partial.stale)
        val unreadable = json.decodeFromString<ProjectDashboard>(
            """{"budget": {"weeklyUsd": 50.0, "weekStart": null, "spentUsd": null, "percent": null, "stale": true}}""",
        ).budget!!
        assertTrue(unreadable.stale)
        assertNull(unreadable.spentUsd)
    }

    @Test
    fun `a spawn that partly failed is a 200 with ok false, and says which role`() {
        // ⚠⚠ THE FAIL-FIRST CASE. Spawning is a loop over tmux: the third role
        // failing does not un-spawn the first two, so the daemon carries on and
        // answers HTTP 200 with `ok:false`. A client that read the status code as
        // the verdict would report a working cluster as a failure.
        val r = json.decodeFromString<SpawnResult>(fixture("spawn-result.json"))
        assertFalse("not ok — one of them did not happen", r.ok)
        assertEquals(listOf("db", "web"), r.spawned.map { it.role })
        assertEquals(1, r.failed.size)
        assertEquals("probe", r.failed.first().role)
        // ⚠ THE DAEMON'S OWN SENTENCE. "duplicate session: statusflap-probe"
        // tells somebody what to do; a client's summary of it does not.
        assertEquals("duplicate session: statusflap-probe", r.failed.first().reason)
        assertEquals("2 of 3 started · 1 failed", ProjectRules.spawnWords(r))
        assertEquals(
            listOf("probe — duplicate session: statusflap-probe"),
            ProjectRules.spawnFailures(r),
        )
        // The peer names, which is what the lead is told to address them by.
        assertEquals(listOf("statusflap/db", "statusflap/web"), ProjectRules.spawnedNames(r))
        // The project rides along, so the card can redraw without a second call.
        assertEquals("active", r.project?.status)

        val raw = json.parseToJsonElement(fixture("spawn-result.json")).jsonObject
        listOf("ok", "spawned", "failed", "project").forEach {
            assertTrue("a spawn answer carries $it", it in raw)
        }
        // ⚠ THE FAILURE IS KEYED BY ROLE, NOT BY NAME. A role that failed has no
        // tmux session to name, which is exactly why it failed.
        val failed = raw["failed"]!!.jsonArray.single().jsonObject
        assertTrue("role" in failed && "reason" in failed)
    }

    /**
     * ⚠ THREE REFUSALS SHARE ONE STATUS AND THEY HAVE THREE DIFFERENT FIXES.
     *
     * `POST /v1/projects` answers 409 for a working directory Claude Code has not
     * been trusted in, for a slug another project already holds, and for a tmux
     * session already wearing the lead's name — trust the directory, pick another
     * name, or go and end that session. A client cannot tell them apart from a
     * sentence, so the daemon sends `reason` as the discriminator beside the
     * sentence a person reads, and a sheet marks the field the fix belongs under.
     *
     * ⚠ NULLABLE, BECAUSE AN OLDER DAEMON SENDS NO REASON AT ALL. The sentence is
     * still the whole fix, so an unknown refusal must stay showable rather than
     * decode into a guess.
     */
    @Test
    fun `a create refusal carries the reason beside the sentence`() {
        val untrusted = json.decodeFromString<ProjectRefusal>(
            """{"error":"/srv/x has not been trusted in Claude Code yet - open it once with """ +
                """`claude` there and accept the folder-trust question, then create the project",""" +
                """"reason":"untrusted-cwd"}""",
        )
        assertEquals("untrusted-cwd", untrusted.reason)
        assertTrue("the sentence is the fix and must survive", untrusted.error!!.contains("folder-trust"))

        val slugTaken = json.decodeFromString<ProjectRefusal>(
            """{"error":"there is already a project with that slug","reason":"slug-taken"}""",
        )
        assertEquals("slug-taken", slugTaken.reason)

        val nameTaken = json.decodeFromString<ProjectRefusal>(
            """{"error":"a tmux session called 'stick-lead' already exists","reason":"name-taken"}""",
        )
        assertEquals("name-taken", nameTaken.reason)

        // A daemon older than the discriminator: the sentence, and no branch.
        val older = json.decodeFromString<ProjectRefusal>("""{"error":"that slug is taken"}""")
        assertNull("an unknown refusal is not guessed at", older.reason)
    }

    /**
     * ⚠⚠ THE MANIFEST TAG IS NOT ON THIS PORT, ON ANY ROUTE.
     *
     * It is minted per project, lives in exactly two places — the lead's system
     * prompt and the daemon's store — and is the ENTIRE control that keeps a
     * `huginn-project` block found in a log, a page or a file the lead happened to
     * READ from being acted on as the lead's own proposal. Seven send sites hand
     * back a project record, and the daemon strips it at every one of them
     * ([publicProject]); a body that carried it would publish it to every client
     * on this port and, through them, to anything that can read one, after which a
     * planted block spawns twelve sessions with attacker-written first prompts.
     *
     * Swept over EVERY fixture rather than the ones that obviously carry a
     * project, because the leak this guards against is a route nobody thought of
     * as a project route. And asserted on the MODEL too: a field for it is a field
     * something eventually renders.
     */
    @Test
    fun `no fixture body carries the manifest tag, and no model has a field for it`() {
        val dir = File(javaClass.classLoader!!.getResource("projects.json")!!.toURI()).parentFile!!
        val fixtures = dir.listFiles()!!.filter { it.name.endsWith(".json") }.sortedBy { it.name }
        assertTrue("the fixtures must be enumerable, or this sweeps nothing", fixtures.size >= 20)
        fixtures.forEach { f ->
            val found = mutableListOf<String>()
            fun walk(el: JsonElement, path: String) {
                when (el) {
                    is JsonObject -> el.forEach { (k, v) ->
                        if (k == "tag") found += "$path.$k"
                        walk(v, "$path.$k")
                    }
                    is JsonArray -> el.forEachIndexed { i, v -> walk(v, "$path[$i]") }
                    else -> Unit
                }
            }
            walk(json.parseToJsonElement(f.readText()), f.name)
            assertEquals("a body publishes the lead's anti-injection secret", emptyList<String>(), found)
        }
        val fields = ProjectManifest.serializer().descriptor.let { d ->
            (0 until d.elementsCount).map { d.getElementName(it) }
        }
        assertFalse("nowhere to put it if one ever arrived", "tag" in fields)
    }

    /**
     * ⚠⚠ THE FIXTURE IS THE CONTRACT, WRITTEN OUT BY HAND. The daemon half of
     * `/v1/apps` is being built alongside this one, so there is no shared file to
     * generate from and no round trip that would catch a disagreement — every
     * field name here is a LITERAL taken from the agreed contract, and a drift on
     * either side shows up as a failure at merge rather than as an empty row on a
     * phone.
     */
    @Test
    fun `apps decode with the registry, the icon claim and the row with no verdict`() {
        val list = json.decodeFromString<AppList>(fixture("apps.json"))
        assertEquals(4, list.apps.size)
        val nowMs = 1_789_460_000_000L

        // The registry's own facts, which an editor needs and a row does not.
        assertEquals(32, list.max)
        assertFalse("the retrofit is still outstanding on this host", list.retrofitApplied)
        assertEquals(
            "the addresses the rows were measured against",
            listOf("192.168.10.31", "100.101.102.103"),
            list.clientAddresses,
        )
        // ⚠ THE CLIENT'S COPY OF THE VOCABULARY IS THE ONE THAT DECIDES what a
        // chip says, so it must BE the daemon's list rather than resemble it.
        assertEquals(listOf("dashboard", "tool", "docs", "lab", "other"), list.kinds)
        assertEquals("the client mirrors the daemon's kinds", AppRules.KINDS, list.kinds)
        assertEquals("and the picker offers the daemon's, not the mirror", list.kinds, AppRules.kindChoices(list))
        list.apps.forEach {
            val k = it.kind
            assertTrue("${it.id}'s kind is one the daemon can store", k != null && k in list.kinds)
        }

        val atlas = list.apps.first { it.id == "atlas" }
        assertEquals("http://huginn:8088/", atlas.url)
        assertEquals("atlas.service", atlas.unit)
        assertEquals(3, atlas.version)
        assertTrue("this row has a favicon, so the row will ask for it", atlas.icon)
        assertEquals(
            "up from the host · checked 1m ago",
            AppRules.reachabilityWords(atlas.up, atlas.lastProbeAt, nowMs),
        )
        assertEquals("12 ms · HTTP 200", AppRules.probeDetail(atlas))
        assertNull("the seeded rows are legal addresses", AppRules.urlProblem(atlas.url))
        assertEquals(AppRules.DeviceReach.REACHABLE, AppRules.deviceReach(atlas))
        assertFalse("nothing wrong, nothing to disclose", AppRules.failing(atlas))

        // ⚠⚠ UP, AND STILL UNREACHABLE FROM HERE — the whole reason the second
        // axis exists (decision 54). A 403 page is UP: something answered. It
        // answered on the tailnet address and refused the connection on the LAN
        // one, so the row is up AND needs retrofit, and both have to survive.
        val jotter = list.apps.first { it.id == "jotter" }
        assertEquals(java.lang.Integer.valueOf(403), jotter.httpStatus)
        assertEquals(AppRules.Reach.UP, AppRules.reach(jotter))
        assertEquals(AppRules.DeviceReach.RETROFIT, AppRules.deviceReach(jotter))
        assertTrue("a failing row has something to open", AppRules.failing(jotter))
        assertFalse("no favicon cached, so the tile is drawn", jotter.icon)
        assertEquals("J", AppRules.iconInitial(jotter))
        // ⚠ LITERALS, not a count. These are lines somebody pastes into a root
        // shell to rebind a unit, and a drifted port or a reordered pair would
        // sail through an assertion about length.
        // ⚠ THE `#` LINES ARE PART OF THE FIX, not decoration this side may
        // strip: they are what says which MACHINE the next three run on, and the
        // firewall half runs on a different one.
        assertEquals(
            listOf(
                "# on huginn — bind the unit to 0.0.0.0",
                "systemctl edit jotter.service   # ExecStart: bind 0.0.0.0 instead of the tailnet address",
                "systemctl restart jotter-trainer",
                "ss -ltnp | grep 8091",
                "# on pve1 — allow the port in /etc/pve/firewall/100.fw",
                "IN ACCEPT -source 192.168.1.131 -p tcp -dport 8091 -log nolog",
            ),
            AppRules.fixLines(jotter),
        )
        assertEquals(
            "192.168.10.31:8091 — connection refused",
            AppRules.addressWords(jotter.reachable.addresses.first { !it.ok }),
        )

        // Accepted the connection and never answered: down, with the elapsed time
        // still reported, because "failed in 2000 ms" is a different story from
        // "failed in 1 ms".
        val board = list.apps.first { it.id == "board" }
        assertEquals(AppRules.Reach.DOWN, AppRules.reach(board))
        assertEquals(java.lang.Integer.valueOf(2000), board.latencyMs)
        assertNull("nothing answered, so there is no status to report", board.httpStatus)
        // ⚠⚠ A NULL DEVICE VERDICT WITH A REASON. On this daemon `ok = null`
        // means the PROBE SET WAS EMPTY — no usable bind address and no tailnet
        // address to try — so "not checked yet" on its own would leave the reader
        // waiting for a check that is never going to run. The row is not failing,
        // and it still has something to open.
        assertNull(board.reachable.ok)
        assertEquals("no address to probe yet", AppRules.reachNote(board))
        assertFalse("nothing is accused", AppRules.failing(board))
        assertTrue("but there is an answer to read", AppRules.expandable(board))
        assertEquals("not \"Why\" — nothing did anything wrong", "Details", AppRules.expandVerb(board))

        // ⚠⚠ THE THIRD STATE, AND THE WHOLE POINT OF THE FIXTURE CARRYING IT. The
        // daemon keeps probe state in memory, so after every restart EVERY row
        // looks like this. It is not a row that is down.
        val btc = list.apps.first { it.id == "bursar" }
        assertNull("no verdict yet", btc.up)
        assertEquals("never probed is 0, not null and never 1970", 0L, btc.lastProbeAt)
        assertEquals("not checked yet", AppRules.reachabilityWords(btc.up, btc.lastProbeAt, nowMs))
        assertFalse(
            "an unchecked app must never be accused",
            AppRules.reachabilityWords(btc.up, btc.lastProbeAt, nowMs).contains("not answering"),
        )
        assertNull("and the device verdict is unchecked too, not failing", btc.reachable.ok)
        assertFalse(AppRules.failing(btc))
        assertFalse("no note either, so nothing to open", AppRules.expandable(btc))
        assertEquals("the daemon sends \"\" for none, never null", "", btc.unit)
        assertNull("which the row reads as absent", AppRules.subtitle(btc).takeIf { it.contains("service") })
        // Said ONCE, not twice, on a row where neither question has an answer.
        assertEquals("not checked yet", AppRules.rowWords(btc, nowMs))

        // The page's one transition line.
        assertEquals(
            "Retrofit not applied · 1 of 4 needs it · your devices arrive on 192.168.10.31, 100.101.102.103",
            AppRules.retrofitNote(list),
        )

        // ⚠ RAW-JSON PRESENCE, for the reason the project rows have it: a model
        // default cannot tell an absent key from a null one, and `up` is always a
        // key — a renamed one would read as an unchecked app forever. `icon` and
        // `reachable` are the two new ones, and both default to the quiet answer,
        // which is exactly the failure a default hides.
        val rows = json.parseToJsonElement(fixture("apps.json"))
            .jsonObject["apps"]!!.jsonArray.map { it.jsonObject }
        listOf("id", "name", "url", "kind", "notes", "unit", "addedAt", "version", "up", "lastProbeAt",
            "latencyMs", "httpStatus", "icon", "reachable")
            .forEach { key -> rows.forEach { assertTrue("every app carries $key", key in it) } }
        rows.forEach {
            val r = it["reachable"]!!.jsonObject
            listOf("ok", "checkedAt", "addresses", "fix", "note")
                .forEach { key -> assertTrue("every reachability carries $key", key in r) }
        }
        // ⚠ EVERY STAMP ON THIS ROUTE IS EPOCH SECONDS — `addedAt`, `lastProbeAt`
        // and `reachable.checkedAt` alike. The time words take seconds already;
        // one of these multiplied by 1000 renders as a date in the year 58000 and
        // one divided renders as 1970, and neither throws.
        list.apps.forEach {
            assertTrue("addedAt is epoch SECONDS", it.addedAt in 1_000_000_000..9_999_999_999)
            assertTrue(
                "lastProbeAt is epoch SECONDS or 0",
                it.lastProbeAt == 0L || it.lastProbeAt in 1_000_000_000..9_999_999_999,
            )
            assertTrue(
                "checkedAt is epoch SECONDS or 0",
                it.reachable.checkedAt == 0L || it.reachable.checkedAt in 1_000_000_000..9_999_999_999,
            )
        }
        // And there is no `reachableFrom` or `probeIntervalMs` on this body any
        // more: the first is answered per row by `reachable`, the second was
        // never read by a client.
        val body = json.parseToJsonElement(fixture("apps.json")).jsonObject
        assertFalse("reachableFrom" in body)
        assertFalse("probeIntervalMs" in body)
    }

    /**
     * ⚠⚠ THE 422 BODY, WHICH IS AN ANSWER AND NOT AN ERROR (decision 54).
     *
     * The daemon refuses an add until the app answers on every address clients
     * arrive on, and the refusal carries the evidence and the fix. Decoded wrong
     * this becomes one flattened exception message, the form empties, and the
     * person is told "422" about an address they typed correctly.
     */
    @Test
    fun `a refused add decodes as a refusal carrying its addresses and its fix`() {
        val refusal = json.decodeFromString<AppRefusal>(fixture("app-422.json"))
        assertEquals(
            "boardserver answers here but not on the addresses your devices arrive from",
            refusal.error,
        )
        val r = refusal.reachable
        assertNotNull("the prerequisite that failed comes with it", r)
        assertEquals(java.lang.Boolean.FALSE, r!!.ok)
        assertEquals(3, r.addresses.size)
        assertEquals(
            "it answered on the loopback and nowhere a device is",
            listOf(true, false, false),
            r.addresses.map { it.ok },
        )
        assertEquals("connection refused", r.addresses[1].error)
        assertEquals(
            listOf(
                "# on huginn — bind the unit to 0.0.0.0",
                "systemctl edit boardserver.service   # ExecStart: bind 0.0.0.0 instead of 127.0.0.1",
                "systemctl restart boardserver",
                "ss -ltnp | grep 8092",
            ),
            r.fix,
        )
        // And the form keeps every character while it shows them.
        val typed = com.silencelen.huginn.data.AppForm(
            name = "Board view",
            url = "http://huginn:8092/",
            kind = "tool",
            unit = "boardserver.service",
        )
        val kept = typed.refused(
            com.silencelen.huginn.data.AppCreate(app = null, refusal = refusal.error, reachable = r),
        )
        assertEquals("http://huginn:8092/", kept.url)
        assertEquals(r.fix, kept.fix)
        assertTrue("and it is still sendable once the lines have been run", kept.sendable)
    }

    /**
     * ⚠ THE ONE-RELEASE FALLBACK, against the body the LIVE daemon still serves
     * (decision 56). `consoles.json` is appd 3.5's `/v1/consoles` verbatim; the
     * rows land as apps with no icon and no device verdict, which is exactly what
     * is true of a daemon that cannot answer either question.
     */
    @Test
    fun `the pre-rename body still fills the Apps page`() {
        val legacy = json.parseToJsonElement(fixture("consoles.json")).jsonObject
        assertTrue("the old body is keyed `consoles`", "consoles" in legacy)
        assertFalse("and carries none of the new list fields", "retrofitApplied" in legacy)
        val rows = legacy["consoles"]!!.jsonArray.map { it.jsonObject }
        rows.forEach {
            assertFalse("no row claims an icon", "icon" in it)
            assertFalse("and none carries a reachability verdict", "reachable" in it)
        }
        // The translation itself is asserted on the wire in AppClientTest; this
        // pins the SHAPE it has to translate, so a daemon that quietly reshaped
        // the alias is caught here rather than by an empty page.
        assertTrue("the marker fact the fallback reads retrofitApplied from", "approval" in legacy)
        assertTrue("applied" in legacy["approval"]!!.jsonObject)
    }

    /**
     * ⚠ A PEER MESSAGE IS A SYSTEM NOTE, NOT A USER BUBBLE (decision 50).
     *
     * Today's transcript reader knows nothing about `<cross-session-message`, so a
     * teammate session's message renders as though the OWNER had typed it — the
     * D-G failure, on a surface where the sessions talk constantly. The chosen
     * shape degrades safely: an older client that has never heard of `peer` still
     * draws a system note, because the `kind` alone already says what it is.
     */
    @Test
    fun `a peer message decodes as a system note that knows who sent it`() {
        val p = json.decodeFromString<TranscriptPage>(
            """{"events":[{"seq":7,"kind":"system","ts":1789459400,
               "text":"sensor-board/docs: README.md is written.",
               "peer":{"name":"sensor-board/docs","sessionId":"0123abcd-0000-4000-8000-00000000d004",
                       "pid":41207}}],
               "nextOffset":812}""",
        )
        val e = p.events.single()
        assertEquals("system", e.kind)
        // ⚠ LABEL FROM origin.name, NOT FROM THE RENDERED PREVIEW: the @handle
        // form slugifies the slash (`sensor-board/docs` → `@sensor-board-docs`), so
        // the text cannot be trusted to carry the addressable name.
        assertEquals("sensor-board/docs", e.peer?.name)
        assertNotNull("the sessionId is what a tap would open", e.peer?.sessionId)
        // ⚠ THE PID IS THE KERNEL-VERIFIED ONE, and the daemon sends it because it
        // is all a native peer record actually proves — the address of record is a
        // unix socket path, and the sessionId beside it is the daemon's own lookup
        // of that pid, which can come back null.
        assertEquals(java.lang.Integer.valueOf(41_207), e.peer?.pid)

        // And an ordinary system event still has none, rather than an empty one.
        val plain = json.decodeFromString<TranscriptPage>(
            """{"events":[{"seq":8,"kind":"system","text":"Compacted."}],"nextOffset":900}""",
        )
        assertNull("no peer block means no peer", plain.events.single().peer)
    }

    // ================================================== the 2026-09-19 refresh
    //
    // ⚠ CAPTURED FROM THE LIVE DAEMON AT 3.5.1 on 2026-09-19 and scrubbed, for
    // every fixture above that predated Wave 1–3. The projects/consoles/apps/
    // spawn fixtures are the daemon modules' own output and were already
    // current; these are the ones that had been drifting since July, and every
    // assertion below is a field the daemon sends that the fixture did not
    // carry. See `src/test/resources/README.md` for the per-route capture log.
    //
    // The point of each is `ignoreUnknownKeys`: a field the client never reads
    // is invisible to a decode, so only an assertion on the NAME turns a
    // daemon-side rename into a red test instead of a blank screen on a phone.

    @Test
    fun `session rows carry the addressability, geometry and background work of 3_5`() {
        val list = json.decodeFromString<SessionList>(fixture("sessions.json"))
        val rows = json.parseToJsonElement(fixture("sessions.json"))
            .jsonObject["sessions"]!!.jsonArray.map { it.jsonObject }

        // ⚠ LISTED BUT NOT OPENABLE is a row state, not a reason to hide a row.
        // Asserted on the RAW JSON because the model defaults it to `true`: a
        // rename would leave every row reading "addressable" with nothing to see.
        rows.forEach { assertTrue("every row carries addressable", "addressable" in it) }
        assertTrue("the capture host's rows are all openable", list.sessions.all { it.addressable })

        // ⚠ TWO ACTIVITY CLOCKS, AND THEY ARE NOT THE SAME NUMBER. `activityAt`
        // is output; `sessionActivityAt` is tmux's own client-interaction stamp,
        // which never moves for an unattached session that is working hard. A
        // list that sorted on the second would bury the busiest session.
        list.sessions.forEach {
            assertTrue("sessionActivityAt must decode", it.sessionActivityAt > 0)
            assertTrue("and it is epoch SECONDS", it.sessionActivityAt in 1_000_000_000..9_999_999_999)
        }
        val andrev = list.sessions.first { it.name == "andrev" }
        assertTrue(
            "the two clocks are distinct fields, not one field twice",
            list.sessions.any { it.sessionActivityAt != it.activityAt },
        )
        assertNotNull("panePid is what background work is scanned under", andrev.panePid)

        // The preview pass's own fields. Everything here is null or zero on a
        // list fetched WITHOUT ?preview=1, which is why the fixture is the
        // preview answer: the cheap list is a strict subset of it.
        val busy = list.sessions.first { it.name == "huginnapp" }
        assertTrue("a winding-down session must decode", busy.softEnding)
        assertTrue("compaction is a row state", busy.compacting)
        assertEquals(java.lang.Integer.valueOf(71), busy.contextPercent)
        assertEquals(2, busy.bgShells)
        assertEquals(1, busy.bgAgents)
        assertTrue("the longest background command rides the row", !busy.bgTask.isNullOrBlank())
        assertEquals("Fable 5.1", busy.liveModel)
        assertEquals("accept edits", busy.liveMode)

        // ⚠ NULL, NOT ZERO. A pane with no statusline has no context reading, and
        // 0 % would read as "plenty of room" on the one row that cannot say.
        val noClaude = list.sessions.first { it.claudeSessionId == null }
        assertNull("a pane with no statusline reports no context", noClaude.contextPercent)
        rows.forEach { assertTrue("every row carries contextPercent", "contextPercent" in it) }
    }

    @Test
    fun `status carries the quick-action templates and the window half of the pill`() {
        val s = json.decodeFromString<Status>(fixture("status.json"))
        val qa = s.quickActions
        assertNotNull("null here hides the selection menu; absent is not four blanks", qa)
        assertTrue("{selection} is what the daemon validates on", "{selection}" in qa!!.explain)
        assertTrue("{selection}" in qa.execute)
        assertTrue("{selection}" in qa.askInNewChat)
        assertEquals("quote is a LEAD-IN, empty by default", "", qa.quote)

        // ⚠ THE THREE-VALUED WINDOW. `true` and `false` are both answers; a
        // daemon too old to have been asked sends neither, and reading absence
        // as false would report "no window running" forever.
        val hr = s.headroom!!
        assertEquals(java.lang.Boolean.TRUE, hr.windowRunning)
        assertTrue("the window's end stays ISO", hr.windowResetsAt!!.startsWith("2026-"))
        assertNull(
            "a pre-window daemon says nothing rather than false",
            json.decodeFromString<Status>(fixture("status-legacy.json")).headroom?.windowRunning,
        )
    }

    @Test
    fun `keep-awake rides both routes, and only one of them derives nextEligibleAt`() {
        val onStatus = json.decodeFromString<Status>(fixture("status.json")).headroom!!.keepAwake
        assertNotNull("the Status line's spend half comes from this alone", onStatus)
        assertTrue(onStatus!!.enabled)
        assertEquals("claude-haiku-4-5-20251001", onStatus.model)
        assertEquals("quiet hours are the HOST's local clock, verbatim", "23:00-07:00", onStatus.quietHours)
        // ⚠ FORMATTED BY THE DAEMON. `:core` is commonMain and has no timezone
        // database; the one time a client turned an instant into a wall clock by
        // hand it printed UTC as if it were local.
        assertEquals("09:16pm", onStatus.lastAtClock)
        assertTrue("lastAt is millis", onStatus.lastAt > 1_000_000_000_000L)
        assertEquals(2, onStatus.keptAwakeToday)
        assertEquals(41, onStatus.keptAwakeTotal)
        assertEquals("ok", onStatus.lastOutcome)
        assertTrue("why is the answer to 'it is on and nothing happens'", !onStatus.why.isNullOrBlank())
        // ⚠ evaluatedAt IS NOT lastAt. Weighed-on-this-pass versus last-pinged:
        // without the pair, a stale `why` is indistinguishable from a fresh one.
        assertTrue("evaluatedAt is millis", onStatus.evaluatedAt > 1_000_000_000_000L)
        assertTrue("and it is not the ping clock", onStatus.evaluatedAt != onStatus.lastAt)

        // ⚠ THE ROUTES DIFFER BY EXACTLY ONE FIELD, and it is the derived one.
        // `/v1/headroom` computes nextEligibleAt (lastAt + five hours); the
        // status summary does not, and it reads 0 there rather than being wrong.
        val statusRaw = json.parseToJsonElement(fixture("status.json"))
            .jsonObject["headroom"]!!.jsonObject["keepAwake"]!!.jsonObject
        assertFalse("the status copy derives nothing", "nextEligibleAt" in statusRaw)
        assertEquals(0L, onStatus.nextEligibleAt)

        val onHeadroom = json.decodeFromString<Headroom>(fixture("headroom.json")).keepAwake
        assertNotNull("beside the arbiter, because it is the same kind of fact", onHeadroom)
        assertTrue("the full route derives it", onHeadroom!!.nextEligibleAt > 1_000_000_000_000L)

        // ⚠ THE DEFAULT IS LOAD-BEARING. This is the only setting that spends the
        // owner's quota with nobody asking; a client defaulting it to `true`
        // would draw the toggle ON against a daemon that has it off, then save
        // that reading back. The idle fixture proves the daemon's own `false`.
        val idle = json.decodeFromString<Headroom>(fixture("headroom-idle.json"))
        assertNotNull("keep-awake rides every answer, idle or not", idle.keepAwake)
        assertFalse(idle.keepAwake!!.enabled)
        assertEquals(0L, idle.keepAwake!!.lastAt)
        assertFalse("and the settings half agrees", idle.settings!!.keepAwake)
        assertTrue("an off feature still says why", !idle.keepAwake!!.why.isNullOrBlank())
        assertTrue("the settings form needs the model name before it opens",
            idle.settings!!.keepAwakeModel.isNotBlank())

        // Settings carry it too, and the two halves are separate fields: one is
        // what the owner asked for, the other what the daemon last did about it.
        val live = json.decodeFromString<Headroom>(fixture("headroom.json"))
        assertTrue(live.settings!!.keepAwake)
        assertEquals("23:00-07:00", live.settings!!.keepAwakeQuietHours)
    }

    @Test
    fun `headroom carries the hands-off mark and the arbiter's account halves`() {
        val text = fixture("headroom.json")
        val h = json.decodeFromString<Headroom>(text)

        // ⚠ THE ARBITER'S HANDS-OFF MARK. A session a PERSON has steered is not
        // one the ladder may quietly move, and a client that drew a laddered mark
        // on it would be captioning the owner's own choice as the daemon's.
        val steered = h.sessions.first { it.humanSetModelAt != null }
        assertTrue("humanSetModelAt is millis", steered.humanSetModelAt!! > 1_000_000_000_000L)
        val sessionRows = json.parseToJsonElement(text).jsonObject["sessions"]!!
            .jsonArray.map { it.jsonObject }
        sessionRows.forEach {
            assertTrue("every session row carries humanSetModelAt", "humanSetModelAt" in it)
        }
        assertTrue(
            "and a session nobody has steered says so with null, not with absence",
            h.sessions.any { it.humanSetModelAt == null },
        )

        // ⚠ `red` IS ON THE WIRE AND DELIBERATELY NOT DECODED — see
        // HeadroomAccount's kdoc. Asserted on the raw JSON so the fixture stays
        // the daemon's WHOLE answer: if the day comes that a client wants the
        // red clocks, they are already here rather than a re-capture away.
        val accounts = json.parseToJsonElement(text).jsonObject["accounts"]!!.jsonObject
        accounts.forEach { (slug, row) ->
            assertTrue("account $slug carries its red bookkeeping", "red" in row.jsonObject)
        }
        assertEquals("but the client reads only the windows", 2, h.accounts.size)
        assertNotNull(h.accounts.values.first { it.live }.windows.weeklyFable)

        // ⚠ THE ARBITER NAMES BOTH ACCOUNTS NOW, by email and by figure. A switch
        // record that said only "to" left the notification unable to say what was
        // wrong with the account it came off.
        val last = h.arbiter!!["lastAction"]!!.jsonObject
        listOf("toEmail", "toPercent", "fromEmail", "fromPercent", "fromLabel", "preferredFable")
            .forEach { assertTrue("the arbiter's lastAction carries $it", it in last) }
        assertEquals("Current week (Fable)", last["fromLabel"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a transcript page carries its effort, model display and background work`() {
        val p = json.decodeFromString<TranscriptPage>(fixture("transcript.json"))
        // ⚠ THE PAGE BEFORE THIS ONE. Without windowStart a long session shows
        // only its tail and there is no way to ask for the rest.
        assertTrue("windowStart drives history paging", p.windowStart > 0)
        assertTrue("and it precedes the live end", p.windowStart < p.nextOffset)
        assertEquals("Opus 5", p.modelDisplay)
        assertEquals("high", p.effort)
        assertTrue("deliveredQueued is always a list, empty on a cold open", p.deliveredQueued.isEmpty())

        // Background work rides the page so a session blocked on a long build
        // does not read as stalled from the conversation.
        val t = p.tasks.single()
        assertTrue("a background shell must name itself", t.command.isNotBlank())
        assertTrue("and say how long it has been going", t.forSeconds > 0)
        assertEquals(2, p.bgAgents)

        // In-flight work on the agent page, by liveActivity's OWN field names:
        // `tool`/`detail`/`sinceTs`, never `kind`/`name`/`text`.
        val a = json.decodeFromString<TranscriptPage>(fixture("agent-transcript.json"))
        assertEquals("Bash", a.activity!!.tool)
        assertNotNull(a.activity!!.sinceTs)
        assertEquals(0, a.activity!!.subagents)
        assertEquals("running", a.state)
        assertEquals("main", a.gitBranch)
        assertTrue("the cwd is what a file link is resolved against", !a.cwd.isNullOrBlank())

        // ⚠⚠ `running` IS A CHAT FIELD AND WAS NEVER A SESSION ONE. Neither
        // `/v1/sessions/:n/transcript` nor the agent route emits it — only the
        // remote-chat transcript branch does — and two of these fixtures used to
        // carry it, which made a chat-only field look like a page-wide one.
        listOf("transcript.json", "transcript-limit.json", "agent-transcript.json").forEach { f ->
            assertFalse(
                "$f must not claim a field the session transcript route never sends",
                "running" in json.parseToJsonElement(fixture(f)).jsonObject,
            )
        }
    }

    @Test
    fun `chats name the machine they ran on and count their finished runs`() {
        val c = json.decodeFromString<ChatList>(fixture("chats.json"))
        assertEquals(2, c.chats.size)

        // ⚠ THE NAME IS RESOLVED BY THE DAEMON. `host` is a device id; a client
        // that looked the name up itself would print a bare uuid for a device
        // since unenrolled, which is exactly when a reader needs the name most.
        val remote = c.chats.first { it.hostName != null }
        assertEquals("A-SERVING-BOX", remote.hostName)
        assertTrue("host is the device id, not the name", remote.host!!.length >= 8)
        assertTrue("a local-model chat names its composite model id",
            remote.model!!.startsWith("local-"))

        val local = c.chats.first { it.host == "local" }
        assertNull("a local chat has no machine to name", local.hostName)

        // ⚠ A COUNTER, NOT AN EDGE. `running` going false can be missed by
        // anything looking on a schedule; a tally that is higher than last time
        // cannot be. Same field, same reason, as WatchChat.finishedRuns.
        c.chats.forEach {
            assertEquals("a chat that has run once has run once", 1L, it.finishedRuns)
            assertNotNull("and says when it stopped", it.finishedAt)
            assertTrue("finishedAt is epoch SECONDS", it.finishedAt!! in 1_000_000_000..9_999_999_999)
        }
        val rows = json.parseToJsonElement(fixture("chats.json"))
            .jsonObject["chats"]!!.jsonArray.map { it.jsonObject }
        listOf("host", "hostName", "model", "effort", "pending", "finishedRuns")
            .forEach { k -> rows.forEach { assertTrue("every chat row carries $k", k in it) } }
    }

    @Test
    fun `the watch digest's chats carry the clock that says which ones are new`() {
        val live = json.decodeFromString<Watch>(fixture("watch.json"))
        val ch = live.chats.values.first()
        assertTrue("createdAt is epoch SECONDS", ch.createdAt in 1_000_000_000..9_999_999_999)
        // ⚠ ON THE RAW JSON: a client that inferred "new" from the key first
        // appearing would announce every chat on a cold start as just-made.
        val raw = json.parseToJsonElement(fixture("watch.json")).jsonObject["chats"]!!.jsonObject
        raw.forEach { (id, row) ->
            assertTrue("digest chat $id carries createdAt", "createdAt" in row.jsonObject)
        }
    }

    @Test
    fun `devices group by machine, and a serving row is a scope of its own`() {
        val list = json.decodeFromString<DeviceList>(fixture("devices.json"))
        assertEquals(5, list.devices.size)

        // ⚠ GROUPING AND DISPLAY ONLY — authority stays per-row. Two rows sharing
        // `machine` are one physical box wearing two credentials, and a fleet
        // list that drew them as two machines would double the owner's hardware.
        list.devices.forEach { assertTrue("every row carries a machine key", !it.machine.isNullOrBlank()) }
        val desktop = list.devices.first { it.name == "A-DESKTOP" }
        val serving = list.devices.first { it.scope == "generate" }
        assertEquals("one box, two credentials", desktop.machine, serving.machine)
        assertTrue("their authority is still separate", desktop.scope != serving.scope)

        // ⚠ `generate` IS A FOURTH SCOPE. The daemon mints `llmSlug` at first
        // generate-scope registration and routes on it; `models` is DISPLAY ONLY,
        // and nothing may branch on that list — GET /v1/models is the authority.
        assertEquals("a-desktop-llm", serving.llmSlug)
        assertEquals(listOf("qwen3-4b", "nomic-embed"), serving.models.map { it.slug })
        assertEquals("Qwen3 4B", serving.models.first().display)
        assertTrue("only a serving row carries a catalog",
            list.devices.filter { it.scope != "generate" }.all { it.models.isEmpty() })

        // The third tri-state on this row, alongside `locked`/`actWhileLocked`:
        // omitted, never defaulted, for a runner that never said.
        assertEquals(java.lang.Boolean.TRUE, serving.persistent)
        assertNull(
            "a row that never said must decode as null, never as false",
            list.devices.first { it.name == "A-LAPTOP" }.persistent,
        )
    }

    @Test
    fun `saved accounts carry the identity the daemon files them under`() {
        val saved = json.decodeFromString<SavedAccounts>(fixture("accounts.json"))

        // ⚠ THE UUID IS WHY A ROTATION DOES NOT FORK A PROFILE. Keyed on the
        // tokens alone, Claude Code's few-hourly rewrite produced a new profile
        // every time — thirteen of them for three logins.
        val identified = saved.accounts.filter { it.accountUuid != null }
        assertEquals("two of the three answered from their own token", 2, identified.size)
        identified.forEach {
            assertEquals("a uuid is 36 characters of it", 36, it.accountUuid!!.length)
            assertTrue("and the API's own tagged id rides beside it", it.taggedId!!.startsWith("user_"))
            assertNotNull("with the scope count the credentials carry", it.scopes)
            assertNotNull("and when a plan reading was last taken", it.planSeenAt)
        }
        saved.accounts.forEach {
            assertTrue("firstSeen is epoch SECONDS", it.firstSeen!! in 1_000_000_000..9_999_999_999)
        }

        // ⚠ THE UNIDENTIFIABLE ROW IS THE ONLY ONE THAT CAN BE A DUPLICATE: with
        // a uuid in hand, one login is one record and cannot appear twice.
        val anonymous = saved.accounts.single { it.accountUuid == null }
        assertNull("no uuid means no tagged id either", anonymous.taggedId)
        assertNull("nor a scope count", anonymous.scopes)
        assertNull("nor a plan reading to age", anonymous.planSeenAt)
        assertFalse("but it is still a usable saved login", anonymous.slug.isBlank())

        // ⚠ ONE ROW'S FIGURES ARE LIVE AND THE REST ARE AGED FORWARD. Only the
        // signed-in profile holds a token fresh enough to answer; drawing the
        // others' bars as live reports a figure that can be days old, uncaveated.
        assertEquals("exactly one account is signed in", 1, saved.accounts.count { it.planLive })
        val livePlan = saved.accounts.single { it.planLive }
        assertTrue(livePlan.isActive)
        assertEquals("a live reading has no age", 0L, livePlan.planAgeSec)
        assertTrue(
            "and an aged one says how stale, in seconds",
            saved.accounts.any { !it.planLive && (it.planAgeSec ?: 0) > 60 },
        )
        assertNotNull("the figures themselves still decode", livePlan.weeklyPercent)
    }

    @Test
    fun `extra usage carries the two blocks the daemon passes through unread`() {
        val text = fixture("plan.json")
        // ⚠ THE FIELD NAMES ARE THE CONTRACT; THE SHAPE IS NOT. `lib/plan.js`
        // passes `daily` and `weekly` through verbatim and unread — both have
        // been null on every capture, so a pinned shape here would fail the
        // WHOLE plan decode the first day the API filled them in.
        val raw = json.parseToJsonElement(text).jsonObject["extraUsage"]!!.jsonObject
        assertTrue("extraUsage carries daily", "daily" in raw)
        assertTrue("extraUsage carries weekly", "weekly" in raw)

        val p = json.decodeFromString<Plan>(text)
        assertNotNull("and the block around them still decodes", p.extraUsage)
        assertEquals(2, p.extraUsage!!.decimalPlaces)

        // A filled-in one, of a shape nobody has seen, must decode too.
        val filled = json.decodeFromString<Plan>(
            """{"limits":[],"extraUsage":{"currency":"USD",
               "daily":{"used":3,"limit":10},"weekly":[1,2,3]}}""",
        )
        assertNotNull("an unforeseen shape is held, not rejected", filled.extraUsage!!.daily)
        assertNotNull(filled.extraUsage!!.weekly)
    }

    @Test
    fun `a screen carries the lease holder and what the pane says right now`() {
        val s = json.decodeFromString<Screen>(fixture("screen.json"))
        // ⚠ NULL WITH sizeLeased FALSE IS "NOBODY", and null WITH it true is a
        // holder that sent no id. The one thing a "leased here" mark must not do
        // is claim a window that belongs to another live viewer.
        val raw = json.parseToJsonElement(fixture("screen.json")).jsonObject
        assertTrue("the lease holder rides every screen", "leaseHeldBy" in raw)
        assertFalse(s.sizeLeased)
        assertNull("nobody holds it", s.leaseHeldBy)

        // The moment-to-moment signals, which exist ONLY here: the transcript is
        // silent until whole blocks complete, which left the conversation looking
        // dead right after a message was sent.
        assertTrue("the spinner is the only live status", !s.spinner.isNullOrBlank())
        assertEquals("the durable progress rows are a list", 1, s.statusLines.size)
        assertTrue("and the per-tool row is separate, updated in place",
            !s.transientLine.isNullOrBlank())
        assertFalse(s.compacting)
        assertEquals("Opus 5", s.liveModel)
        assertEquals("accept edits", s.liveMode)
        assertEquals("main", s.liveBranch)
        // ⚠ PARSED OUT OF THE STATUSLINE, not swallowed into the branch — which
        // is what the old regex did, leaving the meter with nothing to draw.
        assertEquals(java.lang.Integer.valueOf(47), s.contextPercent)
    }

    // ------------------------------------------- the status-line record (appd 3.14.0)

    /**
     * Captured 2026-10-24 from the merged daemon (appd 3.14.0, pre-release) fed
     * the Claude Code 2.1.306 status-line and `/context` fixtures (README). The
     * key sets are asserted exactly, the way `project-detail.json` is: a rename
     * or a dropped field on the daemon is a red test here, not a blank card on a
     * phone this host cannot run.
     */
    @Test
    fun `a session row carries the status line's six blocks by the contract's names`() {
        val raw = json.parseToJsonElement(fixture("session-statusline.json")).jsonObject["sessions"]!!.jsonArray[0].jsonObject
        for (name in listOf("context", "model", "effort", "fast", "limits", "cost", "contextPercent")) {
            assertTrue("a session row carries $name", name in raw)
        }
        val ctx = raw["context"]!!.jsonObject
        assertEquals(setOf("used", "window", "percent", "exceeds200k"), ctx.keys)
        assertEquals(setOf("on", "available", "reason"), raw["fast"]!!.jsonObject.keys)
        assertEquals(setOf("fiveHour", "sevenDay", "spend"), raw["limits"]!!.jsonObject.keys)
        assertEquals(setOf("usedPercent", "resetsAt"), raw["limits"]!!.jsonObject["fiveHour"]!!.jsonObject.keys)
        assertEquals(setOf("usd", "durationMs", "apiMs", "linesAdded", "linesRemoved"), raw["cost"]!!.jsonObject.keys)
        // The one instant on this wire in epoch SECONDS, as the status line stamps it.
        assertEquals("1792830600", raw["limits"]!!.jsonObject["fiveHour"]!!.jsonObject["resetsAt"]!!.jsonPrimitive.content)

        val list = json.decodeFromString<SessionList>(fixture("session-statusline.json"))
        val s = list.sessions[0]
        // `used` is what the daemon counts against the window: input + both cache figures (= total_input_tokens).
        assertEquals(35_334L, s.context!!.used)
        assertEquals(1_000_000L, s.context!!.window)
        assertEquals(4, s.context!!.percent)
        assertFalse(s.context!!.exceeds200k)
        assertEquals("the percent is still served beside the block", java.lang.Integer.valueOf(4), s.contextPercent)
        assertEquals("Haiku 5.5", s.model)
        assertEquals("medium", s.effort)
        assertFalse(s.fast!!.on)
        assertTrue(s.fast!!.available)
        assertNull(s.fast!!.reason)
        assertEquals(java.lang.Long.valueOf(1_792_830_600_000L), s.limits!!.fiveHour!!.resetsAtEpochMs())
        assertEquals(5.0, s.limits!!.fiveHour!!.usedPercent!!, 0.0)
        assertNull(s.limits!!.spend)
        assertEquals(37_177L, s.cost!!.durationMs)
        assertEquals(0.0034573600000000005, s.cost!!.usd, 0.0)

        // A shell Claude never ran in: EVERY block null — `fast` included. The daemon
        // serves no fast block without a status record, so "unavailable with a
        // reason" is never what a plain shell looks like.
        val shell = list.sessions[1]
        assertNull(shell.context)
        assertNull(shell.model)
        assertNull(shell.effort)
        assertNull(shell.contextPercent)
        assertNull(shell.limits)
        assertNull(shell.cost)
        assertNull("no record, no fast block", shell.fast)
    }

    /** The screen of a pane whose last `/fast on` was refused: the pane decides `fast.available`, in Claude Code's words. */
    @Test
    fun `a screen carries the same six blocks`() {
        val raw = json.parseToJsonElement(fixture("screen-statusline.json")).jsonObject
        for (name in listOf("context", "model", "effort", "fast", "limits", "cost", "contextPercent")) {
            assertTrue("a screen carries $name", name in raw)
        }
        assertEquals(setOf("on", "available", "reason"), raw["fast"]!!.jsonObject.keys)
        val s = json.decodeFromString<Screen>(fixture("screen-statusline.json"))
        assertEquals(35_334L, s.context!!.used)
        assertEquals(4, s.context!!.percent)
        assertEquals("Haiku 5.5", s.model)
        assertEquals("medium", s.effort)
        assertTrue(s.fast!!.on)
        assertFalse("the pane shows the refusal", s.fast!!.available)
        assertEquals("Fast mode requires usage credits · run /usage-credits to enable it", s.fast!!.reason)
        assertEquals(0.0034573600000000005, s.cost!!.usd, 0.0)
        assertEquals(java.lang.Long.valueOf(1_792_830_600_000L), s.limits!!.fiveHour!!.resetsAtEpochMs())
        // And the older readings, which a 3.13 client keeps drawing: the scraped
        // `[alex] Fable 5.1 · ctx 4%` beside the record's own model.
        assertEquals(java.lang.Integer.valueOf(4), s.contextPercent)
        assertEquals("Fable 5.1", s.liveModel)
    }

    @Test
    fun `the context route carries the table by Claude Code's own category ids`() {
        val raw = json.parseToJsonElement(fixture("session-context.json")).jsonObject
        assertEquals(setOf("context", "model", "breakdown"), raw.keys)
        val b = raw["breakdown"]!!.jsonObject
        // Beyond the five the models read, the daemon serves the record's uuid, the
        // table's own model line, the whole-table percent, the auto-compact window
        // and the MCP/skills lists — on the wire, undecoded, kept for a later card.
        assertEquals(
            setOf(
                "asOf", "uuid", "model", "totalTokens", "maxTokens", "percent", "categories",
                "autocompactWindow", "autocompactSource", "mcpTools", "mcpAvailable", "skills",
            ),
            b.keys,
        )
        assertEquals(setOf("id", "name", "tokens", "percent", "kind"), b["categories"]!!.jsonArray[0].jsonObject.keys)

        val c = json.decodeFromString<SessionContext>(fixture("session-context.json"))
        // The live reading beside the table is the STATUS LINE's (35334 / 4%), not the table's (28.7k / 3%).
        assertEquals(35_334L, c.context!!.used)
        assertEquals(4, c.context!!.percent)
        assertEquals("Haiku 5.5", c.model)
        val ids = c.breakdown!!.categories.map { it.id }
        assertEquals(
            listOf("system_prompt", "system_tools", "mcp_tools", "mcp_instructions", "skills", "messages", "free_space", "autocompact_buffer"),
            ids,
        )
        assertEquals(setOf("used", "free", "buffer"), c.breakdown!!.categories.map { it.kind }.toSet())
        assertEquals(1_000_000L, c.breakdown!!.maxTokens)
        assertEquals(28_700L, c.breakdown!!.totalTokens)
        assertEquals("the record's stamp in milliseconds, like every /v1/headroom stamp", 1_792_815_759_988L, c.breakdown!!.asOf)
        // The parenthetical after `Auto-compact window: 1m tokens`; this table has none.
        assertNull(c.breakdown!!.autocompactSource)
        // The table sums to the window within its own rounding (the real one comes
        // to 999,998 of 1,000,000): what the bar is drawn from.
        val sum = c.breakdown!!.categories.sumOf { it.tokens }
        assertTrue("the rows do not add up to the window: $sum", kotlin.math.abs(sum - c.breakdown!!.maxTokens) < 1_000L)
    }

    /** Four booleans on the wire; the models read three, `statusLine` (Huginn's status line installed) stays raw. */
    @Test
    fun `claude settings are four booleans by name`() {
        val raw = json.parseToJsonElement(fixture("settings-claude.json")).jsonObject
        assertEquals(setOf("fastModeDefault", "fastModePerSession", "feedbackOff", "statusLine"), raw.keys)
        assertEquals("true", raw["statusLine"]!!.jsonPrimitive.content)
        val s = json.decodeFromString<ClaudeSettings>(fixture("settings-claude.json"))
        assertFalse(s.fastModeDefault)
        assertTrue("the install sets the per-session opt-in", s.fastModePerSession)
        assertTrue("the install turns the feedback prompts off", s.feedbackOff)
    }
}
