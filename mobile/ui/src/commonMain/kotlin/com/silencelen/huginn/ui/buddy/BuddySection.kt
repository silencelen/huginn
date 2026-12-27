package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.BuddyBrings
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.flow.StateFlow

const val BUDDY_SECTION_TAG = "buddy"

/** Narrower than this there is no room for an old buddy's egg beside it. */
private val ROOM_FOR_TWO = 280.dp

/** The most rows of a line its bubble shows, and with an egg to hatch below it. */
private const val SAID_ROWS = 5
private const val SAID_ROWS_OVER_EGG = 3

/** What it asks is read whole before it is answered. */
private const val ASKED_ROWS = 12

/**
 * This server's buddy at home: the creature, its name and how it feels, and what it
 * just said. Before one has hatched it is the egg, and the offer to hatch it.
 *
 * Drawn from [BuddyState] and nothing else, and nothing at all until there is a
 * picture to draw: an empty strip that fills in a moment later would move whatever
 * is above it.
 *
 * @param playing false while nobody can see it ([BuddySprite])
 * @param onPet a press on the buddy, or on its place while it is [out]
 * @param out it is somewhere else in the window. Its place is kept for it, and its words stay here.
 * @param talks whether what it says is shown on this device
 * @param place marks its place, for a shell that lets it out
 * @param onHatch a press on "Hatch it". With a buddy alive ([BuddyWords.leaving]) it is the shell that asks for a yes.
 * @param onNotNow the first egg's other answer; null leaves it out
 * @param onIdea an answer to what it would like to make ([BuddyVerbs.idea])
 * @param question what the app wants to know, once the buddy has nothing else to say
 * @param onGarden goes to what waits for them in its garden. Null: there is no way there from here.
 * @param onActed a clip that plays once is over ([com.silencelen.huginn.data.BuddyKeeper.acted])
 * @param still nothing moves here: the first egg is simply there, and nobody brings it
 * @param attended false while this is on a screen nobody sits at: the first egg waits to be brought until somebody does
 * @param onCame somebody has seen the first egg brought ([com.silencelen.huginn.data.BuddyKeeper.came]), and [onBrought] that is over
 * @param tip how this shell lets words that did not fit be read whole ([Words])
 * @param menu the shell's own menu button, at the end of the name's row
 */
@Composable
fun BuddySection(
    state: BuddyState,
    nowMs: Long,
    playing: StateFlow<Boolean>,
    onPet: () -> Unit,
    onHatch: () -> Unit,
    onActed: (Long) -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = BUDDY_SIZE,
    out: Boolean = false,
    talks: Boolean = true,
    place: Modifier = Modifier,
    onNotNow: (() -> Unit)? = null,
    onIdea: (Boolean) -> Unit = {},
    question: BuddyQuestion? = null,
    onGarden: (() -> Unit)? = null,
    still: Boolean = false,
    attended: Boolean = true,
    onCame: () -> Unit = {},
    onBrought: () -> Unit = {},
    tip: @Composable (text: String, content: @Composable () -> Unit) -> Unit = { _, content -> content() },
    menu: @Composable () -> Unit = {},
) {
    val view = state.view ?: return
    val sheet = state.atHome ?: return
    val opening = state.opening != null
    val buddy = view.buddy?.takeIf { !opening }
    // Until it has come its place is empty, and nothing is said of it.
    val brings = broughtHere(state, still, onCame, onBrought, attended)
    val keyboard = remember { MutableInteractionSource() }
    val focused by keyboard.collectIsFocusedAsState()

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val roomForTwo = maxWidth >= ROOM_FOR_TWO
        Row(
            // Room for a line of two rows, so that speaking does not move what is above.
            Modifier.fillMaxWidth().heightIn(min = size + Scale.s8).padding(horizontal = Scale.s12).testTag(BUDDY_SECTION_TAG),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                Modifier
                    // A press is answered by the buddy itself; a keyboard has to see where it is.
                    .then(if (focused) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(Scale.radiusCard)) else Modifier)
                    .standing(size)
                    .then(if (brings != null) Modifier else Modifier.semantics { contentDescription = if (opening) BuddyWords.HATCHING else BuddyWords.picture(view, out) })
                    .then(if (buddy == null) Modifier else Modifier.pressable(if (out) "Call ${buddy.name} home" else "Pet ${buddy.name}", keyboard, onPet).testTag("$BUDDY_SECTION_TAG.pet"))
                    .then(place),
            ) {
                if (out || brings != null) Spacer(Modifier.size(spriteSize(sheet, size)))
                else BuddyFigure(state, if (buddy != null) BuddyClips.NOW else BuddyClips.WAITING, playing, onActed, size = size)
            }
            // An old buddy's egg waits beside it, or rests, and says until when.
            if (buddy != null && roomForTwo) state.egg?.let { egg ->
                val words = listOfNotNull(BuddyWords.egg(view), BuddyWords.hatches(view, nowMs, localTimeFormat(nowMs))).joinToString(". ")
                val beside = Modifier.standing(size / 2).semantics { contentDescription = words }.testTag("$BUDDY_SECTION_TAG.egg")
                tip(if (view.canHatch) "" else words) { BuddySprite(egg, BuddyClips.WAITING, beside, size = size / 2, playing = playing) }
            }
            Column(
                Modifier.weight(1f).padding(start = Scale.s8, top = Scale.s8, bottom = Scale.s8),
                verticalArrangement = Arrangement.spacedBy(Scale.s4),
            ) {
                if (brings != null) {
                    // Nothing yet.
                } else if (opening) {
                    Text(BuddyWords.HATCHING, style = MaterialTheme.typography.titleSmall)
                } else if (buddy == null) {
                    Text(BuddyWords.EGG_WAITS, style = MaterialTheme.typography.titleSmall)
                    Answers("Hatch it" to onHatch, onNotNow?.let { "Not now" to it }, "hatch")
                } else {
                    val news = if (talks) BuddyWords.said(view, nowMs)?.text else null
                    // What it asks stays there until it is answered, under whatever is news. Its egg comes first.
                    val asks = state.asks?.takeIf { talks && !view.canHatch && (news == null || news == it.text) }
                    val said = news ?: asks?.text
                    val wants = question?.takeIf { said == null && talks && !view.canHatch }
                    val making = BuddyWords.treat(view.treat, nowMs)
                    val quiet = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
                    said?.let { SpeechBubble(it, rows = if (asks != null) ASKED_ROWS else if (view.canHatch) SAID_ROWS_OVER_EGG else SAID_ROWS, tip = tip) }
                    if (asks != null) meant(asks.seq).let { meant -> Answers("Go on" to { if (meant()) onIdea(true) }, "Not now" to { if (meant()) onIdea(false) }, "idea") }
                    if (wants != null) {
                        SpeechBubble(wants.words, rows = ASKED_ROWS, tip = tip)
                        meant(wants.words).let { meant -> Answers("Yes" to { if (meant()) wants.onAnswer(true) }, "No" to { if (meant()) wants.onAnswer(false) }, "question") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Words(buddy.name, "name", MaterialTheme.typography.titleSmall, rows = 1, tip = tip)
                            // With something to say and an egg to hatch, how it feels gives up its row to them. News does not.
                            if (said == null || !view.canHatch || making != null || buddy.mood?.sign != null) Words(
                                making ?: BuddyWords.state(buddy, view.outing, busy = view.busy), "state", quiet, rows = 2,
                                more = BuddyWords.treatWithReason(view.treat, nowMs), tip = tip,
                            )
                        }
                        menu()
                    }
                    if (onGarden != null) BuddyWords.waits(view)?.let { waits ->
                        TextButton(onGarden, Modifier.offset(x = (-12).dp).testTag("$BUDDY_SECTION_TAG.garden")) { Text(waits) }
                    }
                    if (view.canHatch) {
                        if (!roomForTwo) Text(BuddyWords.EGG_WAITS, style = quiet)
                        Answers("Hatch it" to onHatch, null, "hatch")
                    }
                }
            }
        }
        if (brings != null) RavenBrings(brings, sheet, size, Scale.s12 + spriteSize(sheet, size) / 2, playing, onCame, onBrought, Modifier.matchParentSize().testTag("$BUDDY_SECTION_TAG.raven"), attended)
    }
}

/** What Huginn brings the first egg with, while it is to be seen here. Where nothing moves that is over at once: whoever looks has their egg. */
@Composable
internal fun broughtHere(state: BuddyState, still: Boolean, onCame: () -> Unit, onBrought: () -> Unit, attended: Boolean = true): BuddyBrings? {
    val brings = state.brings ?: return null
    if (!still) return brings
    LaunchedEffect(brings, attended) { if (attended) { onCame(); onBrought() } }
    return null
}

/** A picture [size] wide, let down by its one empty row of 32, so that its feet are on the bottom edge. */
private fun Modifier.standing(size: Dp): Modifier = offset(y = size / 32)

/**
 * Hears that something here has the keyboard no longer, and says by the next frame who has it then: if that is `gone` it has
 * gone by itself, and nobody has taken the keyboard from it. Null: nobody asks.
 */
internal val LocalHeir = staticCompositionLocalOf<((gone: () -> Boolean) -> Unit)?> { null }

/**
 * Pressed by hand, or by a keyboard that has walked to it: while a screen is being touched there is none, and a
 * page that opens would hand it the focus nobody asked for. A press by hand leaves the
 * keyboard where it was: petting the buddy must not take it out of a message being written,
 * as a `clickable` does.
 *
 * @param what the press does, for a screen reader
 */
@Composable
internal fun Modifier.pressable(what: String, keyboard: MutableInteractionSource, onPress: () -> Unit): Modifier {
    val press by rememberUpdatedState(onPress)
    var down by remember { mutableStateOf(false) }
    val input = LocalInputModeManager.current
    val heir = LocalHeir.current
    val (had, gone) = remember { booleanArrayOf(false) to booleanArrayOf(false) }
    if (heir != null) DisposableEffect(heir) { onDispose { gone[0] = true; if (had[0]) heir { true } } }
    return semantics { role = Role.Button; onClick(what) { press(); true } }
        .pointerInput(Unit) { detectTapGestures { press() } }
        .onKeyEvent { e ->
            val key = e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.Spacebar
            if (key && down && e.type == KeyEventType.KeyUp) press()
            if (key) down = e.type == KeyEventType.KeyDown
            key
        }
        .onFocusChanged { if (had[0] && !it.isFocused) heir?.invoke { gone[0] }; had[0] = it.isFocused }
        .focusProperties { canFocus = input.inputMode != InputMode.Touch }
        .focusable(interactionSource = keyboard)
}

/** The same out in the open: a keyboard that has walked to it sees that by a frame in [ring]. */
@Composable
internal fun Modifier.pressable(what: String, ring: Color, onPress: () -> Unit): Modifier {
    val keyboard = remember { MutableInteractionSource() }
    val focused by keyboard.collectIsFocusedAsState()
    return then(if (focused && points()) Modifier.ringed(ring, Scale.radiusCard) else Modifier).pressable(what, keyboard, onPress)
}

/** A frame in [ring], and inside that one in a colour far from it: whatever it goes round, one of the two can be told from that. */
internal fun Modifier.ringed(ring: Color, radius: Dp): Modifier = RoundedCornerShape(radius).let { shape ->
    border(2.dp, ring, shape).border(3.5.dp, if (ring.luminance() < 0.5f) Color(0xFFFFFAF0) else Color(0xFF1D2A2A), shape)
}

/** A yes and a no, one under the other where the panel is too narrow for both. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answers(yes: Pair<String, () -> Unit>, no: Pair<String, () -> Unit>?, tag: String) {
    FlowRow(Modifier.offset(x = (-12).dp)) {
        TextButton(onClick = yes.second, modifier = Modifier.testTag("$BUDDY_SECTION_TAG.$tag")) { Text(yes.first, maxLines = 1) }
        if (no != null) {
            TextButton(onClick = no.second, modifier = Modifier.testTag("$BUDDY_SECTION_TAG.notNow")) { Text(no.first, maxLines = 1) }
        }
    }
}

/**
 * Words with room for [rows] rows of them.
 *
 * @param more the same with more to it than is shown, for whoever asks
 * @param tip wraps them, with all there is to read when that is more than is shown, and ""
 *   when it is not. A screen reader has all of it either way.
 */
@Composable
private fun Words(
    text: String,
    tag: String,
    style: TextStyle,
    rows: Int,
    modifier: Modifier = Modifier,
    more: String? = null,
    tip: @Composable (text: String, content: @Composable () -> Unit) -> Unit,
) {
    var cut by remember(text) { mutableStateOf(false) }
    tip(more ?: if (cut) text else "") {
        Text(
            text,
            style = style,
            maxLines = rows, overflow = TextOverflow.Ellipsis,
            onTextLayout = { cut = it.multiParagraph.didExceedMaxLines },
            modifier = modifier.then(if (more == null) Modifier else Modifier.semantics { contentDescription = more }).testTag("$BUDDY_SECTION_TAG.$tag"),
        )
    }
}

/** What it says, in a bubble whose tail is made of the buddy's own kind of pixel. [tip] as in [Words]. */
@Composable
fun SpeechBubble(
    text: String,
    modifier: Modifier = Modifier,
    rows: Int = SAID_ROWS,
    tip: @Composable (text: String, content: @Composable () -> Unit) -> Unit = { _, content -> content() },
) {
    val ground: Color = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(modifier.height(IntrinsicSize.Min)) {
        Canvas(Modifier.width(TAIL * 3).padding(top = Scale.s8).height(TAIL * 3)) {
            val p = TAIL.toPx()
            for (step in 0 until 3) drawRect(ground, Offset(p * (2 - step), p * step), Size(p * (step + 1), p))
        }
        Surface(color = ground, shape = RoundedCornerShape(Scale.radiusCard)) {
            Words(text, "said", MaterialTheme.typography.bodySmall, rows, Modifier.padding(horizontal = Scale.s8, vertical = 6.dp), tip = tip)
        }
    }
}

private val TAIL = 3.dp
