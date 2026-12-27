package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Who comes in where the buddy is, and who sees it go there: that goes by what the server had said before they opened the garden. */
@OptIn(ExperimentalTestApi::class)
class GardenFirstTimeTest {
    private val dir: File = Files.createTempDirectory("huginn-first").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val store = AppStore(DesktopSettings(File(dir, "settings.json")), presence, scope)

    @AfterTest
    fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    /** While it rains the buddy is at a window of its library. */
    @Volatile private var rains = false
    private val client = HuginnClient(
        baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
        transport = mockTransport { r ->
            val of = r.url.parameters["of"]
            when {
                r.url.encodedPath == "/v1/buddy" -> respond("""{"family":"f","hatched":true,"buddy":{"name":"Skaii","generation":1,"stage":"grown","mood":{"pose":"idle"}},"sheets":{"buddy":"idle"}}""")
                r.url.encodedPath == "/v1/garden" -> respond(
                    """{"family":[{"generation":1,"name":"Skaii","living":true}],"sheets":{"garden":"land","elders":{}},"rooms":{"library":{"wide":100,"parts":["part"],"newest":40,"end":80}}
                    ${if (rains) ""","busy":{"does":"watches","at":[50,84],"inside":{"room":"library","at":[30,82],"thinks":null}}""" else ""}}""",
                )
                of == "garden" -> respond(picture("land", """{"of":"house","house":"library","x":30,"y":30,"wide":40,"tall":30,"door":[50,69]}"""))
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
    private var open by mutableStateOf(true)

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3) }
    }
    private fun ComposeUiTest.pass(ms: Long) {
        val end = mainClock.currentTime + ms
        while (mainClock.currentTime < end) mainClock.advanceTimeByFrame()
    }
    private fun ComposeUiTest.there(what: String) = onAllNodesWithTag("$GARDEN_TAG.$what").fetchSemanticsNodes().isNotEmpty()

    /** They open the garden before this app has ever heard of it. */
    private fun ComposeUiTest.opens() {
        mainClock.autoAdvance = false
        presence.setVisible(true)
        BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(store.buddy)
            .let { @Suppress("UNCHECKED_CAST") (it as MutableStateFlow<BuddyState>).value = BuddyState(available = true) }
        until("the way there") { store.gardenOffered.value }
        store.openView(View.GARDEN)
        setContent { HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) { Box(Modifier.size(300.dp, 336.dp)) { if (open) GardenPane(store, keeper, garden) } } }
        pass(100)
        assertEquals(0, garden.state.value.reads)
        scope.launch { store.followBuddy(keeper, garden) }
        until("the picture") { pass(16); there("library") || there("room") }
        pass(500)
    }

    /** It begins to rain, and the garden has heard of that. */
    private fun ComposeUiTest.begins() {
        rains = true
        garden.look()
        until("the rain") { garden.state.value.garden!!.busy?.inside != null }
        pass(1_500)
    }

    @Test
    fun `whoever is there for the first time as it begins to rain is taken nowhere`() = runComposeUiTest {
        opens()
        assertNull(store.gardenVisit.house)
        begins()
        assertNull(store.gardenVisit.house, "it goes in, and they are out there still")
        assertTrue(there("library"))
    }

    @Test
    fun `whoever opens it for the first time while it rains comes in where it is`() = runComposeUiTest {
        rains = true
        opens()
        until("the room") { pass(16); there("room") }
        assertEquals("library", store.gardenVisit.house)
    }

    @Test
    fun `whoever comes again after it has begun comes in where it is as soon as that is known`() = runComposeUiTest {
        opens()
        store.openView(View.STATUS)
        open = false
        pass(200)
        // Nobody is there, and nothing is heard of it: what they see first is of the last time.
        rains = true
        assertNull(garden.state.value.garden!!.busy)
        open = true
        pass(100)
        store.openView(View.GARDEN)
        until("the room") { pass(16); there("room") }
        assertEquals("library", store.gardenVisit.house)
    }
}
