package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.ui.ConversationRuler
import com.silencelen.huginn.ui.RULER_TAG
import com.silencelen.huginn.ui.RulerMarks
import com.silencelen.huginn.ui.TranscriptGroups
import kotlin.test.Test

/**
 * The conversation's right edge on the desktop (D3c, the owner's note): where the
 * ruler shows, it is the scroll control and the default scroll bar is gone; where
 * there is no ruler (an older daemon with no index, an agent's stream) the bar
 * stays.
 */
@OptIn(ExperimentalTestApi::class)
class ConversationEdgeTest {

    private val index = PersonIndex(listOf(PersonMark(100, text = "first ask"), PersonMark(900, text = "last ask")), size = 1_000)

    private fun edge(idx: PersonIndex?, onAgent: Boolean) = runComposeUiTest {
        setContent {
            val list = rememberLazyListState()
            val thumb = remember { MutableInteractionSource() }
            val shown = idx?.takeIf { RulerMarks.shows(it, onAgent) }
            ConversationEdge(
                listState = list,
                thumb = thumb,
                ruler = shown?.let { i ->
                    {
                        ConversationRuler(
                            i, TranscriptGroups.group(emptyList()), 0, start = 0, end = 1_000,
                            listState = list, touch = false, onJump = {},
                        )
                    }
                },
                modifier = Modifier.size(400.dp, 300.dp),
            ) {
                LazyColumn(Modifier.fillMaxSize(), state = list) {
                    items(100) { Text("row $it", Modifier.height(40.dp)) }
                }
            }
        }
        if (shown(idx, onAgent)) {
            onNodeWithTag(RULER_TAG).assertExists()
            onNodeWithTag(CONVERSATION_SCROLLBAR_TAG).assertDoesNotExist()
        } else {
            onNodeWithTag(RULER_TAG).assertDoesNotExist()
            onNodeWithTag(CONVERSATION_SCROLLBAR_TAG).assertExists()
        }
    }

    private fun shown(idx: PersonIndex?, onAgent: Boolean) = RulerMarks.shows(idx, onAgent)

    @Test
    fun `with the ruler the default scroll bar is gone`() = edge(index, onAgent = false)

    @Test
    fun `an older daemon with no index keeps the default scroll bar`() = edge(null, onAgent = false)

    @Test
    fun `an index with no messages draws no ruler and keeps the bar`() = edge(PersonIndex(size = 1_000), onAgent = false)

    @Test
    fun `an agent's stream has no ruler and keeps the bar`() = edge(index, onAgent = true)
}
