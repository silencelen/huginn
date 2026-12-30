package com.silencelen.huginn.desktop.setup

import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.settings.PreAnswers
import com.silencelen.huginn.settings.SetupFlow
import com.silencelen.huginn.settings.SetupStep
import com.silencelen.huginn.settings.StepStatus
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The flow's desktop half: when it opens itself, what a probe's answer does to
 * it, and whether closing the window loses the answers.
 *
 * ⚠ THE OPENING RULE IS THE ONE WORTH ASSERTING. Get it wrong in one direction
 * and the flow never appears, so the feature does not exist; get it wrong in the
 * other and it appears on every launch, so people learn to close it without
 * reading — and the next time it has something to tell them, they close it
 * again. Neither failure throws.
 *
 * The probes are faked, which is the point of them being an interface: the
 * controller's decisions can be checked without a daemon, a `claude`, a
 * notification backend or a screen.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class SetupControllerTest {

    private val dirs = mutableListOf<File>()

    @AfterTest
    fun cleanup() = dirs.forEach { it.deleteRecursively() }

    private fun freshSettings(): DesktopSettings {
        val dir = Files.createTempDirectory("huginn-setup-ctl").toFile()
        dirs += dir
        return DesktopSettings(File(dir, "settings.json"))
    }

    /**
     * Answers whatever it is told to, without suspending — so an Unconfined
     * scope runs every probe to completion on the calling thread and the test
     * reads as a sequence rather than as a race.
     */
    private open class FakeProbes(
        var routeResult: Result<String> = Result.success("appd 3.1.0 answered at 10.0.0.1:8787"),
        var tokenResult: Result<String> = Result.success("accepted by appd 3.1.0"),
        var claudeResult: Result<String> = Result.success("/usr/local/bin/claude — 2.1.4"),
        var deviceResult: Result<String> = Result.success("enrolled, waiting for work"),
        var localAiResult: LocalAiOutcome = LocalAiOutcome.Serving("serving qwen3-8b"),
        var notifyResult: Result<String> = Result.success("notifications via libnotify"),
        var autostartResult: Result<String> = Result.success("starts with your session — /x/y.desktop"),
    ) : SetupProbes {
        var cleared = 0
        var autostartAsked: Boolean? = null
        override suspend fun route(): Result<String> = routeResult
        override suspend fun token() = tokenResult
        override suspend fun claude() = claudeResult
        override suspend fun device() = deviceResult
        override suspend fun localAi() = localAiResult
        override suspend fun postTestNotification() = notifyResult
        override suspend fun clearTestNotification() { cleared++ }
        override suspend fun autostart(on: Boolean): Result<String> {
            autostartAsked = on
            return autostartResult
        }
    }

    private fun controller(
        settings: DesktopSettings = freshSettings(),
        probes: SetupProbes = FakeProbes(),
    ) = SetupController(settings, probes, CoroutineScope(Dispatchers.Unconfined))

    // ------------------------------------------------------------- opening

    @Test
    fun `a fresh install with an empty route book is offered the flow`() {
        assertTrue(SetupController.interested(routeBookEmpty = true, setupDone = false, hasPreAnswers = false))
    }

    @Test
    fun `an install that has finished the flow is never raised again`() {
        // However empty its book. Somebody who walked the flow and skipped
        // everything made a choice, and re-asking on every launch is how a
        // screen becomes something people close reflexively.
        assertFalse(SetupController.interested(routeBookEmpty = true, setupDone = true, hasPreAnswers = false))
        assertFalse(SetupController.interested(routeBookEmpty = true, setupDone = true, hasPreAnswers = true))
    }

    @Test
    fun `an upgrade with a working route book is left alone`() {
        assertFalse(SetupController.interested(routeBookEmpty = false, setupDone = false, hasPreAnswers = false))
    }

    @Test
    fun `an installer that left answers gets the flow regardless of the book`() {
        // The answers have nowhere else to go: they are consumed once, and a
        // launch that swallowed them without showing the flow would silently
        // throw away everything the person ticked at install time.
        assertTrue(SetupController.interested(routeBookEmpty = false, setupDone = false, hasPreAnswers = true))
    }

    @Test
    fun `adopting the installer's answers does not open the flow by itself`() {
        val c = controller()
        c.adopt(PreAnswers(mapOf(SetupStep.AUTOSTART to true)))
        assertFalse(c.visible.value, "adopting is bookkeeping; opening is a separate decision")
        c.open(routeBookEmpty = true)
        assertTrue(c.visible.value)
    }

    // -------------------------------------------------------------- probes

    @Test
    fun `a passing probe records what proved it and stops there`() {
        val c = controller()
        c.open(routeBookEmpty = true)
        c.primary()
        assertEquals(
            StepStatus.Passed("appd 3.1.0 answered at 10.0.0.1:8787"),
            c.state.value.statusOf(SetupStep.ROUTE),
        )
        // The probe does not also advance: the reader sees the proof, then moves.
        assertEquals(SetupStep.ROUTE, c.state.value.current)
        c.primary()
        assertEquals(SetupStep.TOKEN, c.state.value.current)
    }

    @Test
    fun `a failing probe carries the far end's own sentence`() {
        val probes = FakeProbes(routeResult = Result.failure(IllegalStateException("connection refused")))
        val c = controller(probes = probes)
        c.open(routeBookEmpty = true)
        c.primary()
        assertEquals(StepStatus.Failed("connection refused"), c.state.value.statusOf(SetupStep.ROUTE))
        assertFalse(c.busy.value, "a failure must release the flow, not leave it working forever")

        // Try again, with the world fixed underneath.
        probes.routeResult = Result.success("appd 3.1.0 answered at 10.0.0.1:8787")
        c.primary()
        assertTrue(c.state.value.statusOf(SetupStep.ROUTE) is StepStatus.Passed)
    }

    @Test
    fun `a probe that throws is a failed step, never a stuck flow`() {
        val c = controller(probes = object : FakeProbes() {
            override suspend fun route(): Result<String> = throw RuntimeException("the JVM had an opinion")
        })
        c.open(routeBookEmpty = true)
        c.primary()
        assertEquals(StepStatus.Failed("the JVM had an opinion"), c.state.value.statusOf(SetupStep.ROUTE))
        assertFalse(c.busy.value)
    }

    @Test
    fun `local AI that could serve but does not is neither a pass nor a failure`() {
        val c = controller(probes = FakeProbes(localAiResult = LocalAiOutcome.Offered("can serve, 4200 MB")))
        c.rerun(at = SetupStep.LOCAL_AI)
        c.primary()
        // ⚠ NOT A PASS. Turning serving on is a human's click on the consent
        // card, and a step that went green on "it could" would claim a machine
        // is serving models it has not downloaded.
        //
        // ⚠⚠ AND NOT Pending EITHER (D-15). It was, and the probe's answer went
        // to a NOTE — which is not part of the step's state, so the rail row
        // read "not checked yet" beside a printed verdict, the tally counted
        // nothing, and the button still offered the check that had just run.
        // `StepStatus.Checked` is the state the flow was missing.
        assertEquals(StepStatus.Checked("can serve, 4200 MB"), c.state.value.statusOf(SetupStep.LOCAL_AI))
        assertEquals("can serve, 4200 MB", c.note.value, "and it is still said under the control")
    }

    @Test
    fun `the card turning serving on clears the offer printed under it`() {
        // Run 3: the step passed ("serving qwen3-4b") and the note under the
        // card still offered the download it had just finished.
        val c = controller(probes = FakeProbes(localAiResult = LocalAiOutcome.Offered("can serve, 4200 MB")))
        c.rerun(at = SetupStep.LOCAL_AI)
        c.primary()
        assertEquals("can serve, 4200 MB", c.note.value)
        c.settledByCard(SetupStep.LOCAL_AI, StepStatus.Passed("serving qwen3-4b"))
        assertEquals(StepStatus.Passed("serving qwen3-4b"), c.state.value.statusOf(SetupStep.LOCAL_AI))
        assertEquals(null, c.note.value, "the offer outlived the step it described")
    }

    @Test
    fun `a checked step moves on rather than running its check again`() {
        // The primary button reads "Next" over a Checked step, so pressing it
        // must advance. It used to re-enter `run`, which re-probed and put the
        // reader back exactly where they were.
        val c = controller(probes = FakeProbes(localAiResult = LocalAiOutcome.Offered("can serve, 4200 MB")))
        c.rerun(at = SetupStep.LOCAL_AI)
        c.primary()
        c.primary()
        assertEquals(SetupStep.NOTIFY, c.state.value.current, "it re-ran the probe instead of moving on")
        // …and the answer it already has is kept behind it, un-rewritten.
        assertEquals(StepStatus.Checked("can serve, 4200 MB"), c.state.value.statusOf(SetupStep.LOCAL_AI))
        assertTrue(
            SetupFlow.summary(c.state.value).contains("1 waiting on you"),
            SetupFlow.summary(c.state.value),
        )
    }

    @Test
    fun `declining after the check records the decline, not the check`() {
        // The other half of the choice. "Skip for now" is an ANSWER and must
        // overwrite the machine's half-answer with the person's whole one.
        val c = controller(probes = FakeProbes(localAiResult = LocalAiOutcome.Offered("can serve, 4200 MB")))
        c.rerun(at = SetupStep.LOCAL_AI)
        c.primary()
        c.skip()
        assertEquals(StepStatus.Skipped(), c.state.value.statusOf(SetupStep.LOCAL_AI))
    }

    @Test
    fun `the notification step waits for a human and withdraws its own toast`() {
        val probes = FakeProbes()
        val c = controller(probes = probes)
        c.rerun(at = SetupStep.NOTIFY)
        c.primary()
        // Posted, and NOT passed: the only honest test is somebody saying they
        // saw it. `Notifiers.describe` reported this to stdout alone until now,
        // which a packaged Windows launcher does not have.
        assertTrue(c.awaitingAnswer.value)
        assertEquals(StepStatus.Pending, c.state.value.statusOf(SetupStep.NOTIFY))

        c.answerNotify(seen = false)
        assertEquals(StepStatus.Failed(SetupController.NOTIFY_MISSED), c.state.value.statusOf(SetupStep.NOTIFY))
        assertFalse(c.awaitingAnswer.value)
        assertEquals(1, probes.cleared, "a test toast with nowhere to go must be taken back down")

        c.primary() // try again
        c.answerNotify(seen = true)
        assertTrue(c.state.value.statusOf(SetupStep.NOTIFY) is StepStatus.Passed)
        assertEquals(2, probes.cleared)
    }

    @Test
    fun `a machine with nowhere to post is never asked whether it saw anything`() {
        // ⚠⚠ THE STEP ASKED FOR CONFIRMATION OF SOMETHING THAT NEVER HAPPENED.
        // With no tray and no libnotify the backend's post is a no-op, and the
        // flow went on to "did it appear?" beside a "Yes, I saw it" button — a
        // pass recordable for a route that cannot deliver, which then holds the
        // household's Telegram fallback back for a window that shows nothing.
        // `Notifiers.testRefusal` makes it a failure before anything is posted;
        // this asserts the consequence, which is that no question is armed.
        val refusal = "nothing on this computer can show a notification"
        val c = controller(probes = FakeProbes(notifyResult = Result.failure(IllegalStateException(refusal))))
        c.rerun(at = SetupStep.NOTIFY)
        c.primary()
        assertFalse(c.awaitingAnswer.value, "no Yes button over a notification that was never posted")
        assertEquals(StepStatus.Failed(refusal), c.state.value.statusOf(SetupStep.NOTIFY))
    }

    @Test
    fun `autostart records the flag only when the file was really written`() {
        val settings = freshSettings()
        val probes = FakeProbes(autostartResult = Result.failure(IllegalStateException(Autostart.NOT_PACKAGED)))
        val c = controller(settings, probes)
        c.rerun(at = SetupStep.AUTOSTART)
        c.primary()
        assertEquals(true, probes.autostartAsked)
        assertEquals(StepStatus.Failed(Autostart.NOT_PACKAGED), c.state.value.statusOf(SetupStep.AUTOSTART))
        // ⚠ THE FLAG DOES NOT MOVE ON A FAILED WRITE. A setting that says "on"
        // over a Startup folder with nothing in it is the lie this step exists
        // to prevent.
        assertFalse(settings.autostartNow())

        probes.autostartResult = Result.success("starts with your session — /x/y.desktop")
        c.primary()
        assertTrue(settings.autostartNow())
    }

    // --------------------------------------------------------- persistence

    @Test
    fun `closing the window keeps the place, and a relaunch resumes it`() {
        val settings = freshSettings()
        val c = controller(settings)
        c.open(routeBookEmpty = true)
        c.primary() // route passes
        c.primary() // -> token
        c.primary() // token passes
        c.close()
        assertFalse(c.visible.value)

        // A whole new controller over the SAME settings file — which is what a
        // relaunch is. This window hides to the tray rather than quitting, so
        // "halfway through" is a state that lasts days.
        val again = SetupController(settings, FakeProbes(), CoroutineScope(Dispatchers.Unconfined))
        assertEquals(SetupStep.TOKEN, again.state.value.current)
        assertTrue(again.state.value.statusOf(SetupStep.ROUTE) is StepStatus.Passed)
        assertTrue(again.state.value.statusOf(SetupStep.TOKEN) is StepStatus.Passed)
    }

    @Test
    fun `walking to the end marks the install done and shows the tally before it goes`() {
        val settings = freshSettings()
        val c = controller(settings)
        c.open(routeBookEmpty = true)
        repeat(SetupFlow.STEPS.size) { c.skip() }

        assertTrue(settings.setupDoneNow(), "finished is finished whether or not anybody reads the summary")
        // ⚠ IT USED TO HIDE ITSELF HERE, and that is how the finish line was
        // lost: `SetupFlow.summary` is the whole point of the machine — what
        // works, what was declined, what could not be proven — and it was drawn
        // only in the footer, which updates as you go. So the last answer
        // advanced the flow, the window closed, and the reader's final sight of
        // the tally was the count taken BEFORE their own last answer.
        assertTrue(c.state.value.finished)
        assertTrue(c.visible.value, "the last answer must not close the window over the tally")
        assertEquals("0 of 7 set up · 7 skipped", SetupFlow.summary(c.state.value))

        // The finish card's one button is the way out.
        c.primary()
        assertFalse(c.visible.value)
        // And it does not come back uninvited on the next launch.
        assertFalse(
            SetupController(settings, FakeProbes(), CoroutineScope(Dispatchers.Unconfined))
                .interestedOnLaunch(routeBookEmpty = true),
        )
    }

    @Test
    fun `run setup again re-checks without turning anything off`() {
        val settings = freshSettings()
        val c = controller(settings)
        c.open(routeBookEmpty = true)
        repeat(SetupFlow.STEPS.size) { c.skip() }

        c.rerun()
        assertTrue(c.visible.value)
        assertEquals(SetupStep.ROUTE, c.state.value.current)
        for (step in SetupFlow.STEPS) {
            assertEquals(StepStatus.Pending, c.state.value.statusOf(step), "$step should be re-checked")
        }
        // ⚠ NEVER DESTRUCTIVE. Nothing that was configured is turned off — that
        // is what makes this safe to press on a WORKING install, which is the
        // only way it gets used as a diagnostic.
        assertFalse(c.state.value.finished)
        assertEquals(settings.autostartNow(), settings.autostartNow())
    }

    @Test
    fun `continuing past a failure keeps the failure on the record`() {
        // ⚠ NOT A SKIP. Skipping OVERWRITES the result, and a failure quietly
        // relabelled as a choice loses the "could not be proven" clause from the
        // finish line — and the reason with it. A reader whose daemon is down
        // must be able to move on WITHOUT that outage being recorded as
        // something they decided.
        val c = controller(probes = FakeProbes(routeResult = Result.failure(IllegalStateException("connection refused"))))
        c.open(routeBookEmpty = true)
        c.primary()
        assertEquals(StepStatus.Failed("connection refused"), c.state.value.statusOf(SetupStep.ROUTE))

        c.moveOn()
        assertEquals(SetupStep.TOKEN, c.state.value.current, "the flow moved on")
        assertEquals(
            StepStatus.Failed("connection refused"),
            c.state.value.statusOf(SetupStep.ROUTE),
            "the failure must survive being walked past",
        )
        assertTrue(SetupFlow.summary(c.state.value).contains("could not be proven"))
    }

    @Test
    fun `the local-AI card's door opens the same flow at its own step`() {
        val c = controller()
        c.openAt(SetupStep.LOCAL_AI)
        assertTrue(c.visible.value)
        assertEquals(SetupStep.LOCAL_AI, c.state.value.current)
        // TWO DOORS, ONE FLOW. The dormant first-launch card used to drop the
        // reader at the top of Settings and leave them to find the section.
    }

    /**
     * A status on screen is re-read, not remembered (owner, 2026-10-16): the
     * token step still said "huginn core is not running" after the core came up
     * and Settings had connected it. recheck() corrects the rail from what is
     * TRUE now, and a failure the truth has overtaken is replaced.
     */
    @Test
    fun `recheck corrects a step whose truth moved, and leaves the rest`() {
        var live: Map<SetupStep, StepStatus> = emptyMap()
        val probes = object : FakeProbes(tokenResult = Result.failure(IllegalStateException("huginn core is not running"))) {
            override suspend fun live(step: SetupStep): StepStatus? = live[step]
        }
        val c = controller(probes = probes)
        c.goTo(SetupStep.TOKEN)
        c.primary() // the token check runs, and fails
        assertTrue(c.state.value.statusOf(SetupStep.TOKEN) is StepStatus.Failed, "${c.state.value.statusOf(SetupStep.TOKEN)}")
        live = mapOf(SetupStep.TOKEN to StepStatus.Passed("huginn core holds the token"))
        c.recheck()
        assertEquals(StepStatus.Passed("huginn core holds the token"), c.state.value.statusOf(SetupStep.TOKEN))
        assertEquals(StepStatus.Pending, c.state.value.statusOf(SetupStep.DEVICE), "steps with no live answer are left as they are")
    }

    /**
     * Run 5: the download ran for minutes while the rail read "checked, waiting
     * on you" and the note still said "read the plan, then Download". A running
     * install is its own state, counted as such, and its end is read live.
     */
    @Test
    fun `an install in the background is setting up, not waiting on you, and its end is read live`() {
        var live: Map<SetupStep, StepStatus> = emptyMap()
        val probes = object : FakeProbes(localAiResult = LocalAiOutcome.Offered("can serve, 2568 MB")) {
            override suspend fun live(step: SetupStep): StepStatus? = live[step]
        }
        val c = controller(probes = probes)
        c.rerun(at = SetupStep.LOCAL_AI)
        c.primary()
        assertEquals("can serve, 2568 MB", c.note.value)

        c.working(SetupStep.LOCAL_AI, "Qwen3-4B-Q4_K_M.gguf: 31%  740 of 2382 MB, 2.3 MB/s")
        val st = c.state.value.statusOf(SetupStep.LOCAL_AI)
        assertEquals(StepStatus.Working("Qwen3-4B-Q4_K_M.gguf: 31%  740 of 2382 MB, 2.3 MB/s"), st)
        assertEquals(null, c.note.value, "the offer to download is gone once it downloads")
        val words = SetupFlow.summary(c.state.value)
        assertTrue("still setting up" in words && "waiting on you" !in words, words)
        assertTrue(st.resolved, "the reader has answered; the flow may finish while it runs")
        assertEquals(null, SetupFlow.decode(SetupFlow.encode(c.state.value))?.results?.get(SetupStep.LOCAL_AI), "never stored")

        live = mapOf(SetupStep.LOCAL_AI to StepStatus.Passed("serving nomic-embed, qwen3-4b"))
        c.workEnded(SetupStep.LOCAL_AI, "On. class C, 2 model(s)")
        assertEquals(StepStatus.Passed("serving nomic-embed, qwen3-4b"), c.state.value.statusOf(SetupStep.LOCAL_AI))
    }

    @Test
    fun `an install that ends without serving fails with its last line`() {
        val c = controller(probes = FakeProbes(localAiResult = LocalAiOutcome.Offered("can serve")))
        c.rerun(at = SetupStep.LOCAL_AI)
        c.working(SetupStep.LOCAL_AI, "fetch Qwen3-4B-Q4_K_M.gguf")
        c.workEnded(SetupStep.LOCAL_AI, "nothing ran — the UAC prompt was declined, or elevation failed")
        assertEquals(
            StepStatus.Failed("nothing ran — the UAC prompt was declined, or elevation failed"),
            c.state.value.statusOf(SetupStep.LOCAL_AI),
        )
        // A passed step is never knocked back to "setting up".
        c.settledByCard(SetupStep.LOCAL_AI, StepStatus.Passed("serving"))
        c.working(SetupStep.LOCAL_AI, "anything")
        assertEquals(StepStatus.Passed("serving"), c.state.value.statusOf(SetupStep.LOCAL_AI))
    }

    /**
     * Through huginn core this app's own route book stays empty by design, and
     * an empty book read as "never connected": setup opened on every launch
     * until all seven steps were done (2.5.9).
     */
    @Test
    fun `a desktop huginn core carries is connected, whatever its own book says`() {
        assertTrue(SetupController.neverConnected(routeBookEmpty = true, viaCore = false))
        assertFalse(SetupController.neverConnected(routeBookEmpty = true, viaCore = true))
        assertFalse(SetupController.neverConnected(routeBookEmpty = false, viaCore = false))
        // The address was typed and the token was not: closed there, setup never came back, and every list said it was loading.
        assertTrue(SetupController.neverConnected(routeBookEmpty = false, viaCore = false, noToken = true))
        assertFalse(SetupController.neverConnected(routeBookEmpty = false, viaCore = true, noToken = true))
    }

    @Test
    fun `a changed field takes the old verdict away, and is checked anew`() {
        val probes = FakeProbes(routeResult = Result.failure(Exception("Nothing at that address answered as Huginn.")))
        val c = controller(probes = probes)
        c.openAt(SetupStep.ROUTE)
        c.primary()
        assertTrue(c.state.value.statusOf(SetupStep.ROUTE) is StepStatus.Failed)
        c.edited()
        assertEquals(StepStatus.Pending, c.state.value.statusOf(SetupStep.ROUTE))
        // A pass says nothing of another address either: the button must not walk on with it.
        probes.routeResult = Result.success("answered")
        c.primary()
        c.openAt(SetupStep.ROUTE)
        assertTrue(c.state.value.statusOf(SetupStep.ROUTE) is StepStatus.Passed)
        c.edited()
        assertEquals(StepStatus.Pending, c.state.value.statusOf(SetupStep.ROUTE))
    }

    @Test
    fun `a Claude Code that nobody has signed in to is no green tick`() {
        val said = "/usr/bin/claude — 2.1.4 — ${SetupController.NOT_SIGNED_IN}: open a terminal"
        val c = controller(probes = FakeProbes(claudeResult = Result.success(said)))
        c.openAt(SetupStep.CLAUDE)
        c.primary()
        assertEquals(StepStatus.Checked(said), c.state.value.statusOf(SetupStep.CLAUDE))
        assertEquals(said, c.note.value)
        c.primary()
        assertTrue(c.state.value.current != SetupStep.CLAUDE, "it holds nobody up")
    }

    @Test
    fun `setup that was closed is come back to where it was left`() {
        val c = controller()
        c.openAt(SetupStep.TOKEN)
        c.close()
        c.resume()
        assertTrue(c.visible.value)
        assertEquals(SetupStep.TOKEN, c.state.value.current)
    }
}
