// ⚠ THE FILE NAME, and it is load-bearing.
//
// `:ui` has its own `SessionControls.kt` in this same package (the shared
// AutoResumeChip, FastChip and SessionStateMark). Two files with one basename in
// one package across two modules each make the Kotlin facade `SessionControlsKt`
// AND, because both hold @Composable lambdas, a Compose-generated
// `ComposableSingletons$SessionControlsKt`. At `:app:assembleDebug` D8 merges
// `:app` and `:ui` into one APK and dies with "Type ... is defined multiple times"
// on `ComposableSingletons$SessionControlsKt$$ExternalSyntheticLambda0`, and the
// phone cannot be built at all.
//
// @file:JvmName renames only the function facade; the Compose singletons class is
// named from the FILE, so the file itself must differ. This file is therefore
// SessionControlBar.kt, so both classes become `SessionControlBar*`. `:ui` is left
// untouched and no Kotlin call site names either class.
@file:JvmName("SessionControlBarKt")

package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.system.HouseMenu
import com.silencelen.huginn.ui.system.HouseMenuItem
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ChatFast
import com.silencelen.huginn.data.FastMode
import com.silencelen.huginn.data.ModelChoice
import androidx.compose.foundation.layout.height

/**
 * Model / effort / permission-mode controls for a live session.
 *
 * These are driven the only way they can be from outside the process: by typing
 * the same slash commands a person would (`/model`, `/effort`) into the pane, and
 * by sending Shift+Tab to cycle permission modes, which is what that key does in
 * Claude Code. So this is a shortcut for keys you could send by hand, not a
 * separate control channel — which is also why the current values are read back
 * from the session's own transcript and pane rather than tracked here.
 */
@Composable
fun SessionControls(
    model: String?,
    effort: String?,
    permissionMode: String?,
    models: List<ModelChoice>,
    /** The session the strip belongs to: the card's state is kept per session. */
    sessionName: String = "",
    onCommand: (String) -> Unit,
    onCycleMode: () -> Unit,
    contextPercent: Int? = null,
    /**
     * The status line's readings and the card's two calls (appd 3.14.0). With a
     * source the meter opens the card as a sheet; without one it stays a reading.
     */
    contextFacts: ContextCardFacts = ContextCardFacts(contextPercent = contextPercent),
    contextSource: ContextSource? = null,
    /** Fast mode as the status line reports it; null hides the chip (older daemon). */
    fast: FastMode? = null,
    onFast: (Boolean) -> Unit = {},
    fastAsked: Boolean? = null,
    onFastSettled: () -> Unit = {},
    compacting: Boolean = false,
    /** This session's headroom row (appd 3.0); null hides both marks. */
    sessionHeadroom: com.silencelen.huginn.data.SessionHeadroom? = null,
    /** The host's worst window, for the reset clock the state mark quotes. */
    headroom: com.silencelen.huginn.data.StatusHeadroom? = null,
    nowMs: Long = 0L,
    onAutoResume: (Boolean) -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        EdgeFadeRow(
            // END PADDING INSIDE THE SCROLL, and larger than the start's: the
            // last chip is "resumes on reset", the widest thing in the row and
            // the one the walk found sitting flush against the right edge
            // looking cut off.
            //
            // ⚠ AND THE PADDING WAS NOT ENOUGH (P-27). The row does scroll, and
            // a chip that ends near the bezel still reads as clipped rather than
            // as scrollable. The edge fade is the part that says so. See
            // [EdgeFade].
            contentPadding = PaddingValues(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // THE CONTEXT STRIP (PR 4), one line under the tabs: model · effort ·
            // mode as chips, then the context meter, then the auto-resume toggle.
            // "Compacting…" still leads — it is the one readout that explains why
            // the session has gone quiet — and renders nothing the rest of the time.
            if (compacting) CompactingChip()
            // What the limit has already done to this session, BEFORE the model
            // chip it explains: a session laddered to opus shows a model nobody
            // on this phone chose, and this is the only thing on screen that says
            // who chose it. Draws nothing in the ordinary case.
            SessionStateMark(
                session = sessionHeadroom,
                status = headroom,
                nowMs = nowMs,
            )
            PickerChip(
                label = ModelLabels.model(model),
                // SESSION site: Claude rows only — this chip types /model into a
                // live pane, where a local row could never work.
                options = ModelLabels.options(models, ModelLabels.PickerSite.SESSION),
                // Models the host's Claude Code predates: shown, greyed, never pickable.
                disabled = ModelLabels.pendingRows(models),
                onPick = { onCommand("/model $it") },
            )
            PickerChip(
                // Reads as the current value, like the model and mode chips; the
                // word "Effort" only appears when the session has not reported one.
                label = ModelLabels.effort(effort),
                options = ModelLabels.effortOptions(),
                onPick = { onCommand("/effort $it") },
            )
            // Permission mode has no slash command that sets it directly; Shift+Tab
            // cycles it, which is what the key row does too.
            AssistChip(
                onClick = onCycleMode,
                label = { Text(permissionMode?.replaceFirstChar { it.uppercase() } ?: "Mode") },
                colors = AssistChipDefaults.assistChipColors(
                    labelColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
            // Fast mode, beside the pickers it belongs with: a per-session fact
            // the status line reports (appd 3.14.0). Absent on an older daemon;
            // disabled with Claude Code's own reason beside it when unavailable.
            if (fast != null) {
                FastChip(fast, onToggle = onFast, showReason = true, asked = fastAsked, onSettled = onFastSettled)
            }
            // The "context used" meter, after the three controls it is read
            // beside; it renders nothing when the pane has not reported a figure.
            // Tapping it opens the card — the table behind the figure — as a sheet.
            if (contextSource != null) {
                ContextMeterCard(
                    name = sessionName,
                    source = contextSource,
                    facts = contextFacts,
                    nowMs = nowMs,
                    presentation = ContextCardPresentation.SHEET,
                )
            } else {
                ContextMeter(contextPercent)
            }
            // Last in the row, because it is the one control here that is about
            // TOMORROW rather than about the turn in front of you. Hidden against
            // a daemon with no headroom subsystem — a toggle whose host cannot
            // store it is a promise this client cannot keep.
            if (sessionHeadroom != null) {
                AutoResumeChip(on = sessionHeadroom.autoResume, onToggle = onAutoResume)
            }
        }
    }
}

/**
 * The same controls for a chat. Ask/Act is a picker here as on the desktop —
 * the daemon accepts `mode` on PATCH, and claiming it was "fixed at creation"
 * was the stale half of a fork the audit caught. A LOCAL chat's mode stays a
 * statement: those really are Ask-only.
 */
@Composable
fun ChatOptionsBar(
    mode: String,
    model: String?,
    effort: String?,
    models: List<ModelChoice>,
    enabled: Boolean,
    started: Boolean,
    onModel: (String) -> Unit,
    onEffort: (String) -> Unit,
    onMode: (String) -> Unit,
    /** Present only on a LOCAL chat: hand this conversation to Claude, as a draft. */
    onEscalate: (() -> Unit)? = null,
    /** The chat's fast-mode choice: null is the host default (appd 3.14.0). */
    fast: Boolean? = null,
    /** The daemon serves `/v1/settings/claude`, so a PATCH with `fast` will be honoured. */
    fastSupported: Boolean = false,
    onFast: (ChatFast) -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        EdgeFadeRow(
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val localNow = ModelLabels.isLocal(model, models)
            PickerChip(
                label = if (model == null) "Default model" else ModelLabels.model(model, models),
                // Context-aware, with a way BACK: the menu shrinks to what the
                // daemon accepts on a started chat, and the clear row exists
                // exactly when clearing is legal — the audit caught the phone
                // with no way to return to the host default at all.
                options = ModelLabels.options(models, ModelLabels.PickerSite.CHAT, current = model, started = started) +
                    (if (localNow && started) emptyList() else listOf("" to "The server's default")),
                disabled = ModelLabels.pendingRows(models, current = model, started = started),
                enabled = enabled,
                onPick = onModel,
            )
            // A local model has no effort knob — five levels that do nothing
            // would be a lying control, so the chip is absent, not disabled.
            if (!localNow) {
                PickerChip(
                    label = if (effort == null) "Default effort" else ModelLabels.effort(effort),
                    options = ModelLabels.effortOptions() + ("" to "The server's default"),
                    enabled = enabled,
                    onPick = onEffort,
                )
            }
            // Fast mode, tri-state like the model and effort: the host default, on,
            // or off. Only against a daemon that stores it, never for a local model.
            if (fastSupported && !localNow) {
                PickerChip(
                    label = ChatFastLabels.label(fast),
                    options = ChatFastLabels.options(),
                    enabled = enabled,
                    onPick = { onFast(ChatFastLabels.choice(it)) },
                )
            }
            if (!localNow) {
                PickerChip(
                    label = if (mode == "act") "Act" else "Ask",
                    options = listOf(
                        "ask" to "Ask: reads files and the web, changes nothing",
                        "act" to "Act: also changes files and runs commands",
                    ),
                    enabled = enabled,
                    onPick = onMode,
                )
            } else {
                AssistChip(
                    onClick = { },
                    enabled = false,
                    label = { Text("Ask") },
                )
            }
            if (localNow && onEscalate != null) {
                // The user-driven half of the conduits: the conversation moves
                // to a NEW Claude chat as a DRAFT the person sends themselves.
                AssistChip(
                    onClick = onEscalate,
                    enabled = enabled,
                    label = { Text("Escalate to Claude") },
                )
            }
            if (localNow) {
                Text(
                    ModelLabels.LOCAL_ASK_ONLY,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PickerChip(
    label: String,
    options: List<Pair<String, String>>,
    /** Rows drawn greyed under the options, set apart by a hairline; never pickable. */
    disabled: List<String> = emptyList(),
    enabled: Boolean = true,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            enabled = enabled,
            label = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label)
                    Spacer(Modifier.width(2.dp))
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            },
            colors = AssistChipDefaults.assistChipColors(
                labelColor = MaterialTheme.colorScheme.onSurface,
            ),
        )
        // Dense: tighter than Material's 48 dp row, not tight (owner, 10-01: the
        // model/effort/mode lists were "loose"). 40 dp still takes a thumb.
        HouseMenu(
            expanded = open,
            onDismiss = { open = false },
            items = options.map { (value, text) -> HouseMenuItem(text) { onPick(value) } } +
                disabled.mapIndexed { i, text ->
                    HouseMenuItem(text, enabled = false, dividerBefore = i == 0 && options.isNotEmpty()) {}
                },
            dense = true,
        )
    }
}

// The duplicate label tables and pretty* helpers that used to live here are
// gone — ModelLabels in :core is the one copy, as its header always demanded.
