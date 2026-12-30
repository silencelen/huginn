package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.DaemonTlsException
import com.silencelen.huginn.data.HuginnClient
import java.net.ConnectException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What stands in a list's place while no server has said that it is empty. */
@OptIn(ExperimentalTestApi::class)
class ListNotLoadedTest {
    private val raw = "Failed to connect to /192.0.2.10:8787"

    private fun standing(e: Throwable) = ListStandings().also { it.failed("sessions", e) }.of.value.getValue("sessions")

    private fun ComposeUiTest.show(standing: ListStanding, wide: Int = 411, size: Float = 1f, trying: Boolean = false, again: () -> Unit = {}, settings: () -> Unit = {}) = setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f, size)) {
            MaterialTheme { Box(Modifier.width(wide.dp)) { ListNotLoaded("sessions", standing, trying = trying, onTryAgain = again, onOpenSettings = settings) } }
        }
    }

    private fun ComposeUiTest.has(words: String) = onAllNodesWithText(words, substring = true).fetchSemanticsNodes().size

    @Test
    fun `a server that cannot be reached is named, can be asked again and tells why on request`() = runComposeUiTest {
        var again = 0
        show(standing(ConnectException(raw)), again = { again++ })
        onNodeWithText("The sessions could not be loaded").assertExists()
        onNodeWithText(LinkWords.of(ConnectException(raw), "")).assertExists()
        assertEquals(0, has("No sessions") + has("192.0.2.10"))
        onNodeWithText("Try again").performClick()
        assertEquals(1, again)
        onNodeWithText("What went wrong").performClick()
        onNodeWithText(raw).assertExists()
        onNodeWithText("Hide what went wrong").performClick()
        assertEquals(0, has(raw))
    }

    @Test
    fun `while it is asked again nobody asks twice`() = runComposeUiTest {
        show(standing(ConnectException(raw)), trying = true)
        onNodeWithText("Trying…").assertIsNotEnabled()
    }

    @Test
    fun `before the first answer it is on its way, and not empty`() = runComposeUiTest {
        show(ListStanding())
        onNodeWithText("Loading sessions…").assertExists()
        assertEquals(0, has("No sessions") + has("Try again"))
    }

    @Test
    fun `without a token the way leads to Settings`() = runComposeUiTest {
        var opened = 0
        show(standing(HuginnClient.HuginnException(401, HuginnClient.NO_TOKEN)), settings = { opened++ })
        onNodeWithText("Open Settings").performClick()
        assertEquals(1, opened)
        assertEquals(0, has("Try again"))
    }

    @Test
    fun `where somebody may be in between nobody is asked to try again`() = runComposeUiTest {
        show(standing(DaemonTlsException(DaemonTlsException.Kind.INTERCEPTED, DaemonTls.INTERCEPTED)))
        onNodeWithText(DaemonTls.INTERCEPTED, ignoreCase = true).assertExists()
        assertEquals(0, has("Try again") + has("Open Settings") + has("What went wrong"), "and nothing says the same once more")
    }

    @Test
    fun `where it has no room it scrolls, and trying again is always within reach`() = runComposeUiTest {
        var again = 0
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MaterialTheme { Column(Modifier.size(320.dp, 200.dp), Arrangement.Center) { ListNotLoaded("chats", standing(ConnectException(raw)), onTryAgain = { again++ }) } }
            }
        }
        onNodeWithText("Try again").assertIsNotDisplayed()
        onNodeWithText("Try again").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, again)
    }

    @Test
    fun `it can be read on the narrowest phone and with the largest text`() {
        for (wide in listOf(320, 411)) for (size in listOf(1f, 1.5f, 2f)) for (s in listOf(ConnectException(raw), DaemonTlsException(DaemonTlsException.Kind.INTERCEPTED, DaemonTls.INTERCEPTED), HuginnClient.HuginnException(401, HuginnClient.NO_TOKEN))) runComposeUiTest {
            show(standing(s), wide, size)
            val root = onNode(isRoot()).fetchSemanticsNode().boundsInRoot
            for (n in onAllNodes(hasText("", substring = true)).fetchSemanticsNodes()) {
                val laid = mutableListOf<TextLayoutResult>().also { n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.firstOrNull() ?: continue
                val whole = (0 until laid.lineCount).none { laid.isLineEllipsized(it) || laid.getLineRight(it) > n.boundsInRoot.width + 1f }
                assertTrue(whole && !laid.didOverflowHeight && n.boundsInRoot.right <= root.right + 0.5f, "$wide dp, text $size: ${n.config[SemanticsProperties.Text]}")
            }
            for (b in onAllNodes(hasClickAction()).fetchSemanticsNodes()) assertTrue(b.touchBoundsInRoot.height >= 47.5f, "$wide dp, text $size: a press needs room, ${b.touchBoundsInRoot}")
        }
    }
}
