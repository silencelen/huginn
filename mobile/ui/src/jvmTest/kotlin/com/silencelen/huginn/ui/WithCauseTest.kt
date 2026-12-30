package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.HuginnClient
import kotlin.test.Test
import kotlin.test.assertEquals

/** The cause hangs behind the sentence, where there is one and where somebody shows it. */
@OptIn(ExperimentalTestApi::class)
class WithCauseTest {
    private val raw = "reaching huginn: GET /v1/rounds: dial tcp 192.0.2.10:8787: connect: network is unreachable"

    @Test
    fun `the desktop gets the cause with the sentence, and a sentence of the server's has none`() = runComposeUiTest {
        val said = LinkWords.of(HuginnClient.HuginnException(502, raw, kind = "unreachable"), "x")
        setContent {
            CompositionLocalProvider(LocalCauseTip provides { cause, modifier, content -> Column(modifier) { content(); Text("behind it: $cause") } }) {
                Column {
                    WithCause("Could not stop this: $said") { Text("Could not stop this: $said") }
                    WithCause("no such round") { Text("no such round") }
                    WithCause(null) { Text("a hint") }
                }
            }
        }
        onNodeWithText("Could not stop this: $said").assertExists()
        onNodeWithText("behind it: $raw").assertExists()
        assertEquals(1, onAllNodesWithText("behind it", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("no such round").assertExists()
        onNodeWithText("a hint").assertExists()
    }

    @Test
    fun `where nobody shows causes the sentence stands alone`() = runComposeUiTest {
        val said = LinkWords.of(HuginnClient.HuginnException(502, raw, kind = "unreachable"), "x")
        setContent { WithCause(said) { Text(said) } }
        onNodeWithText(said).assertExists()
        assertEquals(0, onAllNodesWithText("192.0.2.10", substring = true).fetchSemanticsNodes().size)
    }
}
