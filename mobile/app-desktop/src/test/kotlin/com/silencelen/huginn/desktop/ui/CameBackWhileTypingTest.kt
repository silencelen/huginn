package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.silencelen.huginn.desktop.ui.common.ComposerFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A message box that has just been opened puts in what was typed for it, and shows each part before it takes the next. A message that comes back refused meanwhile holds nobody up. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class CameBackWhileTypingTest {
    /** The box of a chat where [first] has been typed before it was there, then Enter if it is to be [sent]. As soon as it has that, [back] is in it, and [then] is typed. */
    private fun holds(first: String, sent: Boolean, back: String, then: String): String {
        var field by mutableStateOf(TextFieldValue()); var gone = ""
        inWindow(content = { store ->
            val copy = remember { FieldsCopy(field) }
            SideEffect { copy.drawn(field) }
            ComposerFrame(
                field, { field = copy.after(it, field) }, { "Send" }, {}, "Interrupt", false, {}, true, { gone = field.text; field = TextFieldValue() },
                wish = store.keyboard, wishKey = "chat:c1", held = { field.text }, puts = { field = TextFieldValue(it, TextRange(it.length)) },
            )
        }) {
            val ahead = store.keyboard.ahead
            store.keyboard.asks("chat:c1")
            first.forEach { ahead.types(it.code) }
            if (sent) ahead.hears(KeyEvent(Key.Enter, KeyEventType.KeyDown))
            var n = 0
            while ((if (sent) gone else field.text) != first) { check(n++ < 200) { "it never had that: “${field.text}”" }; frames(1) }
            test.runOnUiThread { field = TextFieldValue(back, TextRange(back.length)) }
            then.forEach { ahead.types(it.code) }
            frames(20)
            assertEquals(back + (if (sent) "\n" else "") + then, field.text, "a third of a second later")
            assertFalse(ahead.waits, "and the keys are the box's own from now on")
        }
        return field.text
    }

    @Test
    fun `what is typed as a message comes back is in the box at once`() {
        holds("and wh", sent = false, back = "how do the pears grow\n\nand wh", then = "en")
    }

    @Test
    fun `so it is where that message was sent from here a moment ago`() {
        holds("how do the pears grow", sent = true, back = "how do the pears grow", then = "and when")
    }
}
