package com.silencelen.huginn

import androidx.compose.runtime.snapshots.Snapshot
import com.silencelen.huginn.buddy.PhoneBuddy
import com.silencelen.huginn.buddy.isHalfFree
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenKin
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.EndlessPlayer
import com.silencelen.huginn.ui.EndlessSound
import com.silencelen.huginn.ui.GardenAround
import com.silencelen.huginn.ui.GardenLand
import com.silencelen.huginn.ui.SoundOrder
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.BuddyVoice
import com.silencelen.huginn.ui.buddy.GardenCard
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The garden in the free half of an unfolded phone: when that is free, and what somebody has to do before the garden is as on its own tab. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyUnfoldedTest {
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))
    private val client = HuginnClient({ "http://appd.test" }, { "t" }, transport = mockTransport { r ->
        when (r.url.encodedPath) {
            "/v1/buddy" -> if (first) respond("""{"family":"f","canHatch":true,"egg":{},"comes":{"seq":1},"sheets":{"egg":"egg","raven":"raven","cloth":"cloth"},"ready":true}""") else respond("""{"family":"f","hatched":true,"buddy":{"name":"Skaii","generation":1,"stage":"grown","mood":{"pose":"idle"}},"sheets":{"buddy":"buddy"},"ready":true}""")
            "/v1/buddy/sheet" -> if (r.url.parameters["of"] == "garden") respond(LAND) else if (first) respond(brings(r.url.parameters["of"]!!)) else respond("""{"key":"buddy","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"]],"clips":{"now":[[0,500]],"petted":[[0,600]]}}""")
            "/v1/garden" -> if (planted) respond("""{"family":[],"buildings":{},"works":[],"sheets":{"garden":"land","elders":{}},"rooms":{}}""") else respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
            else -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
        }
    })
    @Volatile private var planted = true
    /** Nobody lives there yet, and nobody has seen the first egg come. */
    @Volatile private var first = false
    private fun brings(what: String): String {
        val clips = when (what) { "raven" -> """"flies":[[0,100]],"now":[[0,100]],"bows":[[1,100]]"""; "cloth" -> """"now":[[0,100]],"empty":[[1,100]]"""; else -> """"waiting":[[0,900]],"hatching":[[0,100],[1,100]]""" }
        return """{"key":"$what","size":2,"palette":{"r":"#cc2200"},"frames":[["r.",".r"],[".r","r."]],"clips":{$clips}}"""
    }
    private val shown = MutableStateFlow(true)
    private val purrs = CopyOnWriteArrayList<Int>()
    private val voice = object : TunePlayer {
        override fun play(samples: ShortArray): TuneRun { purrs += samples.size; return object : TuneRun { override fun heard() = 0; override fun stop() {} } }
    }
    private val aloud = AtomicInteger()
    private val air = object : EndlessPlayer {
        override suspend fun play(sound: EndlessSound) { aloud.incrementAndGet(); try { awaitCancellation() } finally { aloud.decrementAndGet() } }
    }
    private val buddy = PhoneBuddy(client, shown, flowOf(true), flowOf(null), scope, now = { time.currentTime }, tunes = voice, purrs = voice, air = air)
    private fun sounding() = BuddyVoice::class.java.declaredMethods.first { it.name.startsWith("getSound") }.apply { isAccessible = true }.invoke(buddy.voice) != null

    @After fun end() = scope.cancel()

    private fun pass(ms: Long) { Snapshot.sendApplyNotifications(); time.advanceTimeBy(ms); time.runCurrent() }
    private fun until(why: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (true) { Snapshot.sendApplyNotifications(); time.runCurrent(); if (done()) return; check(System.nanoTime() < end) { why }; Thread.sleep(2) }
    }
    /** The same small sound is not heard twice in a moment. That one is by the clock on the wall, and [time] is much faster. */
    private fun moment() = Thread.sleep(SoundOrder.AGAIN_MS + 20)
    /** Its garden is on the screen, in the free half or on its tab. */
    private fun opens(half: Boolean) { buddy.offers(half); if (!half) buddy.visit.guest = false; buddy.see(on = true, garden = true) }

    @Test
    fun `the half is free beside the chats and the sessions with nothing of them open, and nowhere else`() {
        val free = listOf(Dest.Chats, Dest.Sessions)
        val not = listOf(
            Dest.Chat("c"), Dest.SessionView("s"), Dest.ArchiveTranscript("a"), Dest.Projects, Dest.Project("p"), Dest.Scratchpads, Dest.Scratchpad("n"),
            Dest.Garden, Dest.Status, Dest.Rounds, Dest.Settings, Dest.Devices, Dest.Apps,
        )
        assertEquals(free, (free + not).filter { isHalfFree(it, besideList = true) })
        // The list is shut, or the phone is.
        assertEquals(emptyList<Dest>(), (free + not).filter { isHalfFree(it, besideList = false) })
    }

    @Test
    fun `it is there once the server has said how it is, where there is one, and where the buddy is not hidden`() {
        assertFalse("nobody has asked yet", buddy.gardenHere.value)
        opens(half = true)
        until("it is here") { pass(100); buddy.gardenHere.value }
        // Something is opened beside the list, and closed again: it is here still.
        buddy.offers(false)
        buddy.see(on = true)
        pass(1_000)
        assertTrue(buddy.gardenHere.value)
        shown.value = false
        until("it is hidden") { !buddy.gardenHere.value }
        shown.value = true
        until("it is here again") { buddy.gardenHere.value }
    }

    @Test
    fun `the first egg is brought to the list to the end, and is in its garden after that`() {
        first = true
        opens(half = true)
        until("it is on its way, and the garden is known") { pass(100); buddy.keeper.state.value.brings != null && buddy.garden.state.value.land != null }
        repeat(20) { pass(500); assertFalse("nothing takes its place", buddy.gardenHere.value) }
        buddy.keeper.brought()
        until("it is in its garden") { buddy.gardenHere.value }
    }

    @Test
    fun `where the server has a buddy and no garden there is none in that half`() {
        planted = false
        opens(half = true)
        until("that is known") { pass(100); buddy.garden.state.value.missing }
        assertFalse(buddy.gardenHere.value)
    }

    @Test
    fun `it is not heard there before somebody touches it`() {
        fun heard(yes: Boolean, why: String) {
            until(why) { pass(100); aloud.get() == if (yes) 1 else 0 }
            repeat(20) { pass(500); Thread.sleep(1); assertEquals(why, if (yes) 1 else 0, aloud.get()) }
        }
        buddy.heard!!.here(GardenAround(mapOf(GardenLand.HOME to 1f)))
        opens(half = true)
        heard(false, "nobody has asked for it")
        buddy.visit.guest = false
        heard(true, "it has been touched")
        // Something is opened there, and closed again.
        buddy.offers(false)
        buddy.see(on = true)
        heard(false, "it is gone")
        opens(half = true)
        heard(false, "and there once more, for nobody")
        opens(half = false)
        heard(true, "on its own tab")
    }

    @Test
    fun `petted elsewhere it does not purr there for a guest, and in its open meadow it does`() {
        opens(half = true)
        until("it is there") { buddy.keeper.state.value.sheet != null }
        scope.launch { buddy.keeper.pet() }
        until("it is petted") { sounding() }
        assertEquals(emptyList<Int>(), purrs.toList())
        until("that is over") { pass(200); !sounding() }
        buddy.see(on = true, page = true, garden = true)
        scope.launch { buddy.keeper.pet() }
        until("they pet it themselves") { purrs.size == 1 }
        until("that is over") { pass(200); !sounding() }
        moment()
        buddy.see(on = true, garden = true)
        buddy.visit.guest = false
        scope.launch { buddy.keeper.pet() }
        until("they are no guest") { purrs.size == 2 }
        until("that is over") { pass(200); !sounding() }
        moment()
        // Something is opened there: it is under its list, and as it always was.
        opens(half = true)
        buddy.offers(false)
        buddy.see(on = true)
        scope.launch { buddy.keeper.pet() }
        until("it is under its list") { purrs.size == 3 }
    }

    @Test
    fun `what it does on its own it can do as soon as it is made`() {
        // The app's own scope begins what it is given there and then.
        val failed = CopyOnWriteArrayList<Throwable>()
        val at = CoroutineScope(UnconfinedTestDispatcher(time) + SupervisorJob() + CoroutineExceptionHandler { _, e -> failed += e })
        PhoneBuddy(client, shown, flowOf(true), flowOf(null), at, now = { time.currentTime }, tunes = voice, purrs = voice, air = air)
        pass(100)
        at.cancel()
        assertEquals(emptyList<Throwable>(), failed.toList())
    }

    @Test
    fun `nobody is introduced to a guest`() {
        val garden = GardenState(garden = Garden(family = listOf(GardenKin(generation = 1, name = "Tisail"), GardenKin(generation = 2, name = "Skaii", living = true))))
        fun meets() = buddy.introduces(born = 2, garden = garden, meadow = false, inFront = true, still = false)
        opens(half = true)
        assertFalse(meets())
        buddy.visit.guest = false
        assertTrue(meets())
        opens(half = false)
        assertTrue(meets())
    }

    @Test
    fun `whoever has touched it is no guest until it is gone from the screen`() {
        opens(half = true)
        assertTrue(buddy.inHalf && buddy.visit.guest)
        buddy.visit.guest = false
        // The phone is turned, and all of the app is made once more; or its meadow is opened over it.
        buddy.see(on = false)
        opens(half = true)
        buddy.see(on = true, page = true, garden = true)
        assertFalse(buddy.visit.guest)
        // The app has been left for another one.
        buddy.closes()
        opens(half = true)
        assertTrue(buddy.visit.guest)
        // The phone has been folded in between: it was not there.
        buddy.visit.guest = false
        buddy.offers(false)
        opens(half = true)
        assertTrue(buddy.visit.guest)
        // On its own tab they have gone to it, and nobody makes a guest of them there.
        opens(half = false)
        buddy.closes()
        assertFalse(buddy.visit.guest || buddy.inHalf)
    }

    @Test
    fun `whoever has left something open there is no guest as the app comes back, and the key that goes back still closes it`() {
        val visit = buddy.visit
        for ((what, opened) in mapOf<String, () -> Unit>("its diary" to { visit.read() }, "its bubbles" to { visit.show(GardenCard.Home) }, "a house" to { visit.goInto("library") })) {
            opens(half = true)
            visit.guest = false
            opened()
            repeat(2) {
                buddy.closes()
                opens(half = true)
                assertFalse(what, visit.guest)
            }
            assertTrue(what, visit.goesBack && visit.back() && !visit.goesBack)
            buddy.closes()
            assertTrue("nothing is open any more", visit.guest)
            // Whoever has not touched it is a guest there with that as well: it is open from when they were on its tab.
            opened()
            buddy.closes()
            assertTrue(what, visit.guest)
            visit.back()
        }
    }

    @Test
    fun `its idea is there once each time the app is opened, and not each time that half is free`() {
        val visit = buddy.visit
        fun call(name: String, vararg with: Any?) = visit.javaClass.methods.first { it.name.substringBefore('$') == name && it.parameterCount == with.size }.invoke(visit, *with)
        /** It has one, and that is there for as long as it takes to see it. */
        fun asks(): Boolean { call("asks", 7L, 7L); call("comesUp", null, 7L); return visit.card == GardenCard.Idea(7) }
        fun closed() { buddy.offers(false); buddy.see(on = true) }
        opens(half = true)
        assertTrue(asks())
        closed()
        opens(half = true)
        assertFalse("it was there", visit.card != null || asks())
        // The phone is turned: that is no other time.
        buddy.offers(true)
        assertFalse(asks())
        // The app is left while something is open beside the list.
        closed()
        buddy.closes()
        opens(half = true)
        assertTrue("the app has been opened again", asks())
        closed()
        opens(half = true)
        assertFalse(asks())
    }

    private companion object {
        const val LAND = """{"key":"land","night":false,"wide":4,"tall":2,"line":1,"stand":[2,1],"ground":"#00ff00","ink":"#000000","shade":"#008800",
            "palette":{"s":"#0000ff","g":"#00ff00"},"rows":["ssss","gggg"]}"""
    }
}
