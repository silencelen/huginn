package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.desktop.core.CoreBoot
import com.silencelen.huginn.desktop.diag.AppLog
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.WithCause
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** What the network said is in the tip behind the sentence and in the app's log, and the sentence says whose trouble it is. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class CauseOnDesktopTest {
    @AfterTest
    fun nobodyListens() { LinkWords.log = null }

    private val nobody = CoreBoot.Outcome.ViaCore(File(Files.createTempDirectory("hg").toFile(), "s").toPath(), "2.24.1", "https://192.0.2.10:8787")

    @Test
    fun `huginn core that is not there is no server that is off, and the log says why`() = inWindow(link = nobody, content = {}) {
        AppLog.attach(store)
        runBlocking { store.refreshSessions() }
        assertEquals(LinkWords.CORE_AWAY, store.error.value)
        val lines = AppLog.entries().filter { it.area == "link" && LinkWords.CORE_GONE in it.message }
        assertTrue(lines.isNotEmpty(), AppLog.text())
        repeat(5) { runBlocking { store.refreshSessions() } }
        assertEquals(lines.size, AppLog.entries().count { it.area == "link" && LinkWords.CORE_GONE in it.message }, "one line for one trouble")
    }

    @Test
    fun `the token is never in the log`() = inWindow(content = {}) {
        val token = "pears-and-plums-of-the-orchard"
        runBlocking { store.settings.setToken(token) }
        AppLog.attach(store)
        LinkWords.of(HuginnClient.HuginnException(502, "reaching huginn: https://192.0.2.77:8787/$token?token=$token: connection refused", kind = "unreachable"), "x")
        assertTrue(AppLog.entries().any { "192.0.2.77" in it.message }, AppLog.text())
        assertFalse(token in AppLog.text(), "the token is in the log")
    }

    @Test
    fun `the cause comes with the pointer, on the sentence and on the line at the foot of the window`() {
        val raw = "reaching huginn: https://192.0.2.10:8787: ${DaemonTls.INTERCEPTED}"
        val said = LinkWords.of(HuginnClient.HuginnException(502, raw, kind = "tls"), "x")
        assertTrue(DaemonTls.INTERCEPTED.drop(1) in said)
        for (foot in listOf(false, true)) inWindow(content = {
            if (foot) StatusLine(
                view = View.SESSIONS, route = "", routeName = "", watchConnected = false, notifyEnabled = false, chats = emptyList(), sessions = emptyList(),
                rounds = emptyList(), devices = emptyList(), pads = emptyList(), projects = emptyList(), apps = emptyList(), selected = 0, error = said,
                onDismissError = {}, onOpenSession = {}, onClearSelection = {},
            )
            else WithCause(said) { Box(Modifier.size(300.dp, 24.dp)) { Text(said) } }
        }) {
            fun point(type: PointerEventType, at: Offset) { test.runOnUiThread { test.scene.sendPointerEvent(type, at) }; test.mainClock.advanceTimeBy(1_000) }
            fun tips() = test.onAllNodesWithText("https://192.0.2.10:8787", substring = true).fetchSemanticsNodes().size
            assertEquals(0, tips())
            val at = test.onAllNodesWithText(DaemonTls.INTERCEPTED.drop(1), substring = true).fetchSemanticsNodes().first().boundsInRoot.center
            point(PointerEventType.Enter, at); point(PointerEventType.Move, at + Offset(1f, 0f))
            assertEquals(1, tips(), "foot: $foot, at $at")
        }
    }
}
