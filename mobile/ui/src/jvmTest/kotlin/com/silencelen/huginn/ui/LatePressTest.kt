package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * The drawing thread is late: a press is handled long after it was made. It counts by the time it was MADE (the event's own), against
 * the time from which the card was on the screen.
 */
@OptIn(ExperimentalComposeUiApi::class)
class LatePressTest {
    private val sent = mutableListOf<String>()
    private var now = later.addAndGet(1_000_000L)

    private fun bash(command: String, id: String) = SessionQuestion(id = id, kind = "permission", toolName = "Bash", fingerprint = "f-$id", bound = true,
        input = buildJsonObject { put("command", JsonPrimitive(command)) })

    /**
     * [first] is on the screen, [next] comes, and the frame that draws it takes [frame] ms. After it the thread stands still for [after] ms.
     * A press is made [made] ms after [next] came, and is handled when the thread is free again.
     */
    private fun answers(first: SessionQuestion?, next: SessionQuestion, frame: Long, after: Long, made: Long): List<String> {
        val on = mutableStateOf(first)
        var hold = 0L
        var bottom = Offset.Zero
        ImageComposeScene(400, 700, Density(1f)).use { scene ->
            scene.setContent {
                HuginnTheme(darkTheme = true) {
                    CompositionLocalProvider(LocalPressClock provides { now }) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth())
                            Box(Modifier.fillMaxWidth().layout { m, c -> now += hold; hold = 0; val p = m.measure(c); layout(p.width, p.height) { p.place(0, 0) } }
                                .onGloballyPositioned { bottom = it.boundsInRoot().bottomLeft }) {
                                on.value?.let { q -> QuestionCard(question = q, onAnswer = { b -> sent += "${q.id} $b" }) }
                            }
                        }
                    }
                }
            }
            var at = 0L
            fun draw() { Snapshot.sendApplyNotifications(); repeat(3) { at += 16_000_000L; scene.render(at) } }
            draw()
            now += 5_000
            val came = now
            hold = frame
            on.value = next
            draw()
            now += after
            // Where "Yes" stands on a card with one line: the first button at its lower edge.
            val yes = bottom + Offset(40f, -36f)
            scene.sendPointerEvent(PointerEventType.Move, yes, timeMillis = came + made - 1)
            scene.sendPointerEvent(PointerEventType.Press, yes, timeMillis = came + made, button = PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release, yes, timeMillis = came + made + 60, button = PointerButton.Primary)
            draw()
        }
        return sent
    }

    @Test
    fun `a press in good time is taken`() = assertEquals(1, answers(null, bash("ls", "l1"), frame = 0, after = 2_000, made = 1_900).size, "the test presses beside the button")

    @Test
    fun `made before the new question was drawn, handled a second later`() =
        assertEquals(emptyList(), answers(bash("ls", "l2"), bash("rm -rf /srv/orchard", "l3"), frame = 1_000, after = 0, made = 200))

    @Test
    fun `made as the new question had just been drawn, handled a second later`() =
        assertEquals(emptyList(), answers(bash("ls", "l4"), bash("rm -rf /srv/orchard", "l5"), frame = 0, after = 1_000, made = 50))

    @Test
    fun `made before the first card was drawn, handled a second later`() =
        assertEquals(emptyList(), answers(null, bash("rm -rf /srv/orchard", "l6"), frame = 1_000, after = 0, made = 200))

    private companion object { val later = AtomicLong(5_000_000_000L) }
}
