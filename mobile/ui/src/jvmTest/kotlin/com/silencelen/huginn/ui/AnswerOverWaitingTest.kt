package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runInternalSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * In a chat the answer that is being written stands over what waits for its end, and is no row of the conversation
 * yet: a message that is open for writing stays where it is all the same, however long that answer gets.
 */
@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class)
class AnswerOverWaitingTest {
    /** The rows of the answer, and how high its last one is. */
    private var parts by mutableStateOf(1)
    private var high by mutableStateOf(40)

    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }
    private fun ComposeUiTest.save(): Float = runCatching { onNode(hasText("Save") and hasClickAction()).fetchSemanticsNode().positionInRoot.y }.getOrDefault(Float.NaN)

    @Test
    fun `a message that is open for writing stays where it is while the answer over it grows`() =
        runInternalSkikoComposeUiTest(411, 500, Density(1f), EmptyCoroutineContext, null, StandardTestDispatcher()) {
            mainClock.autoAdvance = false
            val list = LazyListState()
            val queue = mutableStateOf<CcQueue?>(CcQueue(certain = true, items = List(2) { CcQueueItem(id = "aaaaaaaaaaa$it", text = "Message $it", at = 1_000_000L, editable = true) }))
            setContent {
                HuginnTheme(darkTheme = true) {
                    val host = rememberQueuedMessages(key = "c1", chat = true, onDelete = { QueueEditResult(ok = true) }, onEdit = { _, _ -> QueueEditResult(ok = true) }, polled = queue)
                    val rows = TranscriptGroups.group(QueuedEdits.withQueued(emptyList(), host.queue))
                    val keys = TranscriptGroups.keys(rows)
                    // So many rows were said before, and they are not among [rows] either.
                    val above = 30 + parts
                    FollowNewest(list, itemCount = above + rows.size, revision = parts to high, key = 0, writing = host.writing(rows, keys), above = above)
                    CompositionLocalProvider(LocalQueuedMessages provides host) {
                        Box(Modifier.size(411.dp, 500.dp)) {
                            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                items(30, key = { "s$it" }) { Box(Modifier.fillMaxWidth().height(30.dp)) }
                                items(parts, key = { "a$it" }) { Box(Modifier.fillMaxWidth().height((if (it == parts - 1) high else 40).dp)) }
                                items(rows.size, key = { keys[it] }) { TranscriptRowItem(rows[it], onCopy = {}) }
                            }
                        }
                    }
                }
            }
            frames(120)
            onAllNodesWithText("Edit", useUnmergedTree = true)[0].performTouchInput { click() }
            frames(60)
            val at = save()
            assertTrue(at in 0f..480f, "Save can be pressed: it is at $at")
            var most = 0f
            for (n in 1..12) {
                if (n % 4 == 0) { parts += 1; high = 40 } else high += 60
                repeat(12) { frames(1); most = maxOf(most, abs(save() - at).let { if (it.isNaN()) 999f else it }) }
            }
            assertTrue(most <= 1f, "it went $most dp away")
        }
}
