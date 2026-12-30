package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.scene.ComposeScenePointer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import com.silencelen.huginn.data.AgentRequest
import com.silencelen.huginn.data.DegradedAsk
import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.PendingRemoved
import com.silencelen.huginn.data.ProjectManifest
import com.silencelen.huginn.data.ProjectPendingChange
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher

/** No answer goes to a card that had not been on the screen for a moment when the press was made, and none that was made after that is lost. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class PressGroundTest {
    private val sent = mutableListOf<String>()
    private var now = 1_000_000L
    private val settle = PressGuard.SETTLE_MS

    private fun q(kind: String, tool: String, input: String, id: String = kind) = SessionQuestion(id = id, kind = kind, toolName = tool, fingerprint = "f-$id", bound = true,
        input = Json.parseToJsonElement(input) as JsonObject, suggestions = if (kind == "permission") RULE else null)
    private fun bash(id: String, command: String = "rm -rf /srv/$id") = q("permission", "Bash", """{"command":"$command"}""", id)
    private val ask = """{"question":"Which colour?","options":[{"label":"Red"},{"label":"Blue"}]}"""

    /**
     * Every card there is, in every shape with other buttons. One that answers something and is not here is found by
     * `every card that answers is in this list`.
     */
    private val cards: Map<String, @Composable () -> Unit> = linkedMapOf(
        "PromptCard" to { PromptCard(PanePrompt(question = "Go on?", options = options(null), fingerprint = "p"), onAnswer = { sent += "$it" }, onAnswerMulti = { sent += "$it" }) },
        "PromptCard, many" to { PromptCard(PanePrompt(question = "Which?", options = options(false), fingerprint = "p", multiSelect = true), onAnswer = { sent += "$it" }, onAnswerMulti = { sent += "$it" }) },
        "DegradedAskCard" to { DegradedAskCard(DegradedAsk(question = "Go on?", options = options(null)), onAnswer = { sent += "$it" }) },
        "AgentRequestCard" to { AgentRequestCard(AgentRequest(id = "h", tool = "Bash", digest = "d", input = Json.parseToJsonElement("""{"command":"ls"}""") as JsonObject), onAnswer = { sent += "$it" }) },
        "QuestionCard, permission" to { Question(bash("a", "ls")) },
        "QuestionCard, permission, no" to { Question(bash("a", "ls")) { copy(noOpen = true, words = "wait") } },
        "QuestionCard, plan" to { Question(q("plan", "ExitPlanMode", """{"plan":"Water it"}""")) },
        "QuestionCard, plan, no" to { Question(q("plan", "ExitPlanMode", """{"plan":"Water it"}""")) { copy(noOpen = true, words = "wait") } },
        "QuestionCard, session" to { Question(q("session", "start_session", """{"directory":"/srv/orchard","prompt":"Water the trees"}""")) },
        "QuestionCard, session, no" to { Question(q("session", "start_session", """{"directory":"/srv/orchard","prompt":"Water the trees"}""")) { copy(noOpen = true, words = "wait") } },
        "QuestionCard, ask" to { Question(q("ask", "AskUserQuestion", """{"questions":[$ask]}""")) },
        "QuestionCard, ask, other" to { Question(q("ask", "AskUserQuestion", """{"questions":[$ask]}""")) { copy(otherOpen = true, typed = "Green") } },
        "QuestionCard, ask, many" to { Question(q("ask", "AskUserQuestion", """{"questions":[${ask.dropLast(1)},"multiSelect":true}]}""")) },
        "PendingChangeCard" to { PendingChangeCard(ProjectPendingChange(rev = 1, token = "t", removed = listOf(PendingRemoved("water"))), onApprove = { _, _ -> sent += "yes" }, onDecline = { sent += "no" }) },
        "ManifestCard" to { ManifestCard(ProjectManifest(summary = "Water it"), onSpawn = { sent += "yes" }, onEdit = {}, onDiscard = { sent += "no" }) },
    )

    private fun options(checked: Boolean?) = listOf(PromptOption(1, "Yes", checked = checked), PromptOption(2, "No", checked = checked))

    @Composable
    private fun Question(question: SessionQuestion, draft: QuestionDraft.() -> QuestionDraft = { this }) =
        QuestionCard(question, draft = QuestionDraft.of(question).draft(), onAnswer = { sent += it.toString() })

    private fun shows(size: Size = Size(500f, 900f), card: @Composable () -> Unit) : SkikoComposeUiTest.() -> Unit = {
        setContent {
            HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalPressClock provides { now }) { Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth())
                card()
                Box(Modifier.fillMaxWidth().height(60.dp))
            } } }
        }
        waitForIdle()
    }

    private fun SkikoComposeUiTest.answersOf(node: Int, how: String): List<String> {
        sent.clear()
        val it = onAllNodes(hasClickAction())[node]
        when (how) {
            "touch" -> { val at = it.fetchSemanticsNode().boundsInRoot.center; onRoot().performTouchInput { down(at); up() } }
            "reader" -> runOnUiThread { it.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
            else -> { runOnUiThread { it.fetchSemanticsNode().config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() }; waitForIdle(); onRoot().performKeyInput { pressKey(Key.Enter) } }
        }
        waitForIdle()
        return sent.toList()
    }

    @Test
    fun `every button that sends an answer takes none in the first moment, and each does after it`() = runSkikoComposeUiTest(Size(500f, 900f)) {
        val on = mutableStateOf<Pair<String, Int>?>(null)
        shows { on.value?.let { key(it) { cards.getValue(it.first)() } } }()
        var turn = 0
        fun fresh(card: String): Int { on.value = null; waitForIdle(); on.value = card to turn++; waitForIdle(); return onAllNodes(hasClickAction()).fetchSemanticsNodes().size }
        for ((name, _) in cards) {
            var answering = 0
            for (node in 0 until fresh(name)) {
                val says = onAllNodes(hasClickAction())[node].fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).toString()
                for (how in listOf("touch", "reader", "key")) {
                    fresh(name)
                    now += settle - 20
                    assertEquals(emptyList(), answersOf(node, how), "$name, $says, by $how: it had just come")
                    now += 20
                    if (answersOf(node, how).isNotEmpty()) answering++
                }
            }
            // Each card has one at least, and each of those is reached in all three ways.
            assertTrue(answering >= 3 && answering % 3 == 0, "$name: $answering ways to answer")
        }
    }

    @Test
    fun `every card that answers is in this list`() {
        val at = generateSequence(File("").absoluteFile) { it.parentFile }.flatMap { sequenceOf(it, File(it, "mobile")) }.first { File(it, "app-desktop/src/main").isDirectory }
        val files = listOf("ui/src/commonMain", "app/src/main", "app-desktop/src/main").flatMap { File(at, it).walk().filter { f -> f.extension == "kt" && f.parentFile.name != "buddy" } }   // the garden asks about itself alone, and has a moment of its own for that (`meant`)
        val names = files.flatMap { answering(it.readText()) }.toSet()
        // The screens hand it through to a card, and a held message only hears of an answer.
        assertEquals(cards.keys.map { it.substringBefore(',') }.toSet(), names - setOf("SessionScreen", "ChatScreen", "ProjectDashboardScreen", "rememberQueuedMessages"), "a card that answers: put it on a PressGround, and into the list of this test")
        // And nobody answers past them: the calls that do are the ones a card, or a notification, makes. (Inside the cards it is the wrapped one.)
        val calls = files.filter { it.name != "PromptCards.kt" }.flatMap { f -> f.readLines().filter { Regex("""(?<!fun )\b(answerQuestion|answerAgentRequest|answerPrompt|answerPromptMulti|answerDegraded|answerMulti)\(""") in it && "runCatching" !in it && !it.trim().startsWith("*") && !it.trim().startsWith("/") }.map { f.name to it.trim() } }
        val byCard = calls.filter { (_, line) -> Regex("""onAnswer\w* = """) in line }
        assertTrue(byCard.size >= 5, "$byCard")
        assertEquals(listOf("AnswerReceiver.kt", "SessionController.kt", "SessionController.kt", "SessionController.kt"), (calls - byCard.toSet()).map { it.first }.sorted(), "${calls - byCard.toSet()}")
    }

    /** The composables in [code], but private ones, that are handed something to answer with. */
    private fun answering(code: String): List<String> {
        val lines = code.lines().filter { l -> l.trim().let { !it.startsWith("//") && !it.startsWith("*") && !it.startsWith("/*") } }.joinToString("\n")
        return Regex("""\n(?:internal )?fun (\w+)\(""").findAll(lines).filter { m ->
            var open = 1
            var i = m.range.last + 1
            while (open > 0 && i < lines.length) { if (lines[i] == '(') open++ else if (lines[i] == ')') open--; i++ }
            "@Composable" in lines.substring(maxOf(0, m.range.first - 80), m.range.first + 1).substringAfterLast('}') && Regex("""\bon(Answer|Allow|Deny|Approve|Spawn)\w*:""").containsMatchIn(lines.substring(m.range.last, i))
        }.map { it.groupValues[1] }.toList()
    }

    // ---- fingers

    private fun two(block: SkikoComposeUiTest.(show: (SessionQuestion?) -> Unit, yes: Offset) -> Unit) = runSkikoComposeUiTest(Size(500f, 900f)) {
        val on = mutableStateOf<SessionQuestion?>(bash("a"))
        shows { on.value?.let { Question(it) } }()
        now += 2_000
        block({ on.value = it; waitForIdle() }, onNodeWithTag("question.yes").fetchSemanticsNode().boundsInRoot.center)
    }

    @Test
    fun `two taps 80 ms apart are one answer`() = two { show, yes ->
        onRoot().performTouchInput { down(yes); up() }
        now += 30
        show(bash("b"))
        now += 50
        onRoot().performTouchInput { down(yes); up() }
        waitForIdle()
        assertEquals(1, sent.size, "$sent")
    }

    @Test
    fun `a finger that is held while the card changes under it answers nothing`() = two { show, yes ->
        onRoot().performTouchInput { down(yes) }
        now += 50
        show(bash("b"))
        now += 3_000
        onRoot().performTouchInput { moveBy(Offset(3f, 0f)); up() }
        waitForIdle()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `one that comes down beside it and slides there answers nothing`() = two { show, yes ->
        onRoot().performTouchInput { down(yes - Offset(0f, 300f)) }
        show(bash("b"))
        now += 3_000
        onRoot().performTouchInput { moveTo(yes); up() }
        waitForIdle()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `of two fingers each counts for itself`() = two { show, yes ->
        onRoot().performTouchInput { down(1, yes - Offset(0f, 300f)) }
        show(bash("b"))
        now += 100
        onRoot().performTouchInput { down(2, yes); up(2) }
        waitForIdle()
        assertEquals(emptyList(), sent, "the second one was too early")
        now += 1_000
        onRoot().performTouchInput { up(1); down(2, yes); up(2) }
        waitForIdle()
        assertEquals(1, sent.size)
    }

    @Test
    fun `a card that is somewhere else in the moment of the tap takes none`() = runSkikoComposeUiTest(Size(500f, 900f)) {
        val low = mutableStateOf(false)
        shows { Question(bash("a")); if (low.value) Box(Modifier.fillMaxWidth().height(200.dp)) }()
        now += 2_000
        low.value = true
        waitForIdle()
        now += 60
        onNodeWithText("Yes").performClick()
        waitForIdle()
        assertEquals(emptyList(), sent, "it jumped there 60 ms ago: the phone was folded")
        now += settle
        onNodeWithText("Yes").performClick()
        waitForIdle()
        assertEquals(1, sent.size)
    }

    @Test
    fun `the second tap finds the card of a helper in that place and is not taken there`() = runSkikoComposeUiTest(Size(500f, 900f)) {
        val on = mutableStateOf(true)
        shows {
            AgentRequestCard(AgentRequest(id = "h", tool = "Bash", digest = "d", input = Json.parseToJsonElement("""{"command":"ls"}""") as JsonObject), onAnswer = { sent += "helper $it" })
            if (on.value) Question(bash("a"))
        }()
        now += 2_000
        val yes = onNodeWithTag("question.yes").fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(yes); up() }
        waitForIdle()
        assertEquals(1, sent.size)
        on.value = false
        waitForIdle()
        now += 200
        onRoot().performTouchInput { down(yes); up() }
        waitForIdle()
        assertEquals(1, sent.size, "$sent")
        now += settle
        onNodeWithTag("agentRequest.allow").performClick()
        waitForIdle()
        assertEquals("helper true", sent.last())
    }

    @Test
    fun `a helper's card that stands still is answered right after the other one`() = runSkikoComposeUiTest(Size(500f, 900f)) {
        shows {
            Question(bash("a"))
            AgentRequestCard(AgentRequest(id = "h", tool = "Bash", digest = "d", input = Json.parseToJsonElement("""{"command":"ls"}""") as JsonObject), onAnswer = { sent += "helper $it" })
        }()
        now += 2_000
        onNodeWithText("Yes").performClick()
        now += 150
        onNodeWithTag("agentRequest.allow").performClick()
        waitForIdle()
        assertEquals(2, sent.size, "it was read before, and it has not moved: $sent")
    }

    @Test
    fun `a card that comes while the others are flung waits too, and those that were read do not`() = runSkikoComposeUiTest(Size(500f, 700f)) {
        val on = mutableStateOf(false)
        shows {
            PinnedCards(share = 0.6f, modifier = Modifier.testTag("stack")) {
                for (i in 1..4) AgentRequestCard(AgentRequest(id = "h$i", tool = "Bash", digest = "d", input = Json.parseToJsonElement("""{"command":"ls $i"}""") as JsonObject), onAnswer = { sent += "h$i $it" })
                if (on.value) Question(bash("a"))
            }
        }()
        now += 2_000
        mainClock.autoAdvance = false
        onNodeWithTag("stack").performTouchInput { swipe(bottomCenter - Offset(0f, 5f), topCenter + Offset(0f, 5f), 60) }
        mainClock.advanceTimeBy(48)
        on.value = true
        mainClock.advanceTimeBy(3_000)
        mainClock.autoAdvance = true
        now += 100
        onAllNodesWithTag("agentRequest.allow")[3].performScrollTo().performTouchInput { down(center); up() }
        waitForIdle()
        assertEquals(listOf("h4 true"), sent, "it was read before, and only the finger moved it")
        onNodeWithTag("question.yes").performScrollTo().performTouchInput { down(center); up() }
        waitForIdle()
        assertEquals(1, sent.size, "a card of the last moment took a press: $sent")
        now += settle
        onNodeWithTag("question.yes").performTouchInput { down(center); up() }
        waitForIdle()
        assertEquals(2, sent.size)
    }

    /** On a phone that stood still the finger is heard of before the timer is. */
    @Test
    fun `a press made in good time is answered though the timer has not had its turn`() = runSkikoComposeUiTest(Size(50f, 50f)) {
        lateinit var clock: () -> Long
        setContent { clock = LocalPressClock.current }
        waitForIdle()
        // Nothing runs its timer: it is on no card.
        val ground = PressGround(clock)
        ground.drawn()
        val answer = ground.answers<Boolean> { sent += "$it" }
        answer(true)
        assertEquals(emptyList(), sent, "a reader's click in the first moment")
        while (!ground.takesTouch(clock())) Thread.sleep(5)
        answer(true)
        assertEquals(listOf("true"), sent, "the press was in good time, and its answer was thrown away")
    }

    @Test
    fun `Enter that is held down answers one question`() = runSkikoComposeUiTest(Size(500f, 900f)) {
        val on = mutableStateOf(1)
        val requests = (1..2).map { AgentRequest(id = "h$it", tool = "Bash", digest = "d$it", input = Json.parseToJsonElement("""{"command":"ls $it"}""") as JsonObject) }
        // The next one takes the place of the first: without a key of its own the button would stay, and with it the keyboard's place.
        shows { requests.drop(on.value - 1).forEach { r -> AgentRequestCard(r, onAnswer = { sent += r.id; on.value++ }) } }()
        now += 2_000
        runOnUiThread { onAllNodes(hasClickAction())[0].fetchSemanticsNode().config[SemanticsActions.RequestFocus].action!!.invoke() }
        waitForIdle()
        onRoot().performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter); keyDown(Key.Enter) }
        waitForIdle()
        now += 3_000
        onRoot().performKeyInput { keyUp(Key.Enter) }
        waitForIdle()
        assertEquals(listOf("h1"), sent)
    }

    @Test
    fun `by the clock of the system it counts what comes after the timer, whatever a stamp says`() = runSkikoComposeUiTest(Size(500f, 900f)) {
        // The stamps of these touches are those of the test's own clock, as on a computer that has slept.
        mainClock.autoAdvance = false
        setContent { HuginnTheme(darkTheme = true) { Question(bash("a", "ls")) } }
        mainClock.advanceTimeBy(100)
        onNodeWithText("Yes").performClick()
        mainClock.advanceTimeBy(20)
        assertEquals(emptyList(), sent)
        mainClock.advanceTimeBy(settle)
        onNodeWithText("Yes").performClick()
        mainClock.advanceTimeBy(20)
        assertEquals(1, sent.size)
    }

    // ---- a slow phone

    /**
     * A minute of a phone whose drawing thread stands still again and again, and of a finger that taps where "Yes" stands, faster than
     * anybody reads. The screen says itself when it drew what; the test knows when each tap was made, and hands it over when the thread gets to it.
     */
    private fun minute(seed: Int) {
        repeat(3) { if (goesOn(seed)) return }
        error("seed $seed: the scene stood still three times")
    }

    /**
     * ⚠ FALSE WHEN THE SCENE ITSELF STANDS STILL: once in some hundred minutes, on a busy machine, it composes nothing any more, whatever changes, and why is not
     * known (30 December). It is asked with something beside the card: if that still comes, only the card does not, and that is a fault.
     */
    private fun goesOn(seed: Int): Boolean {
        val r = Random(seed)
        val on = mutableStateOf<Int?>(1)
        val drawn = HashMap<Int, Long>()
        val lost = ArrayList<String>()
        var hold = 0L
        var next = 2
        var answers = 0
        var touch = 0L
        // What the glass shows, and which of those were answered already: a second tap on the same card says the same again.
        var shown: Int? = null
        val done = HashSet<Int>()
        fun thread() = if (r.nextInt(6) == 0) 300L else r.nextLong(0, 12)
        val turns = Turns()
        val beside = mutableStateOf(0)
        var besideDrawn = 0
        ImageComposeScene(400, 700, Density(1f), coroutineContext = turns).use { scene ->
            scene.setContent { HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalPressClock provides { now }) { Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth())
                Beside(beside) { besideDrawn = it }
                Box(Modifier.fillMaxWidth().layout { m, c -> now += hold; hold = 0; val p = m.measure(c); layout(p.width, p.height) { p.place(0, 0) } }) {
                    on.value?.let { n -> key(n) { Box(Modifier.drawWithContent { drawContent(); drawn.getOrPut(n) { now }; shown = n }) {
                        QuestionCard(bash("q$n"), onAnswer = {
                            if (!done.add(n)) return@QuestionCard
                            answers++
                            if (touch - drawn.getValue(n) < settle) lost += "q$n was drawn at ${drawn[n]}, and the tap that answered it was made at $touch"
                            on.value = null
                        })
                    } } }
                }
            } } } }
            var frame = 0L
            fun draw() { Snapshot.sendApplyNotifications(); turns.all(); frame += 16_000_000L; scene.render(frame); turns.all() }
            draw()
            val end = now + 60_000
            var comes = Long.MAX_VALUE
            var came = now
            var tap = now + 100
            val yes = Offset(40f, 700f - 36f)
            fun send(type: PointerEventType, at: Long, down: Boolean) = scene.sendPointerEvent(type, listOf(ComposeScenePointer(PointerId(1), yes, down, PointerType.Touch)), timeMillis = at)
            while (now < end) {
                now += thread()
                // What the finger did while the thread stood still, in its order, each with its own time.
                while (tap <= now) {
                    val up = tap + r.nextLong(20, 90)
                    if (up > now) break
                    val was = shown?.takeIf { it == on.value }
                    val before = answers
                    touch = tap
                    // On the card that was on the screen when it was made, long enough: then it has to count.
                    val meant = was != null && (drawn[was]?.let { tap - it >= settle } == true)
                    send(PointerEventType.Press, tap, true)
                    send(PointerEventType.Release, up, false)
                    if (meant && answers == before) lost += "q$was was drawn at ${drawn[was]}, and a tap that was made at $tap is lost"
                    tap = up + r.nextLong(30, 500)
                }
                if (on.value == null && comes == Long.MAX_VALUE) comes = now + r.nextLong(5, 700)
                if (now >= comes) { on.value = next++; comes = Long.MAX_VALUE; came = now }
                if (on.value != null && shown != on.value && now - came > 5_000) {
                    beside.value++
                    repeat(3) { draw() }
                    if (besideDrawn != beside.value) {
                        println("seed $seed: the scene stands still at ${on.value}, drawn was $shown: " + Recomposer.runningRecomposers.value.joinToString { "${it.state}, pending ${it.hasPendingWork}, ${it.changeCount} changes" })
                        return false
                    }
                    came = now
                }
                hold = thread()
                draw()
                now += thread()
                now += 4
            }
        }
        assertEquals(emptyList(), lost, "seed $seed")
        assertTrue(answers > 20, "seed $seed: only $answers answers in a minute")
        return true
    }

    @Composable
    private fun Beside(what: State<Int>, drawn: (Int) -> Unit) { val now = what.value; SideEffect { drawn(now) } }

    /** The scene's work, done on the thread that draws it: without this a card's timer comes back on one of its own. */
    private class Turns : CoroutineDispatcher() {
        private val todo = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { todo += block }
        fun all() { while (true) (todo.poll() ?: return).run() }
    }

    @Test
    fun `on a phone that stands still again and again no tap reaches a card it was not made for, and no meant one is lost`() { for (seed in 1..12) minute(seed) }

    private companion object {
        val RULE = Json.parseToJsonElement("""[{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"ls:*"}],"behavior":"allow","destination":"session"}]""").jsonArray.toList()
    }
}
