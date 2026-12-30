package com.silencelen.huginn.desktop.setup

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.desktop.core.CoreSetup
import com.silencelen.huginn.desktop.ui.setup.CoreAtBootRow
import kotlin.test.Test
import kotlin.test.assertEquals

/** What Connect sets up on this computer stands there before it is pressed, and can be refused. */
@OptIn(ExperimentalTestApi::class)
class CoreAtBootRowTest {
    @Test
    fun `it is said, it is on, and a press refuses it`() = runComposeUiTest {
        SetupDrafts.atBoot = true
        setContent { CoreAtBootRow() }
        onNodeWithText(CoreSetup.AT_BOOT, substring = true).assertIsDisplayed()
        onNode(isToggleable()).assertIsOn().performClick()
        waitForIdle()
        onNode(isToggleable()).assertIsOff()
        assertEquals(false, SetupDrafts.atBoot, "refused, and Connect would set it up all the same")
        SetupDrafts.atBoot = true
    }
}
