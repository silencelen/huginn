package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone's session screen is laid out by the `:ui` pieces PhoneSessionShiftTest
 * measures (F3, the phone's port of the desktop's E20), and keeps the work line one
 * sentence that opens nothing.
 *
 * `:app` has no Compose test runner, so this reads the source: the measurement
 * proves the pieces, this proves the screen still uses them. What only the device
 * can show is left to the walk on a phone: the real fonts, the system font scale,
 * the IME, and the Android-only pieces in the slots.
 */
class SessionOpenShiftSourceTest {

    private fun root(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")

    private val screen: String by lazy {
        val f = File(root(), "app/src/main/kotlin/com/silencelen/huginn/ui/SessionScreen.kt")
        f.readText().also { assertTrue("SessionScreen.kt read as ${it.length} chars — wrong file", it.length > 5_000) }
    }

    @Test
    fun `the history loading line is drawn by the header, never over the list`() {
        assertTrue("the tabs and the context strip are not in the shared header", "SessionHeaderFrame(headerLoad) {" in screen)
        assertTrue(
            "the header's line does not follow the stream on screen",
            "selectedStream != null -> agentHistoryLoad" in screen && "tab != 0 -> EarlierLoad.IDLE" in screen,
        )
        assertFalse("the screen draws its own earlier-page line again", "EarlierLoadingLine(" in screen)
    }

    @Test
    fun `the band is laid over the list, which keeps its room`() {
        assertTrue("the conversation is not in the shared frame", "ConversationFrame(" in screen)
        assertTrue("the pills and the work line are not laid over the list", "ConversationBand {" in screen)
        assertTrue("the list does not keep the band's room above its first row", "top = 8.dp + bandRoom" in screen)
        assertTrue("the room is not the shared one", "val bandRoom = conversationBandRoom()" in screen)
    }

    /** F3c (12-06): "move the status line on mobile back to above the chat input box like it is on desktop". */
    @Test
    fun `the work line is laid over the list's bottom edge, which keeps its room while it shows`() {
        val foot = screen.indexOf("ConversationFoot {")
        assertTrue("the work line is not laid over the list's bottom edge", foot >= 0)
        assertTrue("the list does not keep the line's room below its last row", "bottom = 4.dp + lineRoom" in screen)
        assertTrue("the line's height is not the shared one", "val lineHeight = workLineRoom()" in screen)
        // F5d (12-06, "margin only while it shows"): no room while no line is drawn.
        assertTrue("the room is kept while no line is drawn", "val lineRoom = if (showWorkStrip) lineHeight else 0.dp" in screen)
        assertTrue("the room and the line are not decided together", "if (showWorkStrip) {\n            ConversationFoot {" in screen)
        val band = screen.indexOf("ConversationBand {")
        assertTrue("the pills' band is gone or comes after the line", band in 0 until foot)
        assertFalse("the work line is back in the band at the top", "WorkLine(" in screen.substring(band, foot))
        assertTrue("\"Back to bottom\" lies over the work line", "modifier = Modifier.padding(bottom = lineRoom)" in screen)
    }

    @Test
    fun `the ruler's lane is kept from the first frame`() {
        assertTrue("the lane is not reserved", "rulerRoom = if (onAgent) 0.dp else RULER_TOUCH_WIDTH" in screen)
        assertTrue("the ruler left its back-gesture exclusion", "modifier = Modifier.systemGestureExclusion()" in screen)
    }

    @Test
    fun `the work line is one shared sentence and opens nothing`() {
        assertTrue("the work line is not the shared one", "WorkLine(" in screen && "WorkSummary.sentence(" in screen)
        assertFalse("the work sheet is back", "WorkSheet(" in screen || "ModalBottomSheet(" in screen)
        assertFalse("the work line has its chevron back", "Open work details" in screen)
    }
}
