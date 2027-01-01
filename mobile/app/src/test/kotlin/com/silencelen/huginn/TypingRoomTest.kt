package com.silencelen.huginn

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Held sideways, with the keyboard up, the message box had some 20 dp: what stands over a conversation took the rest. Only the screens can be read here, as in [KeyboardLayoutTest]. */
class TypingRoomTest {
    @Test
    fun `what stands over a conversation goes while somebody types in a low window`() {
        for ((page, head) in listOf("SessionScreen" to "SessionHeaderFrame(headerLoad) {", "ChatScreen" to "ChatOptionsBar(")) {
            val text = File("src/main/kotlin/com/silencelen/huginn/ui/$page.kt").readText()
            assertTrue("$page: its head stays", "if (!typingInLowWindow()) $head" in text)
        }
    }
}
