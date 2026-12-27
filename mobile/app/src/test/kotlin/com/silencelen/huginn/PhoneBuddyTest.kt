package com.silencelen.huginn

import androidx.compose.runtime.snapshots.Snapshot
import com.silencelen.huginn.buddy.PhoneBuddy
import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.WatchBuddy
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.BuddyVoice
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.serialization.json.JsonPrimitive

/** When the phone looks at its server's buddy, and when that may come up in a conversation. */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneBuddyTest {
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))
    private val shown = MutableSharedFlow<Boolean>(replay = 1)
    private val looksOut = MutableStateFlow(true)
    private val connected = MutableStateFlow<Boolean?>(null)
    private val reads = AtomicInteger()
    private val visits = AtomicInteger()
    @Volatile private var absent = false
    /** An old one waits to say goodbye there; and what the garden has been told, which may not be heard. */
    @Volatile private var parting = false
    @Volatile private var deaf = false
    private val told = CopyOnWriteArrayList<String>()

    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport { r ->
            val of = r.url.parameters["of"]
            when {
                absent -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                r.url.encodedPath == "/v1/buddy" -> { reads.incrementAndGet(); respond(VIEW) }
                r.url.encodedPath == "/v1/garden" -> { visits.incrementAndGet(); respond(if (parting) GARDEN.replace("{\"family\"", "{\"handover\":1,\"family\"") else GARDEN) }
                r.method == HttpMethod.Post && r.url.encodedPath.startsWith("/v1/garden/") -> {
                    told += r.url.encodedPath
                    if (deaf) respond("""{"error":"no"}""", HttpStatusCode.ServiceUnavailable) else respond("""{"handover":null}""")
                }
                r.url.encodedPath != "/v1/buddy/sheet" -> respond("""{"error":"no"}""", HttpStatusCode.InternalServerError)
                of == "meadow" -> respond(MEADOW)
                of == "garden" -> respond(MEADOW.replace("\"meadow\"", "\"land\"").replace("\"turf\"", "\"line\"").replace("\"stand\":2", "\"stand\":[2,1]"))
                else -> respond("""{"key":"$of","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"clips":{"now":[[0,500]],"walk":[[0,240]],"petted":[[0,600]]}}""")
            }
        },
    )
    /** What the settings know of this server from before. */
    private val met = MutableStateFlow(false)
    /** What is heard of it when it is petted: how many samples each time. */
    private val heard = CopyOnWriteArrayList<Int>()
    private val sounds = MutableStateFlow(true)
    private val voice = object : TunePlayer {
        override fun play(samples: ShortArray): TuneRun {
            heard += samples.size
            return object : TuneRun { override fun heard() = 0; override fun stop() {} }
        }
    }
    /** How much of its garden is heard just now, which has no end by itself. */
    private val aloud = AtomicInteger()
    private val air = object : EndlessPlayer {
        override suspend fun play(sound: EndlessSound) {
            aloud.incrementAndGet()
            try { awaitCancellation() } finally { aloud.decrementAndGet() }
        }
    }
    private val buddy = PhoneBuddy(client, shown, looksOut, connected, scope, now = { time.currentTime }, met = met, onMet = { met.value = it }, tunes = voice, purrs = voice, sounds = sounds, air = air)
    /** Whether it is at that just now, heard or not. */
    private fun sounding() = BuddyVoice::class.java.declaredMethods.first { it.name.startsWith("getSound") }.apply { isAccessible = true }.invoke(buddy.voice) != null

    @After fun end() = scope.cancel()

    private fun pass(ms: Long) { time.advanceTimeBy(ms); time.runCurrent() }

    /** Waits for what the client does on its own threads. No time passes for the buddy meanwhile. */
    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (true) {
            time.runCurrent()
            if (done()) return
            check(System.nanoTime() < end) { "not within ten seconds" }
            Thread.sleep(2)
        }
    }

    /** Whether it is followed just now: then news of it is read for at once. */
    private fun followed(generation: Int): Boolean {
        // A read from before may still be on its way to the server.
        var (n, quiet) = reads.get() to 0
        while (quiet < 50) { time.runCurrent(); Thread.sleep(2); if (reads.get() == n) quiet++ else { n = reads.get(); quiet = 0 } }
        val before = reads.get()
        buddy.keeper.onDigest(WatchBuddy(generation = generation))
        repeat(50) { time.runCurrent(); if (reads.get() > before) return true; Thread.sleep(2) }
        return false
    }

    @Test
    fun `hidden on this phone, it is looked at only on its own page`() {
        buddy.see(on = true)
        assertFalse("the settings have not been read yet", followed(5))
        shown.tryEmit(false)
        assertFalse(followed(6))
        assertFalse(buddy.moves.value)
        // Its widget has been tapped.
        buddy.see(on = true, page = true)
        until { buddy.keeper.state.value.view != null }
        assertTrue(buddy.moves.value)
        assertTrue(followed(7))
        buddy.see(on = true)
        assertFalse("the page is closed again", followed(8))
        assertFalse(buddy.moves.value)
        shown.tryEmit(true)
        assertTrue(followed(9))
        buddy.see(on = false)
        assertFalse("nobody has the app open", followed(10))
    }

    @Test
    fun `it comes up in a conversation only where it is shown, may, and moves`() {
        fun comes(): Boolean {
            pass(BuddyWalk.SETTLE_MS + 100)
            return buddy.walk.out.value != null
        }
        buddy.walk.ledge.value = BuddyLedge(0f, 411f, 700f)
        shown.tryEmit(false)
        looksOut.value = true
        // Open on its page, there is a prompt that has waited: it would have a reason.
        buddy.see(on = true, page = true)
        until { buddy.keeper.state.value.peek != null }
        assertFalse("it is hidden here", comes())
        shown.tryEmit(true)
        assertTrue(comes())
        assertNotNull(buddy.walk.out.value)
        looksOut.value = false
        time.runCurrent()
        assertNull("it is to stay out of conversations", buddy.walk.out.value)
        assertFalse(comes())
        looksOut.value = true
        buddy.see(on = true, still = true)
        assertFalse("animations are turned off on this phone", comes())
        assertFalse(buddy.moves.value)
        assertTrue("and it is there all the same", followed(3))
    }

    @Test
    fun `it purrs for whoever pets it, unless it is to be quiet here`() {
        shown.tryEmit(true)
        buddy.see(on = true, page = true)
        until { buddy.keeper.state.value.sheet != null }
        scope.launch { buddy.keeper.pet() }
        until { heard.size == 1 }
        pass(5_000)
        sounds.value = false
        scope.launch { buddy.keeper.pet() }
        // It is seen all the same, and nothing is heard.
        until { sounding() }
        assertEquals(1, heard.size)
        until { pass(200); !sounding() }
        sounds.value = true
        scope.launch { buddy.keeper.pet() }
        until { heard.size == 2 }
    }

    @Test
    fun `settings offer it where the server has one, and where it is hidden`() {
        time.runCurrent()
        assertFalse("nobody knows yet", buddy.offered.value)
        shown.tryEmit(true)
        absent = true
        buddy.see(on = true)
        until { buddy.keeper.state.value.available == false }
        assertFalse(buddy.offered.value)
        absent = false
        connected.value = true
        until { buddy.offered.value }
        // Another server: until that has answered, the row stays.
        buddy.see(on = false)
        buddy.moved()
        until { buddy.keeper.state.value.available == null }
        assertTrue(buddy.offered.value)
        shown.tryEmit(false)
        time.runCurrent()
        assertTrue("the way back is there", buddy.offered.value)
    }

    @Test
    fun `the garden has its tab where there is a buddy, and from the first moment where there was one`() {
        shown.tryEmit(true)
        time.runCurrent()
        assertFalse("nobody has asked yet, today or before", buddy.gardenTab.value)
        buddy.see(on = true)
        until { buddy.gardenTab.value }
        assertTrue("for the next start", met.value)
        // Another server: a tab that went and came back would move all the others.
        buddy.see(on = false)
        buddy.moved()
        until { buddy.keeper.state.value.available == null }
        assertTrue(buddy.gardenTab.value)
        assertFalse("not known yet is no reason to throw anybody out", buddy.noGarden.value)
        absent = true
        buddy.see(on = true)
        until { !buddy.gardenTab.value }
        assertTrue(buddy.noGarden.value)
        assertFalse(met.value)
        absent = false
        connected.value = true
        until { buddy.gardenTab.value }
        assertFalse(buddy.noGarden.value)
        shown.tryEmit(false)
        time.runCurrent()
        assertFalse("hidden here, its garden is as well", buddy.gardenTab.value)
        assertTrue(buddy.noGarden.value)
        assertTrue(met.value)
    }

    @Test
    fun `the garden is read only while somebody is in it`() {
        shown.tryEmit(true)
        buddy.see(on = true)
        until { buddy.keeper.state.value.view != null }
        repeat(20) { time.runCurrent(); Thread.sleep(2) }
        assertEquals(0, visits.get())
        buddy.see(on = true, garden = true)
        until { buddy.garden.state.value.land != null }
        assertTrue(visits.get() > 0)
        buddy.see(on = true)
        time.runCurrent()
        val before = visits.get()
        connected.value = true
        pass(20 * 60_000L)
        repeat(20) { time.runCurrent(); Thread.sleep(2) }
        assertEquals("nobody is in it", before, visits.get())
    }

    @Test
    fun `what the garden said is as old as this phone's clock says, also after it has slept`() {
        shown.tryEmit(true)
        buddy.see(on = true, garden = true)
        until { buddy.garden.state.value.land != null }
        val before = buddy.garden.age()
        buddy.see(on = false)
        time.runCurrent()
        pass(3 * 3_600_000)
        assertTrue("$before ${buddy.garden.age()}", buddy.garden.age() - before >= 3 * 3_600_000)
    }

    @Test
    fun `by another address the garden is asked for again as well`() {
        shown.tryEmit(true)
        buddy.see(on = true, garden = true)
        until { buddy.garden.state.value.land != null }
        repeat(20) { time.runCurrent(); Thread.sleep(2) }
        val before = visits.get()
        buddy.rerouted()
        until { visits.get() > before }
        assertNotNull("it stays as it is meanwhile", buddy.garden.state.value.land)
    }

    @Test
    fun `what the garden was to tell one server it does not tell the next`() {
        parting = true
        deaf = true
        shown.tryEmit(true)
        buddy.see(on = true, garden = true)
        until { buddy.garden.state.value.garden?.handover == 1 }
        buddy.garden.climbed(1)
        until { told.size == 1 }
        buddy.leaves()
        repeat(20) { time.runCurrent(); Thread.sleep(2) }
        told.clear()
        deaf = false
        connected.value = true
        repeat(10) { pass(1_000); repeat(10) { time.runCurrent(); Thread.sleep(2) } }
        assertEquals(emptyList<String>(), told.toList())
    }

    @Test
    fun `what went wrong stands until it has been read, or something new is asked`() {
        buddy.does { "This server did not answer" }
        time.runCurrent()
        assertEquals("This server did not answer", buddy.wrong.value)
        buddy.does { null }
        assertNull(buddy.wrong.value)
        buddy.does { "No" }
        time.runCurrent()
        buddy.heard()
        assertNull(buddy.wrong.value)
        // Nor is it said of the next server.
        buddy.does { "This server did not answer" }
        time.runCurrent()
        buddy.moved()
        assertNull(buddy.wrong.value)
    }

    @Test
    fun `after a while there is room again for how the buddy is`() {
        buddy.does { "No" }
        time.runCurrent()
        pass(8_000)
        assertEquals("No", buddy.wrong.value)
        // The same again stands as long as it did the first time.
        buddy.does { "No" }
        time.runCurrent()
        pass(8_000)
        assertEquals("No", buddy.wrong.value)
        pass(5_000)
        assertNull(buddy.wrong.value)
    }

    @Test
    fun `its garden is heard while that is on the screen, where it may be, and not over one of its tunes`() {
        /** It is so within a moment, and stays so. */
        fun heardThere(yes: Boolean, why: String) {
            Snapshot.sendApplyNotifications()
            val n = if (yes) 1 else 0
            val end = System.nanoTime() + 10_000_000_000
            while (aloud.get() != n) { check(System.nanoTime() < end) { why }; pass(100); Thread.sleep(2) }
            repeat(20) { pass(500); Thread.sleep(1); assertEquals(why, n, aloud.get()) }
        }
        val garden = buddy.heard!!
        val home = GardenAround(mapOf(GardenLand.HOME to 1f))
        shown.tryEmit(true)
        garden.here(home)
        buddy.see(on = true)
        heardThere(false, "another page is open")
        buddy.see(on = true, garden = true)
        heardThere(true, "its garden is open")
        sounds.value = false
        heardThere(false, "its sounds are turned off")
        sounds.value = true
        heardThere(true, "and on again")
        val tunes = buddy.visit.tunes!!
        // Longer than somebody looks here.
        val slow = List(12) { listOf(JsonPrimitive(listOf("C4", "E4", "G4")[it % 3]), JsonPrimitive(16)) }
        tunes.play(GardenWork(id = "a-tune", kind = "tune", notes = slow), scope)
        heardThere(false, "a tune is played")
        tunes.stop()
        heardThere(true, "that is over")
        garden.here(GardenAround())
        heardThere(false, "they are in one of its rooms")
        garden.here(home)
        heardThere(true, "and outside again")
        buddy.see(on = false, garden = true)
        heardThere(false, "nobody has the app open")
    }

    private companion object {
        const val VIEW = """{"family":"f","hatched":true,"canHatch":false,"egg":null,
            "buddy":{"name":"Skaii","generation":1,"stage":"grown","life":0,"mood":{"pose":"waiting","mood":"waiting","sign":1,"popOut":true,"wander":true}},
            "lines":[],"treat":null,"sheets":{"buddy":"buddy","peek":"peek","egg":null,"meadow":"meadow"},"speaking":false,"ready":true}"""
        const val GARDEN = """{"family":[],"buildings":{},"works":[],"sheets":{"garden":"land","elders":{}},"rooms":{}}"""
        const val MEADOW = """{"key":"meadow","night":false,"wide":4,"tall":2,"turf":1,"stand":2,"ground":"#00ff00","ink":"#000000","shade":"#008800",
            "palette":{"s":"#0000ff","g":"#00ff00"},"rows":["ssss","gggg"]}"""
    }
}
