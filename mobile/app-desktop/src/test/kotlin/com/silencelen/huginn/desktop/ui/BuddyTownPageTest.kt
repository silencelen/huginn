package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddySettings
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.ui.settings.SettingsPaneState
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.ui.BuddyTownWords
import com.silencelen.huginn.ui.buddy.TOWN_FIELD_TAG
import com.silencelen.huginn.ui.settings.scopeTag
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The town of the buddy's garden in this app's settings: where its row is and when, and the search it opens. */
@OptIn(ExperimentalTestApi::class)
class BuddyTownPageTest {
    private val dir: File = Files.createTempDirectory("huginn-buddy-town").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    // Never started: nothing here reaches a server.
    private val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), scope)
    private val pane = SettingsPaneState(initial = "buddy") { }

    @AfterTest
    fun cleanup() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private val there = BuddyView(hatched = true, buddy = Buddy(name = "Skaii"), settings = BuddySettings(zone = "Etc/UTC"))
    private val oslo = BuddyPlace("Oslo", country = "Norway", north = 59.91, east = 10.75, tz = "Europe/Oslo")

    /** What the server has said of its buddy. */
    private fun says(state: BuddyState) { keeper.value = state }

    @Suppress("UNCHECKED_CAST")
    private val keeper: MutableStateFlow<BuddyState> =
        BuddyKeeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(store.buddy) as MutableStateFlow<BuddyState>

    /** The clock by hand: the settings have endless work in them. */
    private fun ComposeUiTest.show() {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) {
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(320.dp).fillMaxHeight().testTag(NAV)) { SettingsNavPane(store, pane) }
                    Box(Modifier.width(700.dp).fillMaxHeight().testTag(PAGE)) { SettingsView(store, pane) }
                }
            }
        }
        settle()
    }

    private fun ComposeUiTest.settle() { repeat(4) { mainClock.advanceTimeBy(200); waitForIdle() } }

    /** The rows of the buddy on the page, with the headings over them. */
    private fun ComposeUiTest.rows(): List<String> {
        val tags = mutableListOf<String>()
        fun SemanticsNode.walk() { config.getOrNull(SemanticsProperties.TestTag)?.let(tags::add); children.forEach { it.walk() } }
        onNodeWithTag(PAGE, useUnmergedTree = true).fetchSemanticsNode().walk()
        return tags.filter { it.startsWith("settings.scope.") || it.startsWith("buddy.") }.dropWhile { it != "buddy.shown" }
    }

    /** Whether the search of the settings finds it, by its name among them and by the one on the sheet. */
    private fun ComposeUiTest.found(): Boolean {
        val hits = listOf(IN_SEARCH, BuddyTownWords.TITLE).map { name ->
            runOnIdle { pane.query = name }
            settle()
            onAllNodes(hasText(IN_SEARCH) and hasAnyAncestor(hasTestTag(NAV)) and !hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        runOnIdle { pane.query = "" }
        settle()
        assertEquals(1, hits.toSet().size, "by one of them only: $hits")
        return hits.first()
    }

    private val with = listOf(
        "buddy.shown", "buddy.walks", "buddy.desk", "buddy.tells", "buddy.words", "buddy.sounds",
        scopeTag(SettingScope.SERVER), ROW,
    )
    private val without = listOf("buddy.shown", "buddy.walks", "buddy.desk", "buddy.tells", "buddy.words", "buddy.sounds")

    @Test
    fun `it stands after what is this computer's own, under the heading of what is kept on the server`() = runComposeUiTest {
        says(BuddyState(available = true, view = there))
        show()
        assertEquals(with, rows())
        assertTrue(found())
        onNodeWithTag(ROW).assertTextEquals(BuddyTownWords.TITLE, BuddyTownWords.WITHOUT, BuddyTownWords.NOT_SET)
        runOnIdle { says(BuddyState(available = true, view = there.copy(settings = BuddySettings(place = oslo, zone = "Europe/Oslo")))) }
        settle()
        onNodeWithTag(ROW).assertTextEquals(BuddyTownWords.TITLE, BuddyTownWords.WITH, "Oslo, Norway")
    }

    @Test
    fun `it is not there on an older server, nor before anybody has hatched, nor where there is no buddy`() {
        val none = mapOf(
            "an older server" to BuddyState(available = true, view = there.copy(settings = BuddySettings())),
            "an egg" to BuddyState(available = true, view = BuddyView(canHatch = true, settings = BuddySettings(zone = "Etc/UTC"))),
        )
        for ((which, state) in none) runComposeUiTest {
            says(state)
            show()
            assertEquals(without, rows(), which)
            assertTrue(!found(), "$which: search finds it")
        }
        runComposeUiTest {
            says(BuddyState(available = false))
            show()
            assertEquals(emptyList(), rows())
            assertTrue(!found())
        }
    }

    @Test
    fun `hidden on this computer the buddy has its town still`() = runComposeUiTest {
        runBlocking { store.settings.setBuddyShown(false) }
        says(BuddyState(available = true, view = there))
        show()
        assertEquals(with, rows())
        // Hidden, and there is none on this server: nothing but the way back.
        runOnIdle { says(BuddyState(available = false)) }
        settle()
        assertEquals(without, rows())
    }

    @Test
    fun `a press opens the search, and Escape or another page closes it`() = runComposeUiTest {
        says(BuddyState(available = true, view = there))
        show()
        onNodeWithTag(ROW).performScrollTo()
        settle()
        onNodeWithTag(ROW).performClick()
        settle()
        onNodeWithTag(TOWN_FIELD_TAG).assertIsFocused()
        onNodeWithTag(TOWN_FIELD_TAG).performKeyInput { pressKey(Key.Escape) }
        settle()
        onNodeWithTag(TOWN_FIELD_TAG).assertDoesNotExist()

        onNodeWithTag(ROW).performClick()
        settle()
        onNodeWithTag(TOWN_FIELD_TAG).assertExists()
        runOnIdle { pane.open("about") }
        settle()
        onNodeWithTag(TOWN_FIELD_TAG).assertDoesNotExist()
        runOnIdle { pane.open("buddy") }
        settle()
        onNodeWithTag(ROW).assertExists()
        onNodeWithTag(TOWN_FIELD_TAG).assertDoesNotExist()
    }

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @Test
    fun `the keyboard opens the search, and has the row again after it`() = runComposeUiTest {
        // What another test has pressed with the mouse is no matter of this one.
        PlatformContext.Empty.inputModeManager.requestInputMode(InputMode.Keyboard)
        says(BuddyState(available = true, view = there))
        show()
        onNodeWithTag(ROW).performScrollTo()
        settle()
        onNodeWithTag(ROW).performSemanticsAction(SemanticsActions.RequestFocus)
        settle()
        onNodeWithTag(ROW).performKeyInput { pressKey(Key.Enter) }
        settle()
        onNodeWithTag(TOWN_FIELD_TAG).assertIsFocused()
        onNodeWithTag(TOWN_FIELD_TAG).performKeyInput { pressKey(Key.Escape) }
        settle()
        onNodeWithTag(TOWN_FIELD_TAG).assertDoesNotExist()
        onNodeWithTag(ROW).assertIsFocused()
    }

    private companion object {
        const val ROW = "buddy.town"
        const val IN_SEARCH = "Buddy's town"
        const val NAV = "test.settings.nav"
        const val PAGE = "test.settings.page"
    }
}
