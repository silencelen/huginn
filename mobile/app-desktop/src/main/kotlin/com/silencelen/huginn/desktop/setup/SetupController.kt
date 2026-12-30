package com.silencelen.huginn.desktop.setup

import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.settings.PreAnswers
import com.silencelen.huginn.settings.SetupFlow
import com.silencelen.huginn.settings.SetupState
import com.silencelen.huginn.settings.SetupStep
import com.silencelen.huginn.settings.StepStatus
import com.silencelen.huginn.ui.LinkWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What each step PROVES, as calls this shell can actually make.
 *
 * An interface because the probes reach three different places — the daemon
 * client, the device runner, the notifier — none of which the controller should
 * hold, and because the controller's own decisions are then testable without a
 * daemon, a `claude` or a screen.
 *
 * Every one returns the PROOF on success and the world's own words on failure.
 * Nothing here invents a sentence: the value of this flow over the four fields
 * it replaces is that it repeats what the far end said.
 */
interface SetupProbes {

    /**
     * What is TRUE for [step] right now, read without asking anyone - or null
     * where only the step's own check (or a person) can say. Re-read each time
     * the flow opens or moves (owner, 2026-10-16: a status on screen is
     * re-checked, not remembered - the rail still said "huginn core is not
     * running" after the core came up and Settings had connected).
     */
    suspend fun live(step: SetupStep): StepStatus? = null

    /** `/v1/ping` on the active route. No token — this proves a daemon, not a bearer. */
    suspend fun route(): Result<String>

    /** An AUTHENTICATED call. The check nothing in this product did before. */
    suspend fun token(): Result<String>

    /** `claude --version`, over a candidate list. See [ClaudePath]. */
    suspend fun claude(): Result<String>

    /** Enrol this machine and wait for the daemon to say it is enrolled. */
    suspend fun device(): Result<String>

    /**
     * What this machine can serve.
     *
     * Three outcomes rather than two, which is why it is not a plain [Result]:
     * already serving is a pass, a refusal is a failure, and a machine that
     * COULD serve but has not been told to is neither — the consent card is
     * right there on the same screen and pressing it is a human's job.
     */
    suspend fun localAi(): LocalAiOutcome

    /** Posts a real notification. Whether it ARRIVED is the reader's to say. */
    suspend fun postTestNotification(): Result<String>

    /**
     * Takes the test notification back down once it has been answered.
     *
     * A test toast has nowhere honest to navigate, so leaving it on screen
     * leaves a button whose only destination is a chat that does not exist. A
     * no-op on a backend that cannot withdraw, where it expires on its own.
     */
    suspend fun clearTestNotification()

    /** Writes or removes the startup entry, and proves the file. */
    suspend fun autostart(on: Boolean): Result<String>
}

sealed interface LocalAiOutcome {
    data class Serving(val detail: String) : LocalAiOutcome
    data class Refused(val reason: String) : LocalAiOutcome

    /** It can, and nobody has said yes yet. [plan] is shown; the step stays open. */
    data class Offered(val plan: String) : LocalAiOutcome
}

/**
 * THE FLOW, HELD OUTSIDE THE COMPOSITION.
 *
 * ⚠ THAT IS THE LOAD-BEARING PROPERTY, and it is inherited rather than invented:
 * `LocalServeSection` learned it the hard way, when state in `remember {}` plus
 * work in the section's own scope meant that clicking away from Settings
 * mid-download abandoned the log and CANCELLED the reader while the elevated
 * child kept running unwatched. A setup flow has the same shape and worse
 * stakes — an enrolment, a service install and a shortcut write all happen
 * inside it — so it lives here, beside the window rather than inside it.
 *
 * Every transition is [SetupFlow]'s; this file only decides WHEN to run a probe
 * and what to do with its answer. The progress is written through to the
 * settings file on every change, because this window hides to the tray rather
 * than quitting and "halfway through" is a state that lasts days.
 */
class SetupController(
    private val settings: DesktopSettings,
    private val probes: SetupProbes,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val _state = MutableStateFlow(restore())
    val state: StateFlow<SetupState> = _state.asStateFlow()

    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /**
     * A line that is not a step RESULT — the local-AI plan, or the question the
     * notification step has to ask. Cleared on every move, because a note left
     * over from the last step reads as a statement about this one.
     */
    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note.asStateFlow()

    /** The notification was posted and only a human can say whether it landed. */
    private val _awaitingAnswer = MutableStateFlow(false)
    val awaitingAnswer: StateFlow<Boolean> = _awaitingAnswer.asStateFlow()

    // ------------------------------------------------------------- opening

    /**
     * Should the window open straight into setup?
     *
     * Pure and static so it can be asserted: the failure it prevents is a flow
     * that either never shows (and the feature does not exist) or shows every
     * launch (and people learn to close it without reading). The route book
     * being EMPTY is the honest signal for "this install has never been
     * connected" — desktop 1.2.0 made a fresh install an empty book plus
     * `NO_ROUTE`, precisely so a first run is distinguishable from an upgrade.
     */
    fun interestedOnLaunch(routeBookEmpty: Boolean): Boolean =
        interested(routeBookEmpty, settings.setupDoneNow(), !_state.value.pre.isEmpty)

    /** First run, or an installer that left answers to replay. Never after a finish. */
    fun open(routeBookEmpty: Boolean) {
        if (interestedOnLaunch(routeBookEmpty)) { _visible.value = true; recheck() }
    }

    /**
     * "Run setup again", from Settings.
     *
     * IDEMPOTENT AND NEVER DESTRUCTIVE, which is the owner's requirement and the
     * only thing that makes it safe to press on a working install: the results
     * are cleared so every step is checked afresh, and nothing that has been
     * configured is turned off. A re-run of a healthy machine passes seven steps
     * and changes nothing.
     */
    fun rerun(at: SetupStep = SetupFlow.STEPS.first()) {
        put(SetupState(current = at, pre = _state.value.pre))
        _note.value = null
        _awaitingAnswer.value = false
        _visible.value = true
    }

    /** Back into the flow where it was left; from its beginning where it had been finished. */
    fun resume() {
        if (_state.value.finished) { rerun(); return }
        _visible.value = true
        recheck()
    }

    /** The dormant local-AI card's door: the same flow, opened at its step. */
    fun openAt(step: SetupStep) {
        put(_state.value.copy(current = step, finished = false))
        _note.value = null
        _awaitingAnswer.value = false
        _visible.value = true
    }

    /** Runs the current step's check now (the address field's own button). */
    fun runCurrent() {
        if (_busy.value) return
        run(_state.value.current)
    }

    /**
     * What a step's own card did (the autostart switch, the local-AI card),
     * recorded on that step - so the rail says what the card says.
     */
    fun settledByCard(step: SetupStep, status: StepStatus) {
        if (_state.value.statusOf(step) == status) return
        dropNoteOf(step)
        put(SetupFlow.settledByCard(_state.value, step, status))
    }

    /**
     * A card's work is running in the background (local AI downloading): the
     * step says so, with the latest progress line, and is not counted as waiting
     * on the reader. Not stored - see [StepStatus.Working]. A step already
     * passed stays passed.
     */
    fun working(step: SetupStep, detail: String) {
        val cur = _state.value.statusOf(step)
        if (cur is StepStatus.Passed) return
        val next = StepStatus.Working(detail)
        if (cur == next) return
        dropNoteOf(step)
        _state.value = SetupFlow.settledByCard(_state.value, step, next)
    }

    /**
     * That work ended: what the machine says now, read live, or why it did not
     * finish - the card's last line. Only a step still marked working is
     * touched; anything the reader did meanwhile stands.
     */
    fun workEnded(step: SetupStep, lastLine: String?) {
        if (_state.value.statusOf(step) !is StepStatus.Working) return
        scope.launch {
            val live = runCatching { probes.live(step) }.getOrNull()
            if (_state.value.statusOf(step) !is StepStatus.Working) return@launch
            put(
                SetupFlow.settledByCard(
                    _state.value, step,
                    live ?: StepStatus.Failed(lastLine?.trim()?.takeIf { it.isNotEmpty() } ?: "it did not finish"),
                ),
            )
        }
    }

    /**
     * The note under a step's control was that step's last answer. Once the
     * card or a recheck settles it, the note is stale: run 3 showed "can serve,
     * 2568 MB to download" under a card already serving. A question still
     * waiting on the reader stays.
     */
    private fun dropNoteOf(step: SetupStep) {
        if (step == _state.value.current && !_awaitingAnswer.value) _note.value = null
    }

    /** Leaves the flow exactly where it is, so coming back resumes rather than restarts. */
    fun close() {
        _visible.value = false
        _awaitingAnswer.value = false
        // A half-typed bearer is not something to keep in memory once the screen
        // holding it is gone. See [SetupDrafts].
        SetupDrafts.clear()
    }

    /** Pre-answers arriving from the installer, once, at startup. */
    fun adopt(pre: PreAnswers) {
        if (pre.isEmpty) return
        put(SetupFlow.applyPreAnswers(_state.value.copy(pre = pre)))
    }

    // ----------------------------------------------------------- navigation

    fun goTo(step: SetupStep) {
        // Not while a probe runs, like every other way off a step: the rail was
        // the one control left live, and the probe's answer then landed on
        // whichever step it had moved to (see [settle]).
        if (_busy.value) return
        _note.value = null
        _awaitingAnswer.value = false
        put(_state.value.copy(current = step, finished = false))
    }

    fun back() {
        _note.value = null
        _awaitingAnswer.value = false
        put(SetupFlow.back(_state.value))
    }

    fun skip() {
        if (_busy.value) return
        _note.value = null
        _awaitingAnswer.value = false
        put(SetupFlow.skip(_state.value))
        finishIfDone()
    }

    /**
     * Past a step that would not prove itself, WITHOUT rewriting its result.
     *
     * The failure stays on the record, so the finish line still says "1 could
     * not be proven" and the rail still carries the reason. A reader whose
     * daemon is down must not be held on step one of seven, and must not have
     * that outage quietly relabelled as a choice they made.
     */
    fun moveOn() {
        if (_busy.value) return
        advance()
    }

    /**
     * The one button. What it does depends on where the step stands, which is
     * [com.silencelen.huginn.ui.settings.SetupScaffoldRules.primaryLabel]'s
     * question too — the label and the action read the same state, so they
     * cannot disagree about whether this is a check or a step forward.
     */
    fun primary() {
        if (_busy.value) return
        val s = _state.value
        // The finish card's button is the way out, not a way on.
        if (s.finished) { close(); return }
        when (s.statusOf(s.current)) {
            // ⚠ Checked BELONGS HERE (D-15). Its probe has already run and its
            // answer is on screen; re-entering `run` re-probed and put the
            // reader back exactly where they were, which is what made the step
            // look inert. The choice itself is the consent card in the step
            // body, or "Skip for now" beside this button.
            is StepStatus.Passed, is StepStatus.Skipped, is StepStatus.Checked, is StepStatus.Working -> advance()
            else -> run(s.current)
        }
    }

    /**
     * The current step's field was changed: what was found out about the old text says nothing of the new one. Its answer is taken
     * away, a refusal and a pass alike, so that the step's button checks what stands there now.
     */
    fun edited() {
        if (_busy.value) return
        val s = _state.value
        if (s.finished || s.statusOf(s.current) == StepStatus.Pending) return
        _note.value = null
        put(SetupFlow.retry(s))
    }

    /** The notification step's honest answer, from the only witness there is. */
    fun answerNotify(seen: Boolean) {
        _awaitingAnswer.value = false
        _note.value = null
        scope.launch { runCatching { probes.clearTestNotification() } }
        put(
            if (seen) SetupFlow.pass(_state.value, "a test notification reached this screen")
            else SetupFlow.fail(_state.value, NOTIFY_MISSED),
        )
    }

    private fun advance() {
        _note.value = null
        _awaitingAnswer.value = false
        val next = SetupFlow.next(_state.value)
        put(next)
        finishIfDone()
    }

    /**
     * The flow is over — RECORDED, AND STILL ON SCREEN.
     *
     * ⚠ IT USED TO HIDE THE WINDOW HERE, and that is how the finish line got
     * lost. [SetupFlow.summary] is the whole point of the machine — what works,
     * what was declined, what could not be proven — and answering the last step
     * advanced the flow straight into this, so the reader's final sight of the
     * tally was the count taken BEFORE their own last answer. "Not now" on step
     * seven dropped them into the app having never read it.
     *
     * `setupDone` is written immediately regardless: the flow is finished whether
     * or not anybody reads the summary, and a crash between here and the Close
     * button must not raise the whole wizard again on the next launch.
     */
    private fun finishIfDone() {
        if (!_state.value.finished) return
        settings.setSetupDone(true)
        _note.value = null
        _awaitingAnswer.value = false
    }

    // --------------------------------------------------------------- probes

    private fun run(step: SetupStep) {
        // A retry starts from Pending, so a stale failure is never on screen
        // beside a probe that is running.
        put(SetupFlow.retry(_state.value))
        _note.value = null
        _busy.value = true
        scope.launch {
            try {
                when (step) {
                    SetupStep.ROUTE -> record(step, probes.route())
                    SetupStep.TOKEN -> record(step, probes.token())
                    // Found and not signed in is not "ready": it is the reader's move, and no green tick stands beside that.
                    SetupStep.CLAUDE -> probes.claude().let { r ->
                        val said = r.getOrNull()
                        if (said != null && NOT_SIGNED_IN in said) {
                            if (_state.value.current == step) _note.value = said
                            settle(step, StepStatus.Checked(said))
                        } else record(step, r)
                    }
                    SetupStep.DEVICE -> record(step, probes.device())
                    SetupStep.LOCAL_AI -> when (val o = probes.localAi()) {
                        is LocalAiOutcome.Serving -> settle(step, StepStatus.Passed(o.detail))
                        is LocalAiOutcome.Refused -> settle(step, StepStatus.Failed(o.reason))
                        // Neither. The consent card is on this very screen and
                        // pressing it is a human's job — the step stays open
                        // rather than claiming a machine serves when it does not.
                        //
                        // ⚠ AND IT IS RECORDED (D-15). The note alone is not
                        // part of the step's state, so the rail read "not
                        // checked yet" and the tally counted nothing beside a
                        // printed verdict. `StepStatus.Checked` says both halves
                        // truthfully: the machine answered, you have not.
                        is LocalAiOutcome.Offered -> {
                            if (_state.value.current == step) _note.value = o.plan
                            settle(step, StepStatus.Checked(o.plan))
                        }
                    }
                    SetupStep.NOTIFY -> probes.postTestNotification().fold(
                        onSuccess = {
                            // Asked only on the step it belongs to: the yes/no
                            // answer is recorded on the step the reader is on.
                            if (_state.value.current == step) {
                                _note.value = NOTIFY_ASK
                                _awaitingAnswer.value = true
                            }
                        },
                        onFailure = { settle(step, StepStatus.Failed(reason(it))) },
                    )
                    SetupStep.AUTOSTART -> probes.autostart(true).fold(
                        onSuccess = {
                            settings.setAutostart(true)
                            settle(step, StepStatus.Passed(it))
                        },
                        onFailure = { settle(step, StepStatus.Failed(reason(it))) },
                    )
                }
            } catch (t: Throwable) {
                // A probe that throws is a step that failed, never a window that
                // dies: this runs on a supervisor scope beside the UI, and an
                // unhandled failure here would leave the flow busy forever.
                settle(step, StepStatus.Failed(reason(t)))
            } finally {
                _busy.value = false
            }
        }
    }

    private fun record(step: SetupStep, result: Result<String>) = settle(
        step,
        result.fold(
            onSuccess = { StepStatus.Passed(it) },
            onFailure = { StepStatus.Failed(reason(it)) },
        ),
    )

    /**
     * A probe's answer, on the step that was PROBED.
     *
     * ⚠ NOT ON `current`, which is where `SetupFlow.pass`/`fail` write. A probe
     * can take half a minute (the enrol wait, a core that is still starting), and
     * when the reader had moved meanwhile, the answer landed on that other step:
     * "Waiting for work" passed Notifications without a test notification ever
     * being posted, and the token step's pairing passed Autostart with no startup
     * entry written. `settledByCard` is the writer that names its step.
     */
    private fun settle(step: SetupStep, status: StepStatus) =
        put(SetupFlow.settledByCard(_state.value, step, status))

    // ------------------------------------------------------------- plumbing

    private fun put(next: SetupState) {
        val moved = next.current != _state.value.current
        _state.value = next
        settings.setSetupProgress(SetupFlow.encode(next))
        if (moved) recheck()
    }

    /**
     * Re-reads every step that can be read without a question ([SetupProbes.live])
     * and corrects the rail where the truth moved: a token the core now holds, a
     * device that enrolled, a switch turned on elsewhere. Called when the flow
     * opens, when it moves to another step, and when the app's link changes.
     * Two passes with different words are the same pass; nothing churns.
     */
    fun recheck() {
        scope.launch {
            for (step in SetupFlow.STEPS) {
                val live = runCatching { probes.live(step) }.getOrNull() ?: continue
                val cur = _state.value.statusOf(step)
                if (cur == live || (cur is StepStatus.Passed && live is StepStatus.Passed)) continue
                dropNoteOf(step)
                _state.value = SetupFlow.settledByCard(_state.value, step, live)
                settings.setSetupProgress(SetupFlow.encode(_state.value))
            }
        }
    }

    private fun restore(): SetupState =
        SetupFlow.decode(settings.setupProgressNow()) ?: SetupState()

    companion object {

        /**
         * Whether an unattended launch should raise the flow.
         *
         * Static and pure so the rule can be asserted in isolation. The
         * pre-answer clause is what makes a Windows install that ticked three
         * components land on the flow even if the route book somehow is not
         * empty — the answers have nowhere else to go.
         */
        fun interested(routeBookEmpty: Boolean, setupDone: Boolean, hasPreAnswers: Boolean): Boolean =
            !setupDone && (routeBookEmpty || hasPreAnswers)

        /**
         * Whether this install has never been connected: an empty route book of
         * its own AND no huginn core carrying it. Through the core the book stays
         * empty by design (the core holds the addresses), so emptiness alone
         * raised setup on every launch. An address with no token is no
         * connection either: setup's first step was done, and its second was not.
         */
        fun neverConnected(routeBookEmpty: Boolean, viaCore: Boolean, noToken: Boolean = false): Boolean =
            (routeBookEmpty || noToken) && !viaCore

        /** What [SetupProbes.claude] says of a Claude Code that this account has never run. */
        const val NOT_SIGNED_IN: String = "never run as this account"

        const val NOTIFY_ASK: String =
            "A test notification has just been posted. Did it appear on this screen?"

        /**
         * ⚠ NOT "notifications are broken". A notification can be missed for
         * reasons that are nobody's fault — a full screen, a focus assist rule,
         * a compositor that eats them — and the honest report is what was tried,
         * not a verdict on the machine.
         */
        const val NOTIFY_MISSED: String =
            "Nothing appeared. Your other devices are still told when something needs you. Notifications in Settings says how this computer is told."

        /** A throwable's own sentence, never its class name if it has one. A step's own is said as it stands; what a network says is put into words. */
        fun reason(t: Throwable): String = t.message?.takeIf { t is IllegalStateException && it.isNotBlank() }
            ?: LinkWords.of(t, t::class.simpleName ?: "did not answer", asked = false)
    }
}

/**
 * The one instance, reachable from the composition.
 *
 * ⚠ A HOLDER RATHER THAN A CONSTRUCTOR ARGUMENT, and for the same reason the
 * notifier and the single-instance guard are built in `main()`: this object
 * outlives the window. A probe in flight must survive the window being hidden to
 * the tray, and the two doors into the flow — the first-run entry in the shell
 * and "Run setup again" in Settings — are two different compositions that must
 * reach the SAME flow, or a re-run would start a second one beside the first.
 *
 * Set once, by `main()`, before `application {}`. Null in a unit test and in any
 * build that never opened a window, which is why every reader goes through
 * [ifReady] rather than through `!!`.
 */
object SetupHost {

    @Volatile
    var controller: SetupController? = null
        private set

    fun install(c: SetupController) { controller = c }

    /** Runs [block] only if there is a flow to run it on. Never throws. */
    inline fun ifReady(block: (SetupController) -> Unit) { controller?.let(block) }
}
