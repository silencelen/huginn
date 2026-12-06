package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.Composer
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.PaneLeaseHolder
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.SessionController
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The REAL session view, not the bare frame: the composer typed into with the
 * session's own draft plumbing (F6). The box must grow with the draft at every
 * width, and keep its cap while the field scrolls inside.
 */
@OptIn(ExperimentalTestApi::class)
class SessionComposerGrowTest {

    private fun grows(width: Int, height: Int, lines: Int): Pair<Float, Float> {
        val dir = Files.createTempDirectory("huginn-composer-grow").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var one = 0f
        var many = 0f
        try {
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), storeScope)
            val row = Session(
                name = "s1", title = "Fixing the parser", state = "idle", contextPercent = 42,
                liveModel = "claude-opus-4-5", permissionMode = "default", hasTranscript = true,
            )
            @Suppress("UNCHECKED_CAST")
            (AppStore::class.java.getDeclaredField("_sessions").apply { isAccessible = true }
                .get(store) as MutableStateFlow<List<Session>>).value = listOf(row)
            val client = HuginnClient(
                baseUrlProvider = { "http://appd.test" },
                tokenProvider = { "t" },
                transport = mockTransport { respond("""{"error":"nope"}""", HttpStatusCode.NotFound, headersOf("Content-Type", listOf("application/json"))) },
            )
            val presence = Presence().apply { setVisible(true) }
            val c = SessionController(
                client, "s1", presence, PaneLeaseHolder(client, scope),
                SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope,
                sessions = store.sessions,
            )
            runSkikoComposeUiTest(Size(width.toFloat(), height.toFloat()), Density(1f)) {
                // The full view animates every frame: never waitForIdle, step by hand.
                mainClock.autoAdvance = false
                fun frames() = repeat(12) { mainClock.advanceTimeByFrame() }
                setContent {
                    HuginnTheme(darkTheme = true, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = true) {
                        CompositionLocalProvider(
                            LocalTranscriptMetrics provides TranscriptMetrics(
                                userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp,
                            ),
                        ) {
                            SessionView(store, "s1", newController = { c })
                        }
                    }
                }
                frames()
                val field = onNode(hasSetTextAction())
                field.performClick()
                field.performTextInput("one")
                frames()
                one = onNodeWithTag("composer.box").fetchSemanticsNode().size.height.toFloat()
                field.performTextInput((2..lines).joinToString("") { "\nline $it" })
                frames()
                many = onNodeWithTag("composer.box").fetchSemanticsNode().size.height.toFloat()
            }
        } finally {
            scope.cancel()
            storeScope.cancel()
            dir.deleteRecursively()
        }
        return one to many
    }

    @Test
    fun `the session composer grows with typed lines at every width`() {
        for ((w, h) in listOf(520 to 700, 760 to 800, 1280 to 800)) {
            val (one, three) = grows(w, h, 3)
            assertTrue(three > one + 20f, "$w: three lines, the box went $one -> $three")
            val (_, twelve) = grows(w, h, 12)
            assertTrue(twelve > three, "$w: twelve lines drew $twelve, three drew $three")
            assertTrue(twelve <= Composer.FIELD_MAX_DP + 1f, "$w: over the cap: $twelve")
        }
    }
}
