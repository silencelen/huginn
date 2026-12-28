package com.silencelen.huginn

import com.silencelen.huginn.buddy.PhoneBuddy
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.Surface
import com.silencelen.huginn.ui.settings.PhoneSettingsFacts
import com.silencelen.huginn.ui.settings.phoneProbe
import com.silencelen.huginn.ui.settings.phoneSummary
import io.ktor.client.engine.mock.respond
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the buddy lives with somebody on this phone: its page in the settings, and the sheet over the app. */
class HowItLivesPhoneTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { respond("{}") })
    private val buddy = PhoneBuddy(client, flowOf(true), flowOf(true), flowOf(true), scope, now = { 0 })

    @After fun end() = scope.cancel()

    @Test
    fun `the settings have a page of it where there is a buddy, and say in their list how it is`() {
        val facts = PhoneSettingsFacts(buddyOffered = true)
        fun rows(facts: PhoneSettingsFacts) = SettingsCatalog.itemsOf("buddy", phoneProbe(facts), Surface.PHONE).map { it.id }
        assertEquals(listOf("buddy.shown", "buddy.looks-out", "buddy.calls", "buddy.sounds", "buddy.town"), rows(facts))
        assertEquals(emptyList<String>(), rows(facts.copy(buddyOffered = false)))
        fun said(facts: PhoneSettingsFacts) = phoneSummary(SettingsCatalog.category("buddy")!!, facts)
        assertEquals("looks into conversations, has sounds", said(facts))
        assertEquals("stays on the lists, no sounds", said(facts.copy(buddyLooksOut = false, buddySounds = false)))
        assertEquals("hidden here", said(facts.copy(buddyShown = false)))
    }

    @Test
    fun `the search for a town goes with the sheet it was opened from, and stays on the page without one`() {
        buddy.rules.show()
        buddy.town.open()
        buddy.rules.close()
        assertNull(buddy.town.state.value)
        buddy.town.open()
        buddy.rules.close()
        assertTrue("no sheet was open to take it away", buddy.town.state.value != null)
    }

    /** Its widget leads into its meadow, and that comes up over whatever is open: the sheet would be there again after it. */
    @Test
    fun `whoever comes from its widget has it out of the way as well, whatever that opens`() {
        val source = File("src/main/kotlin/com/silencelen/huginn/MainActivity.kt").readText()
        val lands = source.substringAfter("    LaunchedEffect(target) {\n").substringBefore("        onTargetHandled(t)\n")
        assertTrue("\n        vm.buddy.rules.close()\n" in lands)
    }

    @Test
    fun `there is nobody to say anything of once the server has said so, and not before`() {
        val shown = MutableStateFlow(true)
        val buddy = PhoneBuddy(client, shown, flowOf(true), flowOf(true), scope, now = { 0 })
        assertFalse("nobody has asked yet", buddy.nobody.value)
        fun says(state: BuddyState) {
            @Suppress("UNCHECKED_CAST")
            (BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(buddy.keeper) as MutableStateFlow<BuddyState>).value = state
        }
        says(BuddyState(available = true))
        assertFalse(buddy.nobody.value)
        says(BuddyState(available = false))
        assertTrue(buddy.nobody.value)
        // Hidden here its page is the way back, whatever was heard of it.
        shown.value = false
        assertFalse(buddy.nobody.value)
    }

    @Test
    fun `nobody has it before them when the app is left for another server`() {
        buddy.rules.show()
        buddy.unasked()
        assertFalse(buddy.rules.open)
    }
}
