package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CleanupAction
import com.silencelen.huginn.data.CleanupAuto
import com.silencelen.huginn.data.CleanupDeleteResult
import com.silencelen.huginn.data.CleanupItem
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.CleanupTranscripts
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Server storage page as a reader sees it, at the phone's 390 dp first.
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
@OptIn(ExperimentalTestApi::class)
class ServerStorageViewTest {

    private val gb = 1L shl 30
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    private fun fixture(): CleanupReport {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile } ?: error("no gradle root above ${File("").absolutePath}")
        return json.decodeFromString(File(root, "core/src/commonTest/resources/cleanup-report.json").readText())
    }

    private val now = 1764400000000L

    private fun ComposeUiTest.show(
        ui: CleanupUi,
        width: Int = 390,
        onDelete: () -> Unit = {},
        onToggle: (String) -> Unit = {},
        onReview: (() -> Unit)? = {},
    ) {
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                // A Column first: the theme's root surface hands its child the whole
                // window as a MINIMUM, which would make the width below a no-op.
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Box(Modifier.width(width.dp)) {
                        ServerStorageView(
                            ui = ui, nowMs = now, onScan = {}, onRefresh = {}, onToggle = onToggle, onDelete = onDelete,
                            onTranscripts = { _, _ -> }, onAutoEnabled = {}, onCompressTranscripts = {}, onReview = onReview,
                        )
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.texts(): List<String> =
        onAllNodesWithTag(STORAGE_ROOT_TAG, useUnmergedTree = true).fetchSemanticsNodes().flatMap { n ->
            fun walk(x: androidx.compose.ui.semantics.SemanticsNode): List<String> =
                (x.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList()) + x.children.flatMap { walk(it) }
            walk(n)
        }

    private fun ComposeUiTest.layoutOf(tag: String): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.single()
    }

    private fun ComposeUiTest.textOf(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            .config[SemanticsProperties.Text].joinToString("") { it.text }

    @Test
    fun `the fixture renders, an unknown kind as a generic row`() = runComposeUiTest {
        val r = fixture()
        show(CleanupUi(phase = CleanupPhase.READY, report = r, settings = r.settings!!))
        waitForIdle()
        val all = texts()
        assertTrue(all.any { it.startsWith("Other") }, "the unknown kind is drawn: $all")
        assertTrue(all.contains("Something newer servers list"), "$all")
        assertTrue(onAllNodesWithTag("storage.item.abcdefabcdef", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(all.contains("Cleaned automatically: 3.2 GB"), "$all")
        assertTrue(all.contains("Claude Code itself deletes conversations after 21 days."), "$all")
    }

    @Test
    fun `missing optional fields do not crash the page`() = runComposeUiTest {
        show(CleanupUi(phase = CleanupPhase.READY, report = json.decodeFromString("""{"v":1,"items":[{"id":"z"}]}""")))
        waitForIdle()
        assertTrue(onAllNodesWithTag("storage.item.z", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `nothing to approve still says what was cleaned`() = runComposeUiTest {
        val r = CleanupReport(
            scannedAt = now - 3_600_000,
            auto = CleanupAuto(enabled = true, freedBytes = 3 * gb, actions = listOf(CleanupAction("logs", "Rotated logs", 3 * gb, 12))),
        )
        show(CleanupUi(phase = CleanupPhase.READY, report = r))
        waitForIdle()
        val all = texts()
        assertTrue(all.contains(CleanupWords.NOTHING_TO_APPROVE), "$all")
        assertTrue(all.contains("Rotated logs · 12"), "$all")
        assertTrue(all.contains("Cleaned automatically: 3 GB"), "$all")
    }

    @Test
    fun `three selected - the confirm names their exact summed size`() = runComposeUiTest {
        val r = fixture()
        val sel = setOf("0f1e2d3c4b5a", "112233445566", "abcdefabcdef")
        show(CleanupUi(phase = CleanupPhase.READY, report = r, selected = sel))
        waitForIdle()
        val sum = CleanupRules.selectedBytes(r.items, sel)
        assertEquals("Delete selected (${CleanupWords.bytes(sum)})", textOf("storage.delete.label"))
        onNodeWithTag("storage.delete", useUnmergedTree = true).performScrollTo().performClick()
        waitForIdle()
        assertTrue(
            onAllNodesWithText(CleanupWords.confirmDelete(3, sum), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
            "the confirm says ${CleanupWords.confirmDelete(3, sum)}",
        )
    }

    @Test
    fun `a refusal shows its reason next to that item`() = runComposeUiTest {
        val r = fixture()
        show(
            CleanupUi(
                phase = CleanupPhase.READY, report = r,
                results = mapOf("112233445566" to CleanupDeleteResult("112233445566", false, 0, "it grew since the scan")),
                message = "Freed 1.3 GB. 1 refused.",
            ),
        )
        waitForIdle()
        assertEquals("Refused: it grew since the scan", textOf("storage.result.112233445566"))
    }

    @Test
    fun `transcripts - live count shown, compress only where the server allows it`() = runComposeUiTest {
        val r = CleanupReport(
            items = listOf(CleanupItem(id = "t1", kind = "transcripts", title = "Transcripts in /home/user/a", bytes = 2 * gb, canCompress = false)),
            transcripts = CleanupTranscripts(
                totalBytes = 14 * gb, count = 9, live = 3,
                byAge = listOf(com.silencelen.huginn.data.CleanupAgeBucket(30, 2 * gb, 4)),
            ),
        )
        show(CleanupUi(phase = CleanupPhase.READY, report = r))
        waitForIdle()
        val all = texts()
        assertTrue(all.contains("Conversations of ended sessions: 14 GB"), "$all")
        assertTrue(all.contains("3 sessions still run and are not offered here."), "$all")
        assertTrue(onAllNodesWithTag("storage.transcripts.compress", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag("storage.transcripts.delete", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `transcripts that can be compressed offer Compress`() = runComposeUiTest {
        val r = CleanupReport(
            items = listOf(CleanupItem(id = "t1", kind = "transcripts", bytes = 2 * gb, canCompress = true)),
            transcripts = CleanupTranscripts(
                totalBytes = 2 * gb, count = 1, byAge = listOf(com.silencelen.huginn.data.CleanupAgeBucket(60, 2 * gb, 1)),
            ),
        )
        show(CleanupUi(phase = CleanupPhase.READY, report = r))
        waitForIdle()
        assertTrue(onAllNodesWithTag("storage.transcripts.compress", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `while a scan runs, delete and scan are disabled`() = runComposeUiTest {
        val r = fixture()
        show(CleanupUi(phase = CleanupPhase.READY, report = r, selected = setOf("112233445566"), scanning = true))
        waitForIdle()
        onNodeWithTag("storage.delete", useUnmergedTree = true).assertIsNotEnabled()
        onNodeWithTag("storage.scan", useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun `with nothing in flight and something selected, delete is enabled`() = runComposeUiTest {
        show(CleanupUi(phase = CleanupPhase.READY, report = fixture(), selected = setOf("112233445566")))
        waitForIdle()
        onNodeWithTag("storage.delete", useUnmergedTree = true).assertIsEnabled()
    }

    @Test
    fun `an older daemon gets the update sentence and no buttons`() = runComposeUiTest {
        show(CleanupUi(phase = CleanupPhase.UNSUPPORTED))
        waitForIdle()
        assertEquals(listOf(CleanupWords.UPDATE_NEEDED), texts())
        assertTrue(
            onAllNodesWithTag(STORAGE_ROOT_TAG, useUnmergedTree = true).fetchSemanticsNodes().single().let { root ->
                fun any(x: androidx.compose.ui.semantics.SemanticsNode): Boolean =
                    hasClickAction().matches(x) || x.children.any { any(it) }
                !any(root)
            },
            "nothing to press",
        )
        assertFalse(texts().any { it.contains("Review with Claude") })
    }

    @Test
    fun `at 390 dp a long path loses its middle and the size is never cut`() = runComposeUiTest {
        val r = fixture()
        show(CleanupUi(phase = CleanupPhase.READY, report = r))
        waitForIdle()
        val id = "112233445566"
        val full = r.items.first { it.id == id }.path
        val shown = textOf("storage.path.$id")
        assertTrue("…" in shown, "the long path is elided: $shown")
        assertTrue(shown.startsWith("/home/user/"), "its start stays: $shown")
        assertTrue(shown.endsWith("disk-image-backup-2026.img"), "and its file name: $shown")
        assertTrue(shown.length < full.length)
        val pl = layoutOf("storage.path.$id")
        // The drawn line ends inside the width the path was given: nothing clipped.
        assertTrue(pl.lineCount == 1 && pl.getLineRight(0) <= pl.layoutInput.constraints.maxWidth, "the elided path fits its line")
        assertEquals("4 GB", textOf("storage.size.$id"))
        val sl = layoutOf("storage.size.$id")
        assertTrue(sl.lineCount == 1 && sl.getLineRight(0) <= sl.layoutInput.constraints.maxWidth, "the size is drawn whole")
        // and a short path is left alone
        assertEquals("/home/user/.local/share/thing", textOf("storage.path.abcdefabcdef"))
    }

    @Test
    fun `while a background scan runs the last report stays and the page says so`() = runComposeUiTest {
        val r = fixture()
        show(CleanupUi(phase = CleanupPhase.READY, report = r, selected = setOf("112233445566"), scanning = true, scanStartedAt = now - 60_000))
        waitForIdle()
        assertTrue(textOf("storage.scanning").startsWith("Scanning… started "), textOf("storage.scanning"))
        assertTrue(textOf("storage.scanning").endsWith("this can take a few minutes."))
        assertTrue(onAllNodesWithTag("storage.item.112233445566", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "the last report is still shown")
        onNodeWithTag("storage.delete", useUnmergedTree = true).assertIsNotEnabled()
        onNodeWithTag("storage.scan", useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun `only the transcript ages with bytes in them are offered`() = runComposeUiTest {
        show(CleanupUi(phase = CleanupPhase.READY, report = fixture()))
        waitForIdle()
        for (d in listOf(7, 14, 30, 60)) {
            assertTrue(onAllNodesWithTag("storage.transcripts.age.$d", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "$d offered")
        }
        assertTrue(onAllNodesWithTag("storage.transcripts.age.90", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(), "90 has nothing in it")
    }

    @Test
    fun `no age with anything in it offers no transcript buttons`() = runComposeUiTest {
        val r = CleanupReport(
            items = listOf(CleanupItem(id = "t1", kind = "transcripts", bytes = gb, canCompress = true)),
            transcripts = CleanupTranscripts(totalBytes = gb, count = 1, byAge = listOf(com.silencelen.huginn.data.CleanupAgeBucket(7, 0, 0))),
        )
        show(CleanupUi(phase = CleanupPhase.READY, report = r))
        waitForIdle()
        assertTrue(onAllNodesWithTag("storage.transcripts.delete", useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag("storage.transcripts.none", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `auto switched off by the server's env - switch disabled, and it says where`() = runComposeUiTest {
        val r = fixture().copy(scanError = "the scan ran out of time")
        show(CleanupUi(phase = CleanupPhase.READY, report = r, settings = com.silencelen.huginn.data.CleanupSettings(autoEnabled = false, autoDisabledByEnv = true)))
        waitForIdle()
        onNodeWithTag("storage.auto", useUnmergedTree = true).assertIsNotEnabled()
        assertTrue(texts().contains(CleanupWords.AUTO_ENV_OFF), "${texts()}")
        assertEquals(CleanupWords.scanFailed("the scan ran out of time"), textOf("storage.scan-error"))
    }

    @Test
    fun `an archived session renders like any other item`() = runComposeUiTest {
        val r = CleanupReport(items = listOf(CleanupItem(id = "ar", kind = "archive", title = "old-lane", bytes = 3 * gb)))
        show(CleanupUi(phase = CleanupPhase.READY, report = r))
        waitForIdle()
        assertTrue(texts().contains("old-lane"))
        assertEquals("3 GB", textOf("storage.size.ar"))
    }
}
