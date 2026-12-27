package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runInternalSkikoComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What somebody types into a message that waits is theirs: they see it, and it is not lost, whatever the conversation does. */
@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class)
class QueuedEditWordsTest {
    /** The list's height in dp, and how many rows are over the messages that wait and under them. */
    private var high by mutableStateOf(500)
    private var wide by mutableStateOf(411)
    private var letters by mutableStateOf(1f)
    private var above by mutableStateOf(30)
    private var below by mutableStateOf(0)

    /** A session's queue. For a chat its own messages, which it numbers after all others there are. */
    private val queue = mutableStateOf<CcQueue?>(null)
    private var waits by mutableStateOf<List<Pair<String, String>>?>(null)

    /** What a session has said before that. */
    private var talk by mutableStateOf<List<TranscriptEvent>>(emptyList())

    /** The conversation is on the screen, by this name, and has been laid out anew so many times. Where the app keeps what they write. */
    private var shown by mutableStateOf(true)
    private var name by mutableStateOf("w1")
    private var layout by mutableStateOf(0)
    private var book = QueuedDraftBook()

    private var answer: suspend () -> QueueEditResult = { DONE }
    private var deleteAnswer: suspend () -> QueueEditResult = { GONE }
    private val asked = mutableListOf<String>()
    private val copied = mutableListOf<String>()
    private val scrolls = mutableStateOf(0)

    /** The keys that nothing in the conversation has taken. */
    private val heard = mutableListOf<Key>()
    private var list = LazyListState()
    private var follow = Follow.State()

    /**
     * A session's queue, as the server tells of it: these [words] wait. Whatever is changed, all of them have other [ids]
     * afterwards, and [were] says which of the first ones each had. An older server does not say so.
     */
    private fun waiting(vararg words: String, ids: String = "a", were: List<Int>? = null, certain: Boolean = true, changing: Boolean = false): CcQueue = JSON.decodeFromJsonElement(
        CcQueue.serializer(),
        buildJsonObject {
            put("certain", certain)
            if (changing) put("changing", true)
            putJsonArray("items") {
                words.forEachIndexed { i, it ->
                    addJsonObject {
                        put("id", "${ids}aaaaaaaaaa$i"); put("text", it); put("at", 1_000_000L); put("editable", certain)
                        if (were != null) put("first", "aaaaaaaaaaa${were[i]}")
                    }
                }
            }
        },
    )
    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }
    private fun ComposeUiTest.keyboard() { repeat(16) { high -= 16; frames(1) }; frames(60) }
    private fun ComposeUiTest.press(what: String, which: Int = 0) {
        onAllNodes(hasText(what) and hasClickAction())[which].performTouchInput { click() }
        frames(30)
    }
    private fun ComposeUiTest.type(words: String) { onNode(hasSetTextAction() and isFocused()).performTextInput(words); frames(45) }

    /** The finger takes the list along by [by] dp, and there it stays. */
    private fun ComposeUiTest.drag(by: Int) {
        onRoot().performTouchInput { down(Offset(20f * DENSE, 90f * DENSE)) }
        repeat(abs(by) / 6) { onRoot().performTouchInput { moveBy(Offset(0f, (if (by > 0) 6f else -6f) * DENSE)) }; frames(2) }
        frames(20)
        onRoot().performTouchInput { up() }
        frames(30)
    }

    /** What is in each message that is open. */
    private fun ComposeUiTest.words(): List<String> = onAllNodes(hasSetTextAction()).fetchSemanticsNodes().map { it.config[SemanticsProperties.EditableText].text }
    private fun ComposeUiTest.count(text: String): Int = onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.save(): Float = onAllNodes(hasText("Save") and hasClickAction()).fetchSemanticsNodes().firstOrNull()?.run { (positionInRoot.y + size.height) / DENSE } ?: Float.NaN

    /** The upper edge of the line somebody writes in and of the one it began with, in dp from the list's. */
    private fun ComposeUiTest.line(): Pair<Float, Float> {
        val field = onNode(hasSetTextAction() and isFocused()).fetchSemanticsNode()
        val layout = mutableListOf<TextLayoutResult>().also { field.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.first()
        val at = field.config.getOrNull(SemanticsProperties.TextSelectionRange)!!.end
        val head = field.positionInRoot.y / DENSE + 16
        return head + layout.getCursorRect(at).top / DENSE to head
    }

    /** With [messages] that wait, of which the one at [which] is opened. A [chat]'s are part of it. */
    private fun edited(vararg messages: String, which: Int = 0, chat: Boolean = false, test: ComposeUiTest.() -> Unit) {
        high = 500; above = 30; below = 0; asked.clear(); copied.clear(); answer = { DONE }; deleteAnswer = { GONE }
        talk = emptyList(); shown = true; name = "w1"; layout = 0; book = QueuedDraftBook()
        queue.value = if (chat) null else waiting(*messages)
        waits = if (chat) messages.mapIndexed { i, it -> "caaaaaaaaaa$i" to it } else null
        runInternalSkikoComposeUiTest((411 * DENSE).toInt() + 1, (500 * DENSE).toInt() + 1, Density(DENSE), EmptyCoroutineContext, null, StandardTestDispatcher()) {
            mainClock.autoAdvance = false
            list = LazyListState()
            setContent {
                if (shown) key(layout) { HuginnTheme(darkTheme = true) {
                    val host = rememberQueuedMessages(name, chat, onDelete = { asked += "delete $it"; deleteAnswer() }, onEdit = { id, text -> asked += "$id $text"; answer() }, polled = queue, book = book)
                    val own = if (chat) List(above) { TranscriptEvent(seq = it + 1, kind = "user", text = "Row $it") } else emptyList()
                    val events = own + waits.orEmpty().mapIndexed { i, (id, text) -> TranscriptEvent(seq = own.size + i + 1, kind = "user", text = text, queued = true, pendingId = id) }
                    val rows = remember(events, host.queue, talk) { TranscriptGroups.group(if (chat) events else QueuedEdits.withQueued(talk, host.queue)) }
                    val keys = TranscriptGroups.keys(rows)
                    val lead = if (chat) 0 else above
                    CompositionLocalProvider(LocalQueuedMessages provides host, LocalDensity provides Density(DENSE, letters)) {
                        Column(Modifier.size(wide.dp, 500.dp).onKeyEvent { if (it.type == KeyEventType.KeyDown) heard += it.key; false }) {
                            Box(Modifier.height(high.dp).fillMaxWidth()) {
                                follow = FollowNewest(list, itemCount = lead + rows.size + below, revision = host.says, key = 0, scrolls = scrolls, writing = host.writing(rows, keys, lead))
                                LazyColumn(
                                    Modifier.fillMaxSize().onScrollInput { scrolls.value++ }, list,
                                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(9.dp),
                                ) {
                                    items(lead, key = { "over $it" }) { Box(Modifier.fillMaxWidth().height(30.dp)) }
                                    items(rows.size, key = { keys[it] }) { TranscriptRowItem(rows[it], onCopy = {}) }
                                    items(below, key = { "under $it" }) { Box(Modifier.fillMaxWidth().height(60.dp)) }
                                    item("queued-notes") { QueuedEditNotes(host, onCopy = { copied += it }) }
                                }
                                BackToBottomPill(follow.away, follow.unseen) {}
                            }
                        }
                    }
                } }
            }
            frames(120)
            onAllNodesWithText("Edit", useUnmergedTree = true)[which].performTouchInput { click() }
            frames(40)
            test()
        }
    }
    /** The first of them is sent, as it was, and the others wait on. */
    private fun sent(chat: Boolean) {
        if (chat) { above += 1; waits = waits!!.drop(1) } else queue.value = queue.value!!.run { copy(items = items.drop(1)) }
    }
    private fun ComposeUiTest.into(which: Int = 0) { onAllNodes(hasSetTextAction())[which].performTouchInput { click() }; frames(20) }

    /** As a finger presses it: that takes the keyboard from nobody. */
    private fun ComposeUiTest.tap(what: String, which: Int = 0) { onAllNodes(hasText(what) and hasClickAction())[which].performSemanticsAction(SemanticsActions.OnClick); frames(30) }

    private fun ComposeUiTest.set(words: String) { onNode(hasSetTextAction() and isFocused()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(words)) }; frames(20) }

    /** The Delete of the question, which is over all others, and whether it can be pressed. */
    private fun ComposeUiTest.confirm(): Boolean = onAllNodes(hasText("Delete") and hasClickAction()).let { all ->
        val last = all[all.fetchSemanticsNodes().size - 1]
        val can = SemanticsProperties.Disabled !in last.fetchSemanticsNode().config
        if (can) last.performSemanticsAction(SemanticsActions.OnClick)
        frames(30)
        can
    }

    /** The first message says [words] from now on, in a chat or a session that has another one. */
    private fun now(chat: Boolean, words: String) { if (chat) waits = listOf(waits!![0].first to words, waits!![1]) else queue.value = waiting(words, "Another", ids = "b", were = listOf(0, 1)) }

    /** How often it says that a change came too late, that some could not be put back, and "MY WORDS". */
    private fun ComposeUiTest.told() = listOf(count(QueuedEdits.LEFT_LEAD), count(QueuedEdits.UNSENT_LEAD), count("MY WORDS"))

    private companion object {
        const val DENSE = 2.625f
        val DONE = QueueEditResult(ok = true, result = "edited")
        val GONE = QueueEditResult(ok = true, result = "deleted")
        val JSON = Json { ignoreUnknownKeys = true }
        fun long(lines: Int) = List(lines) { "Line $it" }.joinToString("\n")
    }

    @Test
    fun `whoever writes at the beginning of a long message goes on seeing that line`() {
        val wrong = mutableListOf<String>()
        for (lines in listOf(6, 7, 14, 20)) for (what in listOf("\n", "and a few words more than there is room for in one line of it ")) edited("Another one", long(lines), which = 1) {
            into()
            keyboard()
            // Its end is in view, with the buttons. They go back to its beginning.
            drag(lines * 20 + 60)
            val top = onNode(hasSetTextAction()).fetchSemanticsNode().positionInRoot.y / DENSE
            onRoot().performTouchInput { click(Offset(60f * DENSE, (top + 26) * DENSE)) }
            frames(60)
            val began = line()
            for (n in 1..4) {
                type(what)
                val (at, head) = line()
                val name = "$lines lines, ${if (what == "\n") "a line break" else "words"}, time $n"
                if (at < 0f || at + 20 > high) wrong += "$name: their line is at ${at.toInt()} of $high"
                // Where the line fits without that, it does not move.
                if (abs(head - began.second) > 1f && at < high - 100) wrong += "$name: it went from ${began.second.toInt()} to ${head.toInt()}, and their line is at ${at.toInt()}"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `the keyboard leaves the line they tapped in view`() {
        val wrong = mutableListOf<String>()
        for (tapped in listOf(0, 3, 8, 13)) edited(long(14)) {
            onNode(hasSetTextAction()).performTouchInput { click(Offset(50f * DENSE, (26 + tapped * 20) * DENSE)) }
            frames(10)
            keyboard()
            val (at, _) = line()
            if (at < 0f || at + 20 > high) wrong += "line $tapped: ${at.toInt()} of $high"
            type("x\nmore")
            if (line().first < 0f || line().first + 20 > high) wrong += "line $tapped, written in: ${line().first.toInt()} of $high"
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `closed, it leaves whoever follows at the newest`() {
        val wrong = mutableListOf<String>()
        for (how in listOf("Cancel", "Save")) for (under in listOf(true, false)) for (written in listOf(true, false)) edited("Message") {
            if (written) into()
            repeat(5) { if (under) below += 1 else above += 1; frames(30) }
            press(how)
            frames(120)
            if (words().isNotEmpty() || list.canScrollForward || follow.away) wrong += "$how, five rows ${if (under) "under" else "over"} it${if (written) ", written in" else ""}: ${words()}, more ${list.canScrollForward}, away ${follow.away}"
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `a change that is refused stays open, with its words and why`() = edited("Message") {
        into()
        type("MY WORDS ")
        repeat(4) { below += 1; frames(20) }
        for (no in listOf(QueueEditResult(ok = false, result = "busy") to QueuedEdits.BUSY, QueueEditResult(ok = false, result = "unknown") to QueuedEdits.UNKNOWN)) {
            answer = { no.first }
            press("Save")
            frames(60)
            assertTrue(words().single().contains("MY WORDS"), "${words()}")
            assertEquals(1, count(no.second), "said once, and where they look")
            assertTrue(save() < high, "Save ends at ${save()} of $high")
        }
        answer = { DONE }
        press("Save")
        frames(60)
        assertEquals(listOf(emptyList<String>(), 3), listOf(words(), asked.size))
        assertEquals(0, count(QueuedEdits.UNKNOWN))
    }

    @Test
    fun `while a change is on its way nothing more is typed into it, and the keyboard stays`() = edited("Message") {
        into()
        type("MY WORDS ")
        val said = CompletableDeferred<QueueEditResult>()
        answer = { said.await() }
        // As a finger presses it: that takes the keyboard from nobody.
        onNode(hasText("Save") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
        frames(30)
        type("MORE ")
        assertFalse("MORE" in words().single(), "${words()}")
        said.complete(QueueEditResult(ok = false, result = "busy"))
        frames(60)
        type("MORE ")
        assertTrue("MY WORDS" in words().single() && "MORE" in words().single(), "${words()}")
    }

    @Test
    fun `what a cancelled change was told is gone with it`() = edited("Message", "Another") {
        into()
        type("MY WORDS ")
        answer = { QueueEditResult(ok = false, result = "busy") }
        press("Save")
        frames(60)
        assertEquals(1, count(QueuedEdits.BUSY))
        press("Cancel")
        frames(60)
        assertEquals(listOf(emptyList<String>(), 0), listOf(words(), count(QueuedEdits.BUSY)))
        // And whoever opens it again finds the words it still has.
        press("Edit")
        assertEquals(listOf("Message"), words())
    }

    @Test
    fun `a press with the mouse on a line at the edge selects nothing`() = edited(long(30)) {
        val at = Offset(80f * DENSE, (high - 6) * DENSE)
        onRoot().performMouseInput { moveTo(Offset(at.x, at.y - 200f)); moveTo(at); press() }
        frames(20)
        val began = onNode(hasSetTextAction()).fetchSemanticsNode().positionInRoot.y
        onRoot().performMouseInput { moveBy(Offset(1f, 0f)) }
        frames(10)
        onRoot().performMouseInput { release() }
        frames(40)
        val field = onNode(hasSetTextAction()).fetchSemanticsNode()
        assertTrue(field.config[SemanticsProperties.TextSelectionRange].collapsed, "${field.config[SemanticsProperties.TextSelectionRange]}")
        assertEquals(began, field.positionInRoot.y, "and it goes nowhere")
    }

    @Test
    fun `a row under it is not a message of theirs, and it stays where it is`() {
        val wrong = mutableListOf<String>()
        for (written in listOf(true, false)) edited("Message", "Another") {
            if (written) into()
            val at = save()
            repeat(6) { below += 1; frames(30); if (abs(save() - at) > 1f) wrong += "${if (written) "written in" else "only open"}, row ${it + 1}: from $at to ${save()}" }
            high -= 40
            frames(60)
            if (abs(save() - at) > 41f || save() > high) wrong += "${if (written) "written in" else "only open"}, a bar: from $at to ${save()} of $high"
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `nothing that floats lies over its buttons`() = edited("Message", "Another", "A third") {
        into()
        keyboard()
        drag(24)
        above += 1
        frames(60)
        val pill = onAllNodesWithTag(BACK_TO_BOTTOM_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
        assertTrue(save() < high)
        assertEquals(null, pill?.boundsInRoot, "Save ends at ${save()} of $high")
    }

    @Test
    fun `out of view and back again, the words are there`() = edited("Message", "Another", "A third") {
        into()
        type("MY WORDS ")
        press("Edit")
        // The second is open now, and nobody is in the first any more.
        press("Cancel", 1)
        runOnUiThread { list.dispatchRawDelta(-4_000f) }
        frames(60)
        assertEquals(emptyList(), words())
        runOnUiThread { list.dispatchRawDelta(40_000f) }
        frames(60)
        assertTrue(words().single().contains("MY WORDS"), "${words()}")
    }

    @Test
    fun `another message they send takes the list along, and leaves the words`() = edited("Message", *Array(9) { "More $it" }) {
        into()
        type("MY WORDS ")
        press("Edit", 1)
        press("Cancel", 1)
        queue.value = waiting("Message", *Array(9) { "More $it" }, "The last")
        frames(120)
        assertFalse(list.canScrollForward, "their next message is in view")
        runOnUiThread { list.dispatchRawDelta(-900f) }
        frames(60)
        assertTrue(words().single().contains("MY WORDS"), "${words()}")
    }

    @Test
    fun `a chat that goes on numbers its messages anew, and it stays open with its words`() {
        val wrong = mutableListOf<String>()
        for (many in 1..2) for (written in listOf(true, false)) edited(*Array(many) { "Message $it" }, chat = true) {
            if (written) { into(); type("MY WORDS ") }
            val at = save()
            for (n in 1..4) {
                above += 1
                frames(40)
                val name = "$many, ${if (written) "written in" else "only open"}, event $n"
                if (words().size != 1 || written && "MY WORDS" !in words().single()) wrong += "$name: ${words()}"
                else if (abs(save() - at) > 1f) wrong += "$name: Save from $at to ${save()}"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `when a message is taken while they write, their words are shown, and can be copied`() = edited("Message", "Another") {
        into()
        type("MY WORDS ")
        queue.value = waiting("Another", ids = "b")
        frames(30)
        // For a moment it may just not be known.
        assertEquals(0, count(QueuedEdits.LEFT_LEAD))
        frames(240)
        assertEquals(listOf(1, 1), listOf(count(QueuedEdits.LEFT_LEAD), count("MY WORDS")))
        assertFalse(list.canScrollForward)
        press("Copy")
        assertTrue(copied.single().contains("MY WORDS"))
        press("Dismiss")
        assertEquals(0, count("MY WORDS"))
        // One nobody has changed has nothing to lose.
        press("Edit")
        queue.value = waiting()
        frames(300)
        assertEquals(0, count(QueuedEdits.LEFT_LEAD))
    }

    @Test
    fun `and when a chat takes it, which is where it was then`() = edited("Message", "Another", chat = true) {
        into()
        type("MY WORDS ")
        // It is one of the conversation's now, and only the other one waits.
        above += 1
        waits = waits!!.drop(1)
        frames(260)
        assertEquals(listOf(1, 1), listOf(count(QueuedEdits.LEFT_LEAD), count("MY WORDS")))
        press("Dismiss")
        assertEquals(0, count("MY WORDS"))
    }

    @Test
    fun `a change to one gives the others new ids, and whoever writes in one of them goes on writing`() {
        // On another device, or here: until its answer is there they are typed anew just the same.
        for (here in listOf(false, true)) edited("First", "Second", "Third", which = 1) {
            into()
            type("MY WORDS ")
            val said = CompletableDeferred<QueueEditResult>()
            if (here) {
                tap("Edit")
                val first = onAllNodes(hasSetTextAction())[0]
                first.performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("First, changed")) }
                frames(20)
                answer = { said.await() }
                tap("Save")
            }
            // For longer than it takes to be called gone.
            queue.value = waiting("First", "Second", "Third", changing = true)
            frames(5 * 60)
            type("AND MORE ")
            assertTrue("MY WORDS AND MORE" in onNode(hasSetTextAction() and isFocused()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text, "here: $here, ${words()}")
            assertTrue(onAllNodes(hasText("Save") and hasClickAction()).fetchSemanticsNodes().all { SemanticsProperties.Disabled in it.config }, "none is saved while all are on their way")
            queue.value = waiting("First, changed", "Second", "Third", ids = "b", were = listOf(0, 1, 2))
            said.complete(DONE)
            frames(40)
            type("AND MORE ")
            assertTrue("MY WORDS AND MORE AND MORE" in words().single(), "here: $here, ${words()}")
            asked.clear()
            answer = { DONE }
            tap("Save")
            assertTrue(asked.single().startsWith("baaaaaaaaaa1 ") && "MY WORDS" in asked.single(), "here: $here, $asked")
            frames(5 * 60)
            assertEquals(listOf(0, 0, 0), told(), "here: $here")
        }
    }

    @Test
    fun `what was written in one that was sent goes into no other that says the same`() {
        for (chat in listOf(false, true)) edited("Go on", "Go on", "Third", chat = chat) {
            into()
            type("MY WORDS ")
            sent(chat)
            frames(300)
            assertEquals(emptyList(), words(), "a chat: $chat")
            assertEquals(listOf(1, 0, 1), told(), "a chat: $chat")
            // Nor when what is left is typed anew after that.
            if (!chat) queue.value = waiting("Go on", "Third, changed", ids = "b", were = listOf(1, 2))
            frames(300)
            assertEquals(emptyList(), words())
        }
    }

    @Test
    fun `of two that say the same each keeps its own words when all are typed anew`() = edited("Go on", "Go on", "Third", which = 1) {
        into()
        type("SECOND ")
        press("Edit")
        into()
        type("FIRST ")
        queue.value = waiting("Go on", "Go on", "Third", changing = true)
        frames(120)
        queue.value = waiting("Go on", "Go on", "Third, changed", ids = "b", were = listOf(0, 1, 2))
        frames(40)
        assertTrue(words().size == 2 && "FIRST" in words()[0] && "SECOND" in words()[1], "${words()}")
        press("Save")
        assertTrue(asked.single().startsWith("baaaaaaaaaa0 ") && "FIRST" in asked.single(), "$asked")
        // The first is saved, and all are typed anew once more.
        queue.value = waiting("FIRST Go on", "Go on", "Third, changed", ids = "c", were = listOf(0, 1, 2))
        frames(300)
        assertTrue("SECOND" in words().single(), "${words()}")
        assertEquals(0, count(QueuedEdits.LEFT_LEAD))
    }

    @Test
    fun `from a server that does not say which is which their words go into no message`() = edited("Go on", "Go on", which = 1) {
        into()
        type("MY WORDS ")
        queue.value = waiting("Go on, changed", "Go on", ids = "b")
        frames(300)
        assertEquals(emptyList(), words())
        assertEquals(listOf(1, 0, 1), told())
    }

    @Test
    fun `while it is not certain what waits the list goes on, and their words are kept`() = edited("Message") {
        into()
        type("MY WORDS ")
        queue.value = waiting("Message").copy(certain = false)
        frames(30)
        assertEquals(listOf(emptyList<String>(), 1), listOf(words(), count(QueuedEdits.KEPT)))
        repeat(8) { below += 1; frames(30) }
        assertFalse(list.canScrollForward)
        repeat(8) { below -= 1 }
        frames(60)
        queue.value = waiting("Message")
        frames(60)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        // Of one that is only open there is nothing to keep.
        press("Cancel")
        press("Edit")
        queue.value = waiting("Message").copy(certain = false)
        frames(30)
        assertEquals(0, count(QueuedEdits.KEPT))
    }

    @Test
    fun `whoever looks at something else finds their words there still`() {
        fun ComposeUiTest.away(meanwhile: () -> Unit = {}) { shown = false; frames(30); meanwhile(); frames(400); shown = true; frames(120) }
        for (chat in listOf(false, true)) edited("Message", "Another", chat = chat) {
            into()
            type("MY WORDS ")
            away()
            assertTrue("MY WORDS" in words().single(), "a chat: $chat, ${words()}")
            assertFalse(list.canScrollForward)
            // It was sent while they were away: they are told, for as long as it takes them to look.
            away { sent(chat) }
            frames(200)
            assertEquals(listOf(emptyList<String>(), 1, 1), listOf(words(), count(QueuedEdits.LEFT_LEAD), count("MY WORDS")), "a chat: $chat")
            away()
            assertEquals(1, count("MY WORDS"))
            press("Dismiss")
            away()
            assertEquals(0, count("MY WORDS"))
        }
    }

    @Test
    fun `what the server could not put back stays until they have seen it`() = edited("Message", "Another") {
        into()
        type("MY WORDS ")
        answer = { QueueEditResult(ok = false, result = "unknown", unsent = listOf("LOST ONE")) }
        press("Save")
        frames(60)
        assertEquals(listOf(1, 0), listOf(count(QueuedEdits.PARTLY), count(QueuedEdits.UNKNOWN)), "some of it was changed")
        // It is at the end, as that says. The message they are in stays where it is, and they go there by themselves.
        repeat(3) { drag(-120) }
        assertEquals(1, count("LOST ONE"))
        // From here on there is room for all of it.
        above = 1
        frames(60)
        // Another tab, and the same one laid out anew.
        shown = false
        frames(30)
        shown = true
        frames(120)
        layout++
        frames(120)
        assertEquals(1, count("LOST ONE"))
        // The next change, whatever becomes of it.
        answer = { DONE }
        press("Save")
        frames(60)
        assertEquals(1, count("LOST ONE"))
        press("Edit")
        into()
        type("MORE ")
        answer = { QueueEditResult(ok = false, result = "busy", unsent = listOf("LOST TWO")) }
        press("Save")
        frames(60)
        assertEquals(listOf(1, 1), listOf(count("LOST ONE"), count("LOST TWO")))
        press("Copy")
        assertEquals("LOST ONE\n\nLOST TWO", copied.single())
        press("Dismiss")
        assertEquals(listOf(0, 0, 0), told())
    }

    @Test
    fun `on another server nothing of that is shown`() {
        for (looking in listOf(false, true)) edited("Message") {
            into()
            type("MY WORDS ")
            val said = CompletableDeferred<QueueEditResult>()
            answer = { said.await() }
            tap("Save")
            if (!looking) shown = false
            frames(30)
            book.clear()
            queue.value = waiting("Theirs", ids = "s")
            shown = true
            frames(60)
            // The one before says something after all.
            said.complete(QueueEditResult(ok = false, result = "unknown", unsent = listOf("MY WORDS")))
            frames(400)
            assertEquals(emptyList(), words(), "looking: $looking")
            assertEquals(listOf(0, 0, 0), told(), "looking: $looking")
        }
    }

    @Test
    fun `whatever they write is kept where the conversation is laid out anew in one frame`() = edited("Message") {
        // A window that gets wide, or a phone that is turned: the new one is there before the old one goes.
        press("Cancel")
        layout++
        frames(30)
        press("Edit")
        into()
        type("MY WORDS ")
        shown = false
        frames(30)
        shown = true
        frames(120)
        assertTrue("MY WORDS" in words().single(), "${words()}")
    }

    @Test
    fun `what they write goes with a session that is called something else, and ends with it`() = edited("Message") {
        into()
        type("MY WORDS ")
        book.move("w1", "w2")
        name = "w2"
        frames(60)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        shown = false
        frames(30)
        // Another one has the old name now.
        name = "w1"
        shown = true
        frames(300)
        assertEquals(emptyList(), words())
        assertEquals(listOf(0, 0, 0), told())
        // And the other one is ended, and begun anew.
        shown = false
        frames(30)
        book.drop("w2")
        name = "w2"
        shown = true
        frames(300)
        assertEquals(emptyList(), words())
        assertEquals(listOf(0, 0, 0), told())
    }

    @Test
    fun `their words go back into a message that was not known for a while`() {
        for (chat in listOf(false, true)) edited("First", "Second", which = 1, chat = chat) {
            into()
            type("MY WORDS ")
            val all = waits
            queue.value = if (chat) null else waiting()
            waits = if (chat) emptyList() else null
            frames(240)
            assertEquals(emptyList(), words(), "a chat: $chat")
            assertEquals(listOf(1, 0, 1), told(), "a chat: $chat, they are not out of sight for long")
            queue.value = if (chat) null else waiting("First, changed", "Second", ids = "b", were = listOf(0, 1))
            waits = all
            frames(60)
            assertTrue("MY WORDS" in words().single(), "a chat: $chat, ${words()}")
            assertEquals(0, count(QueuedEdits.LEFT_LEAD), "a chat: $chat")
        }
    }

    @Test
    fun `a queue that nobody can be certain of, and that does not name it, holds their words for so long`() = edited("Message") {
        into()
        type("MY WORDS ")
        queue.value = waiting(certain = false)
        frames(10 * 60)
        assertEquals(listOf(0, 0, 0), told())
        frames(6 * 60)
        assertEquals(listOf(1, 0, 1), told())
    }

    @Test
    fun `a message that is changed somewhere else says so to whoever writes in it`() {
        for (chat in listOf(false, true)) for (written in listOf(false, true)) edited("Message", "Another", chat = chat) {
            val which = "a chat: $chat, written in: $written"
            if (written) { into(); type("MY WORDS ") }
            now(chat, "Message ")
            frames(60)
            assertEquals(0, count(QueuedEdits.CHANGED), "$which, a space is no change")
            now(chat, "Something else")
            frames(60)
            assertEquals(if (written) 1 else 0, count(QueuedEdits.CHANGED), which)
            if (written) assertTrue("MY WORDS" in words().single(), "$which, ${words()}") else assertEquals(listOf("Something else"), words(), which)
            press("Save")
            frames(60)
            assertEquals(if (written) 1 else 0, asked.size, "$which: $asked")
            assertEquals(0, count(QueuedEdits.CHANGED), which)
        }
    }

    @Test
    fun `whoever has changed nothing saves nothing`() = edited("Message", "Another") {
        press("Save")
        assertEquals(listOf(emptyList<String>(), emptyList<String>()), listOf(words(), asked))
    }

    @Test
    fun `a change that is on its way cannot be cancelled, and its words are there when it is refused`() = edited("Message") {
        into()
        type("MY WORDS ")
        val said = CompletableDeferred<QueueEditResult>()
        answer = { said.await() }
        tap("Save")
        tap("Cancel")
        said.complete(QueueEditResult(ok = false, result = "busy"))
        frames(60)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        assertEquals(1, count(QueuedEdits.BUSY))
        tap("Cancel")
        assertEquals(emptyList(), words())
    }

    @Test
    fun `it has the keys of the message box, and its buttons keep the keyboard`() = edited("Message", "Another") {
        val field = onNode(hasSetTextAction())
        fun on(what: String) = onNode(hasText(what) and isFocused(), useUnmergedTree = false).fetchSemanticsNode()
        into()
        type("MY WORDS ")
        field.performKeyInput { pressKey(Key.Escape) }
        frames(20)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        assertEquals(0, onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size, "it leaves the field")
        into()
        field.performKeyInput { pressKey(Key.Tab) }
        frames(20)
        assertFalse("\t" in words().single(), "${words()}")
        on("Cancel")
        onNode(hasText("Cancel") and isFocused()).performKeyInput { pressKey(Key.Tab) }
        frames(20)
        val said = CompletableDeferred<QueueEditResult>()
        answer = { said.await() }
        onNode(hasText("Save") and isFocused()).performKeyInput { pressKey(Key.Enter) }
        frames(20)
        assertEquals(1, asked.size)
        on("Save")
        said.complete(QueueEditResult(ok = false, result = "busy"))
        frames(40)
        on("Save")
        press("Cancel")
        press("Edit")
        into()
        heard.clear()
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
        frames(20)
        assertEquals(emptyList(), words(), "there is nothing in it to be lost")
        on("Edit")
        // From a button it leaves them as well, and nothing else: the window would close the conversation.
        onNode(hasText("Edit") and isFocused()).performKeyInput { pressKey(Key.Enter) }
        frames(40)
        into()
        type("MY WORDS ")
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Tab) }
        frames(20)
        onNode(hasText("Cancel") and isFocused()).performKeyInput { pressKey(Key.Escape) }
        frames(20)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        assertEquals(0, onAllNodes(isFocused()).fetchSemanticsNodes().size)
        assertFalse(Key.Escape in heard, "$heard")
    }

    @Test
    fun `once it is saved or cancelled the keyboard is on what opens it`() {
        for (how in listOf("Save", "Cancel")) edited("Message", "Another") {
            into()
            set("MY WORDS")
            onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Tab) }
            frames(20)
            if (how == "Save") { onNode(hasText("Cancel") and isFocused()).performKeyInput { pressKey(Key.Tab) }; frames(20) }
            onNode(hasText(how) and isFocused()).performKeyInput { pressKey(Key.Enter) }
            frames(40)
            assertEquals(emptyList(), words(), how)
            onNode(hasText("Edit") and isFocused()).fetchSemanticsNode()
        }
    }

    @Test
    fun `a change of its lines alone is one, too`() {
        val lines = "one\ntwo\n  three"
        for (chat in listOf(false, true)) for (how in listOf("refused", "cut off", "cut off, and made", "done")) edited("one two three", "Another", chat = chat) {
            val which = "a chat: $chat, $how"
            into()
            set(lines)
            val said = CompletableDeferred<QueueEditResult>()
            answer = { said.await() }
            tap("Save")
            assertEquals(listOf(lines), words(), "$which, on its way")
            when (how) {
                "refused" -> said.complete(QueueEditResult(ok = false, result = "busy"))
                "done" -> said.complete(DONE)
                else -> said.completeExceptionally(IllegalStateException("cut off"))
            }
            frames(30)
            if (how == "cut off, and made") now(chat, lines)
            frames(270)
            val open = how == "refused" || how == "cut off"
            assertEquals(if (open) listOf(lines) else emptyList(), words(), which)
            assertEquals(listOf(0, 0), listOf(count(QueuedEdits.LEFT_LEAD), count(QueuedEdits.CHANGED)), which)
            assertEquals(if (how == "refused") 1 else 0, count(QueuedEdits.BUSY), which)
            assertEquals(if (how == "cut off") 1 else 0, count("nothing was confirmed"), which)
        }
        // Sent as it was, it was not made. With its lines it was.
        for (made in listOf(false, true)) edited("one two three") {
            into()
            set(lines)
            answer = { throw IllegalStateException("cut off") }
            press("Save")
            queue.value = waiting()
            talk = listOf(TranscriptEvent(seq = 3, kind = "user", text = if (made) lines else "one two three", ts = 1_200))
            frames(300)
            assertEquals(if (made) 0 else 1, count(QueuedEdits.LEFT_LEAD), "made: $made")
        }
        // And when somebody else has made lines of it, Save would undo them.
        edited("a: 1 b: 2", "Another") {
            into()
            type("MY WORDS ")
            now(chat = false, "a: 1\n  b: 2")
            frames(60)
            assertEquals(1, count(QueuedEdits.CHANGED))
        }
    }

    @Test
    fun `Delete waits until another change is over, and then it is that message`() = edited("Message", "Another", "A third") {
        press("Cancel")
        press("Delete", 1)
        queue.value = waiting("Message", "Another", "A third", changing = true)
        frames(20)
        assertFalse(confirm(), "all of them are out just now")
        assertEquals(listOf(1, 0), listOf(count(QueuedEdits.DELETE_ASK), asked.size))
        queue.value = waiting("Message, changed", "Another", "A third", ids = "b", were = listOf(0, 1, 2))
        frames(20)
        assertTrue(confirm())
        assertEquals(listOf("delete baaaaaaaaaa1"), asked)
    }

    @Test
    fun `an emptied message is open until it is deleted`() = edited("Message", "Another") {
        for (gone in listOf(false, true)) {
            into()
            set("")
            press("Save")
            val said = CompletableDeferred<QueueEditResult>()
            deleteAnswer = { said.await() }
            assertTrue(confirm())
            assertEquals(listOf(""), words(), "it is on its way")
            said.complete(if (gone) GONE else QueueEditResult(ok = false, result = "busy"))
            frames(30)
            assertEquals(if (gone) emptyList() else listOf(""), words())
            assertEquals(if (gone) 0 else 1, count(QueuedEdits.BUSY))
        }
        assertEquals(2, asked.size)
    }

    @Test
    fun `it does not ask about words that are not there any more`() = edited("Message", "Another") {
        press("Cancel")
        press("Delete")
        assertEquals(1, count(QueuedEdits.DELETE_ASK))
        now(chat = false, "Something they have not seen")
        frames(20)
        assertEquals(0, count(QueuedEdits.DELETE_ASK))
    }

    @Test
    fun `of two that were typed back in one second, whoever writes in the second goes on when the first is sent`() = edited("One", "Two") {
        press("Cancel")
        val (first, second) = listOf(100L, 600L).mapIndexed { i, ms -> CcQueueItem(id = "baaaaaaaaaa$i", text = "Go on", at = 1_100_000 + ms, editable = true, first = "aaaaaaaaaaa$i") }
        val copies = List(2) { TranscriptEvent(seq = it + 1, kind = "user", text = "Go on", ts = 1_100, queued = true) }
        talk = copies
        queue.value = CcQueue(certain = true, items = listOf(first, second))
        frames(60)
        press("Edit", 1)
        into()
        type(" MY WORDS")
        // The queue is read first, or the conversation is.
        queue.value = CcQueue(certain = true, items = listOf(second))
        frames(30)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        talk = listOf(copies[0].copy(queued = false), copies[1])
        frames(10 * 60)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        press("Save")
        assertTrue(asked.single().startsWith("baaaaaaaaaa1 "), "$asked")
    }

    @Test
    fun `with large letters what it says takes its buttons away from nobody`() {
        val wrong = mutableListOf<String>()
        try {
            // At the end of a long conversation, and near the beginning of a short one.
            for (before in listOf(30, 6)) for ((w, l) in listOf(411 to 1f, 411 to 2f, 320 to 1f, 320 to 1.5f, 320 to 2f, 240 to 1.5f)) edited("Message", "Another") {
                above = before
                wide = w
                letters = l
                frames(20)
                into()
                type("MY WORDS ")
                now(chat = false, "Something else")
                frames(90)
                assertEquals(1, count(QueuedEdits.CHANGED))
                // Not its bounds: those of one that is out of view are nothing.
                val (cancel, save) = listOf("Cancel", "Save").map { what -> onNode(hasText(what) and hasClickAction()).fetchSemanticsNode().run { listOf(positionInRoot.x, positionInRoot.y, positionInRoot.x + size.width, positionInRoot.y + size.height).map { it / DENSE } } }
                for ((what, at) in listOf("Cancel" to cancel, "Save" to save)) if (at[0] < 0 || at[2] > w || at[1] < 0 || at[3] > high || at[3] - at[1] > 48) wrong += "$before before it, $w wide, letters $l: $what is at $at of $high"
            }
        } finally {
            wide = 411
            letters = 1f
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `what is being done has room between its buttons in a narrow window with large letters`() {
        val wrong = mutableListOf<String>()
        try {
            for ((w, l) in listOf(411 to 1f, 411 to 2f, 320 to 2f, 240 to 1.5f)) for (deletes in listOf(false, true)) edited("Message", "Another") {
                wide = w
                letters = l
                frames(20)
                into()
                val said = CompletableDeferred<QueueEditResult>()
                answer = { said.await() }
                deleteAnswer = answer
                set(if (deletes) "" else "MY WORDS")
                press("Save")
                if (deletes) confirm()
                frames(90)
                val does = if (deletes) QueuedEdits.DELETING else QueuedEdits.SAVING
                for (what in listOf("Cancel", does)) {
                    val at = onNode(hasText(what) and hasClickAction()).fetchSemanticsNode().run { listOf(positionInRoot.x, positionInRoot.y, positionInRoot.x + size.width, positionInRoot.y + size.height).map { it / DENSE } }
                    val layout = mutableListOf<TextLayoutResult>().also { onNodeWithText(what, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(it) }.first()
                    if (at[0] < 0 || at[2] > w || at[1] < 0 || at[3] > high || layout.lineCount > 1 || layout.size.width + 1 < layout.multiParagraph.maxIntrinsicWidth) wrong += "$w wide, letters $l: $what is at $at of $high in ${layout.lineCount} lines"
                }
            }
        } finally {
            wide = 411
            letters = 1f
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `what they write goes along when its session gets another name on another device`() = edited("Message") {
        book.follow(mapOf("w1" to 100L, "other" to 90L))
        into()
        type("MY WORDS ")
        shown = false
        frames(30)
        book.follow(mapOf("w2" to 100L, "other" to 90L))
        name = "w2"
        shown = true
        frames(120)
        assertTrue("MY WORDS" in words().single(), "${words()}")
        // That one is over, and another has its name now: the server has brought it back, and none of its messages wait there.
        shown = false
        frames(30)
        book.follow(mapOf("w2" to 200L, "other" to 90L))
        queue.value = waiting("Theirs", ids = "c")
        shown = true
        frames(300)
        assertEquals(emptyList(), words())
        assertEquals(listOf(1, 0, 1), told(), "whoever wrote it is told that it has not been sent")
        press("Dismiss")
        assertEquals(listOf(0, 0, 0), told())
    }

    @Test
    fun `a session is known by when it began`() {
        fun QueuedDrafts.has(id: String) = apply { drafts[id] = QueuedDrafts.Draft(TextFieldValue("x"), "y"); open += id }
        fun QueuedDraftBook.what(name: String) = of(name, chat = false).open
        // It was opened by its new name before the list was read again.
        QueuedDraftBook().run {
            follow(mapOf("a" to 1L))
            of("a", chat = false).has("m1")
            of("b", chat = false).has("m2")
            follow(mapOf("b" to 1L))
            assertEquals(listOf("m1", "m2"), what("b"), "the one they are in is the last of them still")
        }
        // It has another name, and a new one has its old name: that can be open already.
        QueuedDraftBook().run {
            follow(mapOf("a" to 1L))
            val a = of("a", chat = false).has("m1")
            follow(mapOf("a" to 1L))
            follow(mapOf("a" to 7L, "b" to 1L))
            assertEquals(listOf(listOf("m1"), emptyList()), listOf(what("b"), what("a")))
            a.has("m3")
            assertEquals(listOf("m3"), what("a"))
        }
        // Two have got other names since the last list, and one of them that of the other, or each the other's.
        for ((now, where) in listOf(mapOf("c" to 1L, "a" to 2L) to ("c" to "a"), mapOf("b" to 1L, "c" to 2L) to ("b" to "c"), mapOf("b" to 1L, "a" to 2L) to ("b" to "a"))) QueuedDraftBook().run {
            follow(mapOf("a" to 1L, "b" to 2L))
            of("a", chat = false).has("m1")
            of("b", chat = false).has("m2")
            follow(mapOf("a" to 1L, "b" to 2L))
            follow(now)
            assertEquals(listOf(listOf("m1"), listOf("m2")), listOf(what(where.first), what(where.second)), "$now")
            for (name in listOf("a", "b") - now.keys) assertEquals(emptyList(), what(name), "$now")
        }
        // What was written by its new name is later than what was written by the old one: that is told.
        QueuedDraftBook().run {
            follow(mapOf("a" to 1L))
            of("a", chat = false).has("m1").has("m2")
            val b = of("b", chat = false).apply { drafts["m1"] = QueuedDrafts.Draft(TextFieldValue("later"), "y"); open += "m1" }
            follow(mapOf("b" to 1L))
            assertEquals(listOf(listOf("m2", "m1"), listOf("x")), listOf(b.open, b.left.map { it.draft.words.text }))
            assertEquals("later", b.drafts["m1"]?.words?.text)
            assertEquals("", b.left.single().id, "and does not open by itself in that message")
        }
        // It is over, and the server has brought it back by its name: whatever was written is told, and what the server could not put back is still.
        QueuedDraftBook().run {
            follow(mapOf("a" to 1L))
            val a = of("a", chat = false).has("m1").apply {
                for ((id, words) in listOf("m2" to "y", "m3" to " ")) { drafts[id] = QueuedDrafts.Draft(TextFieldValue(words), "y"); open += id }
                unsent = listOf("z")
            }
            follow(mapOf("a" to 1L))
            follow(mapOf("a" to 9L))
            assertEquals(listOf(emptyList(), listOf("x"), listOf("z")), listOf(what("a"), a.left.map { it.draft.words.text }, a.unsent))
        }
        // One that is newer than the last list, a list that is empty for once, and two that began in the same second.
        QueuedDraftBook().run {
            follow(mapOf("a" to 1L))
            of("a", chat = false).has("m1")
            of("c", chat = true).has("m9")
            follow(mapOf("a" to 7L))
            follow(emptyMap())
            follow(mapOf("a" to 7L, "c" to 8L))
            assertEquals(listOf("m1"), what("a"))
            follow(mapOf("d" to 7L, "e" to 7L))
            assertEquals(listOf(listOf("m1"), emptyList(), emptyList()), listOf("a", "d", "e").map(::what))
            assertEquals(listOf("m9"), of("c", chat = true).open)
        }
        // An older server does not say when.
        QueuedDraftBook().run {
            of("a", chat = false).has("m1")
            follow(mapOf("a" to 0L, "b" to 0L))
            follow(mapOf("b" to 0L, "c" to 0L))
            assertEquals(listOf(listOf("m1"), emptyList()), listOf(what("a"), what("c")))
        }
    }

    @Test
    fun `a chat says what has been saved at once, though it is read again only later`() = edited("Message", "Another", chat = true) {
        into()
        set("MINE")
        press("Save")
        frames(30)
        assertEquals(listOf(emptyList<String>(), 1, 0), listOf(words(), count("MINE"), count("Message")))
        // And whoever opens it again before that goes on from there.
        press("Edit")
        assertEquals(listOf("MINE"), words())
        into()
        type(" AND MORE")
        now(chat = true, "MINE")
        frames(60)
        assertEquals(0, count(QueuedEdits.CHANGED))
        assertTrue("MINE AND MORE" == words().single(), "${words()}")
        // Back to what it was at first is a change as well.
        set("Message")
        press("Save")
        frames(30)
        assertEquals(listOf("caaaaaaaaaa0 MINE", "caaaaaaaaaa0 Message"), asked)
    }

    @Test
    fun `a change that takes long says that it is at work`() = edited("Message", "Another") {
        val said = CompletableDeferred<QueueEditResult>()
        answer = { said.await() }
        deleteAnswer = answer
        into()
        type("MY WORDS ")
        tap("Save")
        assertEquals(0, count(QueuedEdits.SAVING), "not when it is quick")
        frames(90)
        assertEquals(1, count(QueuedEdits.SAVING))
        said.complete(DONE)
        frames(30)
        assertEquals(0, count(QueuedEdits.SAVING))
        val more = CompletableDeferred<QueueEditResult>()
        deleteAnswer = { more.await() }
        press("Delete")
        confirm()
        frames(90)
        assertEquals(1, count(QueuedEdits.DELETING))
        more.complete(QueueEditResult(ok = false, result = "busy"))
        frames(30)
        assertEquals(listOf(0, 1), listOf(count(QueuedEdits.DELETING), count(QueuedEdits.BUSY)))
    }

    @Test
    fun `one that is to begin with an exclamation mark says that this cannot be`() = edited("ls", "Another") {
        into()
        set("!ls")
        answer = { QueueEditResult(ok = false, result = "not_editable") }
        press("Save")
        frames(30)
        assertEquals(listOf(listOf("!ls"), 1), listOf(words(), count(QueuedEdits.BANG)))
    }

    @Test
    fun `while one change is on its way they go on in another message`() = edited("Message", "Another") {
        press("Edit")
        into()
        type("MY WORDS ")
        val said = CompletableDeferred<QueueEditResult>()
        answer = { said.await() }
        press("Save")
        into(1)
        type("MORE ")
        assertTrue("MORE" in words()[1], "${words()}")
        into(0)
        type("NOT NOW ")
        assertFalse("NOT NOW" in words()[0], "${words()}")
        said.complete(DONE)
        frames(60)
        assertEquals(1, asked.size)
        assertTrue("MORE" in words().single(), "${words()}")
    }

    @Test
    fun `when a session is over their words are shown`() = edited("Message") {
        talk = listOf(TranscriptEvent(seq = 1, kind = "assistant", text = "An answer"))
        into()
        type("MY WORDS ")
        queue.value = null
        frames(10 * 60)
        assertEquals(0, count("MY WORDS"), "it may be known again in a moment")
        frames(6 * 60)
        assertEquals(listOf(1, 1), listOf(count(QueuedEdits.LEFT_LEAD), count("MY WORDS")))
    }

    @Test
    fun `a change that was made is not called lost because its answer was`() {
        for (made in listOf(true, false)) edited("Message") {
            into()
            type("MY WORDS ")
            val theirs = words().single()
            answer = { throw IllegalStateException("cut off") }
            press("Save")
            frames(60)
            assertEquals(1, count("nothing was confirmed"))
            queue.value = waiting(if (made) theirs else "Something else", ids = "b")
            frames(300)
            assertEquals(listOf(emptyList<String>(), if (made) 0 else 1), listOf(words(), count(QueuedEdits.LEFT_LEAD)), "made: $made")
        }
        // Where the server says which it is they need not wait for that.
        edited("Message") {
            into()
            type("MY WORDS ")
            val theirs = words().single()
            answer = { throw IllegalStateException("cut off") }
            press("Save")
            queue.value = waiting("$theirs ", ids = "b", were = listOf(0))
            frames(20)
            assertEquals(listOf(emptyList<String>(), 0), listOf(words(), count("nothing was confirmed")))
        }
    }

    @Test
    fun `nor when it was sent right after that, and is seen only later`() {
        for (late in listOf(0, 5)) edited("Message") {
            talk = listOf(TranscriptEvent(seq = 1, kind = "assistant", text = "An answer", ts = 900))
            into()
            type("Now go on, please. ")
            answer = { throw IllegalStateException("cut off") }
            press("Save")
            queue.value = waiting()
            frames(late * 60)
            assertEquals(if (late > 0) 1 else 0, count(QueuedEdits.LEFT_LEAD))
            // The server sends no space at the end.
            talk = talk + TranscriptEvent(seq = 2, kind = "user", text = asked.single().substringAfter(' ').trim(), ts = 1_020)
            frames(5 * 60)
            assertEquals(listOf(0, 0), listOf(count(QueuedEdits.LEFT_LEAD), count("nothing was confirmed")), "$late s later")
        }
    }

    @Test
    fun `and one that was not made is told, though an older message says the same`() = edited("Message") {
        talk = listOf(TranscriptEvent(seq = 1, kind = "user", text = "Go on", ts = 500), TranscriptEvent(seq = 2, kind = "user", text = "Go on", ts = 1_100))
        frames(20)
        into()
        onNode(hasSetTextAction() and isFocused()).performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Go on")) }
        frames(20)
        answer = { throw IllegalStateException("cut off") }
        press("Save")
        // It was sent as it was.
        queue.value = waiting()
        talk = talk + TranscriptEvent(seq = 3, kind = "user", text = "Message", ts = 1_200)
        frames(5 * 60)
        assertEquals(1, count(QueuedEdits.LEFT_LEAD))
    }

    @Test
    fun `nor is one that was to say what another says that waits, and is sent meanwhile`() = edited("Message") {
        press("Cancel")
        val (first, second) = listOf("Go on" to 1_000_000L, "Message" to 1_005_000L).mapIndexed { i, (text, at) -> CcQueueItem(id = "baaaaaaaaaa$i", text = text, at = at, editable = true) }
        queue.value = CcQueue(certain = true, items = listOf(first, second))
        frames(60)
        press("Edit", 1)
        into()
        set("Go on")
        answer = { throw IllegalStateException("cut off") }
        press("Save")
        // Both are sent as they were, the first one at a later time than it was written.
        queue.value = waiting()
        talk = listOf("Go on" to 1_050L, "Message" to 1_060L).mapIndexed { i, (text, at) -> TranscriptEvent(seq = i + 1, kind = "user", text = text, ts = at) }
        frames(5 * 60)
        assertEquals(listOf(1, "baaaaaaaaaa1 Go on"), listOf(count(QueuedEdits.LEFT_LEAD), asked.single()))
    }

    @Test
    fun `a wheel that turns sideways moves nothing under one that is only open`() = edited("Message", *Array(9) { "More $it" }) {
        val at = save()
        assertTrue(list.canScrollForward && !follow.away, "there is more under it, and they follow")
        onRoot().performMouseInput { moveTo(Offset(60f * DENSE, 60f * DENSE)); scroll(3f, ScrollWheel.Horizontal) }
        // Whether a tick moves anything is waited for by the clock on the wall.
        repeat(90) { frames(1); Thread.sleep(4) }
        assertEquals(at, save(), 1f)
    }
}
