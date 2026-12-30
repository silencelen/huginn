package com.silencelen.huginn.ui.system

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.ContextUsage
import com.silencelen.huginn.data.HeadroomSettings
import com.silencelen.huginn.ui.CleanupPhase
import com.silencelen.huginn.ui.CleanupUi
import com.silencelen.huginn.ui.ContextCard
import com.silencelen.huginn.ui.ContextCardFacts
import com.silencelen.huginn.ui.HeadroomSettingsSection
import com.silencelen.huginn.ui.ServerStorageView
import com.silencelen.huginn.ui.WholeWordTabs
import com.silencelen.huginn.ui.settings.SettingsToggleRow
import com.silencelen.huginn.ui.system.WordsOnScreen.nameless
import com.silencelen.huginn.ui.system.WordsOnScreen.show
import com.silencelen.huginn.ui.system.WordsOnScreen.words
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Attacks on the rows: a list whose sessions work, a pane that changes its width, and what the controls say of themselves. */
@OptIn(ExperimentalTestApi::class)
class RowsHostileTest {

    /** A session's row as the phone draws it. */
    @Composable
    private fun Session(name: String, state: String, ctx: String?, age: String, modifier: Modifier = Modifier) = ListRow(
        title = name,
        titleMono = true,
        modifier = modifier,
        onClick = {},
        leading = { Box(Modifier.size(8.dp)) },
        titleSuffix = { Text(state, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
        marks = {
            if (ctx != null) Text(ctx, Modifier.padding(end = 8.dp), maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall)
            Text(age, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall)
        },
        trailing = { Box(Modifier.size(48.dp)) },
        detail = { Text("80x24", style = MaterialTheme.typography.labelSmall) },
    )

    private fun heights(width: Int, scale: Float, looks: List<Triple<String, String?, String>>): Map<Int, List<Int>> {
        val out = mutableMapOf<Int, List<Int>>()
        for (n in 6..34) runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                    HuginnTheme(darkTheme = true) {
                        Column(Modifier.width(width.dp)) {
                            looks.forEachIndexed { i, (s, c, a) -> Session("n".repeat(n), s, c, a, Modifier.testTag("r$i")) }
                        }
                    }
                }
            }
            waitForIdle()
            out[n] = looks.indices.map { onNodeWithTag("r$it").fetchSemanticsNode().size.height }
        }
        return out
    }

    @Test
    fun `a session that works and then asks keeps the height of its row`() {
        val bad = mutableListOf<String>()
        for ((width, scale) in listOf(412 to 1f, 412 to 1.5f, 300 to 1f, 300 to 1.5f)) {
            val h = heights(width, scale, listOf("working", "needs you", "waiting").map { Triple(it, "ctx 48%", "12m") })
            val jumps = h.filterValues { it.toSet().size > 1 }
            println("STATES $width at $scale: names of ${jumps.keys} letters: ${jumps.values.firstOrNull()}")
            if (jumps.isNotEmpty()) bad += "$width at $scale: ${jumps.keys}"
        }
        assertTrue(bad.isEmpty(), "the row changes its height with the word: $bad")
    }

    @Test
    fun `a session's row keeps its height while only its age and its context move`() {
        val bad = mutableListOf<String>()
        for ((width, scale) in listOf(412 to 1f, 412 to 1.5f, 300 to 1f, 300 to 1.5f)) {
            val h = heights(width, scale, listOf(Triple("waiting", "ctx 9%", "now"), Triple("waiting", "ctx 48%", "1m"), Triple("waiting", "ctx 48%", "12m"), Triple("waiting", null, "now")))
            val jumps = h.filterValues { it.toSet().size > 1 }
            println("AGE $width at $scale: names of ${jumps.keys} letters: ${jumps.values.firstOrNull()}")
            if (jumps.isNotEmpty()) bad += "$width at $scale: ${jumps.keys}"
        }
        assertTrue(bad.isEmpty(), "the row changes its height with the clock: $bad")
    }

    @Test
    fun `the row under the finger stays there when the one above it changes its word`() = runComposeUiTest {
        var word by mutableStateOf("working")
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                HuginnTheme(darkTheme = true) {
                    LazyColumn(Modifier.width(300.dp).height(600.dp)) {
                        items(listOf("seedbed", "orchard"), key = { it }) { n -> Session(n, if (n == "orchard") "waiting" else word, "ctx 48%", "12m", Modifier.testTag(n)) }
                    }
                }
            }
        }
        waitForIdle()
        val at = mutableMapOf<String, Float>()
        for (w in listOf("working", "needs you", "background work", "working")) {
            word = w; waitForIdle()
            at["$w ${at.size}"] = onNodeWithTag("orchard").fetchSemanticsNode().positionInRoot.y
        }
        println("HOP $at")
        assertEquals(1, at.values.toSet().size, "it hops: $at")
    }

    /** A chat's row: its marks are a column of two lines while it works and a message waits. */
    @Test
    fun `a chat's words and its last line stay where they are when a message is queued`() = runComposeUiTest {
        var queued by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                HuginnTheme(darkTheme = true) {
                    Column(Modifier.width(412.dp)) {
                        ListRow(
                            title = "Seeds for the spring", meta = "The beans go in after the last frost, and the peas can go in now.", metaMaxLines = 2, onClick = {},
                            modifier = Modifier.testTag("chat"),
                            marks = {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("working", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    if (queued) Text("+1 queued", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            },
                            trailing = { Box(Modifier.size(48.dp)) },
                        )
                    }
                }
            }
        }
        waitForIdle()
        val high = onNodeWithTag("chat").fetchSemanticsNode().size.height
        queued = true; waitForIdle()
        val now = onNodeWithTag("chat").fetchSemanticsNode().size.height
        println("CHAT $high then $now; ${words().map { it.text.take(12) to it.at }}")
        assertEquals(high, now)
    }

    @Test
    fun `the chosen tab is in sight after the pane beside it takes its room back`() = runComposeUiTest {
        var width by mutableStateOf(730)
        var tab by mutableStateOf(0)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                HuginnTheme(darkTheme = true) { Box(Modifier.width(width.dp)) { WholeWordTabs(listOf("Conversation", "Screen", "Overview"), tab, { tab = it }) } }
            }
        }
        waitForIdle()
        onNodeWithText("Overview").performClick(); waitForIdle()
        assertEquals(2, tab)
        // The list slides in: the pane narrows step by step.
        for (w in 720 downTo 300 step 20) { width = w; waitForIdle() }
        val t = onNodeWithText("Overview", useUnmergedTree = true).fetchSemanticsNode()
        println("TAB overview at ${t.positionInRoot.x}, ${t.size.width} wide, of $width")
        assertTrue(t.positionInRoot.x + t.size.width <= width + 1f && t.positionInRoot.x >= 0f, "it ends at ${t.positionInRoot.x + t.size.width} of $width")
    }

    @Test
    fun `whichever tab a session opens on is in sight`() {
        for (width in listOf(280, 330, 412)) for (scale in listOf(1f, 1.5f, 2f)) for (i in 0..2) runComposeUiTest {
            show(width.dp, scale) { WholeWordTabs(listOf("Conversation", "Screen", "Overview"), i, {}) }
            val t = onNodeWithText(listOf("Conversation", "Screen", "Overview")[i], useUnmergedTree = true).fetchSemanticsNode()
            assertTrue(t.positionInRoot.x >= -1f && t.positionInRoot.x + t.size.width <= width + 1f, "$width at $scale, tab $i: ${t.positionInRoot.x} + ${t.size.width}")
        }
    }

    @Test
    fun `after a compaction the card does not say that nothing is in the window`() = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = true) {
                ContextCard(ContextCardFacts(usage = ContextUsage(used = 0, window = 1_000_000, percent = 0), contextPercent = 0), null, 0L, null, {})
            }
        }
        waitForIdle()
        val total = onNodeWithTag("context.total", useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString { it.text }
        assertEquals("not known yet", total)
    }

    @Test
    fun `every switch of the usage page has a name`() = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = true) { Column(Modifier.width(390.dp).verticalScroll(rememberScrollState())) { HeadroomSettingsSection(HeadroomSettings(), emptyList(), {}) } }
        }
        waitForIdle()
        assertEquals(emptyList(), nameless().filter { it.startsWith("Switch") })
    }

    private fun storage(): CleanupReport {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        return Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
            .decodeFromString(File(root, "core/src/commonTest/resources/cleanup-report.json").readText())
    }

    @Test
    fun `every switch and tick box of the storage page has a name`() = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = true) {
                Column(Modifier.width(390.dp).verticalScroll(rememberScrollState())) {
                    ServerStorageView(
                        ui = storage().let { CleanupUi(phase = CleanupPhase.READY, report = it, settings = it.settings!!) }, nowMs = 1764400000000L, onScan = {}, onRefresh = {}, onToggle = {}, onDelete = {},
                        onTranscripts = { _, _ -> }, onAutoEnabled = {}, onCompressTranscripts = {}, onReview = {},
                    )
                }
            }
        }
        waitForIdle()
        assertTrue(words().size > 12, "control: the page is there: ${words().map { it.text }}")
        assertEquals(emptyList(), nameless())
    }

    /** "365 sent so far" is part of the explanation, and a poll makes it 366. */
    @Test
    fun `an explanation that was opened stays open when a number in it moves on`() = runComposeUiTest {
        var sent by mutableStateOf(365)
        show(330.dp, 2f) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsToggleRow(
                    "a", "Message me when a session needs me", checked = true, onCheckedChange = {},
                    summary = "Sent by huginn as a push notification, and over huginn's alert relay when push does not get through, so it reaches you with this app " +
                        "closed. Also tells you when a long chat finishes. $sent sent so far.",
                )
            }
        }
        onNodeWithText("More").performClick(); waitForIdle()
        onNodeWithText("Less").assertExists()
        sent = 366; waitForIdle()
        onNodeWithText("Less").assertExists("it shut itself under the reader")
    }
}
