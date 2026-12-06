package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.AgentRequest
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.SessionQuestion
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
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The REAL session view, not the bare frame: the composer typed into with the
 * session's own draft plumbing (F6). The box must grow with the draft at every
 * width, and keep its cap while the field scrolls inside.
 *
 * AND WITH CARDS ABOVE IT (F6b, 2026-12-05). A background agent's requests or a
 * question card sat in the column above the composer and were measured before
 * it: they took up to 0.7 of the height left, the composer was handed the rest,
 * and its field's cap (0.4 of what it is handed) fell to about one line at a
 * 720 dp window. Here the box is typed to 1, 3 and 12 lines under one request,
 * three requests and a question, at three windows, and must draw exactly as tall
 * as it does with no card; the 12th line (typed after Shift+Enter, as people
 * do) must be drawn at the bottom of the field, and the last card's answer
 * buttons must still be reached by the wheel.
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

    // ------------------------------------------------------------- with cards

    private enum class Cards(val label: String) {
        NONE("no card"), ONE("one request"), THREE("three requests"), QUESTION("a question"),
    }

    /** One window's drawing: the box at 1, 3 and 12 lines, then what was seen at 12. */
    private class Drawn(val box: List<Float>, val caretLineSeen: Boolean, val reached: Boolean)

    private val now = System.currentTimeMillis()

    private val commandWords = "git -C /srv/work/app log --oneline --stat --since=2026-11-01 -- src/main/kotlin " +
        "| grep -v test | sort | uniq -c | head -200 && "

    private fun request(id: String) = AgentRequest(
        id = id, agentId = "agent-$id", agentType = "general-purpose", tool = "Bash",
        command = StringBuilder().apply { while (length < 1500) append(commandWords) }.substring(0, 1500),
        askedAt = now - 60_000, expiresAt = now + 3_600_000, digest = "digest-$id",
    )

    private val proseWords = ("the ruler band reads as one thumb now and the chips beside it are gone so a long " +
        "conversation is crossed with one drag while the earlier and newer pages load as the band reaches them").split(' ')

    private fun prose(words: Int): String = List(words) { proseWords[it % proseWords.size] }.joinToString(" ")

    private val options = listOf("Keep the ruler", "Drop the chips", "Ask again later")

    private fun ask(): SessionQuestion = SessionQuestion(
        id = "q-1205", kind = "ask", toolName = "AskUserQuestion", fingerprint = "fp-1205", bound = true,
        input = buildJsonObject {
            putJsonArray("questions") {
                addJsonObject {
                    put("question", prose(600))
                    put("header", "Next step")
                    put("multiSelect", false)
                    putJsonArray("options") {
                        options.forEach { label -> addJsonObject { put("label", label); put("description", prose(35)) } }
                    }
                }
            }
        },
    )

    /** The 12th line: wide where every other line is short, so the field's bottom shows which line it holds. */
    private val lastLine = "M".repeat(24)

    private fun SkikoComposeUiTest.frames(n: Int = 12) = repeat(n) { mainClock.advanceTimeByFrame() }

    private fun SkikoComposeUiTest.boxHeight(): Float =
        onNodeWithTag("composer.box").fetchSemanticsNode().size.height.toFloat()

    /**
     * The caret's line is drawn at the bottom of the field: ink in the bottom band,
     * from 90 to 200 px in, where only [lastLine] reaches ("line 11" ends near 50).
     */
    private fun SkikoComposeUiTest.caretLineSeen(): Boolean {
        val img = onNode(hasSetTextAction()).captureToImage().toPixelMap()
        val bg = img[img.width - 1, 0]
        fun ink(x: Int, y: Int): Boolean {
            val p = img[x, y]
            return abs(p.red - bg.red) + abs(p.green - bg.green) + abs(p.blue - bg.blue) > 0.6f
        }
        return ((img.height - 24).coerceAtLeast(0) until img.height).any { y ->
            (90 until minOf(200, img.width)).count { x -> ink(x, y) } >= 6
        }
    }

    /** Drawn whole, and above the composer's box. */
    private fun SkikoComposeUiTest.whole(node: SemanticsNodeInteraction): Boolean {
        val n = node.fetchSemanticsNode()
        val seen = n.boundsInRoot
        val boxTop = onNodeWithTag("composer.box").fetchSemanticsNode().boundsInRoot.top
        return n.size.height > 0 && seen.height >= n.size.height - 1f && seen.bottom <= boxTop + 1f
    }

    private fun SkikoComposeUiTest.lastButtons(cards: Cards): List<SemanticsNodeInteraction> = when (cards) {
        Cards.NONE -> emptyList()
        Cards.QUESTION -> listOf(onNodeWithText("${options.size}.  ${options.last()}"))
        else -> listOf("agentRequest.allow", "agentRequest.deny").map { tag ->
            onAllNodesWithTag(tag).let { all -> all[all.fetchSemanticsNodes().size - 1] }
        }
    }

    /** The wheel over the bottom of the card stack until the last card's buttons are whole. */
    private fun SkikoComposeUiTest.reach(cards: Cards): Boolean {
        val buttons = lastButtons(cards)
        repeat(60) {
            if (buttons.all { whole(it) }) return true
            onNodeWithTag("session.cards").performMouseInput { moveTo(percentOffset(0.5f, 0.9f)); scroll(3f) }
            frames(30)
        }
        return buttons.all { whole(it) }
    }

    private fun drawn(width: Int, height: Int, cards: Cards): Drawn {
        val dir = Files.createTempDirectory("huginn-composer-cards").toFile()
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val box = mutableListOf<Float>()
        var caret = false
        var reached = false
        try {
            val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), storeScope)
            val row = Session(
                name = "s1", title = "Fixing the parser", state = "idle", contextPercent = 42,
                liveModel = "claude-opus-4-5", permissionMode = "default", hasTranscript = true,
            )
            @Suppress("UNCHECKED_CAST")
            (AppStore::class.java.getDeclaredField("_sessions").apply { isAccessible = true }
                .get(store) as MutableStateFlow<List<Session>>).value = listOf(row)
            val json = headersOf("Content-Type", listOf("application/json"))
            val client = HuginnClient(
                baseUrlProvider = { "http://appd.test" },
                tokenProvider = { "t" },
                // The request poll fails (a 404 there would read as "none" and clear
                // the cards set below); everything else is not found, as above.
                transport = mockTransport { req ->
                    if (req.url.encodedPath.endsWith("/agent-requests")) respond("""{"error":"down"}""", HttpStatusCode.InternalServerError, json)
                    else respond("""{"error":"nope"}""", HttpStatusCode.NotFound, json)
                },
            )
            val presence = Presence().apply { setVisible(true) }
            val c = SessionController(
                client, "s1", presence, PaneLeaseHolder(client, scope),
                SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope,
                sessions = store.sessions,
            )
            fun <T> flow(name: String): MutableStateFlow<T> {
                @Suppress("UNCHECKED_CAST")
                return SessionController::class.java.getDeclaredField(name).apply { isAccessible = true }
                    .get(c) as MutableStateFlow<T>
            }
            when (cards) {
                Cards.NONE -> Unit
                Cards.ONE -> flow<List<AgentRequest>>("_agentRequests").value = listOf(request("r1"))
                Cards.THREE -> flow<List<AgentRequest>>("_agentRequests").value = listOf(request("r1"), request("r2"), request("r3"))
                Cards.QUESTION -> flow<Screen?>("_screen").value = Screen(questions = listOf(ask()))
            }
            runSkikoComposeUiTest(Size(width.toFloat(), height.toFloat()), Density(1f)) {
                mainClock.autoAdvance = false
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
                box += boxHeight()
                for (n in 2..12) {
                    // Shift+Enter at the end, as a person types a new line.
                    field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
                    field.performTextInput(if (n == 12) lastLine else "line $n")
                    frames()
                    if (n == 3 || n == 12) box += boxHeight()
                }
                caret = caretLineSeen()
                reached = cards == Cards.NONE || reach(cards)
            }
        } finally {
            scope.cancel()
            storeScope.cancel()
            dir.deleteRecursively()
        }
        return Drawn(box, caret, reached)
    }

    @Test
    fun `with request cards or a question above it the composer grows as it does with none`() {
        val wrong = mutableListOf<String>()
        for ((w, h) in listOf(1280 to 720, 1920 to 1040, 1280 to 480)) {
            val bare = drawn(w, h, Cards.NONE)
            if (!bare.caretLineSeen) wrong += "[caret] ${w}x$h no card: the 12th line is not drawn at the field's bottom"
            if (!(bare.box[1] > bare.box[0] + 20f && bare.box[2] > bare.box[1])) wrong += "[grow] ${w}x$h no card: ${bare.box}"
            for (cards in listOf(Cards.ONE, Cards.THREE, Cards.QUESTION)) {
                val d = drawn(w, h, cards)
                for ((i, lines) in listOf(1, 3, 12).withIndex()) {
                    if (abs(d.box[i] - bare.box[i]) > 1f) {
                        wrong += "[grow] ${w}x$h ${cards.label}, $lines lines: the box drew ${d.box[i]}, with no card ${bare.box[i]}"
                    }
                }
                if (!d.caretLineSeen) wrong += "[caret] ${w}x$h ${cards.label}: the 12th line is not drawn at the field's bottom"
                if (!d.reached) wrong += "[reach] ${w}x$h ${cards.label}: the last card's buttons never came whole above the composer"
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n", prefix = "\n"))
    }
}
