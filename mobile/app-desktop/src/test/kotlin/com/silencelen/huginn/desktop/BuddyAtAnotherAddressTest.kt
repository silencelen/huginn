package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.PinnedRoute
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.TlsPins
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app goes by another address to the same server, while that one's buddy is on the screen. */
class BuddyAtAnotherAddressTest {
    private val dir: File = Files.createTempDirectory("buddy-moves").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Takes every call and never answers one. */
    private val silent = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val settings = DesktopSettings(File(dir, "settings.json")).also {
        runBlocking {
            it.setToken("test-token")
            // One that has been proved before, as it is when its buddy is on the screen: a call to it can be cut.
            it.setTlsPins(TlsPins().withPin("test-token", "ab".repeat(32)).encode())
            it.setRouteBook(RouteBook(listOf(PinnedRoute("home", "Home", "http://127.0.0.1:${silent.localPort}", byHand = true)), "home"))
        }
    }
    private val store = AppStore(settings, Presence(), scope)

    /** What the app has seen of a buddy, without a server to have seen it on. */
    @Suppress("UNCHECKED_CAST")
    private fun seen(state: BuddyState) {
        (BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(store.buddy) as MutableStateFlow<BuddyState>).value = state
    }

    /** Which server its garden goes by, and by which of the ways to it. */
    private fun garden() = (GardenKeeper::class.java.getDeclaredField("way").apply { isAccessible = true }.get(store.garden) as MutableStateFlow<*>).value.toString()

    @AfterTest
    fun cleanup() {
        scope.cancel()
        silent.close()
        dir.deleteRecursively()
    }

    @Test
    fun `it is the same buddy, and the address before is not waited for`() = runBlocking {
        seen(BuddyState(available = true, view = BuddyView(family = "first", hatched = true)))
        val poke = async(Dispatchers.Default) { store.buddy.poke() }
        delay(300)
        assertTrue(poke.isActive, "it is still on its way")
        // Another name for the address changes nothing.
        store.renameRoute("home", "At home")
        withTimeout(30_000) { while (settings.routeBookNow().active?.name != "At home") delay(5) }
        assertTrue(poke.isActive)
        assertEquals("Way(server=0, road=0)", garden())

        // Nobody is at this one: what is shown now is what the change itself did.
        val free = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        assertNull(withTimeout(30_000) { store.useAddress("http://127.0.0.1:$free") })
        // By itself it would go on for much longer.
        assertEquals("This server did not answer", withTimeout(5_000) { poke.await() })
        assertEquals("Way(server=0, road=1)", garden())
        delay(200)
        assertEquals("first", store.buddy.state.value.view?.family)
    }
}
