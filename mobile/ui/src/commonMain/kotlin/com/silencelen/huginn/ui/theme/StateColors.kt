package com.silencelen.huginn.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * THE ONE STATE LANGUAGE. assets/brand/BRAND.md sections 2, 4 and 8: seven words,
 * one colour ladder, one dot. Every dot, state word, rail mark, status line,
 * widget row and round verdict reads this file; nothing else maps a state to a
 * colour. (assets/brand/UI-AUDIT.md found eight private mappings and five idle
 * colours before this existed.)
 *
 * The wire words the daemon speaks (`running`, `attention`, `idle`) map here
 * once; the words a person reads are the brand's: working · needs you ·
 * waiting · shell · ok · error · info.
 *
 * Needs-you is the accent lit up ([HuginnColors.stateAttention]), never the
 * error red: a question is not a failure. Error is for things that failed.
 */
enum class StateKind { WORKING, NEEDS_YOU, WAITING, SHELL, OK, ERROR, INFO }

/** The daemon's state word for a session or a project member, mapped once. */
fun stateKindOf(wire: String?): StateKind = when (wire) {
    "running" -> StateKind.WORKING
    "attention" -> StateKind.NEEDS_YOU
    "idle" -> StateKind.WAITING
    "error", "failed" -> StateKind.ERROR
    else -> StateKind.SHELL
}

/** The word a person reads for a state. */
fun stateWord(kind: StateKind): String = when (kind) {
    StateKind.WORKING -> "working"
    StateKind.NEEDS_YOU -> "needs you"
    // Not "waiting": that is what one does that asks something.
    StateKind.WAITING -> "at rest"
    StateKind.SHELL -> "shell"
    StateKind.OK -> "ok"
    StateKind.ERROR -> "error"
    StateKind.INFO -> "info"
}

/** The word for a wire state: `stateWord(stateKindOf(wire))`. */
fun stateWord(wire: String?): String = stateWord(stateKindOf(wire))

/** The colour a state takes, from the theme's ladder. Composable because it reads the theme. */
@Composable
fun stateColor(kind: StateKind): Color {
    val c = LocalHuginnColors.current
    return when (kind) {
        StateKind.WORKING -> c.stateWorking
        StateKind.NEEDS_YOU -> c.stateAttention
        StateKind.WAITING -> c.stateIdle
        StateKind.SHELL -> androidx.compose.material3.MaterialTheme.colorScheme.outline
        StateKind.OK -> c.stateSuccess
        StateKind.ERROR -> c.stateError
        StateKind.INFO -> c.stateInfo
    }
}

@Composable
fun stateColor(wire: String?): Color = stateColor(stateKindOf(wire))

/** The live dot: 8 dp. [quiet] is the 6 dp dot for waiting, offline and settled things. */
val STATE_DOT: Dp = 8.dp
val STATE_DOT_QUIET: Dp = 6.dp

/** One dot, in the state's colour. Pass [quiet] for the smaller dot. */
@Composable
fun StateDot(kind: StateKind, modifier: Modifier = Modifier, quiet: Boolean = kind == StateKind.WAITING) {
    StateSign(stateColor(kind), failed = kind == StateKind.ERROR, modifier, if (quiet) STATE_DOT_QUIET else STATE_DOT)
}

/** On a cross, for tests: what has failed is not a dot. */
const val FAILED_SIGN_TAG: String = "state-failed"

/**
 * A state as a sign that stands alone, in the room of a dot.
 *
 * ⚠ WHAT HAS FAILED IS A CROSS, and everything else is round. Somebody who does not tell red from green sees needs-you and failed as one and the
 * same olive, and on the rail, in a list and on a line there is no word beside it. The cross is never smaller than the live dot: at 6 dp its arms run
 * together. What of it does not fit is drawn over the edge, so nothing moves.
 */
@Composable
fun StateSign(color: Color, failed: Boolean, modifier: Modifier = Modifier, size: Dp = STATE_DOT) {
    if (!failed) { Box(modifier.size(size).clip(CircleShape).background(color)); return }
    Spacer(
        modifier.size(size).testTag(FAILED_SIGN_TAG).drawBehind {
            val wide = 2.dp.toPx()
            val arm = maxOf(this.size.minDimension, STATE_DOT.toPx()) / 2f - wide * 0.35f
            for (way in listOf(1f, -1f)) drawLine(color, center + Offset(-arm, -arm * way), center + Offset(arm, arm * way), wide)
        },
    )
}

@Composable
fun StateDot(wire: String?, modifier: Modifier = Modifier) = StateDot(stateKindOf(wire), modifier)

/**
 * THE ONE SEVERITY RAMP (BRAND.md section 4; UI-AUDIT.md section 3 "Severity").
 * Every meter and threshold reads it: normal is the outline, warning is the
 * needs-you step, critical is the error red. Before this existed the plan
 * meters drew "normal" in heather and "warning" in the accent, so under the
 * Moss & Heather tokens a disk at 88 % and a week at 81 % read as healthy green.
 */
enum class Severity { NORMAL, WARNING, CRITICAL }

/**
 * The daemon's severity words ([HeadroomRules.severityColorKey]: `critical`,
 * `high`, `warning`, `normal`) and the percentage thresholds the meters share
 * (90 critical, 70 warning), mapped once. Pass [percent] only where a bar has
 * no word of its own.
 */
fun severityOf(key: String?, percent: Double? = null, warnAt: Double = 70.0, criticalAt: Double = 90.0): Severity = when {
    key == "critical" || key == "high" || (percent != null && percent >= criticalAt) -> Severity.CRITICAL
    key == "warning" || (percent != null && percent >= warnAt) -> Severity.WARNING
    else -> Severity.NORMAL
}

@Composable
fun severityColor(s: Severity): Color = when (s) {
    Severity.NORMAL -> androidx.compose.material3.MaterialTheme.colorScheme.outline
    Severity.WARNING -> LocalHuginnColors.current.stateAttention
    Severity.CRITICAL -> LocalHuginnColors.current.stateError
}
