package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runInternalSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A conversation that is back as its reader left it, further up than its newest: its list opens where it stands. */
@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class)
class FollowStaysTest {
    /** [late]: the rows come after the list was on the screen without any, as they do on the way back to a session. */
    private fun back(late: Boolean) { val wrong = listOf(true, false).mapNotNull { queued -> runCatching { one(late, queued) }.exceptionOrNull() }; wrong.firstOrNull()?.let { throw it } }

    /** [queued]: an effect waits for its turn, as on a phone, and does not run inside of the composition. */
    private fun one(late: Boolean, queued: Boolean) = (if (queued) { t: ComposeUiTest.() -> Unit -> runInternalSkikoComposeUiTest(1024, 768, Density(1f), EmptyCoroutineContext, null, StandardTestDispatcher()) { t() } } else { t -> runComposeUiTest { t() } }) {
        val list = LazyListState(30, 7)
        var rows by mutableStateOf(if (late) 0 else 80)
        var stays by mutableStateOf(!late)
        var revision by mutableStateOf(0L)
        lateinit var follow: Follow.State
        setContent {
            follow = FollowNewest(listState = list, itemCount = rows, revision = revision, key = "s1", stays = stays)
            Box(Modifier.size(300.dp, 400.dp)) { LazyColumn(state = list) { items((0 until rows).toList(), key = { it }) { Box(Modifier.fillMaxWidth().height(40.dp)) } } }
        }
        waitForIdle()
        if (late) { stays = true; rows = 80; waitForIdle() }
        assertEquals(30, list.firstVisibleItemIndex, "where they read, queued $queued")
        assertFalse(follow.following, "they are not at the newest, so they do not follow it")
        // The next that arrives leaves them there.
        rows = 81; revision = 1; waitForIdle()
        assertEquals(30, list.firstVisibleItemIndex, "after something has come")
    }

    @Test fun `it stays where they read, with its rows there at once`() = back(late = false)

    @Test fun `it stays where they read, with its rows there a moment later`() = back(late = true)
}
