package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.GardenWork
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Landing
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenTunes
import com.silencelen.huginn.ui.buddy.GardenVisit
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The garden's place in the desktop window: its door on the rail, its header, and the way out. */
@OptIn(ExperimentalTestApi::class)
class GardenOnDesktopTest {
    private val dir: File = Files.createTempDirectory("huginn-garden").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val store = AppStore(DesktopSettings(File(dir, "settings.json")), presence, scope)

    @AfterTest
    fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private val visits = AtomicInteger()
    @Volatile private var hasGarden = true
    @Volatile private var down = false
    /** What is new, as the server says it, and what it has been told. */
    @Volatile private var news = ""
    private val told = CopyOnWriteArrayList<String>()
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport { r ->
            val of = r.url.parameters["of"]
            when {
                down -> respond("""{"error":"it is starting"}""", HttpStatusCode.ServiceUnavailable)
                r.method == HttpMethod.Post && r.url.encodedPath.endsWith("/carried") -> { told += r.url.encodedPath; news = ""; respond("""{"news":[]}""") }
                of == "work" -> respond("""{"key":"w","wide":4,"tall":2,"palette":{"h":"#20e0e0"},"rows":["hhhh","hhhh"]}""")
                r.url.encodedPath == "/v1/buddy" -> respond("""{"family":"f","hatched":true,"buddy":{"name":"Skaii","generation":1,"stage":"grown","mood":{"pose":"idle"}},"sheets":{"buddy":"idle"}}""")
                r.url.encodedPath == "/v1/garden" && hasGarden -> {
                    visits.incrementAndGet()
                    respond("""{"family":[{"generation":1,"name":"Skaii","living":true}],"news":[$news],"sheets":{"garden":"land","elders":{}},"rooms":{"library":{"wide":100,"parts":["part"],"newest":40,"end":80}}}""")
                }
                of == "garden" -> respond(picture("land", """{"of":"house","house":"library","x":30,"y":30,"wide":40,"tall":30,"door":[50,70],"flag":[50,30]}"""))
                of == "room" -> respond(picture("part", """{"of":"work","id":"w1","title":"Rain","maker":"Skaii","x":30,"y":30,"wide":20,"tall":20}"""))
                of != null -> respond(javaClass.getResource("/buddy/idle.json")!!.readText())
                else -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
            }
        },
    )
    private fun picture(key: String, place: String) = """{"key":"$key","wide":100,"tall":100,"line":70,"crown":5,"seen":[20,90],"walk":[0,100],"floor":[80,85],"stand":[10,82],
        "ground":"#208040","ink":"#ffffff","shade":"#104020","places":[$place],"palette":{"s":"#102030","g":"#208040"},"rows":[${List(100) { "\"${(if (it < 70) "s" else "g").repeat(100)}\"" }.joinToString()}]}"""

    private val keeper = BuddyKeeper(client, "desktop", now = System::currentTimeMillis)
    private val garden = GardenKeeper(client, keeper.state)

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3) }
    }

    /** What the store's own link has heard of a buddy. */
    private fun heard(available: Boolean?) {
        BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(store.buddy)
            .let { @Suppress("UNCHECKED_CAST") (it as MutableStateFlow<BuddyState>).value = BuddyState(available = available) }
    }

    @Test
    fun `it is on the rail and in the palette where there is a buddy, and moves nothing else`() {
        val without = railViews(padsAvailable = true, projectsAvailable = true, appsAvailable = true)
        val with = railViews(padsAvailable = true, projectsAvailable = true, appsAvailable = true, garden = true)
        assertEquals(without, with - View.GARDEN)
        // Below everything that was there, but for Settings, which has the foot of the rail to itself.
        assertEquals(listOf(View.STATUS, View.GARDEN, View.SETTINGS), with.takeLast(3))
        assertTrue(verbsFor(hasProjects = false, hasApps = false, hasGarden = true).any { it.label == "Garden" })
        assertFalse(verbsFor(hasProjects = true, hasApps = true).any { it.label == "Garden" })
    }

    @Test
    fun `its door is there for as long as a buddy is, and closes behind nobody`() {
        fun offered() = store.gardenOffered.value
        assertFalse(offered(), "nobody has asked yet")
        heard(true)
        until("the door") { offered() }
        // A server that is being changed, or does not say: as it was.
        heard(null)
        Thread.sleep(50)
        assertTrue(offered())
        scope.launch { store.followBuddy(keeper, garden) }
        store.openView(View.GARDEN)
        assertEquals("garden", Landing.encode(store.view.value))
        runBlocking { store.settings.setBuddyShown(false) }
        until("the way out") { store.view.value == View.CHATS }
        assertFalse(offered(), "hidden on this computer, its garden is as well")
    }

    @Test
    fun `its garden is read while somebody is in it, and it lives there and nowhere else`() {
        heard(true)
        until("the door") { store.gardenOffered.value }
        scope.launch { store.followBuddy(keeper, garden) }
        presence.setVisible(true)
        until("the buddy") { keeper.state.value.view != null }
        Thread.sleep(50)
        assertEquals(0, visits.get(), "nobody is in it")
        // Without the list, where it is at home elsewhere, it is seen here all the same.
        store.settings.setListCollapsed(true)
        store.openView(View.GARDEN)
        until("the garden") { garden.state.value.land != null }
        until("it to be seen") { store.buddyOnScreen.value }
        assertEquals("GARDEN", buddyAt().value?.toString())
        store.openView(View.STATUS)
        until("nobody to be there") { !store.buddyOnScreen.value }
        // That is known to the garden a moment later, and what was on its way until then still comes in.
        until("the garden to know that") { visited().value == false }
        Thread.sleep(50)
        val before = visits.get()
        garden.look()
        Thread.sleep(80)
        assertEquals(before, visits.get())
    }

    @Test
    fun `whenever its buddy is left for another server its garden is`() {
        // Going over is for a machine with the core on it: that it is said to both is held here.
        val store = File("src/main/kotlin/com/silencelen/huginn/desktop/AppStore.kt").readLines().map { it.trim() }
        val left = store.indices.filter { store[it] == "buddy.leave()" }
        assertEquals(1, left.size)
        for (at in left) assertEquals("garden.leave()", store[at + 1])
    }

    private fun visited() = GardenKeeper::class.java.getDeclaredField("visited").apply { isAccessible = true }.get(garden) as StateFlow<*>
    private fun buddyAt() = AppStore::class.java.getDeclaredField("buddyAt").apply { isAccessible = true }.get(store) as StateFlow<*>

    @Test
    fun `escape closes the card, or leaves the house, and then the garden`() {
        store.openView(View.SESSIONS)
        store.openView(View.GARDEN)
        store.gardenVisit.goInto("library")
        store.back()
        assertNull(store.gardenVisit.house)
        store.gardenVisit.show(GardenCard.Home)
        store.back()
        assertNull(store.gardenVisit.card)
        assertEquals(View.GARDEN, store.view.value)
        store.back()
        assertEquals(View.SESSIONS, store.view.value, "where one came from")
    }

    private fun ComposeUiTest.pass(ms: Long) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) mainClock.advanceTimeByFrame()
    }

    private fun ComposeUiTest.pane(ready: () -> Boolean) {
        presence.setVisible(true)
        heard(true)
        // Nobody can go there before it is on the rail, and whoever is there without that is led out.
        until("the door") { store.gardenOffered.value }
        store.openView(View.GARDEN)
        scope.launch { store.followBuddy(keeper, garden) }
        until("the server's answer", ready)
        mainClock.autoAdvance = false
        setContent { HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) { Box(Modifier.size(300.dp, 336.dp)) { GardenPane(store, keeper, garden) } } }
        painted()
    }

    /** The garden comes with its picture, which another thread paints. */
    private fun ComposeUiTest.painted() {
        if (garden.state.value.land != null) until("the picture") { pass(16); onAllNodesWithTag("$GARDEN_TAG.library").fetchSemanticsNodes().isNotEmpty() }
        pass(500)
    }

    @Test
    fun `its header says which house one is in, and leads out of it`() = runComposeUiTest {
        pane { garden.state.value.land != null }
        onNodeWithTag("$GARDEN_TAG.title").assertTextEquals("Garden")
        assertTrue(onAllNodesWithTag("$GARDEN_TAG.out").fetchSemanticsNodes().isEmpty())
        fun top() = onNodeWithTag(GARDEN_TAG).fetchSemanticsNode().positionInRoot.y
        val outside = top()
        onNodeWithTag("$GARDEN_TAG.library").performClick()
        pass(500)
        onNodeWithTag("$GARDEN_TAG.title").assertTextEquals("Library")
        assertEquals(outside, top(), "what is under it does not move")
        onNodeWithTag("$GARDEN_TAG.out").performClick()
        pass(500)
        onNodeWithTag("$GARDEN_TAG.title").assertTextEquals("Garden")
    }

    @Test
    fun `a tune ends when the window is minimised, or goes to the tray`() = runComposeUiTest {
        val tunes = GardenTunes(object : TunePlayer {
            override fun play(samples: ShortArray) = object : TuneRun {
                override fun heard() = 0
                override fun stop() {}
            }
        })
        GardenVisit::class.java.getDeclaredField("tunes").apply { isAccessible = true }.set(store.gardenVisit, tunes)
        pane { garden.state.value.land != null }
        runOnUiThread { tunes.play(GardenWork(id = "t1", kind = "tune", notes = List(40) { listOf(JsonPrimitive("C4"), JsonPrimitive(2)) }), scope) }
        until("it to play") { pass(16); tunes.beat == 0 }
        presence.setVisible(false)
        until("it to end") { pass(16); tunes.on == null }
    }

    @Test
    fun `what is to be seen once waits until somebody is at this computer`() = runComposeUiTest {
        news = """{"id":"w1","building":"library","carried":false}"""
        pane { garden.state.value.errand() != null }
        assertTrue(store.buddyMoves.value, "the window is there to be seen, and the buddy goes about in it")
        repeat(24) { pass(250); assertEquals(emptyList(), told.toList()) }
        presence.setFocused(true)
        until("it is carried there") { pass(16); told.toList() == listOf("/v1/garden/works/w1/carried") }
    }

    @Test
    fun `a server without a garden, and one that does not answer, say so`() = runComposeUiTest {
        hasGarden = false
        pane { garden.state.value.missing }
        onNodeWithText("No garden yet").assertExists()
        hasGarden = true
        down = true
        garden.look()
        until("no answer") { garden.state.value.away }
        pass(100)
        onNodeWithText("This server did not answer.").assertExists()
        down = false
        garden.look()
        until("the garden") { garden.state.value.land != null }
        painted()
        onNodeWithTag("$GARDEN_TAG.library").assertExists()
    }
}
