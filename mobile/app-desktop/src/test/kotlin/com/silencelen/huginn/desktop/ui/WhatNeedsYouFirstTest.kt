package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.session.rememberStatusLine
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** A session that asks something says so before all else: over its conversation, and in its row. */
@OptIn(ExperimentalTestApi::class)
class WhatNeedsYouFirstTest {
    private val verbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})
    private val asks = SessionQuestion(id = "q", kind = "permission", toolName = "Bash", fingerprint = "f", bound = true,
        input = buildJsonObject { put("command", JsonPrimitive("npm run build && rsync")) })
    private val scrap = listOf("  2. Yes, and don't ask again", "  3. Tell Claude what to change")

    private fun ComposeUiTest.count(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `over a question it does not say just finished`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                val page = TranscriptPage(tasks = listOf(com.silencelen.huginn.data.BgTask(id = "t", command = "sleep")))
                Text(rememberStatusLine(page, Screen(questions = listOf(asks)), working = true, name = "s", now = { 1_000_000L })?.sentence.orEmpty())
            }
        }
        mainClock.advanceTimeBy(100)
        onNodeWithText("Waiting for your answer").assertIsDisplayed()
    }

    @Test
    fun `the row of a session that asks does not show a scrap of its terminal`() = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = true) {
                Box(Modifier.width(300.dp)) {
                    SessionsList(listOf(Session(name = "orchard", state = "attention", preview = scrap), Session(name = "photos", state = "idle", preview = listOf("all done"))),
                        true, null, Selection(), {}, {}, {}, verbs)
                }
            }
        }
        waitForIdle()
        assertEquals(0, count("Tell Claude what to change"))
        assertEquals(1, count("Waiting for your answer"))
        assertEquals(1, count("all done"), "the others are as they were")
    }
}
