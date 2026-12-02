package com.silencelen.huginn.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The consent card and the sharing banner, drawn. The card is the person's
 * consent, so what it says is the contract: who asks, the session's own words
 * as a labelled line (never markup, never a control character), and - where
 * this machine cannot share - why, with Accept that cannot be pressed.
 */
@OptIn(ExperimentalTestApi::class)
class ShareCardsTest {

    private val hostile = Share(
        id = "a", session = "main", kind = "watch", state = "offered",
        reason = "**see** <b>this</b>\u202E\u0007 [link](http://example.com)\nnow",
    )

    @Test
    fun `the card names the session and shows its words as plain text`() = runComposeUiTest {
        var accepted = 0
        var declined = 0
        setContent {
            HuginnTheme {
                ShareConsentCard(hostile, refusal = null, note = null, onAccept = { accepted++ }, onDecline = { declined++ })
            }
        }
        onNodeWithText("main wants to see your screen").assertExists()
        val line = "Its reason: **see** <b>this</b> [link](http://example.com) now"
        onNodeWithText(line).assertExists()
        assertTrue(line.none { it.isISOControl() || it == '\u202E' })
        onNodeWithTag("$SHARE_CARD_TAG.accept").assertIsEnabled().performClick()
        onNodeWithTag("$SHARE_CARD_TAG.decline").performClick()
        assertEquals(1, accepted)
        assertEquals(1, declined)
    }

    @Test
    fun `where this machine cannot share, the card says why and Accept cannot be pressed`() = runComposeUiTest {
        var accepted = 0
        setContent {
            HuginnTheme {
                ShareConsentCard(hostile, refusal = Shares.WAYLAND_REFUSAL, note = null, onAccept = { accepted++ }, onDecline = {})
            }
        }
        onNodeWithText(Shares.WAYLAND_REFUSAL, substring = true).assertExists()
        onNodeWithTag("$SHARE_CARD_TAG.accept").assertIsNotEnabled().performClick()
        assertEquals(0, accepted)
        onNodeWithTag("$SHARE_CARD_TAG.decline").assertIsEnabled()
    }

    @Test
    fun `while this client's Accept is on its way, neither button can be pressed`() = runComposeUiTest {
        var accepted = 0
        var declined = 0
        setContent {
            HuginnTheme {
                ShareConsentCard(hostile, refusal = null, note = null, onAccept = { accepted++ }, onDecline = { declined++ }, pending = true)
            }
        }
        onNodeWithTag("$SHARE_CARD_TAG.accept").assertIsNotEnabled().performClick()
        onNodeWithTag("$SHARE_CARD_TAG.decline").assertIsNotEnabled().performClick()
        assertEquals(0, accepted)
        assertEquals(0, declined)
    }

    @Test
    fun `the banner says who sees the screen and its Stop stops`() = runComposeUiTest {
        var stopped = 0
        setContent { HuginnTheme { SharingBanner("Sharing your screen with main", onStop = { stopped++ }) } }
        onNodeWithTag(SHARE_BANNER_TAG).assertExists()
        assertEquals(1, onAllNodesWithText("Sharing your screen with main").fetchSemanticsNodes().size)
        onNodeWithTag("$SHARE_BANNER_TAG.stop").performClick()
        assertEquals(1, stopped)
    }

    /**
     * J7: the session's words are drawn clipped to their own lines (maxLines
     * plus a clip) on the card and on the banner (the desktop's share bar draws
     * the banner), so marks stacked on a letter never paint over the card.
     */
    @Test
    fun `the session's words are drawn clipped to their own lines`() {
        val src = File("src/commonMain/kotlin/com/silencelen/huginn/ui/ShareCards.kt").readText()
        for (anchor in listOf("Shares.cardTitle(share.session)", "Shares.reasonLine(share.reason)", "line,\n                style = MaterialTheme.typography.labelLarge")) {
            val at = src.indexOf(anchor)
            assertTrue(at >= 0, "ShareCards.kt lost $anchor")
            val call = src.substring(at, src.indexOf("\n            )", at))
            assertTrue("maxLines = " in call && "clipToBounds()" in call, "drawn unclipped: $call")
        }
    }
}
