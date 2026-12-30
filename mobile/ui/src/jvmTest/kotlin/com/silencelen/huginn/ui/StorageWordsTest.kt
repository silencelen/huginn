package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.CleanupAgeBucket
import com.silencelen.huginn.data.CleanupItem
import com.silencelen.huginn.data.CleanupKept
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.CleanupSettings
import com.silencelen.huginn.data.CleanupTranscripts
import com.silencelen.huginn.data.CleanupTranscriptsAnswer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The question before conversations are deleted names all that go, on a server that keeps the chats' and on an older one that does not. */
@OptIn(ExperimentalTestApi::class)
class StorageWordsTest {
    private val gb = 1L shl 30

    private fun ComposeUiTest.page(kept: CleanupKept?, asked: MutableList<Pair<Int, String>> = mutableListOf()) = setContent {
        MaterialTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ServerStorageView(
                    ui = CleanupUi(
                        phase = CleanupPhase.READY,
                        report = CleanupReport(
                            items = listOf(CleanupItem(id = "t1", kind = "transcripts", bytes = 2 * gb, canCompress = true)),
                            transcripts = CleanupTranscripts(totalBytes = 2 * gb, count = 4, byAge = listOf(CleanupAgeBucket(30, 2 * gb, 4)), kept = kept),
                        ),
                    ),
                    nowMs = 1764400000000L, onScan = {}, onRefresh = {}, onToggle = {}, onDelete = {},
                    onTranscripts = { days, action -> asked += days to action }, onAutoEnabled = {}, onCompressTranscripts = {}, onReview = null,
                )
            }
        }
    }

    private fun ComposeUiTest.said(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString("").orEmpty() }

    private fun question(kept: CleanupKept?, verb: String): String {
        var said = ""
        runComposeUiTest {
            page(kept)
            onNodeWithTag("storage.transcripts.$verb", useUnmergedTree = true).performClick()
            waitForIdle()
            said = this.said("storage.transcripts.confirm.text").single()
        }
        return said
    }

    @Test
    fun `the switch and the line under it never contradict each other`() = runComposeUiTest {
        var on by mutableStateOf(false)
        setContent {
            MaterialTheme {
                ServerStorageView(
                    ui = CleanupUi(phase = CleanupPhase.READY, report = CleanupReport(), settings = CleanupSettings(autoEnabled = on)),
                    nowMs = 1764400000000L, onScan = {}, onRefresh = {}, onToggle = {}, onDelete = {}, onTranscripts = { _, _ -> }, onAutoEnabled = { on = it }, onCompressTranscripts = {}, onReview = null,
                )
            }
        }
        onNodeWithText(CleanupWords.AUTO_OFF).assertExists()
        onNodeWithTag("storage.auto").performClick()
        waitForIdle()
        onNodeWithText(CleanupWords.AUTO_OFF).assertDoesNotExist()
        onNodeWithText(CleanupWords.AUTO_WAS_OFF).assertExists()
    }

    @Test
    fun `where chats keep theirs it says so`() {
        assertEquals("Delete the conversations of ended sessions older than 30 days (2 GB)? This cannot be undone. Chats keep theirs.", question(CleanupKept(chats = 3), "delete"))
        assertEquals("Compress the conversations of ended sessions older than 30 days (2 GB)? They can be restored. Chats keep theirs.", question(CleanupKept(), "compress"))
    }

    @Test
    fun `an older server takes the chats' as well, and it is said before the press`() {
        for (verb in listOf("delete", "compress")) question(null, verb).let { assertTrue("of ended sessions and of chats" in it && "keep" !in it, it) }
    }

    @Test
    fun `how many are left alone stands under the live ones, for one and for many`() = runComposeUiTest {
        page(CleanupKept(chats = 1))
        assertEquals(listOf("1 conversation of a chat, a round, a project or an archived session is kept."), said("storage.transcripts.kept"))
        assertEquals("12 conversations of chats, rounds, projects and archived sessions are kept.", CleanupWords.keptLine(CleanupKept(chats = 5, rounds = 4, projects = 2, archives = 1)))
        assertEquals("Chats keep their conversations.", CleanupWords.keptLine(CleanupKept()))
        assertNull(CleanupWords.keptLine(null))
    }

    @Test
    fun `the server's own shape is read, and one that leaves it out is an older server`() {
        val json = Json { ignoreUnknownKeys = true }
        assertEquals(CleanupKept(2, 1, 0, 4), json.decodeFromString<CleanupTranscripts>("""{"count":1,"kept":{"chats":2,"rounds":1,"projects":0,"archives":4,"pages":9}}""").kept)
        assertNull(json.decodeFromString<CleanupTranscripts>("""{"count":1}""").kept)
    }

    @Test
    fun `one conversation and several`() {
        assertEquals("Deleted 1 transcript, 1 GB freed.", CleanupWords.transcriptsDone("delete", CleanupTranscriptsAnswer(count = 1, freedBytes = gb)))
        assertEquals("Compressed 2 transcripts, 1 GB saved.", CleanupWords.transcriptsDone("compress", CleanupTranscriptsAnswer(count = 2, freedBytes = gb)))
    }
}
