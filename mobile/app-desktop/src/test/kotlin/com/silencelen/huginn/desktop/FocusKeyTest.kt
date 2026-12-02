package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.Share
import com.silencelen.huginn.desktop.core.CoreDevice
import com.silencelen.huginn.desktop.notify.NavTarget
import com.silencelen.huginn.desktop.notify.TargetKind
import com.silencelen.huginn.desktop.share.ShareNotices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The `focused` value huginn core hears (`POST /core/presence`), per view and
 * window state: `sess:<name>` / `chat:<id>` for what the window shows, "app"
 * in front with no chat or session selected, "" (null here) when the window is
 * not in front: hidden, minimized, or another window focused. The core holds
 * a share request while the value is not empty; the app's own notifier holds
 * and posts by the same rule.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FocusKeyTest {

    private val dirs = mutableListOf<File>()
    private val scopes = mutableListOf<CoroutineScope>()

    private fun device(): CoreDevice {
        val dir = Files.createTempDirectory("focus-key").toFile()
        dirs += dir
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        scopes += scope
        return CoreDevice(scope, DesktopSettings(File(dir, "settings.json"))) { null }
    }

    @AfterTest
    fun cleanup() {
        scopes.forEach { it.cancel() }
        dirs.forEach { it.deleteRecursively() }
    }

    private val views = View.values().toList()

    @Test
    fun `in front, the value is the chat or session shown, and app where none is`() {
        for (view in views) {
            val nothing = FocusKey.target(view, chatId = null, sessionName = null)
            assertEquals(FocusKey.APP, FocusKey.of(focused = true, visible = true, nothing), "$view, nothing selected")
        }
        for (view in views - View.CHATS - View.SESSIONS) {
            val target = FocusKey.target(view, chatId = "c1", sessionName = "main")
            assertEquals(FocusKey.APP, FocusKey.of(true, true, target), "$view shows no chat or session")
        }
        assertEquals("sess:main", FocusKey.of(true, true, FocusKey.target(View.SESSIONS, chatId = "c1", sessionName = "main")))
        assertEquals("chat:c1", FocusKey.of(true, true, FocusKey.target(View.CHATS, chatId = "c1", sessionName = "main")))
    }

    @Test
    fun `not in front, empty, whatever the view shows`() {
        for (target in listOf(null, NavTarget(TargetKind.SESSIONS, "main"), NavTarget(TargetKind.CHATS, "c1"))) {
            assertNull(FocusKey.of(focused = false, visible = true, target), "another window focused: $target")
            assertNull(FocusKey.of(focused = true, visible = false, target), "hidden to the tray or minimized: $target")
            assertNull(FocusKey.of(focused = false, visible = false, target), "$target")
        }
    }

    @Test
    fun `huginn core hears each change at once, and the value again every 20 s`() = runTest {
        val focused = MutableStateFlow(true)
        val visible = MutableStateFlow(true)
        val view = MutableStateFlow(View.ROUNDS)
        val chatId = MutableStateFlow<String?>(null)
        val session = MutableStateFlow<String?>(null)
        val heard = mutableListOf<Pair<Long, String?>>()
        backgroundScope.launch {
            device().followPresence(FocusKey.follow(focused, visible, view, chatId, session)) { heard += currentTime to it }
        }
        runCurrent()
        advanceTimeBy(CoreDevice.PRESENCE_EVERY_MS + 1)
        view.value = View.SESSIONS; runCurrent() // the session list: still no session selected
        session.value = "main"; runCurrent()
        advanceTimeBy(1_000)
        visible.value = false; runCurrent() // minimized
        advanceTimeBy(1_000)
        visible.value = true; runCurrent()
        advanceTimeBy(1_000)
        focused.value = false; runCurrent() // another window in front
        advanceTimeBy(1_000)
        focused.value = true; runCurrent()
        view.value = View.DEVICES; runCurrent()

        assertEquals(
            listOf(
                0L to "app", 20_000L to "app", 20_001L to "sess:main", 21_001L to null,
                22_001L to "sess:main", 23_001L to null, 24_001L to "sess:main", 24_001L to "app",
            ),
            heard,
        )
    }

    @Test
    fun `the app's own notifier holds a request while in front, and posts it when the window is not`() {
        val offer = Share(id = "s1", session = "main", kind = "watch", reason = "to see the build", state = "offered")
        for (focused in listOf(true, false)) for (visible in listOf(true, false)) {
            val posted = mutableListOf<String>()
            val notices = ShareNotices(post = { key, _, _, _ -> posted += key }, withdraw = {})
            val inFront = FocusKey.inFront(focused, visible)
            notices.update(listOf(offer), inFront, coreTray = false, enabled = true, now = 0)
            val holds = focused && visible
            assertEquals(if (holds) emptyList() else listOf("share:s1"), posted, "focused=$focused visible=$visible")
            assertEquals(FocusKey.of(focused, visible, null) != null, inFront, "the core holds exactly then too")
            // Held, then the window is no longer in front while it is still offered: posted then.
            notices.update(listOf(offer), FocusKey.inFront(focused = true, visible = false), coreTray = false, enabled = true, now = 1_000)
            assertEquals(listOf("share:s1"), posted, "focused=$focused visible=$visible, then minimized")
        }
    }
}
