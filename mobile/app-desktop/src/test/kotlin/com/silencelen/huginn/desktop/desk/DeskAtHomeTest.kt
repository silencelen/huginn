package com.silencelen.huginn.desktop.desk

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.MockTransport
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.share.Captured
import com.silencelen.huginn.desktop.ui.BuddyHome
import com.silencelen.huginn.desktop.ui.settings.SettingsPaneState
import com.silencelen.huginn.desktop.ui.SettingsView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.DeskAsk
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskOut
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What huginn's own window has to say of the buddy's outings on the desktop. */
@OptIn(ExperimentalTestApi::class)
class DeskAtHomeTest {
    private val dir: File = Files.createTempDirectory("huginn-desk-home").toFile()
    private val file = File(dir, "settings.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val sheet = Json { ignoreUnknownKeys = true }.decodeFromString(BuddySheet.serializer(), javaClass.getResource("/buddy/idle.json")!!.readText())

    private val here = DeskAble.here

    @AfterTest
    fun cleanup() {
        DeskAble.here = here
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun store(able: DeskAble = DeskAble.YES): AppStore {
        DeskAble.here = able
        return AppStore(DesktopSettings(file), presence, scope).apply { state().value = lives() }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.flow(name: String) = generateSequence<Class<*>>(javaClass) { it.superclass }.firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == name } }
        .apply { isAccessible = true }.get(this) as MutableStateFlow<T>

    private fun AppStore.state(): MutableStateFlow<BuddyState> = buddy.flow("_state")
    private fun DeskWalk.at(): MutableStateFlow<DeskOut?> = flow("_out")

    private fun lives(stroll: Boolean = true) = BuddyState(
        available = true, sheet = sheet,
        view = BuddyView(family = "f1", hatched = true, buddy = Buddy("Skaii", 1, "grown", bornAt = System.currentTimeMillis() - 48 * 60 * 60_000L, mood = BuddyMood(pose = "idle", mood = "content", stroll = stroll))),
    )

    private val there = DeskOut(BuddySpot(5f, 5f), BuddyClips.NOW, screen = DeskScreen("one", DeskBox(0f, 0f, 100f, 100f)))

    private fun ComposeUiTest.show(store: AppStore) {
        mainClock.autoAdvance = false
        setContent { HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) { Box(Modifier.width(320.dp)) { BuddyHome(store) } } }
        settle()
    }

    private fun ComposeUiTest.settle(ms: Long = 300) = repeat(3) { mainClock.advanceTimeBy(ms); waitForIdle() }

    private fun waits(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "waited 5 s for $what" }
            Thread.sleep(5)
        }
    }

    private fun ComposeUiTest.until(what: String, done: () -> Boolean) { waits(what, done); settle() }

    private fun somebodyIsHere() { presence.setVisible(true); presence.setFocused(true) }

    private fun ComposeUiTest.asks() = onNodeWithText(DeskAsk.WORDS)

    @Test
    fun `it asks whether it may go out when somebody is here, and yes lets it`() = runComposeUiTest {
        val store = store()
        show(store)
        asks().assertDoesNotExist()
        somebodyIsHere()
        settle(50)
        asks().assertExists()
        // It has only just come up under the pointer: that press was for something else.
        onNodeWithText("Yes").performClick()
        settle()
        asks().assertExists()
        onNodeWithText("Yes").performClick()
        until("the settings file") { DesktopSettings(file).buddyDesk.value == true }
        asks().assertDoesNotExist()
    }

    @Test
    fun `no keeps it in, and it never asks on this computer again`() = runComposeUiTest {
        somebodyIsHere()
        show(store())
        settle()
        onNodeWithText("No").performClick()
        until("the settings file") { DesktopSettings(file).buddyDesk.value == false }
        asks().assertDoesNotExist()
        val later = store()
        assertFalse(later.settings.buddyDesk.value ?: true)
        assertFalse(DeskAsk.begins(later.state().value, later.settings.buddyDesk.value, able = true, here = true, nowMs = System.currentTimeMillis()))
    }

    @Test
    fun `once it has asked, that stands there until it is answered`() = runComposeUiTest {
        somebodyIsHere()
        val store = store()
        show(store)
        asks().assertExists()
        presence.setFocused(false)
        store.state().value = lives(stroll = false)
        settle()
        asks().assertExists()
    }

    @Test
    fun `where it cannot go out it asks nothing, and its menu says nothing of that`() = runComposeUiTest {
        somebodyIsHere()
        show(store(DeskAble.WAYLAND))
        asks().assertDoesNotExist()
        onNodeWithContentDescription("More for Skaii").performClick()
        settle()
        onNodeWithText("Keep it at home").assertExists()
        onNodeWithText("Let it out on the desktop").assertDoesNotExist()
    }

    private fun ComposeUiTest.pick(item: String) {
        onNodeWithContentDescription("More for Skaii").performClick()
        settle()
        onNodeWithText(item).performClick()
        settle()
    }

    @Test
    fun `its menu lets it out on the desktop, and keeps it off`() = runComposeUiTest {
        val store = store()
        show(store)
        pick("Let it out on the desktop")
        until("the settings file") { DesktopSettings(file).buddyDesk.value == true }
        pick("Keep it off the desktop")
        until("the settings file") { DesktopSettings(file).buddyDesk.value == false }
    }

    @Test
    fun `while it is out there its place in the window is empty, and says so`() = runComposeUiTest {
        val store = store()
        show(store)
        val view = store.state().value.view!!
        onNodeWithContentDescription(BuddyWords.picture(view)).assertExists()
        store.deskBuddy.walk.at().value = there
        until("it to be out") { store.deskBuddy.outside.value }
        onNodeWithContentDescription(BuddyWords.picture(view, out = true)).assertExists()
        store.deskBuddy.walk.at().value = null
        until("it to be home") { !store.deskBuddy.outside.value }
        onNodeWithContentDescription(BuddyWords.picture(view)).assertExists()
    }

    private fun ComposeUiTest.settings(store: AppStore) {
        mainClock.autoAdvance = false
        waits("the buddy's settings") { store.buddyOffered.value }
        val state = SettingsPaneState(initial = "appearance") { }
        setContent { HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) { SettingsView(store, state) } }
        settle()
    }

    @Test
    fun `the settings have a switch for it, off until somebody says yes`() = runComposeUiTest {
        val store = store()
        settings(store)
        onNodeWithTag("appearance.buddy-desk").assertExists()
        onNodeWithText(DeskWords.setting(DeskAble.YES, on = false)).assertExists()
        runBlocking { store.settings.setBuddyDesk(true) }
        settle()
        onNodeWithText(DeskWords.setting(DeskAble.YES, on = true)).assertExists()
        assertTrue("a screen you share" in DeskWords.setting(DeskAble.YES, on = true))
    }

    @Test
    fun `where it cannot go out the settings say why`() = runComposeUiTest {
        runBlocking { DesktopSettings(file).setBuddyDesk(true) }
        settings(store(DeskAble.WAYLAND))
        onNodeWithText(DeskWords.setting(DeskAble.WAYLAND, on = true)).assertExists()
        assertTrue("Wayland" in DeskWords.setting(DeskAble.WAYLAND, on = false))
    }

    @Test
    fun `the answer is kept on this computer, and there is none at first`() {
        assertNull(DesktopSettings(file).buddyDesk.value)
        for (answer in listOf(false, true)) {
            runBlocking { DesktopSettings(file).setBuddyDesk(answer) }
            assertEquals(answer, DesktopSettings(file).buddyDesk.value)
        }
    }

    @Test
    fun `huginn's window is in front while it can be seen and has the keyboard`() {
        assertFalse(presence.inFront.value)
        presence.setFocused(true)
        assertFalse(presence.inFront.value)
        presence.setVisible(true)
        assertTrue(presence.inFront.value)
        presence.setFocused(false)
        assertFalse(presence.inFront.value)
        presence.setFocused(true)
        presence.setVisible(false)
        assertFalse(presence.inFront.value)
    }

    @Test
    fun `it has its turn there while another program is in use, with a yes, unless it is hidden or its garden is on the screen`() {
        val store = store()
        val turn = store.deskBuddy.turn
        Thread.sleep(100)
        assertFalse(turn.value, "nobody has said yes")
        runBlocking { store.settings.setBuddyDesk(true) }
        waits("its turn") { turn.value }
        somebodyIsHere()
        waits("huginn's window in front") { !turn.value }
        presence.setFocused(false)
        waits("its turn") { turn.value }
        store.openView(View.GARDEN)
        waits("its garden on the screen") { !turn.value }
        store.openView(View.SESSIONS)
        waits("its turn") { turn.value }
        // Somebody else watches this screen through huginn.
        val shared: MutableStateFlow<List<Captured>> = store.shares.flow("_captures")
        shared.value = listOf(Captured("1", "a", null))
        waits("the screen to be shared") { !turn.value }
        shared.value = emptyList()
        waits("its turn") { turn.value }
        runBlocking { store.settings.setBuddyShown(false) }
        waits("it to be hidden") { !turn.value }
    }

    @Test
    fun `of the sessions that wait the one that has waited longest is opened`() {
        val store = store()
        val sessions: MutableStateFlow<List<Session>> = store.flow("_sessions")
        val host = StoreHost(store)
        sessions.value = listOf(Session("a", stateSince = 300), Session("b", stateSince = 100), Session("c", stateSince = 200), Session("d"))
        assertEquals("c", host.longest(setOf("a", "c", "d")))
        assertEquals("d", host.longest(setOf("d")), "nobody says since when")
        assertEquals("e", host.longest(setOf("e")), "the list has not come yet")
        assertNull(host.longest(emptySet()))
    }

    @Test
    fun `whether things are to move is looked up when it asks`() {
        val store = store()
        val still: MutableStateFlow<Boolean> = store.flow("_still")
        Thread.sleep(200)
        still.value = true
        runBlocking { StoreHost(store).motion() }
        assertFalse(store.still.value, "nothing here says so")
    }

    @Test
    fun `its walks in the window wait while they are the desktop's`() {
        val store = store()
        runBlocking { store.settings.setBuddyDesk(true) }
        store.openView(View.SESSIONS)
        store.noteFrameWidth(1400f)
        presence.setVisible(true)
        waits("its turn") { store.deskBuddy.turn.value && store.buddyMoves.value }
        val clock = AppStore::class.java.getDeclaredField("buddyClock").apply { isAccessible = true }.get(store) as BuddyClock
        scope.launch { store.walkBuddy() }
        Thread.sleep(300)
        assertNull(clock.nextAt, "it lives in the window")
        presence.setFocused(true)
        waits("it to live in the window again") { clock.nextAt != null }
    }

    @Test
    fun `out on the desktop it is followed, though huginn's window is in the tray`() {
        val reads = AtomicInteger()
        val store = store()
        val keeper = BuddyKeeper(
            HuginnClient(
                baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
                transport = MockTransport("test-token") { r -> if (r.url.encodedPath == "/v1/buddy") reads.incrementAndGet(); respond("""{"family":"f1","hatched":false,"sheets":{}}""") },
            ),
            "desktop", now = System::currentTimeMillis,
        )
        scope.launch { store.followBuddy(keeper) }
        Thread.sleep(300)
        assertEquals(0, reads.get())
        store.deskBuddy.walk.at().value = there
        waits("a look at it") { reads.get() > 0 }
        assertNotNull(store.deskBuddy.walk.out.value)
    }
}
