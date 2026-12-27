package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyPlace
import com.silencelen.huginn.data.BuddyPlaces
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyTownSearch
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.system.PhoneRowMetrics
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What somebody pastes into the field for the town of the garden: it stays on one line there, with the cursor where that belongs, and no letter of it is cut in half. */
@OptIn(ExperimentalTestApi::class)
class BuddyTownPasteTest {
    private val asked = mutableListOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val search = BuddyTownSearch(scope, towns = { asked += it; BuddyPlaces(listOf(BuddyPlace(it))) to null }, set = { null }, pauseMs = 0)
    private val buddy = BuddyState(available = true, view = BuddyView(hatched = true, buddy = Buddy(name = "Skaii")))

    @AfterTest
    fun cleanup() = scope.cancel()

    private fun ComposeUiTest.shows(phone: Boolean) {
        search.open()
        setContent { HuginnTheme(darkTheme = true, rowMetrics = if (phone) PhoneRowMetrics else DesktopRowMetrics, rootSurface = true) { Search(phone) } }
        waitForIdle()
    }

    @Composable
    private fun Search(phone: Boolean) = if (phone) BuddyTownSheet(search, buddy, titled = true) else BuddyTownDialog(search, buddy)

    private val ComposeUiTest.field get() = onNodeWithTag(TOWN_FIELD_TAG)
    private fun ComposeUiTest.stands(): String = field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun ComposeUiTest.cursor(): TextRange = field.fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
    private fun ComposeUiTest.lines(): Int = mutableListOf<TextLayoutResult>().also { all -> field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(all) } }.single().lineCount

    private fun pasted(phone: Boolean) = runComposeUiTest {
        shows(phone)
        field.performTextInput("New\nYork")
        waitForIdle()
        assertEquals("New York" to 1, stands() to lines())
        assertEquals("New York", asked.last())
        // In the middle of what stands there: whoever types on does that behind it.
        field.performTextClearance()
        field.performTextInput("StFlour")
        field.performTextInputSelection(TextRange(2))
        field.performTextInput(".\n")
        waitForIdle()
        assertEquals("St. Flour" to TextRange(4), stands() to cursor())
        field.performTextInput("x")
        waitForIdle()
        assertEquals("St. xFlour" to 1, stands() to lines())
        assertEquals("St. xFlour", asked.last())
    }

    @Test
    fun `a line break in it is a blank there`() = pasted(phone = false)

    @Test
    fun `and so it is on a phone`() = pasted(phone = true)

    @Test
    fun `where it is too long it ends after a whole letter`() = runComposeUiTest {
        shows(phone = false)
        val smile = "\uD83D\uDE00"
        for ((all, stands) in listOf("a".repeat(79) + smile to "a".repeat(79), "a".repeat(78) + smile + "b" to "a".repeat(78) + smile, "b".repeat(100) to "b".repeat(80))) {
            field.performTextClearance()
            field.performTextInput(all)
            waitForIdle()
            assertEquals(stands, stands())
            assertEquals(stands, asked.last())
        }
    }
}
