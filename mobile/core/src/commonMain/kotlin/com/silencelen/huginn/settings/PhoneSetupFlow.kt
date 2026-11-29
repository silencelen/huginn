package com.silencelen.huginn.settings

import com.silencelen.huginn.data.Account
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * THE PHONE'S FIRST RUN, beside the desktop's ([SetupFlow]) and not folded into it.
 *
 * The two shells agree about the shape — one step at a time, every step proving
 * itself, a decline being an answer — and disagree about the steps. A phone
 * cannot spawn `claude --version` or enrol itself as a device; it has to ask for
 * three runtime permissions the desktop never sees. So the steps are their own
 * enum with their own rules, and [SetupStep] (whose names are a contract with
 * the Windows installer) is not touched.
 *
 * ⚠ PURE, in `:core`, for the reason the desktop flow is: which step comes next,
 * which apply on which Android, which may be skipped and when the flow is over
 * are decisions that fail without throwing. A NOTIFY step asked on Android 12
 * asks for a permission that does not exist there; a denial that re-opens the
 * prompt is a loop the system itself forbids after two answers; a failed token
 * that lets the reader walk on leaves three steps that can prove nothing.
 */
enum class PhoneSetupStep {
    /** The server: an address on the route list and the token. Proven by an AUTHENTICATED call. */
    CONNECT,

    /** Claude Code on the server, as the daemon reports it. Informational — never blocks the phone. */
    CLAUDE,

    /** POST_NOTIFICATIONS. Android 13 and later only; older versions allow it without asking. */
    NOTIFY,

    /** The battery-optimisation exemption, so pushes arrive while the phone sleeps. */
    BATTERY,

    /** RECORD_AUDIO for voice mode. Explicitly skippable. */
    MIC,
}

/**
 * Where one phone step stands.
 *
 * Its own type rather than [StepStatus] because the phone has an answer the
 * desktop does not: [Denied], the reader's "no" to a system prompt, which is
 * neither a failure (nothing is broken) nor a skip (they were asked, and the
 * system remembers). It carries whether the system will ask again, because that
 * decides what the step can offer: a second prompt, or only its settings page.
 */
sealed interface PhoneStepStatus {

    data object Pending : PhoneStepStatus

    /** Proven. [detail] is what proved it. */
    data class Done(val detail: String) : PhoneStepStatus

    /** The server's own words: a refused token, no answer, claude missing or signed out. */
    data class Problem(val reason: String) : PhoneStepStatus

    /** The reader said no to the system's prompt. [forGood]: the system will not show it again. */
    data class Denied(val forGood: Boolean) : PhoneStepStatus

    /** Not now. An answer; Settings can run this again. */
    data object Skipped : PhoneStepStatus
}

/** What a system permission prompt returned, as the shell reads it. */
enum class PermissionAnswer {
    GRANTED,

    /** Denied, and the system would still show its dialog again. */
    DENIED,

    /** Denied, and the system will not show its dialog again ("don't ask again"). */
    DENIED_FOR_GOOD,
}

/**
 * What is TRUE on this phone right now, read by the shell on every open and every resume.
 *
 * A status on screen is re-checked, not remembered (owner, 2026-10-16, for the
 * desktop flow): a permission switched on in system settings while the app was in
 * the background has to read as allowed when the reader comes back.
 */
data class PhoneSetupFacts(
    val sdkInt: Int,
    /** A token is saved and a route is pinned. Not proof that they work. */
    val serverConfigured: Boolean,
    val notifyGranted: Boolean,
    val batteryExempt: Boolean,
    val micGranted: Boolean,
    /** The daemon's latest answer about claude ([PhoneSetupFlow.claudeVerdict]), or null while unknown. */
    val claude: PhoneStepStatus? = null,
)

/** The flow, entire. Immutable — every verb returns a new one. */
data class PhoneSetupState(
    val current: PhoneSetupStep = PhoneSetupStep.CONNECT,
    val results: Map<PhoneSetupStep, PhoneStepStatus> = emptyMap(),
    val finished: Boolean = false,
    /** Left with "Close setup" before the finish line. See [PhoneSetupFlow.shouldShow]. */
    val closed: Boolean = false,
    /** Which Android this is. Not stored: read from the phone each time. */
    val sdkInt: Int = 33,
) {
    fun statusOf(step: PhoneSetupStep): PhoneStepStatus = results[step] ?: PhoneStepStatus.Pending
}

object PhoneSetupFlow {

    val STEPS: List<PhoneSetupStep> = PhoneSetupStep.entries.toList()

    /** The three steps that are a system permission. */
    val PERMISSIONS: Set<PhoneSetupStep> =
        setOf(PhoneSetupStep.NOTIFY, PhoneSetupStep.BATTERY, PhoneSetupStep.MIC)

    /** Android 13, where POST_NOTIFICATIONS became a runtime permission. */
    const val NOTIFY_SDK: Int = 33

    /** Android 6, where Doze and its allowlist arrived. */
    const val BATTERY_SDK: Int = 23

    /** The NOTIFY step's proof on an Android that never asks. */
    const val NOTIFY_NOT_ASKED: String = "this Android allows notifications without asking"

    /** The BATTERY step's proof on an Android with no Doze. */
    const val BATTERY_NOT_ASKED: String = "this Android does not hold apps back in the background"

    const val ALLOWED: String = "allowed"

    // ------------------------------------------------------------- rules

    /** Does [step] exist on this Android at all. A step that does not is settled as done, unasked. */
    fun applies(step: PhoneSetupStep, sdkInt: Int): Boolean = when (step) {
        PhoneSetupStep.NOTIFY -> sdkInt >= NOTIFY_SDK
        PhoneSetupStep.BATTERY -> sdkInt >= BATTERY_SDK
        else -> true
    }

    /**
     * Everything but CONNECT. A phone with no server can do nothing at all, so
     * there is no "not now" for it — only "Close setup", which the next launch
     * answers by offering the flow again ([shouldShow]).
     */
    fun skippable(step: PhoneSetupStep): Boolean = step != PhoneSetupStep.CONNECT

    /** The one line said under a declined permission: what not having it costs. */
    fun consequence(step: PhoneSetupStep): String = when (step) {
        PhoneSetupStep.NOTIFY -> "You won't get alerts."
        PhoneSetupStep.BATTERY -> "Alerts may arrive late while the phone sleeps."
        PhoneSetupStep.MIC -> "Voice mode falls back to the dictation dialog."
        else -> ""
    }

    /**
     * Answered, so the flow may move past it.
     *
     * ⚠ A CONNECT PROBLEM IS NOT AN ANSWER. Every later step needs the server —
     * claude is the daemon's report, and a permission that lets alerts arrive is
     * worth nothing with nobody to send them — so a refused token stays on
     * CONNECT. A CLAUDE problem IS an answer: it is the server's to fix, and the
     * phone must not be held hostage to it.
     */
    fun resolved(step: PhoneSetupStep, status: PhoneStepStatus): Boolean = when {
        status == PhoneStepStatus.Pending -> false
        step == PhoneSetupStep.CONNECT -> status is PhoneStepStatus.Done
        else -> true
    }

    fun connectProven(state: PhoneSetupState): Boolean =
        state.statusOf(PhoneSetupStep.CONNECT) is PhoneStepStatus.Done

    /** May the reader stand on [step]. Everything after CONNECT waits for it. */
    fun reachable(state: PhoneSetupState, step: PhoneSetupStep): Boolean =
        step == PhoneSetupStep.CONNECT || connectProven(state)

    fun canAdvance(state: PhoneSetupState): Boolean = resolved(state.current, state.statusOf(state.current))

    fun canGoBack(state: PhoneSetupState): Boolean = !state.finished && STEPS.indexOf(state.current) > 0

    fun allResolved(state: PhoneSetupState): Boolean = STEPS.all { resolved(it, state.statusOf(it)) }

    /**
     * May the system prompt for [step] be shown, on a press.
     *
     * Never for a step that is already allowed, never on an Android without it,
     * and never once the system has said it will not show it again — that reader
     * is offered the settings page instead ([offersSystemSettings]). A SKIPPED
     * step may still be asked: skipping was "not now", and a re-run is "now".
     */
    fun mayAsk(state: PhoneSetupState, step: PhoneSetupStep): Boolean {
        if (step !in PERMISSIONS || !reachable(state, step) || !applies(step, state.sdkInt)) return false
        return when (val st = state.statusOf(step)) {
            PhoneStepStatus.Pending, PhoneStepStatus.Skipped -> true
            is PhoneStepStatus.Denied -> !st.forGood
            else -> false
        }
    }

    /**
     * The primary button IS the prompt.
     *
     * Only on a step nobody has answered. Over a denial the primary is the way
     * on ("Next") and a second prompt is a separate, quieter button — a denied
     * step whose biggest button re-opens the dialog is the loop the order forbids.
     */
    fun primaryAsks(state: PhoneSetupState): Boolean =
        !state.finished && state.statusOf(state.current) == PhoneStepStatus.Pending && mayAsk(state, state.current)

    /** A denied permission offers the system's own page, where the reader can still change their mind. */
    fun offersSystemSettings(state: PhoneSetupState, step: PhoneSetupStep): Boolean =
        step in PERMISSIONS && state.statusOf(step) is PhoneStepStatus.Denied

    /**
     * The app's own notification prompt (the one it has always shown on launch)
     * may run.
     *
     * Not while the flow is on screen, which asks for itself; and not once the
     * flow has an answer of "no" or "not now" — a prompt on every launch after a
     * denial in setup is the loop again, one launch at a time. An install that
     * never ran setup keeps the old behaviour.
     */
    fun mayAutoAskNotifications(stored: PhoneSetupState?, showing: Boolean): Boolean {
        if (showing) return false
        val st = stored?.statusOf(PhoneSetupStep.NOTIFY) ?: return true
        return st !is PhoneStepStatus.Denied && st != PhoneStepStatus.Skipped
    }

    // ------------------------------------------------------------ the show

    /**
     * Is the first run shown at launch.
     *
     * * Never run: only when no server is configured. An existing install is not
     *   forced through a flow it never needed.
     * * Finished: never again; Settings re-runs it.
     * * Underway (the app was killed, or the reader went to system settings and
     *   Android reclaimed the process): yes, so it resumes.
     * * Closed before the finish: not once a server is configured — they have
     *   what they need and chose to leave — but yes while there is none, because
     *   an app with no server can do nothing at all.
     */
    fun shouldShow(stored: PhoneSetupState?, serverConfigured: Boolean): Boolean = when {
        stored == null -> !serverConfigured
        stored.finished -> false
        stored.closed -> !serverConfigured
        else -> true
    }

    /**
     * The flow as it opens at launch: what was stored, re-read against the phone,
     * standing on the first step that is not settled.
     */
    fun start(stored: PhoneSetupState?, facts: PhoneSetupFacts): PhoneSetupState {
        val s = withLive((stored ?: PhoneSetupState()).copy(closed = false), facts)
        if (s.finished) return s
        val first = firstUnsettled(s) ?: return s.copy(finished = true)
        return s.copy(current = first)
    }

    /** "Run setup again", from Settings: from the top, every step re-read, nothing that works re-asked. */
    fun rerun(stored: PhoneSetupState?, facts: PhoneSetupFacts): PhoneSetupState =
        withLive((stored ?: PhoneSetupState()).copy(current = PhoneSetupStep.CONNECT, finished = false, closed = false), facts)

    /** The first step, in order, the reader may stand on and has not answered. */
    fun firstUnsettled(state: PhoneSetupState): PhoneSetupStep? =
        STEPS.firstOrNull { !resolved(it, state.statusOf(it)) && reachable(state, it) }

    /**
     * The phone's live answers, folded in.
     *
     * * A step that does not exist on this Android is DONE, unasked.
     * * An allowed permission is DONE whatever was recorded — the reader may have
     *   switched it on in system settings.
     * * A permission recorded as allowed that the phone no longer grants is
     *   PENDING again: it was revoked outside the app, and the system will ask.
     * * CONNECT: a configured server is DONE (never re-asked) — EXCEPT over a
     *   recorded PROBLEM, because the token is saved before it is proven and a
     *   rejected one is still "configured".
     * * CLAUDE: the daemon's latest word replaces the recorded one; no word
     *   leaves it alone.
     */
    fun withLive(state: PhoneSetupState, facts: PhoneSetupFacts): PhoneSetupState {
        val r = state.results.toMutableMap()
        val connect = state.statusOf(PhoneSetupStep.CONNECT)
        when {
            connect is PhoneStepStatus.Problem -> Unit
            facts.serverConfigured && connect !is PhoneStepStatus.Done -> r[PhoneSetupStep.CONNECT] = PhoneStepStatus.Done(CONNECTED)
            !facts.serverConfigured && connect is PhoneStepStatus.Done -> r.remove(PhoneSetupStep.CONNECT)
        }
        facts.claude?.let { r[PhoneSetupStep.CLAUDE] = it }
        fun permission(step: PhoneSetupStep, granted: Boolean, notAsked: String) {
            val st = state.statusOf(step)
            when {
                !applies(step, facts.sdkInt) -> r[step] = PhoneStepStatus.Done(notAsked)
                granted -> if (st !is PhoneStepStatus.Done) r[step] = PhoneStepStatus.Done(ALLOWED)
                st is PhoneStepStatus.Done -> r.remove(step)
            }
        }
        permission(PhoneSetupStep.NOTIFY, facts.notifyGranted, NOTIFY_NOT_ASKED)
        permission(PhoneSetupStep.BATTERY, facts.batteryExempt, BATTERY_NOT_ASKED)
        permission(PhoneSetupStep.MIC, facts.micGranted, "")
        return state.copy(results = r, sdkInt = facts.sdkInt)
    }

    /** CONNECT's proof when the server was already configured before this run. */
    const val CONNECTED: String = "connected"

    // ------------------------------------------------------------ transitions

    /** CONNECT proved itself. Recorded without moving: the reader sees the proof, then presses Next. */
    fun connected(state: PhoneSetupState, detail: String): PhoneSetupState =
        record(state, PhoneSetupStep.CONNECT, PhoneStepStatus.Done(detail))

    /** CONNECT refused. The reader stays on it, with the server's words. */
    fun connectFailed(state: PhoneSetupState, reason: String): PhoneSetupState =
        record(state, PhoneSetupStep.CONNECT, PhoneStepStatus.Problem(reason)).copy(current = PhoneSetupStep.CONNECT)

    fun claudeChecked(state: PhoneSetupState, status: PhoneStepStatus): PhoneSetupState =
        if (status == PhoneStepStatus.Pending) state else record(state, PhoneSetupStep.CLAUDE, status)

    /** What the system prompt for [step] returned. */
    fun answer(state: PhoneSetupState, step: PhoneSetupStep, answer: PermissionAnswer): PhoneSetupState {
        if (step !in PERMISSIONS) return state
        val st = when (answer) {
            PermissionAnswer.GRANTED -> PhoneStepStatus.Done(ALLOWED)
            PermissionAnswer.DENIED -> PhoneStepStatus.Denied(forGood = false)
            PermissionAnswer.DENIED_FOR_GOOD -> PhoneStepStatus.Denied(forGood = true)
        }
        return record(state, step, st)
    }

    /** "Not now", and on. Refused for CONNECT, which has no "not now". */
    fun skip(state: PhoneSetupState): PhoneSetupState {
        if (state.finished || !skippable(state.current)) return state
        if (state.statusOf(state.current) != PhoneStepStatus.Pending &&
            state.statusOf(state.current) !is PhoneStepStatus.Skipped
        ) return next(state)
        return next(record(state, state.current, PhoneStepStatus.Skipped))
    }

    /** Stand on [step], from the rail. Refused for anything past an unproven CONNECT. */
    fun open(state: PhoneSetupState, step: PhoneSetupStep): PhoneSetupState =
        if (reachable(state, step)) state.copy(current = step, finished = false) else state

    fun back(state: PhoneSetupState): PhoneSetupState {
        val i = STEPS.indexOf(state.current)
        if (state.finished) return state.copy(finished = false)
        return if (i <= 0) state else state.copy(current = STEPS[i - 1])
    }

    /**
     * On to the next step that still needs an answer, or the finish line.
     *
     * Refuses to move off a step that is not answered — which on CONNECT is the
     * whole gate. Steps already answered (allowed in system settings, settled
     * unasked on this Android) are walked past rather than shown again.
     */
    fun next(state: PhoneSetupState): PhoneSetupState {
        if (!canAdvance(state)) return state
        val from = STEPS.indexOf(state.current)
        val ahead = STEPS.drop(from + 1).firstOrNull { !resolved(it, state.statusOf(it)) }
        if (ahead != null) return state.copy(current = ahead, finished = false)
        // Nothing ahead; something behind may still be open (the reader jumped
        // forward from the rail).
        val behind = firstUnsettled(state)
        return if (behind != null) state.copy(current = behind, finished = false) else state.copy(finished = true)
    }

    /** Left before the finish line. See [shouldShow]. */
    fun close(state: PhoneSetupState): PhoneSetupState = state.copy(closed = true)

    private fun record(state: PhoneSetupState, step: PhoneSetupStep, status: PhoneStepStatus): PhoneSetupState =
        state.copy(results = state.results + (step to status))

    // ------------------------------------------------------------ claude

    /**
     * What the daemon says about Claude Code on the server, as the CLAUDE step.
     *
     * [claudeVersion] is `/v1/status`'s `claude` (the daemon's `claude --version`,
     * "unknown" when it could not run it); [account] is `/v1/account`. Every
     * problem says what to do ON THE SERVER, because nothing on the phone fixes it.
     */
    fun claudeVerdict(claudeVersion: String?, account: Account?): PhoneStepStatus {
        val v = claudeVersion?.trim().orEmpty()
        if (v.isEmpty() || v.equals("unknown", true) || v.equals("none", true)) {
            return PhoneStepStatus.Problem(
                "huginn could not run claude on the server. Install Claude Code there, for the user huginn runs as.",
            )
        }
        if (account == null) return PhoneStepStatus.Done(v)
        if (!account.loggedIn) {
            return PhoneStepStatus.Problem(
                "Claude Code $v is on the server but not signed in. On the server, run claude once and sign in, " +
                    "or add a login under Settings > Host & sign-in.",
            )
        }
        return PhoneStepStatus.Done(account.email?.let { "$v, signed in as $it" } ?: "$v, signed in")
    }

    // ----------------------------------------------------------------- words

    fun number(step: PhoneSetupStep): Int = STEPS.indexOf(step) + 1

    /** The finish line, counted rather than claimed — the desktop flow's rule. */
    fun summary(state: PhoneSetupState): String {
        val done = STEPS.count { state.statusOf(it) is PhoneStepStatus.Done }
        val problem = STEPS.count { state.statusOf(it) is PhoneStepStatus.Problem }
        val denied = STEPS.count { state.statusOf(it) is PhoneStepStatus.Denied }
        val skipped = STEPS.count { state.statusOf(it) == PhoneStepStatus.Skipped }
        return buildList {
            add("$done of ${STEPS.size} set up")
            if (problem > 0) add("$problem needs the server")
            if (denied > 0) add("$denied not allowed")
            if (skipped > 0) add("$skipped skipped")
        }.joinToString(" · ")
    }

    // ------------------------------------------------------------- progress

    /** Progress as one string a settings store can hold. Unreadable input decodes as no progress. */
    fun encode(state: PhoneSetupState): String = JSON.encodeToString(
        Stored.serializer(),
        Stored(
            current = state.current.name,
            finished = state.finished,
            closed = state.closed,
            steps = STEPS.mapNotNull { step ->
                when (val st = state.statusOf(step)) {
                    PhoneStepStatus.Pending -> null
                    is PhoneStepStatus.Done -> StoredStep(step.name, "done", st.detail)
                    is PhoneStepStatus.Problem -> StoredStep(step.name, "problem", st.reason)
                    is PhoneStepStatus.Denied -> StoredStep(step.name, if (st.forGood) "denied-for-good" else "denied")
                    PhoneStepStatus.Skipped -> StoredStep(step.name, "skipped")
                }
            },
        ),
    )

    fun decode(raw: String?): PhoneSetupState? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val stored = runCatching { JSON.decodeFromString(Stored.serializer(), text) }.getOrNull() ?: return null
        val results = buildMap {
            for (s in stored.steps) {
                val step = STEPS.firstOrNull { it.name == s.step } ?: continue
                val st = when (s.state) {
                    "done" -> PhoneStepStatus.Done(s.detail)
                    "problem" -> PhoneStepStatus.Problem(s.detail)
                    "denied" -> PhoneStepStatus.Denied(forGood = false)
                    "denied-for-good" -> PhoneStepStatus.Denied(forGood = true)
                    "skipped" -> PhoneStepStatus.Skipped
                    else -> continue
                }
                put(step, st)
            }
        }
        return PhoneSetupState(
            current = STEPS.firstOrNull { it.name == stored.current } ?: PhoneSetupStep.CONNECT,
            results = results,
            finished = stored.finished,
            closed = stored.closed,
        )
    }

    @Serializable
    private data class Stored(
        val version: Int = 1,
        val current: String = "CONNECT",
        val finished: Boolean = false,
        val closed: Boolean = false,
        val steps: List<StoredStep> = emptyList(),
    )

    @Serializable
    private data class StoredStep(val step: String, val state: String, val detail: String = "")

    private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }
}
