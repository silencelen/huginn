package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** With one rule to allow, as Claude Code mostly offers it, and large text: the answers are in sight. */
@OptIn(ExperimentalTestApi::class)
class CardRoomTest {
    private val rule = """[{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"npm run build:*"}],"behavior":"allow","destination":"localSettings"}]"""
    private fun inSight(room: Dp, size: Size, density: Density) = runSkikoComposeUiTest(size, density) {
        val q = SessionQuestion(id = "r$room", kind = "permission", toolName = "Bash", fingerprint = "f", bound = true, suggestions = Json.parseToJsonElement(rule).jsonArray.toList(),
            input = buildJsonObject { put("command", JsonPrimitive((1..400).joinToString("\n") { "echo step $it" })); put("description", JsonPrimitive("Build the orchard and send it")) })
        setContent {
            HuginnTheme(darkTheme = true) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth())
                    Box(Modifier.fillMaxWidth().heightIn(max = room)) { PinnedCards { BoxWithConstraints { QuestionCard(question = q, maxHeight = maxHeight, onAnswer = { _: JsonObject -> }) } } }
                }
            }
        }
        waitForIdle()
        onNodeWithText("Yes").assertIsDisplayed()
    }

    @Test fun `in a window of 900 by 600`() = inSight(300.dp, Size(900f, 600f), Density(1f, 2f))
    @Test fun `on a folded phone`() = inSight(420.dp, Size(1080f, 2092f), Density(2.625f, 2f))
    @Test fun `on a folded phone with its keyboard open`() = inSight(220.dp, Size(1080f, 2092f), Density(2.625f, 2f))
    @Test fun `on a folded phone with its keyboard open and text of the usual size`() = inSight(220.dp, Size(1080f, 2092f), Density(2.625f, 1f))
}
