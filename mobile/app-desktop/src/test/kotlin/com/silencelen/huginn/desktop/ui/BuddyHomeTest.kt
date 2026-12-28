package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.MockTransport
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenHouses
import com.silencelen.huginn.data.GardenKeeper
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.WatchBuddy
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.ui.settings.SettingsPaneState
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.buddy.BUBBLE_TAG
import com.silencelen.huginn.ui.buddy.BUDDY_SECTION_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.beside
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The buddy's home in the desktop window, over a stand-in for the server's side of it. */
@OptIn(ExperimentalTestApi::class)
class BuddyHomeTest {
    private val dir: File = Files.createTempDirectory("huginn-buddy-home").toFile()
    private val file = File(dir, "settings.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val presence = Presence()
    private val store = AppStore(DesktopSettings(file), presence, scope)

    @AfterTest
    fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    /** What was asked of it. That it lives by this computer's clock is told by itself. */
    private val sent = CopyOnWriteArrayList<String>()
    private var hatched = true
    private var picturesDown = false
    @Volatile private var down = false
    /** It answers about a treat no sooner than this is done. */
    @Volatile private var answers: Job = Job().apply { complete() }
    private var generation = 1
    private var family = "f1"
    /** An old one's egg. */
    private var laid = false
    /** Why it feels as it does. */
    private var why = ""
    /** What it has just said. */
    private var said: String? = null
    /** Huginn has not brought the first egg yet. */
    private var comes = false
    private fun small(name: String, vararg clips: String) = """{"key":"$name","size":8,"palette":{"a":"#c04040"},"frames":[[${List(8) { "\"aaaaaaaa\"" }.joinToString()}]],
        "clips":{${clips.joinToString { "\"$it\":[[0,200]]" }}},"foot":[4,7],"knot":[4,0]}"""
    private fun picture(name: String) = javaClass.getResource("/buddy/$name.json")!!.readText()
    private fun view() = if (!hatched) """{"family":"$family","hatched":false,"canHatch":true,${if (comes) "\"comes\":{\"seq\":1}," else ""}"sheets":{"buddy":null,"egg":"egg","raven":"raven","cloth":"cloth"}}"""
    else """{"family":"$family","hatched":true,"canHatch":$laid,"egg":${if (laid) """{"laidAt":5}""" else "null"},
        "lines":[${said?.let { """{"seq":1,"at":${System.currentTimeMillis()},"text":"$it"}""" }.orEmpty()}],
        "buddy":{"name":"${if (generation == 1) "Skaii" else "Murrel"}","generation":$generation,"stage":"grown","mood":{"pose":"idle","mood":"content","energy":64,"why":"$why"}},
        "sheets":{"buddy":"idle","egg":${if (laid) "\"egg\"" else "null"}},"warnings":{"snack":null,"meal":"This meal uses Sonnet time.","feast":"This feast uses Opus time."}}"""

    private val keeper = BuddyKeeper(
        HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" },
            transport = MockTransport("test-token") { r ->
                val p = r.url.encodedPath
                if (r.method.value == "POST" && p != "/v1/buddy/settings") sent += "$p ${(r.body as? TextContent)?.text}"
                when (p) {
                    "/v1/buddy/sheet" -> when {
                        r.url.parameters["of"] == "egg" -> respond(picture("egg"))
                        r.url.parameters["of"] == "raven" -> respond(small("raven", "now", "flies", "bows"))
                        r.url.parameters["of"] == "cloth" -> respond(small("cloth", "now", "empty"))
                        picturesDown -> respond("""{"error":"no"}""", HttpStatusCode.InternalServerError)
                        else -> respond(picture("idle"))
                    }
                    "/v1/buddy/treat" -> {
                        answers.join()
                        if (down) respond("""{"error":"it is starting"}""", HttpStatusCode.ServiceUnavailable) else respond("""{"treat":{"seq":1,"size":"feast","state":"cooking","at":1}}""", HttpStatusCode.Accepted)
                    }
                    "/v1/buddy/hatch" -> { if (hatched) generation++; hatched = true; laid = false; respond(view()) }
                    "/v1/buddy/came" -> { comes = false; respond(view()) }
                    "/v1/buddy" -> if (down) respond("""{"error":"it is starting"}""", HttpStatusCode.ServiceUnavailable) else respond(view())
                    else -> respond(view())
                }
            },
        ),
        "desktop", now = System::currentTimeMillis,
    )

    /** How many times the list over it has been pressed. */
    private var pressed = 0
    private var height by mutableStateOf(700.dp)

    /** The section keeps a clock of its own, so the test clock is never idle: frames are stepped by hand. */
    private fun ComposeUiTest.show(looks: @Composable () -> Unit = {}) {
        runBlocking { keeper.refresh() }
        mainClock.autoAdvance = false
        setContent {
            looks()
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) { Box(Modifier.size(320.dp, height)) { BuddyHome(store, Modifier.fillMaxSize(), keeper) { Text("Sessions", Modifier.testTag("list").clickable { pressed++ }) } } }
        }
        settle()
    }

    /** Long enough for a menu or a dialog to open or go. Such a thing begins to move only once somebody has looked at it. */
    private fun ComposeUiTest.settle() = repeat(3) { mainClock.advanceTimeBy(300); waitForIdle() }

    /** So much time picture by picture, for what goes on only with each of them: one long step is one picture. */
    private fun ComposeUiTest.pass(ms: Long) = repeat((ms / 16).toInt()) { mainClock.advanceTimeByFrame() }

    /** Waits in real time for something done on the app's own threads, then lets it reach the screen. */
    private fun ComposeUiTest.until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "waited 5 s for $what" }
            Thread.sleep(5)
        }
        settle()
    }

    /** The bubbles come up with the other button of the mouse, which does not pet it, and then these are pressed, one after the other. */
    private fun ComposeUiTest.bubbles(vararg ids: String) {
        if (!store.buddyRise.up) { onNodeWithTag("$BUDDY_SECTION_TAG.pet").performMouseInput { rightClick() }; settle() }
        for (id in ids) { onNodeWithTag("$BUBBLE_TAG.$id").performClick(); settle() }
    }

    @Test
    fun `a feast says what it costs, and no yes means no feast`() = runComposeUiTest {
        show()
        bubbles("treat", "feast")
        onNodeWithText("Give Skaii a feast?").assertExists()
        onNodeWithText("This feast uses Opus time.").assertExists()
        onNodeWithText("Not now").performClick()
        settle()
        onNodeWithText("This feast uses Opus time.").assertDoesNotExist()
        assertEquals(emptyList(), sent.toList())
        bubbles("feast")
        settle()
        onNodeWithText("Give it").performClick()
        until("the treat to be sent") { sent.isNotEmpty() }
        assertEquals(listOf("""/v1/buddy/treat {"size":"feast","confirm":true}"""), sent.toList())
    }

    @Test
    fun `a treat with nothing to say is given at once`() = runComposeUiTest {
        show()
        bubbles("treat", "snack")
        until("the treat to be sent") { sent.isNotEmpty() }
        assertEquals(listOf("""/v1/buddy/treat {"size":"snack"}"""), sent.toList())
    }

    @Test
    fun `a treat that the server does not take is not taken, and that is said where every no is`() = runComposeUiTest {
        fun ComposeUiTest.told() = onAllNodesWithText("it is starting").fetchSemanticsNodes().size
        show()
        down = true
        bubbles("treat", "snack")
        until("the server's answer to be read") { settle(); told() == 1 }
        onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals("it is starting")
        assertEquals(null, store.error.value, "and not a second time over all of this")
        // Whoever goes on has read it.
        bubbles("play")
        onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals("There is no garden to play in.")
        bubbles("more")
        assertEquals(0, told())
        // With nothing round it any more the app says it as it says all else.
        val late = Job().also { answers = it }
        bubbles("back", "treat", "snack")
        store.buddyRise.close()
        late.complete()
        until("the app to say it") { store.error.value == "it is starting" }
        settle()
        assertEquals(0, told())
    }

    @Test
    fun `its things are all there also when the server is slow to say which it has`() = runComposeUiTest {
        garden()
        show()
        bubbles("things")
        val before = onNodeWithTag("$BUBBLE_TAG.diary").fetchSemanticsNode().boundsInRoot
        assertEquals("It is still looking for that.", onNodeWithTag("$BUBBLE_TAG.library").fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null })
        GardenKeeper::class.java.getDeclaredField("_houses").apply { isAccessible = true }.get(store.garden)
            .let { @Suppress("UNCHECKED_CAST") (it as MutableStateFlow<GardenHouses?>).value = GardenHouses("f1", setOf("library")) }
        settle()
        fun says(id: String) = onNodeWithTag("$BUBBLE_TAG.$id").fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
        assertEquals(null to "It has nothing to show yet.", says("library") to says("music-hall"))
        assertEquals(before.center.x, onNodeWithTag("$BUBBLE_TAG.diary").fetchSemanticsNode().boundsInRoot.center.x, "nothing moves under somebody's hand")
        // The next time there is only what it has.
        bubbles("back", "things")
        onNodeWithTag("$BUBBLE_TAG.music-hall").assertDoesNotExist()
        bubbles("library")
        assertEquals(View.GARDEN, store.view.value)
    }

    @Test
    fun `its words can be hidden on this computer, and shown again`() = runComposeUiTest {
        said = "Seven commits today."
        show()
        onNodeWithText("Seven commits today.").assertExists()
        runBlocking { store.settings.setBuddyTalks(false) }
        until("it to be told") { !store.settings.buddyTalks.value }
        onNodeWithText("Seven commits today.").assertDoesNotExist()
        onNodeWithText("Skaii").assertExists()
        runBlocking { store.settings.setBuddyTalks(true) }
        until("it to be told") { store.settings.buddyTalks.value }
        onNodeWithText("Seven commits today.").assertExists()
        assertEquals(emptyList(), sent.toList(), "the server goes on as before")
    }

    @Test
    fun `one of the bubbles leads to its settings, where all that is this computer's can be turned off and on`() = runComposeUiTest {
        garden()
        show()
        bubbles("more", "settings")
        assertEquals(View.SETTINGS, store.view.value)
        assertEquals("buddy.shown", store.settingsPane.markFor("buddy"))
        assertTrue(!store.buddyRise.up)
        assertEquals(emptyList(), sent.toList())
    }

    @Test
    fun `in the settings each of those is a switch, kept on this computer`() = runComposeUiTest {
        mainClock.autoAdvance = false
        garden()
        setContent { HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) { Box(Modifier.size(700.dp, 700.dp)) { SettingsView(store, SettingsPaneState(initial = "buddy") { }) } } }
        settle()
        fun flips(row: String, is_: (DesktopSettings) -> Boolean) {
            val was = is_(store.settings)
            for (want in listOf(!was, was)) {
                // The page is longer than its window, and those further down are out of view.
                onNode(isToggleable() and hasAnyAncestor(hasTestTag(row))).performSemanticsAction(SemanticsActions.OnClick)
                until("$row in the settings file") { is_(DesktopSettings(file)) == want }
                assertEquals(want, is_(store.settings), row)
            }
        }
        flips("buddy.walks") { it.buddyWalks.value }
        flips("buddy.words") { it.buddyTalks.value }
        flips("buddy.sounds") { it.buddySounds.value }
        flips("buddy.shown") { it.buddyShown.value }
    }

    /** Its server has a garden. */
    private fun garden() {
        BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(store.buddy)
            .let { @Suppress("UNCHECKED_CAST") (it as MutableStateFlow<BuddyState>).value = BuddyState(available = true) }
        val end = System.currentTimeMillis() + 5_000
        while (!store.gardenOffered.value) { check(System.currentTimeMillis() < end) { "waited 5 s for the garden to be offered" }; Thread.sleep(5) }
    }

    @Test
    fun `whoever wants to play is taken to its garden`() = runComposeUiTest {
        show()
        // Where there is none to go to nobody is offered the way there, and a press on a game or on its things is told why nothing comes of it.
        bubbles()
        onNodeWithTag("$BUBBLE_TAG.garden").assertDoesNotExist()
        for ((id, why) in listOf("play" to "There is no garden to play in.", "things" to "It has nothing to show yet.")) {
            bubbles(id)
            onNodeWithTag("$BUBBLE_TAG.play").assertExists()
            onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals(why)
        }
        bubbles("more", "poke")
        until("the poke to be sent") { sent.toList() == listOf("/v1/buddy/poke {}") }
        store.buddyRise.close()
        settle()
        garden()
        settle()
        bubbles("play", "hide")
        assertEquals(View.GARDEN, store.view.value)
        assertTrue(!store.buddyRise.up)
    }

    @Test
    fun `a press on it pets it, and the bubbles come up over the list, which steps back`() = runComposeUiTest {
        garden()
        show()
        onNodeWithTag("$BUDDY_SECTION_TAG.pet").performClick()
        until("the pet to be sent") { sent.any { it.startsWith("/v1/buddy/pet") } }
        val six = listOf("play", "treat", "clothes", "things", "more", "garden")
        for (id in six) onNodeWithTag("$BUBBLE_TAG.$id").assertExists()
        // They stand over the list and beside the buddy, all of them in the pane and none on another.
        val boxes = six.map { onNodeWithTag("$BUBBLE_TAG.$it").fetchSemanticsNode().boundsInRoot }
        val pane = onRoot().fetchSemanticsNode().boundsInRoot.let { with(density) { it.copy(right = it.left + 320.dp.toPx(), bottom = it.top + 700.dp.toPx()) } }
        val itself = onNodeWithTag("$BUDDY_SECTION_TAG.pet").fetchSemanticsNode().boundsInRoot
        for ((n, it) in boxes.withIndex()) {
            assertTrue(it.left >= pane.left && it.right <= pane.right && it.top >= pane.top && it.bottom <= pane.bottom, "${six[n]} at $it")
            assertTrue(!it.overlaps(itself), "${six[n]} is over it")
            for (k in 0 until n) assertTrue(!it.overlaps(boxes[k]), "${six[n]} is over ${six[k]}")
        }
        // A press on the list is one beside them, and nothing in there is opened by it.
        onNodeWithTag("list", useUnmergedTree = true).performClick()
        settle()
        for (id in six) onNodeWithTag("$BUBBLE_TAG.$id").assertDoesNotExist()
        assertEquals(0, pressed)
        onNodeWithTag("list").performClick()
        assertEquals(1, pressed)
    }

    @Test
    fun `whoever turns to another list, or to what is beside this one, has no bubbles over that`() = runComposeUiTest {
        garden()
        store.openView(View.CHATS)
        runBlocking { keeper.refresh() }
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) {
                Row(Modifier.size(500.dp, 700.dp).beside(store.buddyRise)) {
                    Box(Modifier.width(100.dp).fillMaxHeight().testTag("beside").clickable { pressed++ })
                    BuddyHome(store, Modifier.width(320.dp), keeper) { Text("Sessions", Modifier.testTag("list")) }
                }
            }
        }
        settle()
        bubbles("treat")
        assertTrue(store.buddyRise.up, "a press on one of them is none beside them")
        // What is pressed there does what it does.
        onNodeWithTag("beside").performClick()
        settle()
        assertTrue(!store.buddyRise.up)
        assertEquals(1, pressed)
        bubbles("treat")
        store.openView(View.SESSIONS)
        until("the other list") { store.view.value == View.SESSIONS }
        assertTrue(!store.buddyRise.up)
        onNodeWithTag("$BUBBLE_TAG.snack").assertDoesNotExist()
    }

    @Test
    fun `however many there are, and also in a low window, none of them lies on what it says`() = runComposeUiTest {
        garden()
        said = "Seven commits today."
        show()
        for (tall in listOf(700, 420)) {
            height = tall.dp
            settle()
            val says = onNodeWithTag("$BUDDY_SECTION_TAG.said").fetchSemanticsNode().boundsInRoot
            for ((part, ids) in listOf(null to listOf("play", "treat", "clothes", "things", "more", "garden"), "treat" to listOf("back", "snack", "meal", "feast"))) {
                if (part == null) bubbles() else bubbles(part)
                for (id in ids) {
                    val it = onNodeWithTag("$BUBBLE_TAG.$id").fetchSemanticsNode().boundsInRoot
                    assertTrue(it.top >= 0 && !it.overlaps(says), "$id at $it lies on what it says at $says, $tall high")
                }
            }
            store.buddyRise.close()
            settle()
        }
    }

    @Test
    fun `while a price is asked over its head, what it says itself waits, and nothing moves for that`() = runComposeUiTest {
        said = "Seven commits today."
        show()
        fun places() = onNodeWithTag("$BUDDY_SECTION_TAG.pet").fetchSemanticsNode().boundsInRoot to onNodeWithTag("list", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val before = places()
        bubbles("treat", "feast")
        onNodeWithText("This feast uses Opus time.").assertIsDisplayed()
        onNodeWithTag("$BUDDY_SECTION_TAG.said").assertIsNotDisplayed()
        assertEquals(before, places())
        onNodeWithText("Not now").performClick()
        settle()
        onNodeWithTag("$BUDDY_SECTION_TAG.said").assertIsDisplayed()
    }

    @Test
    fun `one of the bubbles leads into its garden, and others to its things in there`() = runComposeUiTest {
        garden()
        show()
        bubbles("garden")
        assertEquals(View.GARDEN, store.view.value)
        store.openView(View.SESSIONS)
        bubbles("things", "diary")
        assertEquals(View.GARDEN to GardenCard.Diary, store.view.value to store.gardenVisit.card)
    }

    @Test
    fun `Escape goes back to the first ones, and then they are gone, before anything else in the window hears of it`() = runComposeUiTest {
        garden()
        show()
        store.openView(View.ROUNDS)
        bubbles("treat")
        onNodeWithTag("$BUBBLE_TAG.feast").assertExists()
        store.back()
        settle()
        onNodeWithTag("$BUBBLE_TAG.feast").assertDoesNotExist()
        onNodeWithTag("$BUBBLE_TAG.treat").assertExists()
        store.back()
        settle()
        onNodeWithTag("$BUBBLE_TAG.treat").assertDoesNotExist()
        assertEquals(View.ROUNDS, store.view.value)
        store.back()
        assertEquals(View.CHATS, store.view.value)
        // And a price that stands there is a no first.
        bubbles("treat", "feast")
        store.back()
        settle()
        onNodeWithText("This feast uses Opus time.").assertDoesNotExist()
        onNodeWithTag("$BUBBLE_TAG.feast").assertExists()
        assertEquals(emptyList(), sent.toList())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `the keyboard calls for them, goes round them, and is back at the buddy after them`() = runComposeUiTest {
        garden()
        lateinit var keys: InputModeManager
        show { keys = LocalInputModeManager.current }
        runOnIdle { keys.requestInputMode(InputMode.Keyboard) }
        val it = onNodeWithTag("$BUDDY_SECTION_TAG.pet")
        it.requestFocus()
        it.performKeyInput { pressKey(Key.Enter) }
        settle()
        onNodeWithTag("$BUBBLE_TAG.play").assertIsFocused()
        onNodeWithTag("$BUBBLE_TAG.play").performKeyInput { pressKey(Key.DirectionRight) }
        settle()
        onNodeWithTag("$BUBBLE_TAG.treat").assertIsFocused()
        onNodeWithTag("$BUBBLE_TAG.treat").performKeyInput { pressKey(Key.Escape) }
        settle()
        onNodeWithTag("$BUBBLE_TAG.treat").assertDoesNotExist()
        it.assertIsFocused()
    }

    @Test
    fun `whoever points at it is told how it is, and why`() = runComposeUiTest {
        why = "context-full"
        show()
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Skaii")
        onNodeWithTag("$BUDDY_SECTION_TAG.state").assertDoesNotExist()
        val list = onNodeWithTag("list").fetchSemanticsNode().boundsInRoot
        onNodeWithTag("$BUDDY_SECTION_TAG.pet").performMouseInput { moveTo(center) }
        settle()
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Skaii is calm")
        onNodeWithTag("$BUDDY_SECTION_TAG.state").assertTextEquals("A session is almost full. 64% of the plan is left.")
        assertEquals(list, onNodeWithTag("list").fetchSemanticsNode().boundsInRoot, "nothing moves for that")
        onNodeWithTag("list").performMouseInput { moveTo(center) }
        settle()
        onNodeWithTag("$BUDDY_SECTION_TAG.name").assertTextEquals("Skaii")
    }

    @Test
    fun `the first egg is brought once somebody sits at this computer`() = runComposeUiTest {
        hatched = false
        comes = true
        presence.setVisible(true)
        until("the window to be there") { store.buddyMoves.value }
        show()
        pass(20_000)
        assertEquals(emptyList(), sent.toList(), "nobody has seen it")
        onAllNodesWithTag("$BUDDY_SECTION_TAG.hatch").assertCountEquals(0)
        presence.setFocused(true)
        settle()
        pass(15_000)
        until("the server to hear of it") { sent.toList() == listOf("/v1/buddy/came {}") }
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").assertExists()
    }

    @Test
    fun `not now puts the egg away on this computer, and it stays away`() = runComposeUiTest {
        hatched = false
        show()
        onNodeWithTag("$BUDDY_SECTION_TAG.notNow").performClick()
        until("the buddy to be hidden") { !store.settings.buddyShown.value }
        onAllNodesWithTag(BUDDY_SECTION_TAG).assertCountEquals(0)
        assertEquals(emptyList(), sent.toList())
        until("the settings file") { !DesktopSettings(file).buddyShown.value }
        // And Settings has the way back, though nothing has asked the server about it here.
        until("the switch") { store.buddyOffered.value }
        runBlocking { store.settings.setBuddyShown(true) }
        settle()
        onAllNodesWithTag(BUDDY_SECTION_TAG).assertCountEquals(1)
        // It stays in reach of the hand that has just turned it on.
        Thread.sleep(100)
        assertTrue(store.buddyOffered.value)
    }

    @Test
    fun `an old buddy's egg hatches only after a yes, for the one that would leave`() = runComposeUiTest {
        laid = true
        show()
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick()
        settle()
        onNodeWithText("Skaii moves to the garden for good", substring = true).assertExists()
        onNodeWithText("Not now").performClick()
        settle()
        onNodeWithText("Hatch the egg?").assertDoesNotExist()
        assertEquals(emptyList(), sent.toList())
        // Asked again, and meanwhile it hatches on another device: there is nobody left to ask about.
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick()
        settle()
        onNodeWithText("Hatch the egg?").assertExists()
        generation = 2
        laid = false
        runBlocking { keeper.refresh() }
        settle()
        onNodeWithText("Hatch the egg?").assertDoesNotExist()
        // The next one grows old and lays its own: the old question does not come back by itself.
        laid = true
        runBlocking { keeper.refresh() }
        settle()
        onNodeWithText("Hatch the egg?").assertDoesNotExist()
        keeper.acted(keeper.state.value.act?.id ?: 0)
        settle()
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick()
        settle()
        onNodeWithText("Murrel moves to the garden for good", substring = true).assertExists()
        // The button and the dialog's own answer say the same; the dialog's is the one on top.
        onAllNodesWithText("Hatch it").onLast().performClick()
        until("the hatch to be sent") { sent.isNotEmpty() }
        assertEquals(listOf("/v1/buddy/hatch"), sent.map { it.substringBefore(' ') })
        until("the next one") { keeper.state.value.view?.buddy?.generation == 3 }
    }

    @Test
    fun `what was asked about one server's buddy is not asked about the next one's`() = runComposeUiTest {
        laid = true
        show()
        for (question in listOf<Pair<() -> Unit, String>>(
            { onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick(); settle() } to "Hatch the egg?", { bubbles("treat", "feast") } to "Give Skaii a feast?",
        )) {
            question.first()
            onNodeWithText(question.second).assertExists()
            // The same place answers as another server, whose buddy is as many generations on.
            family = "f2"
            runBlocking { keeper.refresh() }
            settle()
            onNodeWithText(question.second).assertDoesNotExist()
            family = "f1"
            runBlocking { keeper.refresh() }
            settle()
            onNodeWithText(question.second).assertDoesNotExist()
        }
        assertEquals(emptyList(), sent.toList())
    }

    @Test
    fun `an old buddy whose picture did not come leaves no egg to press in its place`() = runComposeUiTest {
        laid = true
        picturesDown = true
        show()
        assertEquals("egg", keeper.state.value.egg?.let { "egg" })
        onAllNodesWithTag(BUDDY_SECTION_TAG).assertCountEquals(0)
        onNodeWithText("Hatch it").assertDoesNotExist()
    }

    @Test
    fun `an egg that opens here stays until the end, also when the next picture is late`() = runComposeUiTest {
        hatched = false
        presence.setVisible(true)
        until("the buddy to be on screen") { store.buddyOnScreen.value }
        show()
        picturesDown = true
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick()
        until("the egg to open") { keeper.state.value.act != null }
        assertEquals(null, keeper.state.value.sheet)
        onNodeWithText(BuddyWords.HATCHING).assertExists()
    }

    @Test
    fun `Settings has the switch where there is a buddy, and not where there is none`() {
        val state = BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(store.buddy)
        @Suppress("UNCHECKED_CAST")
        fun answered(available: Boolean?) { (state as MutableStateFlow<BuddyState>).value = BuddyState(available = available) }
        fun offered(want: Boolean, why: String) {
            val end = System.currentTimeMillis() + 5_000
            while (store.buddyOffered.value != want && System.currentTimeMillis() < end) Thread.sleep(2)
            assertEquals(want, store.buddyOffered.value, why)
        }
        offered(false, "nothing is known yet")
        // The list may have been folded since the start, and then nobody has asked: the watch says it.
        store.buddy.onDigest(WatchBuddy(name = "Skaii"))
        offered(true, "the watch speaks of one")
        answered(false)
        offered(false, "it has none after all")
        answered(true)
        offered(true, "it has one")
        answered(false)
        offered(false, "it has none")
        runBlocking { store.settings.setBuddyShown(false) }
        offered(true, "hidden: the way back")
        runBlocking { store.settings.setBuddyShown(true) }
        offered(false, "shown again, and there is none")
    }

    @Test
    fun `it is on screen only where and while it can be seen here`() {
        fun until(want: Boolean, why: String) {
            val end = System.currentTimeMillis() + 5_000
            while (store.buddyOnScreen.value != want && System.currentTimeMillis() < end) Thread.sleep(2)
            assertEquals(want, store.buddyOnScreen.value, why)
        }
        store.openView(View.SESSIONS)
        store.noteFrameWidth(1400f)
        until(false, "in the tray")
        presence.setVisible(true)
        until(true, "in a window with its list open")
        store.openView(View.ROUNDS)
        until(false, "on a page without a list")
        store.openView(View.CHATS)
        until(true, "back at a list")
        store.toggleList()
        until(false, "the list folded away")
        store.toggleList()
        until(true, "the list unfolded")
        store.noteFrameWidth(500f)
        until(false, "a window too narrow for the list")
        store.toggleList()
        until(true, "the list asked for in it")
        runBlocking { store.settings.setBuddyShown(false) }
        until(false, "hidden on this computer")
        runBlocking { store.settings.setBuddyShown(true) }
        until(true, "shown again")
        presence.setVisible(false)
        until(false, "in the tray again")
    }

    @Test
    fun `a window that nobody is at visits nobody`() {
        @Suppress("UNCHECKED_CAST")
        val there = BuddyKeeper::class.java.getDeclaredField("present").apply { isAccessible = true }.get(store.buddy) as () -> Boolean
        presence.setVisible(true)
        assertEquals(false, there(), "open, and never looked at")
        presence.setFocused(true)
        assertEquals(true, there())
        presence.setVisible(false)
        assertEquals(false, there())
    }

    @Test
    fun `as soon as the server is back after an outage the buddy is looked at again`() {
        fun until(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 5_000
            while (!done()) { check(System.currentTimeMillis() < end) { "waited 5 s for $what" }; Thread.sleep(5) }
        }
        down = true
        store.openView(View.SESSIONS)
        store.noteFrameWidth(1400f)
        presence.setVisible(true)
        scope.launch { store.followBuddy(keeper) }
        val failed = BuddyKeeper::class.java.getDeclaredField("failed").apply { isAccessible = true }.get(keeper) as MutableStateFlow<*>
        until("a read that fails") { failed.value.toString().startsWith("Failed(times=1,") }
        down = false
        // By the clock the next read is fifteen seconds away.
        @Suppress("UNCHECKED_CAST")
        (AppStore::class.java.getDeclaredField("_watchConnected").apply { isAccessible = true }.get(store) as MutableStateFlow<Boolean>).value = true
        until("the buddy") { keeper.state.value.sheet != null }
    }

    @Test
    fun `quiet for today ends at midnight here`() {
        assertEquals(24 * 60, minutesLeftToday(LocalDateTime.of(2026, 12, 23, 0, 0)))
        assertEquals(90, minutesLeftToday(LocalDateTime.of(2026, 12, 23, 22, 30)))
        assertEquals(1, minutesLeftToday(LocalDateTime.of(2026, 12, 23, 23, 59, 40)))
    }

    // ------------------------------------------------------------ what lies under them

    private val rows = IntArray(12)
    private var wide by mutableStateOf(320)
    private fun opened() = rows.withIndex().filter { it.value > 0 }.map { "row ${it.index}, ${it.value} times" }
    @OptIn(ExperimentalComposeUiApi::class)
    private fun ComposeUiTest.showRows(withGarden: Boolean = true): InputModeManager {
        runBlocking { keeper.refresh() }
        if (withGarden) garden()
        mainClock.autoAdvance = false
        lateinit var keys: InputModeManager
        setContent {
            keys = LocalInputModeManager.current
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) {
                Box(Modifier.size(wide.dp, height).testTag("all").beside(store.buddyRise)) {
                    BuddyHome(store, Modifier.fillMaxSize(), keeper) {
                        Column(Modifier.fillMaxSize()) { for (n in rows.indices) Box(Modifier.fillMaxWidth().height(48.dp).testTag("row$n").clickable { rows[n]++ }) { Text("Session $n") } }
                    }
                }
            }
        }
        settle()
        return keys
    }
    private fun ComposeUiTest.middle(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center

    /** Two clicks of a hand at one place, so long from the first one going down to the second one. */
    private fun ComposeUiTest.twice(at: Offset, apart: Long = 160) {
        val all = onNodeWithTag("all")
        all.performMouseInput { moveTo(at); press() }
        pass(48)
        all.performMouseInput { release() }
        pass(apart - 48)
        all.performMouseInput { press() }
        pass(48)
        all.performMouseInput { release() }
        settle()
    }
    private fun ComposeUiTest.click(tag: String) { onNodeWithTag("all").performMouseInput { click(middle(tag)) }; settle() }
    private fun ComposeUiTest.asked() = onAllNodesWithTag("$BUDDY_SECTION_TAG.asked").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `the second of two clicks on one that puts them away opens nothing in the list`() = runComposeUiTest {
        showRows()
        bubbles("play")
        twice(middle("$BUBBLE_TAG.hide"))
        assertEquals(View.GARDEN to emptyList(), store.view.value to opened())
        store.openView(View.SESSIONS)
        until("the list again") { store.view.value == View.SESSIONS }
        bubbles("more")
        twice(middle("$BUBBLE_TAG.quiet"))
        until("quiet") { sent.any { "hush" in it } }
        assertEquals(false to emptyList(), store.buddyRise.up to opened())
        // One beside them, and a no to what is asked.
        bubbles()
        twice(middle("row0"))
        assertEquals(false to emptyList(), store.buddyRise.up to opened())
        bubbles("treat", "feast")
        twice(middle("garden.question.no"))
        assertEquals(Triple(false, true, emptyList()), Triple(asked(), store.buddyRise.up, opened()))
        assertTrue(sent.none { "treat" in it })
        store.buddyRise.close()
        settle()
        // Each of two that are not at once counts, and so does each where nothing was over the list.
        twice(middle("row3"))
        assertEquals(listOf("row 3, 2 times"), opened())
        bubbles()
        twice(middle("row4"), apart = 700)
        assertEquals(listOf("row 3, 2 times", "row 4, 1 times"), opened())
    }

    @Test
    fun `while something is asked the list is out of reach, and a press beside that is a no`() = runComposeUiTest {
        showRows()
        bubbles("treat", "feast")
        assertTrue(asked())
        click("row1")
        assertEquals(Triple(false, true, emptyList()), Triple(asked(), store.buddyRise.up, opened()))
        onNodeWithTag("$BUBBLE_TAG.feast").assertExists()
        // Another list is a no as well, and there is nothing of it over that.
        bubbles("feast")
        assertTrue(asked())
        store.openView(View.CHATS)
        until("the chats") { store.view.value == View.CHATS }
        assertEquals(false to false, asked() to store.buddyRise.up)
        store.openView(View.SESSIONS)
        until("the list again") { store.view.value == View.SESSIONS }
        assertEquals(false to false, asked() to store.buddyRise.up)
        assertTrue(sent.none { "treat" in it })
        click("row1")
        assertEquals(listOf("row 1, 1 times"), opened())
    }

    @Test
    fun `the same is true of what is asked where no bubbles were up`() = runComposeUiTest {
        laid = true
        showRows()
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick()
        settle()
        assertTrue(asked())
        click("row1")
        assertEquals(Triple(false, false, emptyList()), Triple(asked(), store.buddyRise.up, opened()))
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").performClick()
        settle()
        twice(middle("garden.question.no"))
        assertEquals(false to emptyList(), asked() to opened())
        assertEquals(emptyList(), sent.toList())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `while they are up the keyboard goes round them, and nobody finds anything in the list`() = runComposeUiTest {
        val keys = showRows()
        runOnIdle { keys.requestInputMode(InputMode.Keyboard) }
        fun on() = onAllNodes(isFocused()).fetchSemanticsNodes().map { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null } }
        fun found() = rows.indices.count { onAllNodesWithTag("row$it").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("row2").requestFocus()
        assertEquals(12 to listOf<String?>("row2"), found() to on())
        // Somebody calls them with the mouse, and is in the list with the keyboard.
        bubbles()
        assertEquals(0, found())
        assertTrue(on().none { it != null && it.startsWith("row") }, "${on()}")
        onRoot().performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals(emptyList(), opened())
        runOnIdle { keys.requestInputMode(InputMode.Keyboard) }
        val way = List(14) { n -> onRoot().performKeyInput { if (n < 7) pressKey(Key.Tab) else withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }; settle(); on().single() }
        val ring = listOf("play", "treat", "clothes", "things", "more", "garden").map { "$BUBBLE_TAG.$it" }
        assertEquals(ring + ring.first() + (ring.reversed() + ring.last()), way)
        // The same between the two answers.
        bubbles("treat", "feast")
        assertEquals(0, found())
        val answers = List(3) { onRoot().performKeyInput { pressKey(Key.Tab) }; settle(); on().single() }
        assertEquals(listOf("garden.question.yes", "garden.question.no", "garden.question.yes"), answers)
        onRoot().performKeyInput { pressKey(Key.Escape) }
        settle()
        store.buddyRise.close()
        settle()
        assertEquals(12, found())
        assertEquals(emptyList(), opened())
    }

    @Test
    fun `a trip, an egg and a nap change nothing about where they are`() = runComposeUiTest {
        showRows()
        bubbles()
        fun ring() = onAllNodes(SemanticsMatcher("a bubble") { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("$BUBBLE_TAG.") == true }).fetchSemanticsNodes().associate { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }
        val before = ring()
        assertEquals(6, before.size)
        why = "asleep"
        laid = true
        said = "Seven commits today."
        runBlocking { keeper.refresh() }
        settle()
        onNodeWithTag("$BUDDY_SECTION_TAG.hatch").assertExists()
        assertEquals(before.keys, ring().keys)
        // In a narrow list they are all in there, and in a low window, and none of them is on another.
        for ((w, h) in listOf(220 to 700, 260 to 420, 320 to 360, 560 to 700)) {
            wide = w
            height = h.dp
            settle()
            val all = ring()
            assertEquals(before.keys, all.keys, "$w x $h")
            for ((id, it) in all) assertTrue(it.left >= 0 && it.right <= w && it.top >= -3, "$w x $h: $id at $it")
            val boxes = all.entries.toList()
            for ((n, it) in boxes.withIndex()) for (k in 0 until n) assertTrue(it.value.deflate(3f).intersect(boxes[k].value.deflate(3f)).let { on -> on.width <= 0 || on.height <= 0 }, "$w x $h: ${it.key} on ${boxes[k].key}")
        }
    }
}
