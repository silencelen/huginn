package com.silencelen.huginn.desktop.core

import kotlin.test.assertNull
import kotlin.test.assertNotNull
import com.silencelen.huginn.data.PinnedRoute
import com.silencelen.huginn.data.RouteKind
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Whether a run goes through huginn core, and the hand-over of this app's own
 * link to it (CoreBoot, docs/design/desktop-via-core.md). The rule that matters most:
 * this app's token is deleted ONLY after a request through the core worked.
 */
class CoreBootTest {
    private class FakeCore(
        var present: Boolean = true,
        var st: CoreStatus = CoreStatus(version = "2.5.1", paired = true, url = "https://192.168.10.20:8787", pins = listOf("aa11")),
        var reachable: Boolean = true,
        var pairFails: Boolean = false,
        /** Looks the core is absent for, then present: a restart in progress. */
        val absentFor: Int = 0,
    ) : CoreBoot.Ops {
        val paired = mutableListOf<Pair<String, String>>()
        val added = mutableListOf<String>()
        override val socket: Path = Path.of("/run/user/1000/huginn/core.sock")
        var looks = 0
        override fun present(): Boolean { looks++; return present && looks > absentFor }
        override suspend fun status() = st
        override suspend fun pair(url: String, token: String) {
            if (pairFails) error("the token was refused")
            paired += url to token
            st = st.copy(paired = true, url = url)
        }
        override suspend fun addRoute(url: String, name: String, kind: String) { added += url }
        override suspend fun appdThroughCore() = reachable
    }

    private val mesh = PinnedRoute(id = "r1", name = "yggdrasil", url = "https://192.168.1.20:8787", kind = RouteKind.MESH)
    private fun own(token: String = "tok", pins: List<String> = listOf("aa11")) =
        CoreBoot.OwnLink(baseUrl = "https://192.168.1.20:8787", token = token, routes = listOf(mesh), pins = pins)

    private fun decide(core: FakeCore, link: CoreBoot.OwnLink): Pair<CoreBoot.Outcome, Boolean> {
        var cleared = false
        val out = runBlocking { CoreBoot.decide(core, link) { cleared = true } }
        return out to cleared
    }

    @Test
    fun `no core or an old core keeps this app's own link and touches nothing`() {
        val (a, ca) = decide(FakeCore(present = false), own())
        assertIs<CoreBoot.Outcome.Direct>(a); assertFalse(ca)
        val (b, cb) = decide(FakeCore(st = CoreStatus(version = "2.5.0", paired = true, url = "https://h:8787")), own())
        assertIs<CoreBoot.Outcome.Direct>(b); assertFalse(cb)
        assertTrue((b as CoreBoot.Outcome.Direct).why.contains("older than ${CoreBoot.MIN_CORE}"))
    }

    @Test
    fun `a paired core and no link of this app's own goes through the core`() {
        val (o, cleared) = decide(FakeCore(), own(token = ""))
        assertIs<CoreBoot.Outcome.ViaCore>(o)
        assertFalse(cleared)
    }

    @Test
    fun `the same huginn on another address (PC01's LAN and mesh) is handed over, then deleted`() {
        val core = FakeCore()
        val (o, cleared) = decide(core, own())
        assertIs<CoreBoot.Outcome.ViaCore>(o)
        assertTrue(cleared, "the token goes once a request through the core worked")
        assertEquals(listOf(mesh.url), core.added, "this app's addresses join the core's book")
    }

    @Test
    fun `an unpaired core is paired with this app's link`() {
        val core = FakeCore(st = CoreStatus(version = "2.5.1", paired = false))
        val (o, cleared) = decide(core, own())
        assertIs<CoreBoot.Outcome.ViaCore>(o)
        assertEquals(listOf("https://192.168.1.20:8787" to "tok"), core.paired)
        assertTrue(cleared)
    }

    @Test
    fun `a hand-over that cannot be proved keeps this app's token`() {
        val (a, ca) = decide(FakeCore(reachable = false), own())
        assertIs<CoreBoot.Outcome.Direct>(a)
        assertFalse(ca, "nothing is deleted before a request through the core works")
        val (b, cb) = decide(FakeCore(st = CoreStatus(version = "2.5.1", paired = false), pairFails = true), own())
        assertIs<CoreBoot.Outcome.Direct>(b)
        assertFalse(cb)
    }

    @Test
    fun `a core paired with a different huginn is never migrated into`() {
        val core = FakeCore(st = CoreStatus(version = "2.5.1", paired = true, url = "https://10.0.0.5:8787", pins = listOf("bb22")))
        val (o, cleared) = decide(core, own())
        assertIs<CoreBoot.Outcome.Direct>(o)
        assertFalse(cleared)
        assertTrue(core.added.isEmpty() && core.paired.isEmpty())
    }

    /**
     * ⚠ THE UPDATE GAP (2026-10-30, a Linux portable update): the new app restarts
     * the core, which is gone for ~16 s. A start inside the gap went its own way at
     * once and, with no token of its own, was dead for the run.
     */
    @Test
    fun `a start inside a core restart waits for it rather than going its own way`() {
        val core = FakeCore(absentFor = 3)
        val out = runBlocking { CoreBoot.decide(core, own(token = ""), waitForCoreMs = 5_000) {} }
        assertIs<CoreBoot.Outcome.ViaCore>(out)
        assertTrue(core.looks > 3, "it looked again until the core was back")
    }

    @Test
    fun `with no wait asked for, a missing core is still decided on the first look`() {
        val core = FakeCore(absentFor = 3)
        val out = runBlocking { CoreBoot.decide(core, own(), waitForCoreMs = 0) {} }
        assertIs<CoreBoot.Outcome.Direct>(out)
        assertEquals(2, core.looks, "one look to decide, one to say why")
    }

    /** The first start of a fresh install stood there for 30 s: no token, no core, and no service that could bring one. */
    @Test
    fun `a start waits for a core that comes back, starts one that served before, and nothing else holds it up`() {
        val none = FakeCore(present = false)
        val said = mutableListOf<String>()
        var starts = 0
        fun absent(comesBack: Boolean, served: Boolean, start: Result<Unit> = Result.success(Unit)) =
            CoreBoot.Absent({ comesBack }, { served }, { starts++; start })

        assertEquals(0L, CoreBoot.waitFor(none, absent(comesBack = false, served = false), said::add))
        assertEquals(0 to emptyList<String>(), starts to said.toList(), "a fresh install: nothing to say, nothing to start")

        assertEquals(CoreBoot.CORE_RESTART_WAIT_MS, CoreBoot.waitFor(none, absent(comesBack = true, served = true), said::add))
        assertEquals(0, starts, "a service brings it: this start only waits")

        assertTrue(CoreBoot.waitFor(none, absent(comesBack = false, served = true), said::add) in 1..10_000)
        assertEquals(1, starts)
        assertEquals(listOf(CoreBoot.WAITING_FOR_CORE, CoreBoot.STARTING_CORE), said)
        assertEquals(0L, CoreBoot.waitFor(none, absent(comesBack = false, served = true, start = Result.failure(Exception("no"))), said::add))

        val unasked = CoreBoot.Absent({ error("asked") }, { error("asked") }, { error("started") })
        assertEquals(0L, CoreBoot.waitFor(FakeCore(), unasked, { error(it) }), "a core that answers needs none of it")
    }

    /** The app's own screen started the core: the run that began without one goes through it from then on. */
    @Test
    fun `a core that comes up later is joined, if it is paired`() = runBlocking {
        val core = FakeCore()
        assertEquals("https://192.168.10.20:8787", assertNotNull(CoreBoot.join(core)).url)
        assertEquals(emptyList(), core.paired.toList())
        assertNull(CoreBoot.join(FakeCore(st = CoreStatus(version = "2.5.1", paired = false, url = "", pins = emptyList()))))
        assertNull(CoreBoot.join(FakeCore(present = false)))
    }
}
