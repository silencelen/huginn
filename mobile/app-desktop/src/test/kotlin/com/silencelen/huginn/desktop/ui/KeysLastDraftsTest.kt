package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import com.silencelen.huginn.desktop.View
import java.awt.event.KeyEvent as AwtKeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What somebody has written for one session or chat is not changed by what they did in the box of the one before it.
 *
 * ⚠ In this rig the box loses the keyboard within the drawing in which it gets the other draft, before it has noted that one. In a real window
 * that comes after it, and there the words of the other draft stay as they are when something was selected here. The caret and Ctrl Z go wrong
 * there as well.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class KeysLastDraftsTest {
    private val at = ServedWindow()
    private val nowhere = java.awt.Canvas()
    private fun WindowRig.hits(key: Key, letter: Char? = null, ctrl: Boolean = false, shift: Boolean = false) = test.runOnUiThread {
        at.goes(this, KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isShiftPressed = shift))
        if (letter != null) at.goes(this, KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = letter.code, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, letter)))
        at.goes(this, KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl, isShiftPressed = shift))
    }
    private fun WindowRig.types(w: String) = w.forEach { hits(Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.lowercaseChar().code)), it); frames(4) }
    private fun WindowRig.caret() = test.onAllNodes(isFocused()).fetchSemanticsNodes().lastOrNull { it.config.getOrNull(SemanticsProperties.EditableText) != null }?.config?.getOrNull(SemanticsProperties.TextSelectionRange)

    /** [first] in the box of orchard, [does] there, and then meadow, whose draft is [other]: what both drafts are, and once more after one X. */
    private fun goes(first: String, other: String, later: Boolean = false, does: WindowRig.() -> Unit): String {
        var got = ""
        at.open {
            // As in the app: what is asked for a turn of its own gets that, and not at once.
            if (later) store.keyboard.ahead.turn = com.silencelen.huginn.desktop.nextTurn
            store.drafts.set("sess:meadow", other)
            at.presses(this, hasText("orchard") and hasClickAction()); frames(40)
            types(first); frames(20); does(); frames(20)
            at.presses(this, hasText("meadow") and hasClickAction()); frames(60)
            got = "orchard [${store.drafts["sess:orchard"]}] meadow [${store.drafts["sess:meadow"]}]"
            types("X"); frames(20); got += " then [${store.drafts["sess:meadow"]}]"
        }
        return got
    }
    private fun whole(first: String, other: String) = "orchard [$first] meadow [$other] then [${other}X]"

    @Test
    fun `all of this one selected, and that one begins and ends alike`() = assertEquals(whole("prune the plums", "please water the pears"), goes("prune the plums", "please water the pears") { hits(Key.A, ctrl = true) })

    @Test
    fun `all of this one selected, in a window that has turns of its own`() = assertEquals(whole("prune the plums", "please water the pears"), goes("prune the plums", "please water the pears", later = true) { hits(Key.A, ctrl = true) })

    @Test
    fun `all of this one selected, and that one is quite another`() = assertEquals(whole("prune", "water it"), goes("prune", "water it") { hits(Key.A, ctrl = true) })

    @Test
    fun `one word of this one selected`() = assertEquals(whole("prune the plums", "please water the pears"), goes("prune the plums", "please water the pears") { hits(Key.DirectionLeft, ctrl = true, shift = true) })

    @Test
    fun `all of this one selected, and nothing in that one`() = assertEquals(whole("prune", ""), goes("prune", "") { hits(Key.A, ctrl = true) })

    @Test
    fun `the caret at the front of this one`() = assertEquals(whole("prune the plums", "please water the pears"), goes("prune the plums", "please water the pears") { hits(Key.MoveHome) })

    @Test
    fun `nothing but letters in this one`() = assertEquals(whole("prune the plums", "please water the pears"), goes("prune the plums", "please water the pears") { })

    @Test
    fun `Ctrl Z there does not take its draft away`() {
        var got = ""
        at.open {
            store.drafts.set("sess:meadow", "please water the pears")
            at.presses(this, hasText("orchard") and hasClickAction()); frames(40); types("prune"); frames(20)
            at.presses(this, hasText("meadow") and hasClickAction()); frames(60)
            hits(Key.Z, ctrl = true); frames(20); got = store.drafts["sess:meadow"]
        }
        assertEquals("please water the pears", got)
    }

    @Test
    fun `and from one chat to another`() {
        fun chat(id: String, name: String) = """{"id":"$id","title":"$name","mode":"ask","host":"local","createdAt":1,"updatedAt":1,"turns":1,"running":false,"pending":0}"""
        at.chats = """{"chats":[${chat("c1", "orchard talk")},${chat("c2", "meadow talk")}]}"""
        var got = ""
        at.open(View.CHATS) {
            kotlinx.coroutines.runBlocking { store.refreshChats() }; frames(20)
            store.drafts.set("chat:c1", "prune the plums"); store.drafts.set("chat:c2", "please water the pears")
            at.presses(this, hasText("orchard talk") and hasClickAction()); frames(40); hits(Key.A, ctrl = true); frames(20)
            at.presses(this, hasText("meadow talk") and hasClickAction()); frames(60)
            got = "${store.drafts["chat:c1"]} / ${store.drafts["chat:c2"]}"; types("X"); frames(20); got += " then ${store.drafts["chat:c2"]}"
        }
        assertEquals("prune the plums / please water the pears then please water the pearsX", got)
    }
}
