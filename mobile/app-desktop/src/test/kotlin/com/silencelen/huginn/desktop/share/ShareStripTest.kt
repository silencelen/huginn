package com.silencelen.huginn.desktop.share

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.ui.SHARE_CARD_TAG
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

/** The strip's card, pressed: which screen an Accept with no chip picked shares. */
@OptIn(ExperimentalTestApi::class)
class ShareStripTest {

    /**
     * J6: the default (the screen the main window is on) is resolved at the
     * PRESS. The window moved to the other screen after the card first showed:
     * the share pins the screen the window is on when Accept is pressed.
     */
    @Test
    fun `Accept with no chip picked pins the screen the window is on at the press`() = runComposeUiTest {
        val a = FakeScreen("\\Display0", LEFT)
        val b = FakeScreen("\\Display1", RIGHT)
        var appOn = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        val counter = CountingGrabber()
        val shares = DesktopShares(
            scope = scope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(listOf(a, b)),
            grabber = { counter.grabber() },
            refusal = { null },
            defaultScreen = { appOn },
            log = {},
        )
        try {
            shares.onDigest(listOf(share("offered")))
            setContent {
                HuginnTheme(darkTheme = true, rowMetrics = com.silencelen.huginn.ui.system.DesktopRowMetrics, rootSurface = true) {
                    ShareStrip(shares)
                }
            }
            waitForIdle()
            appOn = 1
            onNodeWithTag("$SHARE_CARD_TAG.accept").performClick()
            waitForIdle()
            assertEquals(listOf(ScreenPin.of(b)), shares.captures.value.map { it.pin }, "the screen the window was on when the card showed")
        } finally {
            scope.cancel()
        }
    }
}
