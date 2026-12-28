package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddySettings
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.desk.DeskAble
import com.silencelen.huginn.desktop.desk.DeskWords
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.buddy.BUBBLE_TAG
import com.silencelen.huginn.ui.buddy.BUDDY_SECTION_TAG
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.LocalBuddyRules
import com.silencelen.huginn.ui.buddy.RULES_TAG
import com.silencelen.huginn.ui.buddy.TOWN_FIELD_TAG
import com.silencelen.huginn.ui.settings.scopeTag
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json

/**
 * How the buddy lives with somebody at this computer: one sheet, the same on its page of the settings and over the window in its own world.
 *
 * Set `BUDDY_SHOTS=<dir>` to also write each picture as a PNG, for looking at.
 */
@OptIn(ExperimentalTestApi::class)
class HowItLivesTest {
    private val dir: File = Files.createTempDirectory("huginn-how-it-lives").toFile()
    private val file = File(dir, "settings.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val able = DeskAble.here
    private val store by lazy { AppStore(DesktopSettings(file), presence, scope).apply { says(buddy, lives) } }

    @AfterTest
    fun cleanup() {
        DeskAble.here = able
        scope.cancel()
        dir.deleteRecursively()
    }

    init { DeskAble.here = DeskAble.YES }

    @Suppress("UNCHECKED_CAST")
    private fun says(keeper: BuddyKeeper, state: BuddyState) { (BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(keeper) as MutableStateFlow<BuddyState>).value = state }
    private val idle = javaClass.getResource("/buddy/idle.json")!!.readText()
    private val oslo = BuddyPlace("Oslo", country = "Norway", north = 59.91, east = 10.75, tz = "Europe/Oslo")
    private val lives = BuddyState(
        available = true, sheet = Json { ignoreUnknownKeys = true }.decodeFromString(BuddySheet.serializer(), idle),
        view = BuddyView(family = "f1", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = "idle", mood = "content")), settings = BuddySettings(place = oslo, zone = "Europe/Oslo")),
    )

    private fun waits(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3) }
    }

    private fun ComposeUiTest.settle(ms: Long = 300) = repeat(3) { mainClock.advanceTimeBy(ms); waitForIdle() }
    private fun ComposeUiTest.until(what: String, done: () -> Boolean) { waits(what, done); settle() }

    private fun window(wide: Int = 1100, tall: Int = 760, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(Size(wide.toFloat(), tall.toFloat()), Density(1f)) { mainClock.autoAdvance = false; waits("the buddy") { store.buddyOffered.value }; block() }

    /** The window as the app makes it: something in it, and the sheet over that. */
    private fun SkikoComposeUiTest.app(dark: Boolean = true, content: @Composable () -> Unit) {
        setContent {
            HuginnTheme(darkTheme = dark, monoStyle = MonoStyleDesktop, rowMetrics = DesktopRowMetrics, rootSurface = true) {
                CompositionLocalProvider(LocalBuddyRules provides store.buddyRules) { Box(Modifier.fillMaxSize()) { content() }; BuddyRulesOnTop(store) }
            }
        }
        settle()
    }

    private fun SkikoComposeUiTest.settings(dark: Boolean = true) = app(dark) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(300.dp).fillMaxHeight().testTag("nav")) { SettingsNavPane(store, store.settingsPane) }
            Box(Modifier.weight(1f).fillMaxHeight().testTag("page")) { SettingsView(store, store.settingsPane) }
        }
    }

    private fun SkikoComposeUiTest.bubbles(vararg ids: String) {
        onNodeWithTag("$BUDDY_SECTION_TAG.pet").performMouseInput { rightClick() }
        settle()
        for (id in ids) { onNodeWithTag("$BUBBLE_TAG.$id").performClick(); settle() }
    }

    private fun ComposeUiTest.switch(id: String): SemanticsNodeInteraction = onNode(isToggleable() and hasAnyAncestor(hasTestTag(id)))
    private fun ComposeUiTest.press(id: String) { switch(id).performSemanticsAction(SemanticsActions.OnClick); settle() }
    private fun ComposeUiTest.line(id: String): String = switch(id).fetchSemanticsNode().config[SemanticsProperties.Text][1].text
    private fun ComposeUiTest.there(tag: String = RULES_TAG) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    /** What the list of the settings has under the buddy. */
    private fun ComposeUiTest.says(words: String) = onAllNodes(hasText(words) and hasAnyAncestor(hasTestTag("nav")), useUnmergedTree = true).fetchSemanticsNodes().size == 1
    /** Its rows and the headings over them, from the top, on the sheet that is there. */
    private fun ComposeUiTest.rows(): List<String> = onAllNodes(SemanticsMatcher("a row") { n -> n.config.getOrNull(SemanticsProperties.TestTag).let { it != null && (it.startsWith("buddy.") || it.startsWith("settings.scope.")) } } and hasAnyAncestor(hasTestTag(RULES_TAG)), useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] to it.positionInRoot.y }.sortedBy { it.second }.map { it.first }

    private fun SkikoComposeUiTest.shot(name: String, window: Boolean = false) {
        val to = System.getenv("BUDDY_SHOTS")?.let(::File) ?: return
        to.mkdirs()
        ImageIO.write(onAllNodes(isRoot()).let { it[if (window) 0 else it.fetchSemanticsNodes().size - 1] }.captureToImage().toAwtImage(), "png", File(to, "desk-$name.png"))
    }

    // ------------------------------------------------------------ where it is

    @Test
    fun `the bubble under the list opens it over the window, and nobody is taken to the settings`() = window {
        app { Box(Modifier.width(320.dp)) { BuddyHome(store) } }
        val at = store.view.value
        bubbles("more", "settings")
        assertTrue(there() && !store.buddyRise.up)
        assertEquals(at, store.view.value)
        assertEquals(ALL, rows())
        shot("over-list")
        press("buddy.walks")
        until("the settings file") { !DesktopSettings(file).buddyWalks.value }
        assertTrue(there(), "it stays for the next thing")
        // The last thing it is asked for takes it away, and is kept all the same.
        press("buddy.shown")
        until("the settings file") { !DesktopSettings(file).buddyShown.value }
        assertFalse(there() || store.buddyRules.open)
    }

    @Test
    fun `whoever goes somewhere else has it out of the way`() = window {
        app { }
        runOnUiThread { store.buddyRules.show() }
        settle()
        assertTrue(there())
        store.openView(View.STATUS)
        until("it to go") { !store.buddyRules.open }
        assertFalse(there())
    }

    @Test
    fun `also whoever goes to another session or another chat on the same list, but not where nothing on the screen changes`() = window {
        app { }
        fun opened() { runOnUiThread { store.buddyRules.show() }; settle(); assertTrue(there()) }
        store.openSession("one")
        settle()
        opened()
        store.openSession("two")
        until("it to go") { !there() }
        assertEquals(View.SESSIONS to "two", store.view.value to store.sessionName.value)
        store.openChat("a")
        settle()
        opened()
        store.openChat("b")
        until("it to go") { !there() }
        opened()
        store.openChat("b")
        settle()
        assertTrue(there())
    }

    @Test
    fun `the search for a town that was opened from it goes by itself, and the sheet after that`() = window {
        app { }
        runOnUiThread { store.buddyRules.show() }
        settle()
        fun last() = onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().size - 1] }
        fun escape() { onAllNodes(isFocused()).let { it[it.fetchSemanticsNodes().size - 1] }.performKeyInput { pressKey(Key.Escape) }; settle() }
        fun town() { onNodeWithTag("buddy.town").performSemanticsAction(SemanticsActions.OnClick); settle(); assertTrue(there(TOWN_FIELD_TAG)) }
        town()
        escape()
        assertEquals(false to true, there(TOWN_FIELD_TAG) to there())
        town()
        last().performMouseInput { click(Offset(4f, 4f)) }
        settle()
        assertEquals(false to true, there(TOWN_FIELD_TAG) to there())
        escape()
        assertFalse(there() || store.buddyRules.open)
    }

    @Test
    fun `the settings have the same sheet on a page of its own, and say in their list how it is`() = window {
        store.openBuddySettings()
        settings()
        assertEquals(View.SETTINGS to "buddy.shown", store.view.value to store.settingsPane.markFor("buddy"))
        assertEquals(ALL, rows())
        assertTrue(says("goes for walks, has sounds"))
        shot("settings-dark", window = true)
        press("buddy.sounds")
        press("buddy.desk")
        assertTrue(says("comes out on the desktop, no sounds"))
        press("buddy.shown")
        assertTrue(says("hidden here"))
        shot("settings-hidden", window = true)
    }

    @Test
    fun `it is paper in a light window too, and fits into a narrow one`() {
        window { store.openBuddySettings(); settings(dark = false); shot("settings-light", window = true) }
        window(640, 480) {
            app { }
            runOnUiThread { store.buddyRules.show() }
            settle()
            val sheet = onNodeWithTag(RULES_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(sheet.top >= 12 && sheet.bottom <= 468 && sheet.width <= 440, "$sheet")
            shot("over-low")
        }
    }

    // ------------------------------------------------------------ what it does

    @Test
    fun `hidden here nothing else of this computer can be changed, and the page is the way back`() = window {
        settings()
        store.openBuddySettings()
        settle()
        press("buddy.desk")
        press("buddy.shown")
        for (id in OWN - "buddy.shown") { switch(id).assertIsNotEnabled(); assertEquals(BuddyRuleWords.HIDDEN, line(id), id) }
        assertEquals(ALL, rows())
        assertTrue(there("buddy.town"), "its town is the server's")
        press("buddy.shown")
        for (id in OWN - "buddy.tells") switch(id).assertIsEnabled()
        until("the settings file") { DesktopSettings(file).buddyShown.value && DesktopSettings(file).buddyDesk.value == true }
    }

    /** Huginn core, which lets this app tell things, or does not. */
    private fun core(lets: Boolean = true) {
        scope.launch { store.coreDevice.followTells(store.buddyTells, flowOf(true), core = flowOf(!lets)) { _, _ -> lets } }
    }

    private fun ComposeUiTest.isOn(id: String) = switch(id).fetchSemanticsNode().config[SemanticsProperties.ToggleableState] == ToggleableState.On
    private fun still(on: Boolean) = store.apply { AppStore::class.java.getDeclaredField("_still").apply { isAccessible = true }.get(this).let { @Suppress("UNCHECKED_CAST") (it as MutableStateFlow<Boolean>) }.value = on }

    @Test
    fun `an egg does nothing of that yet, and its rows say when it does`() {
        says(store.buddy, lives.copy(sheet = null, egg = lives.sheet, view = BuddyView(family = "f1", hatched = false)))
        runBlocking { store.settings.setBuddyDesk(true) }
        core()
        window {
            store.openBuddySettings()
            settings()
            for (id in listOf("buddy.walks", "buddy.desk", "buddy.tells")) { switch(id).assertIsNotEnabled(); assertEquals("Once it has hatched." to false, line(id) to isOn(id), id) }
            for (id in listOf("buddy.words", "buddy.sounds")) { switch(id).assertIsEnabled(); assertTrue(isOn(id), id) }
            assertTrue(says("stays in its place, has sounds"))
            shot("egg", window = true)
            says(store.buddy, lives)
            until("it to have hatched") { line("buddy.tells") == "Where you can see it, in the place of notifications." }
            for (id in listOf("buddy.walks", "buddy.desk", "buddy.tells")) { switch(id).assertIsEnabled(); assertTrue(isOn(id), "$id is as it was set") }
        }
    }

    @Test
    fun `where nothing is to move it says that it stays where it is, and comes only to tell something`() {
        runBlocking { store.settings.setBuddyDesk(true) }
        core()
        window {
            store.openBuddySettings()
            settings()
            assertTrue(says("comes out on the desktop, has sounds"))
            still(true)
            settle()
            switch("buddy.walks").assertIsNotEnabled()
            assertEquals("It stays in its place while animations are off." to false, line("buddy.walks") to isOn("buddy.walks"))
            switch("buddy.desk").assertIsEnabled()
            assertTrue(line("buddy.desk").startsWith("With animations off it only comes to tell you who waits.") && isOn("buddy.desk"), line("buddy.desk"))
            until("that it tells them") { line("buddy.tells") == "Where you can see it, in the place of notifications." }
            assertTrue(isOn("buddy.tells") && says("comes out on the desktop, has sounds"))
            shot("still", window = true)
            press("buddy.tells")
            assertTrue(says("stays in its place, has sounds"), "it comes for nothing now")
            still(false)
            settle()
            assertTrue(isOn("buddy.walks") && says("comes out on the desktop, has sounds"))
        }
    }

    @Test
    fun `where huginn core goes on as before it does not say that the buddy tells them`() {
        runBlocking { store.settings.setBuddyDesk(true) }
        core(lets = false)
        window {
            store.openBuddySettings()
            settings()
            until("its answer") { mainClock.advanceTimeBy(100); line("buddy.tells") == "It can't here just now. Ordinary notifications tell you." }
            switch("buddy.tells").assertIsNotEnabled()
            assertFalse(isOn("buddy.tells"))
        }
    }

    @Test
    fun `while huginn core is asked nothing is said of its answer`() {
        core()
        window {
            store.openBuddySettings()
            settings()
            press("buddy.desk")
            val end = System.nanoTime() + 700_000_000
            while (System.nanoTime() < end) { assertFalse(line("buddy.tells").startsWith("It can't"), line("buddy.tells")); mainClock.advanceTimeByFrame(); Thread.sleep(3) }
            assertTrue(isOn("buddy.tells"))
        }
    }

    @Test
    fun `whether it tells you can be changed once it comes out, and says why not before`() = window {
        core()
        store.openBuddySettings()
        settings()
        switch("buddy.tells").assertIsNotEnabled()
        assertEquals("Only while it comes out on the desktop." to false, line("buddy.tells") to isOn("buddy.tells"))
        press("buddy.desk")
        switch("buddy.tells").assertIsEnabled()
        assertEquals("Where you can see it, in the place of notifications.", line("buddy.tells"))
        press("buddy.tells")
        assertEquals("Ordinary notifications tell you.", line("buddy.tells"))
        until("the settings file") { !DesktopSettings(file).buddyTells.value }
        assertEquals(true, DesktopSettings(file).buddyDesk.value, "it goes out all the same")
        runBlocking { store.settings.setNotifyEnabled(false) }
        until("that to be told") { line("buddy.tells") == "Notifications are off here." }
        switch("buddy.tells").assertIsNotEnabled()
    }

    @Test
    fun `it tells anything only while all of that is so, and goes for its strolls without`() {
        val tells = store.buddyTells.stateIn(scope, SharingStarted.Eagerly, null)
        waits("the first word") { tells.value == false }
        fun set(what: suspend DesktopSettings.() -> Unit) = runBlocking { store.settings.what() }
        set { setBuddyDesk(true) }
        waits("it to tell") { tells.value == true }
        fun turns(off: suspend DesktopSettings.() -> Unit, on: suspend DesktopSettings.() -> Unit) {
            set(off)
            waits("it to be silent") { tells.value == false }
            set(on)
            waits("it to tell again") { tells.value == true }
        }
        turns({ setBuddyTells(false) }) { setBuddyTells(true) }
        turns({ setBuddyShown(false) }) { setBuddyShown(true) }
        turns({ setNotifyEnabled(false) }) { setNotifyEnabled(true) }
        turns({ setBuddyDesk(false) }) { setBuddyDesk(true) }
        // Only what it tells is another question: it may go out as before.
        set { setBuddyTells(false) }
        waits("it to be silent") { tells.value == false }
        assertEquals(true to true, store.settings.buddyDesk.value to store.settings.buddyShown.value)
    }

    @Test
    fun `whoever has said nothing of it yet is told, and what they say is kept`() {
        file.writeText("""{"buddyDesk":true}""")
        assertTrue(DesktopSettings(file).buddyTells.value)
        runBlocking { DesktopSettings(file).setBuddyTells(false) }
        assertFalse(DesktopSettings(file).buddyTells.value)
        assertEquals(true, DesktopSettings(file).buddyDesk.value)
    }

    @Test
    fun `where it cannot go out both rows say so, each in one short line`() {
        DeskAble.here = DeskAble.WAYLAND
        window {
            store.openBuddySettings()
            settings()
            switch("buddy.desk").assertIsNotEnabled()
            switch("buddy.tells").assertIsNotEnabled()
            assertEquals(DeskWords.whyNever(DeskAble.WAYLAND), line("buddy.desk"))
        }
        assertEquals(null, DeskWords.whyNever(DeskAble.YES))
        for (able in DeskAble.entries - DeskAble.YES) DeskWords.whyNever(able)!!.let { assertTrue(it.length <= 66 && it.endsWith("."), "$able, ${it.length}: $it") }
    }

    // ------------------------------------------------------------ in its garden

    @Test
    fun `the last of the bubbles in its garden opens it there`() {
        val client = HuginnClient(
            { "http://appd.test" }, { "t" },
            transport = mockTransport("t") { r ->
                val of = r.url.parameters["of"]
                when {
                    r.url.encodedPath == "/v1/buddy" -> respond("""{"family":"f","hatched":true,"buddy":{"name":"Skaii","generation":1,"stage":"grown","mood":{"pose":"idle"}},"sheets":{"buddy":"idle"}}""")
                    r.url.encodedPath == "/v1/garden" -> respond("""{"family":[{"generation":1,"name":"Skaii","living":true}],"news":[],"sheets":{"garden":"land","elders":{}},"rooms":{"library":{"wide":100,"parts":["part"],"newest":40,"end":80}}}""")
                    of == "garden" -> respond("""{"key":"land","wide":100,"tall":100,"line":70,"crown":5,"seen":[20,90],"walk":[0,100],"floor":[80,85],"stand":[10,82],"ground":"#208040","ink":"#ffffff","shade":"#104020",
                        "places":[{"of":"house","house":"library","x":30,"y":30,"wide":40,"tall":30,"door":[50,70],"flag":[50,30]}],"palette":{"s":"#102030","g":"#208040"},"rows":[${List(100) { "\"${(if (it < 70) "s" else "g").repeat(100)}\"" }.joinToString()}]}""")
                    of != null -> respond(idle)
                    else -> respond("""{"error":"not found"}""", HttpStatusCode.NotFound)
                }
            },
        )
        val keeper = BuddyKeeper(client, "desktop", now = System::currentTimeMillis)
        val garden = GardenKeeper(client, keeper.state)
        presence.setVisible(true)
        waits("the door") { store.gardenOffered.value }
        store.openView(View.GARDEN)
        scope.launch { store.followBuddy(keeper, garden) }
        waits("the server's answer") { garden.state.value.land != null }
        window(700, 700) {
            app { GardenPane(store, keeper, garden) }
            fun until(what: String, tag: String) { val end = System.nanoTime() + 10_000_000_000; while (!there(tag)) { check(System.nanoTime() < end) { "waited 10 s for $what" }; Thread.sleep(3); mainClock.advanceTimeByFrame() } }
            until("the picture", "$GARDEN_TAG.library")
            settle()
            runOnUiThread { store.gardenVisit.show(GardenCard.Home) }
            settle()
            until("the bubbles", "$BUBBLE_TAG.more")
            onNodeWithTag("$BUBBLE_TAG.more").performClick()
            settle()
            onNodeWithTag("$BUBBLE_TAG.here.0").performClick()
            settle()
            assertTrue(store.buddyRules.open && there())
            assertEquals(View.GARDEN, store.view.value)
            assertEquals(OWN, rows().filter { it in OWN })
            shot("over-garden")
        }
    }

    private companion object {
        val OWN = listOf("buddy.shown", "buddy.walks", "buddy.desk", "buddy.tells", "buddy.words", "buddy.sounds")
        val ALL = listOf(scopeTag(SettingScope.DEVICE)) + OWN + scopeTag(SettingScope.SERVER) + "buddy.town"
    }
}
