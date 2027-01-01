package com.silencelen.huginn.ui.system

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * For whom somebody is called just now: a [session] by its name, and the [project] that is in by its id, or a [chat] by its id.
 *
 * @param nth the number of what they ask: with another one they ask something new
 */
data class CalledFor(val session: String? = null, val project: String? = null, val chat: String? = null, val nth: Int = 0)

/**
 * The light on the row of whoever is [called] for, whichever list that is in: a few rings of light run out to its edge. That is once for all they ask, on
 * the first such row there is to be seen, also where that is there only later, with another list. Whoever scrolls it away and back does not see it again.
 *
 * @param still nothing is to move: it is lit for that time, and nothing runs
 * @param lit for whom that has been done. It outlives the lists: another page may be there meanwhile.
 */
@Stable
class RowLights(internal val called: State<CalledFor?>, internal val still: State<Boolean>, private val lit: RowsLit = RowsLit()) {
    /** Whether no row has been lit for that yet. From now on one has. */
    internal fun begins(call: CalledFor): Boolean = lit.by.put(call.copy(nth = 0), call.nth) != call.nth

    companion object {
        /** One ring takes so long, and there are so many of them. */
        const val RING_MS = 900
        const val RINGS = 5

        /** It goes out in this time where that is over before its end. */
        const val OUT_MS = 200
    }
}

/** For whom rows have been lit, and the number of what each of them asked then. */
class RowsLit {
    internal val by = HashMap<CalledFor, Int>()
}

/** What lights up the rows here. Null: nothing does, as on the phone. */
val LocalRowLights: ProvidableCompositionLocal<RowLights?> = staticCompositionLocalOf { null }

/** Has this row light up when somebody is called for it, which [whose] says ([RowLights]). It is behind what is in the row, and over what was behind that before this. */
@Composable
fun Modifier.lightsUp(whose: CalledFor.() -> Boolean): Modifier {
    val lights = LocalRowLights.current ?: return this
    val its by rememberUpdatedState(whose)
    // Which project that is in may become known only later, and is no other call for it.
    val called by remember(lights) { derivedStateOf { lights.called.value?.takeIf { it.its() }?.copy(project = null) } }
    val call = called
    val gone = remember { Animatable(0f) }
    val light = remember { Animatable(0f) }
    // A list may have rows further down than anybody can see.
    var seen by remember(call) { mutableStateOf(false) }
    suspend fun out() {
        if (light.value > 0f) light.animateTo(0f, tween(RowLights.OUT_MS, easing = LinearEasing))
    }
    LaunchedEffect(call) {
        // Not with that as a key: the row can hear of its place before this has begun, and would begin it a second time.
        if (call != null && !seen) {
            out()
            snapshotFlow { seen }.first { it }
        }
        if (call?.let(lights::begins) == true) {
            light.snapTo(1f)
            if (lights.still.value) {
                gone.snapTo(RESTS)
                delay(RowLights.RINGS * RowLights.RING_MS.toLong())
            } else repeat(RowLights.RINGS) {
                gone.snapTo(0f)
                gone.animateTo(1f, tween(RowLights.RING_MS, easing = LinearEasing))
            }
        }
        out()
    }
    val color = LocalHuginnColors.current.stateAttention
    return then(if (call == null) Modifier else Modifier.onGloballyPositioned { seen = it.boundsInRoot().height * 2 >= it.size.height })
        .drawBehind { if (light.value > 0f) ring(color, gone.value, light.value) }
}

/** A ring that has [gone] so much of its way, up to 1 at the edge, and how much of its light is left. */
private fun DrawScope.ring(color: Color, gone: Float, light: Float) {
    val seen = light * (gone / RISES).coerceAtMost(1f) * (1 - gone)
    val line = LINE.toPx()
    val x = FROM_X.toPx() * (1 - gone) + line / 2
    val y = FROM_Y.toPx() * (1 - gone) + line / 2
    drawRect(color, alpha = GLOWS * seen)
    drawRoundRect(color, Offset(x, y), Size(size.width - 2 * x, size.height - 2 * y), CornerRadius(ROUND.toPx()), Stroke(line), alpha = seen)
}

private val LINE = 2.dp
private val ROUND = 9.dp

/** It begins so far inside the row: beside what stands in there, and not on it. */
private val FROM_X = 8.dp
private val FROM_Y = 3.dp

/** After so much of its way it is as bright as it gets, and it stays there where nothing is to move. */
private const val RISES = 0.12f
private const val RESTS = 0.3f

/** So much of it lies over all of the row. */
private const val GLOWS = 0.22f
