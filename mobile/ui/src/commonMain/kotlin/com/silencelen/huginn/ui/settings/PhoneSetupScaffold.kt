package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.settings.PhoneSetupFlow
import com.silencelen.huginn.settings.PhoneSetupState
import com.silencelen.huginn.settings.PhoneSetupStep
import com.silencelen.huginn.settings.PhoneStepStatus
import com.silencelen.huginn.ui.theme.LocalHuginnColors

/**
 * The phone's first run, in the desktop flow's frame.
 *
 * Same rail (the shared [SetupRailRows], dot and tint, no accent bars), same
 * vocabulary ("Skip for now", "Close setup", a finish line that counts), laid
 * out for 390 dp first: the state words sit under each step's name, the way
 * out of setup is in the header rather than crowding the footer, and the footer
 * carries only Back, Skip and the primary.
 *
 * The step bodies are the shell's — CONNECT draws the SAME route list and token
 * field Settings > Host draws. The permission steps' secondary buttons ("Ask
 * again", "Open system settings") are drawn here because they are the same
 * decision for all three ([PhoneSetupRules.askLabel], [PhoneSetupRules.showsSystemSettings]).
 */
object PhoneSetupRules {

    const val TITLE: String = "Set up huginn on this phone"

    const val BLURB: String =
        "Connect this phone to huginn, then choose what it may do. Skip anything you like; " +
            "Settings can run this again."

    fun title(step: PhoneSetupStep): String = when (step) {
        PhoneSetupStep.CONNECT -> "Connect to huginn"
        PhoneSetupStep.CLAUDE -> "Claude on the server"
        PhoneSetupStep.NOTIFY -> "Notifications"
        PhoneSetupStep.BATTERY -> "Work in the background"
        PhoneSetupStep.MIC -> "Microphone"
    }

    fun blurb(step: PhoneSetupStep): String = when (step) {
        // ⚠ NO IP LITERAL IN THE EXAMPLE — see SetupScaffoldRules.blurb.
        PhoneSetupStep.CONNECT ->
            "The quickest way is the QR code below. By hand: add huginn's address, then paste its " +
                "token; on the huginn host, sudo cat /etc/huginn-appd/token prints it."
        PhoneSetupStep.CLAUDE ->
            "What huginn reports about Claude Code on the server. Anything wrong here is fixed on the " +
                "server, not on this phone."
        PhoneSetupStep.NOTIFY -> "Lets huginn tell you when a session needs you."
        PhoneSetupStep.BATTERY -> "Lets alerts arrive while the phone sleeps. Android asks you to allow it."
        PhoneSetupStep.MIC -> "For voice mode. Without it the mic button uses the system's dictation dialog."
    }

    fun railLabel(step: PhoneSetupStep): String = when (step) {
        PhoneSetupStep.CONNECT -> "huginn"
        PhoneSetupStep.CLAUDE -> "Claude"
        PhoneSetupStep.NOTIFY -> "Notifications"
        PhoneSetupStep.BATTERY -> "Background"
        PhoneSetupStep.MIC -> "Microphone"
    }

    /** The primary over a step nobody has answered. Short: the footer is 390 dp wide. */
    fun verb(step: PhoneSetupStep): String = when (step) {
        PhoneSetupStep.CONNECT -> "Connect"
        PhoneSetupStep.CLAUDE -> "Check"
        PhoneSetupStep.NOTIFY, PhoneSetupStep.BATTERY, PhoneSetupStep.MIC -> "Allow"
    }

    /**
     * The primary button's label: the verb over an unanswered step, a retry over
     * a refused connect, and otherwise the way on. ⚠ NEVER the prompt over a
     * denial — that is the loop ([PhoneSetupFlow.primaryAsks]).
     */
    fun primaryLabel(state: PhoneSetupState): String {
        if (state.finished) return CLOSE
        val step = state.current
        return when (state.statusOf(step)) {
            PhoneStepStatus.Pending -> verb(step)
            is PhoneStepStatus.Problem -> if (step == PhoneSetupStep.CONNECT) "Try again" else nextWord(step)
            else -> nextWord(step)
        }
    }

    private fun nextWord(step: PhoneSetupStep) = if (step == PhoneSetupFlow.STEPS.last()) "Done" else "Next"

    /**
     * A second, quieter ask for [step]: over a first denial ("Ask again") or a
     * skip on a re-run ("Allow"). Null where the primary already asks, where the
     * system will not show its dialog again, and where there is nothing to ask.
     */
    fun askLabel(state: PhoneSetupState, step: PhoneSetupStep): String? {
        if (!PhoneSetupFlow.mayAsk(state, step)) return null
        return when (state.statusOf(step)) {
            is PhoneStepStatus.Denied -> "Ask again"
            PhoneStepStatus.Skipped -> verb(step)
            else -> null
        }
    }

    fun showsSystemSettings(state: PhoneSetupState, step: PhoneSetupStep): Boolean =
        PhoneSetupFlow.offersSystemSettings(state, step)

    const val SYSTEM_SETTINGS: String = "Open system settings"

    /** CLAUDE's re-ask, once it has answered. The daemon may have been fixed since. */
    const val CHECK_AGAIN: String = "Check again"

    const val SKIP: String = SetupScaffoldRules.SKIP
    const val CLOSE: String = SetupScaffoldRules.CLOSE
    const val FINISHED_TITLE: String = SetupScaffoldRules.FINISHED_TITLE

    const val FINISHED_BLURB: String =
        "Anything that is not set up is listed above with the reason. Settings > Host & sign-in > Run setup again " +
            "comes back here, and changes nothing that already works."

    fun canSkip(state: PhoneSetupState): Boolean =
        !state.finished && PhoneSetupFlow.skippable(state.current) &&
            state.statusOf(state.current) == PhoneStepStatus.Pending

    fun showsCloseButton(state: PhoneSetupState): Boolean = !state.finished

    fun toneOf(status: PhoneStepStatus): SetupTone = when (status) {
        PhoneStepStatus.Pending -> SetupTone.WAITING
        is PhoneStepStatus.Done -> SetupTone.PROVEN
        is PhoneStepStatus.Problem -> SetupTone.REFUSED
        // A settled answer nobody needs to act on — quieter than a failure.
        is PhoneStepStatus.Denied -> SetupTone.DECLINED
        PhoneStepStatus.Skipped -> SetupTone.DECLINED
    }

    fun stateWords(step: PhoneSetupStep, status: PhoneStepStatus): String = when (status) {
        PhoneStepStatus.Pending -> when (step) {
            PhoneSetupStep.CONNECT -> "not connected yet"
            PhoneSetupStep.CLAUDE -> "not checked yet"
            else -> "not asked yet"
        }
        is PhoneStepStatus.Done -> status.detail.ifBlank { "done" }
        is PhoneStepStatus.Problem -> status.reason.ifBlank { "did not answer" }
        is PhoneStepStatus.Denied -> "not allowed. ${PhoneSetupFlow.consequence(step)}"
        PhoneStepStatus.Skipped -> "skipped"
    }

    fun rail(state: PhoneSetupState): List<SetupRailEntry<PhoneSetupStep>> = PhoneSetupFlow.STEPS.map { step ->
        val st = state.statusOf(step)
        SetupRailEntry(
            key = step,
            number = PhoneSetupFlow.number(step),
            label = railLabel(step),
            words = stateWords(step, st),
            tone = toneOf(st),
            here = !state.finished && step == state.current,
        )
    }
}

/**
 * The whole phone flow. Never advances [state] itself — every verb goes back to the shell.
 *
 * @param onAsk show the system prompt for a permission step (the secondary ask).
 * @param onSystemSettings open the system's page for a denied permission step.
 */
@Composable
fun PhoneSetupScaffold(
    state: PhoneSetupState,
    onPrimary: () -> Unit,
    onSkip: () -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    onOpenStep: (PhoneSetupStep) -> Unit,
    onAsk: (PhoneSetupStep) -> Unit,
    onSystemSettings: (PhoneSetupStep) -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    stepBody: @Composable ColumnScope.(PhoneSetupStep) -> Unit,
) {
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.widthIn(max = SETTINGS_READING_WIDTH).fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(PhoneSetupRules.TITLE, style = MaterialTheme.typography.titleMedium)
                Text(
                    PhoneSetupRules.BLURB,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (PhoneSetupRules.showsCloseButton(state)) {
                TextButton(onClick = onClose, enabled = !busy) { Text(PhoneSetupRules.CLOSE) }
            }
        }
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Column(Modifier.widthIn(max = SETTINGS_READING_WIDTH).fillMaxWidth().padding(16.dp)) {
                    SetupRailRows(PhoneSetupRules.rail(state), onOpenStep, compact = true)

                    if (state.finished) {
                        Text(
                            PhoneSetupRules.FINISHED_TITLE,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = 20.dp),
                        )
                        Text(
                            PhoneSetupFlow.summary(state),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Text(
                            PhoneSetupRules.FINISHED_BLURB,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        return@Column
                    }

                    val step = state.current
                    val status = state.statusOf(step)
                    Text(
                        "${PhoneSetupFlow.number(step)} · ${PhoneSetupRules.title(step)}",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 20.dp),
                    )
                    Text(
                        PhoneSetupRules.blurb(step),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
                    )

                    stepBody(step)

                    // The step's live state, in its own words, under the control.
                    if (status != PhoneStepStatus.Pending) {
                        Text(
                            PhoneSetupRules.stateWords(step, status),
                            style = MaterialTheme.typography.labelMedium,
                            color = toneColour(PhoneSetupRules.toneOf(status)),
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    val ask = PhoneSetupRules.askLabel(state, step)
                    val settings = PhoneSetupRules.showsSystemSettings(state, step)
                    if (ask != null || settings) {
                        Row(
                            Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (ask != null) {
                                OutlinedButton(onClick = { onAsk(step) }, enabled = !busy) { Text(ask) }
                            }
                            if (settings) {
                                OutlinedButton(onClick = { onSystemSettings(step) }, enabled = !busy) {
                                    Text(PhoneSetupRules.SYSTEM_SETTINGS)
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (!state.finished) {
                Text(
                    PhoneSetupFlow.summary(state),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (PhoneSetupFlow.canGoBack(state)) {
                    TextButton(onClick = onBack, enabled = !busy) { Text("Back") }
                }
                Spacer(Modifier.weight(1f))
                if (PhoneSetupRules.canSkip(state)) {
                    TextButton(onClick = onSkip, enabled = !busy) { Text(PhoneSetupRules.SKIP) }
                }
                Button(onClick = onPrimary, enabled = !busy, modifier = Modifier.padding(start = 8.dp)) {
                    Text(if (busy) "Working…" else PhoneSetupRules.primaryLabel(state))
                }
            }
        }
    }
}
