package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.MockTransport
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.WatchBuddy
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.BUDDY_SECTION_TAG
import com.silencelen.huginn.ui.buddy.BuddyVerbs
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.silencelen.huginn.data.BuddyOuting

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
    private var generation = 1
    private var family = "f1"
    /** An old one's egg. */
    private var laid = false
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
        "buddy":{"name":"${if (generation == 1) "Skaii" else "Murrel"}","generation":$generation,"stage":"grown","mood":{"pose":"idle","mood":"content","energy":64}},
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
                    "/v1/buddy/treat" -> respond("""{"treat":{"seq":1,"size":"feast","state":"cooking","at":1}}""", HttpStatusCode.Accepted)
                    "/v1/buddy/hatch" -> { if (hatched) generation++; hatched = true; laid = false; respond(view()) }
                    "/v1/buddy/came" -> { comes = false; respond(view()) }
                    "/v1/buddy" -> if (down) respond("""{"error":"it is starting"}""", HttpStatusCode.ServiceUnavailable) else respond(view())
                    else -> respond(view())
                }
            },
        ),
        "desktop", now = System::currentTimeMillis,
    )

    /** The section keeps a clock of its own, so the test clock is never idle: frames are stepped by hand. */
    private fun ComposeUiTest.show() {
        runBlocking { keeper.refresh() }
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop) { Box(Modifier.width(320.dp)) { BuddyHome(store, keeper = keeper) } }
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

    private fun ComposeUiTest.pick(item: String) {
        onNodeWithContentDescription("More for Skaii").performClick()
        settle()
        onNodeWithText(item).performClick()
        settle()
    }

    @Test
    fun `a feast says what it costs, and no yes means no feast`() = runComposeUiTest {
        show()
        pick("Give a feast")
        onNodeWithText("Give Skaii a feast?").assertExists()
        onNodeWithText("This feast uses Opus time.").assertExists()
        onNodeWithText("Not now").performClick()
        settle()
        onNodeWithText("This feast uses Opus time.").assertDoesNotExist()
        assertEquals(emptyList(), sent.toList())
        pick("Give a feast")
        onNodeWithText("Give it").performClick()
        until("the treat to be sent") { sent.isNotEmpty() }
        assertEquals(listOf("""/v1/buddy/treat {"size":"feast","confirm":true}"""), sent.toList())
    }

    @Test
    fun `a treat with nothing to say is given at once`() = runComposeUiTest {
        show()
        pick("Give a snack")
        until("the treat to be sent") { sent.isNotEmpty() }
        assertEquals(listOf("""/v1/buddy/treat {"size":"snack"}"""), sent.toList())
    }

    @Test
    fun `its words can be hidden on this computer, and shown again`() = runComposeUiTest {
        said = "Seven commits today."
        show()
        onNodeWithText("Seven commits today.").assertExists()
        pick("Hide its words")
        until("it to be told") { !store.settings.buddyTalks.value }
        onNodeWithText("Seven commits today.").assertDoesNotExist()
        onNodeWithText("Skaii").assertExists()
        until("the settings file") { !DesktopSettings(file).buddyTalks.value }
        pick("Show its words")
        until("it to be told") { store.settings.buddyTalks.value }
        onNodeWithText("Seven commits today.").assertExists()
        assertEquals(emptyList(), sent.toList(), "the server goes on as before")
    }

    @Test
    fun `its sounds can be turned off on this computer, and on again`() = runComposeUiTest {
        show()
        pick("No sounds from it")
        until("the settings file") { !DesktopSettings(file).buddySounds.value }
        pick("Let it purr and hum")
        until("the settings file") { DesktopSettings(file).buddySounds.value }
        assertTrue(store.settings.buddySounds.value)
        assertEquals(emptyList(), sent.toList())
    }

    @Test
    fun `whoever wants to play is taken to its garden`() = runComposeUiTest {
        show()
        onNodeWithContentDescription("More for Skaii").performClick()
        settle()
        onNodeWithText("Hide and seek").assertDoesNotExist()
        onNodeWithText("Poke").performClick()
        settle()
        // Where there is one to go to.
        BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(store.buddy)
            .let { @Suppress("UNCHECKED_CAST") (it as MutableStateFlow<BuddyState>).value = BuddyState(available = true) }
        until("the garden to be offered") { store.gardenOffered.value }
        pick("Hide and seek")
        assertEquals(View.GARDEN, store.view.value)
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
        pick("Hatch the egg")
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
        for (question in listOf("Hatch the egg" to "Hatch the egg?", "Give a feast" to "Give Skaii a feast?")) {
            pick(question.first)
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

    private fun menu(view: BuddyView, left: Int = 600, walks: Boolean = true, talks: Boolean = true, sounds: Boolean = true, play: ((GardenGame.Kind) -> Unit)? = null, diary: (() -> Unit)? = null) = buddyMenu(
        view, BuddyVerbs(hatch = {}, poke = {}, treat = {}, hush = {}, dress = {}, idea = {}, play = play),
        BuddyHere(walks = walks, letWalk = {}, talks = talks, letTalk = {}, sounds = sounds, letSound = {}, hide = {}), left, diary,
    ).map { it.label }

    @Test
    fun `the menu offers what can be done now`() {
        val calm = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"))
        assertEquals(
            listOf("Poke", "Quiet for an hour", "Quiet for today", "Treats", "Give a snack", "Give a meal", "Give a feast", "This computer", "Keep it at home", "Hide its words", "No sounds from it", "Hide the buddy"),
            menu(calm),
        )
        assertEquals(listOf("Let it go for walks", "Show its words", "Let it purr and hum", "Hide the buddy"), menu(calm, walks = false, talks = false, sounds = false).takeLast(4))
        // Where there is a garden to play in. Asleep, or on a journey, it plays nothing.
        val games = listOf("Play", "Throw it the ball", "Hide and seek", "Pick it up")
        assertEquals(games, menu(calm, play = {}).filter { it in games })
        for (pose in listOf("asleep", "away")) assertEquals(emptyList(), menu(BuddyView(hatched = true, buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose))), play = {}).filter { it in games })
        // Out on a trip it is not where its toys are. With its bundle packed it still is.
        for (phase in listOf("there", "back")) assertEquals(emptyList(), menu(calm.copy(outing = BuddyOuting(seq = 1, to = "sea", phase = phase)), play = {}).filter { it in games })
        assertEquals(games, menu(calm.copy(outing = BuddyOuting(seq = 1, to = "sea", phase = "packed")), play = {}).filter { it in games })
        assertEquals(listOf("Hide the buddy"), menu(BuddyView(canHatch = true), play = {}))
        assertEquals(listOf("Hide the buddy"), menu(BuddyView(canHatch = true)))
        // Where there is a garden to read it in. An egg has none.
        assertEquals(listOf("Its diary", "Poke"), menu(calm, diary = {}).take(2))
        assertEquals(listOf("Hide the buddy"), menu(BuddyView(canHatch = true), diary = {}))
        assertEquals(listOf("Hatch the egg", "Poke"), menu(calm.copy(canHatch = true)).take(2))
        assertTrue("Quiet for today" !in menu(calm, left = 45))
        assertEquals(listOf("Poke", "Let it talk again"), menu(calm.copy(hush = BuddyHush(5))).take(2))
        assertTrue(menu(calm.copy(treat = BuddyTreat(1, "meal", "cooking"))).none { it.startsWith("Give") })
        assertTrue(menu(calm.copy(ready = false)).none { it.startsWith("Give") })
        val dressed = calm.copy(buddy = Buddy(name = "Skaii", wardrobe = listOf("bow", "hat", "monocle"), dressed = "hat"))
        assertEquals(listOf("Clothes", "Wear the bow", "Wear monocle", "Take off the hat"), menu(dressed).filter { "ear" in it || "Take" in it || it == "Clothes" })
    }

    @Test
    fun `quiet for today ends at midnight here`() {
        assertEquals(24 * 60, minutesLeftToday(LocalDateTime.of(2026, 12, 23, 0, 0)))
        assertEquals(90, minutesLeftToday(LocalDateTime.of(2026, 12, 23, 22, 30)))
        assertEquals(1, minutesLeftToday(LocalDateTime.of(2026, 12, 23, 23, 59, 40)))
    }
}
