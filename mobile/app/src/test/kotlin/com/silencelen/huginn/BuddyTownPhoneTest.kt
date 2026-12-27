package com.silencelen.huginn

import com.silencelen.huginn.buddy.PhoneBuddy
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.Surface
import com.silencelen.huginn.ui.settings.PhoneSettingsFacts
import com.silencelen.huginn.ui.settings.phoneProbe
import io.ktor.client.engine.mock.respond
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The town of the buddy's garden in the phone's settings: when its row is there, and how long the search for one stays open. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyTownPhoneTest {
    private val time = TestCoroutineScheduler()
    private val scope = CoroutineScope(StandardTestDispatcher(time))
    private val asked = CopyOnWriteArrayList<String>()
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport { r ->
            asked += "${r.method.value} ${r.url.encodedPath}"
            respond("""{"places":[{"name":"Oslo","area":null,"country":"Norway","north":59.91,"east":10.75,"tz":"Europe/Oslo"}],"credit":[]}""")
        },
    )
    private val buddy = PhoneBuddy(client, flowOf(true), flowOf(true), flowOf(true), scope, now = { time.currentTime })

    @After fun end() = scope.cancel()

    @Test
    fun `its row is there where a town can be set`() {
        fun shown(town: Boolean?, buddy: Boolean = true) =
            SettingsCatalog.itemsOf("appearance", phoneProbe(PhoneSettingsFacts(buddyOffered = buddy, buddyTown = town)), Surface.PHONE).any { it.id == "appearance.buddy-town" }
        assertEquals(listOf(true, true, false), listOf(true, null, false).map { shown(it) })
        assertEquals(false, shown(true, buddy = false))
    }

    @Test
    fun `the search is the app's, and closed when nobody is there to look for a town any more`() {
        assertNull(buddy.town.state.value)
        buddy.town.open()
        buddy.town.type("Oslo")
        time.advanceTimeBy(1_000)
        time.runCurrent()
        val end = System.nanoTime() + 10_000_000_000
        while (buddy.town.state.value?.places == null) {
            check(System.nanoTime() < end) { "no towns within ten seconds: $asked" }
            time.runCurrent()
            Thread.sleep(2)
        }
        assertEquals("Oslo", buddy.town.state.value?.places?.single()?.name)
        // The app goes somewhere else, as from a notification.
        buddy.unasked()
        assertNull(buddy.town.state.value)
        // Another server.
        buddy.town.open()
        assertNotNull(buddy.town.state.value)
        buddy.moved()
        assertNull(buddy.town.state.value)
    }
}
