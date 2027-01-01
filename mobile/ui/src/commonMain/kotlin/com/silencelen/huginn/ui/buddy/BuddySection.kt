package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.BuddyBrings
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyMoodWords
import com.silencelen.huginn.ui.BuddyStance
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.system.Scale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

const val BUDDY_SECTION_TAG = "buddy"

/** Narrower than this there is no room for an old buddy's egg beside it. */
private val ROOM_FOR_TWO = 280.dp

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
 * @param onRead what it says has been before somebody for long enough to be read ([com.silencelen.huginn.data.BuddyKeeper.read])
 * @param rise what rises from it with a press: the keyboard goes back to the buddy after that, and how it is stands there meanwhile
 * @param notice what it tells in this window just now. That comes before all it has to say itself, whether it [talks] here or not
 * @param stance how it stands while it does something to be looked at for that, where the shell draws it. Null: it is in its place. Asked as that is placed and drawn.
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
    rise: BuddyRise? = null,
    onRead: (Long) -> Unit = {},
    notice: BuddyNotice? = null,
    stance: (() -> BuddyStance?)? = null,
) {
    val view = state.view ?: return
    val sheet = state.atHome ?: return
    val opening = state.opening != null
    val buddy = view.buddy?.takeIf { !opening }
    // Until it has come its place is empty, and nothing is said of it.
    val brings = broughtHere(state, still, onCame, onBrought, attended)
    ReadInTime(state.said(nowMs)?.takeIf { talks && buddy != null && it.text != view.idea?.text }, attended, onRead)
    val keyboard = remember { MutableInteractionSource() }
    val focused by keyboard.collectIsFocusedAsState()

    // Whoever points at it is told how it is.
    val hand = remember { MutableInteractionSource() }
    val pointed = hand.collectIsHoveredAsState().value || focused || rise?.there == true

    // Its feet are on the floor of this, and that is not the edge of the window.
    BoxWithConstraints(modifier.fillMaxWidth().then(if (rise == null) Modifier else Modifier.homeOf(rise)).padding(bottom = Scale.s8).hoverable(hand)) {
        // An old buddy's egg waits beside it, or rests, and says until when.
        val beside = state.egg?.takeIf { buddy != null && maxWidth >= ROOM_FOR_TWO }
        val (itsWide, eggWide) = spriteSize(sheet, size) to (beside?.let { spriteSize(it, size / 2) } ?: 0.dp)
        val whole = maxWidth - Scale.s12 * 2
        val wide = whole - itsWide - eggWide - Scale.s8
        val asked = (rise?.asking) != null
        val says = if (buddy == null) null else notice?.let { Spoken(it.title, more = it.words, notice = it) } ?: spoken(state, view, talks, nowMs, question, onIdea)
        val lines = if (buddy == null) null else {
            val making = BuddyWords.treat(view.treat, nowMs)
            // With something to say and an egg to hatch, how it feels gives up its row to them. News does not.
            val quiet = says != null && beside != null && view.canHatch && making == null && buddy.mood?.sign == null
            sectionLines(buddy, view, nowMs, pointed, rise?.told, little = says != null || view.canHatch, quiet = quiet, eggWaits = view.canHatch && beside == null)
        }
        val air = (itsWide / sheet.size) * remember(sheet) { ((sheet.extent(BuddyClips.NOW)?.top ?: 0) - 1).coerceAtLeast(0) }
        val waits = if (onGarden == null || buddy == null) null else BuddyWords.waits(view)
        val plan = lines?.let { fitted(it, says, buttons = listOf(view.canHatch, waits != null).count { on -> on }, wide, whole, air) }
        // With its feet somewhere else the bubble goes along, and what stands in its way is not to be seen meanwhile.
        val along = { stance?.invoke()?.along ?: 0f }
        val left = { (1 - along() * 3).coerceIn(0f, 1f) }
        SectionPlaces(
            Modifier.fillMaxWidth().heightIn(min = size + Scale.s8).padding(horizontal = Scale.s12).testTag(BUDDY_SECTION_TAG), over = plan?.over == true, air = air, along = along,
            figure = {
                Box(
                    Modifier
                        // A press is answered by the buddy itself; a keyboard has to see where it is.
                        .then(if (focused) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(Scale.radiusCard)) else Modifier)
                        .standing(size)
                        .then(if (rise == null) Modifier else Modifier.risesFrom(rise))
                        .then(if (brings != null) Modifier else Modifier.semantics { contentDescription = if (opening) BuddyWords.HATCHING else BuddyWords.picture(view, out) })
                        .then(if (buddy == null) Modifier else Modifier.pressable(notice?.title ?: if (out) "Call ${buddy.name} home" else "Pet ${buddy.name}", keyboard, onPet).testTag("$BUDDY_SECTION_TAG.pet"))
                        .then(place),
                ) {
                    if (out || brings != null || stance != null) Spacer(Modifier.size(itsWide))
                    else BuddyFigure(state, if (buddy != null) BuddyClips.NOW else BuddyClips.WAITING, playing, onActed, size = size)
                }
            },
            egg = {
                if (beside != null) {
                    val words = listOfNotNull(BuddyWords.egg(view), BuddyWords.hatches(view, nowMs, localTimeFormat(nowMs))).joinToString(". ")
                    val its = Modifier.standing(size / 2).semantics { contentDescription = words }.testTag("$BUDDY_SECTION_TAG.egg")
                    tip(if (view.canHatch) "" else words) { BuddySprite(beside, BuddyClips.WAITING, its, size = size / 2, playing = playing) }
                }
            },
            bubble = {
                // One bubble at a time: while something is asked over its head its own words wait, and their room is kept.
                if (says != null) SpeechBubble(
                    says.text, (if (asked) Modifier.layout { it, room -> it.measure(room).run { layout(width, height) { } } } else Modifier).then(says.notice?.let { Modifier.opens(it) } ?: Modifier),
                    over = plan?.over == true, named = says.notice != null, gone = { stance?.invoke()?.gone?.dp ?: 0.dp }, along = along,
                ) { says.more?.let { Text(it, style = MaterialTheme.typography.bodySmall.copy(color = SAID_INK), maxLines = NOTICE_LINES, overflow = TextOverflow.Ellipsis) }; says.answers() }
            },
        ) {
            Column(Modifier.fillMaxWidth().then(if (stance == null) Modifier else Modifier.graphicsLayer { alpha = left() }.pressedWhile { left() > 0f }), verticalArrangement = Arrangement.spacedBy(Scale.s4)) {
                if (brings != null) {
                    // Nothing yet.
                } else if (opening) {
                    Text(BuddyWords.HATCHING, style = MaterialTheme.typography.titleSmall)
                } else if (buddy == null) {
                    Text(BuddyWords.EGG_WAITS, style = MaterialTheme.typography.titleSmall)
                    Answers("Hatch it" to onHatch, onNotNow?.let { "Not now" to it }, "hatch")
                } else if (plan != null) {
                    plan.Shown(BuddyWords.treatWithReason(view.treat, nowMs), tip)
                    if (onGarden != null && waits != null) {
                        TextButton(onGarden, Modifier.offset(x = (-12).dp).testTag("$BUDDY_SECTION_TAG.garden")) { Text(waits) }
                    }
                    if (view.canHatch) Answers("Hatch it" to onHatch, null, "hatch")
                }
            }
        }
        if (brings != null) RavenBrings(brings, sheet, size, Scale.s12 + spriteSize(sheet, size) / 2, playing, onCame, onBrought, Modifier.matchParentSize().testTag("$BUDDY_SECTION_TAG.raven"), attended)
    }
}

/** Where all of that is: the buddy with its egg beside it, the words at the right of them, and what it says over those, or [over] all of it as far down as there is [air] over its head. */
@Composable
private fun SectionPlaces(modifier: Modifier, over: Boolean, air: Dp, along: () -> Float, figure: @Composable () -> Unit, egg: @Composable () -> Unit, bubble: @Composable () -> Unit, words: @Composable () -> Unit) =
    Layout(listOf(figure, egg, bubble, words), modifier) { (figures, eggs, bubbles, texts), room ->
        val pad = Scale.s8.roundToPx()
        val itself = figures.first().measure(Constraints())
        val its = eggs.firstOrNull()?.measure(Constraints())
        val left = itself.width + (its?.width ?: 0) + pad
        val wide = (room.maxWidth - left).coerceAtLeast(0)
        val beside = texts.first().measure(Constraints.fixedWidth(wide))
        val said = bubbles.firstOrNull()?.measure(Constraints(maxWidth = if (over) room.maxWidth else wide))
        val high = pad * 2 + beside.height + if (over || said == null) 0 else said.height + Scale.s4.roundToPx()
        val row = maxOf(room.minHeight, itself.height, high)
        val all = if (over && said != null) said.height + row - air.roundToPx().coerceIn(0, row - high) else row
        layout(room.maxWidth, all) {
            itself.place(0, all - itself.height)
            its?.place(itself.width, all - its.height)
            beside.place(left, all - pad - beside.height)
            if (over) said?.place((along() * (room.maxWidth - said.width)).roundToInt(), 0, zIndex = 1f) else said?.place(left, all - high + pad)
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

/** The keys that press what has the keyboard. */
private val KeyEvent.presses: Boolean get() = key == Key.Enter || key == Key.NumPadEnter || key == Key.Spacebar

/** What is in here hears of no press that begins while it is not [there], by hand or by a keyboard. */
@Composable
private fun Modifier.pressedWhile(there: () -> Boolean): Modifier {
    val now by rememberUpdatedState(there)
    return onPreviewKeyEvent { it.presses && it.type == KeyEventType.KeyDown && !now() }.pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (it.changedToDown() && !now()) it.consume() } }
    }
}

/** A picture [size] wide, let down by its one empty row of 32, so that its feet are on the bottom edge. */
private fun Modifier.standing(size: Dp): Modifier = offset(y = size / 32)

/**
 * Hears that something here has the keyboard no longer, and says by the next frame who has it then: if that is `gone` it has
 * gone by itself, and nobody has taken the keyboard from it. Null: nobody asks.
 */
internal val LocalHeir = staticCompositionLocalOf<((gone: () -> Boolean) -> Unit)?> { null }

/** The same by hand and by any other way: see below. */
@Composable
internal fun Modifier.pressable(what: String, keyboard: MutableInteractionSource, onPress: () -> Unit): Modifier = pressable(what, keyboard, null, onPress)

/**
 * Pressed by hand, or by a keyboard that has walked to it: while a screen is being touched there is none, and a
 * page that opens would hand it the focus nobody asked for. A press by hand leaves the
 * keyboard where it was: petting the buddy must not take it out of a message being written,
 * as a `clickable` does.
 *
 * @param what the press does, for a screen reader
 * @param onTap what a press by hand does, where that is something else
 * @param behind whatever lies under this hears of the finger as well, and comes first: a press is this one's where nobody else has taken it
 */
@Composable
internal fun Modifier.pressable(what: String, keyboard: MutableInteractionSource, onTap: (() -> Unit)?, onPress: () -> Unit, behind: Boolean = false): Modifier {
    val press by rememberUpdatedState(onPress)
    val tap by rememberUpdatedState(onTap)
    var down by remember { mutableStateOf(false) }
    val input = LocalInputModeManager.current
    val heir = LocalHeir.current
    // Nobody goes to something with the keyboard that is behind what they have before them.
    val lens = LocalGardenLens.current
    val (had, gone) = remember { booleanArrayOf(false) to booleanArrayOf(false) }
    if (heir != null) DisposableEffect(heir) { onDispose { gone[0] = true; if (had[0]) heir { true } } }
    return semantics { role = Role.Button; onClick(what) { press(); true } }
        .letsThrough(behind)
        .pointerInput(behind) {
            // By the last pass everybody has said what is theirs.
            if (behind) awaitEachGesture {
                var free = !awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final).isConsumed
                while (free) {
                    val now = awaitPointerEvent(PointerEventPass.Final).changes
                    if (now.all { it.changedToUp() }) { (tap ?: press)(); break }
                    free = now.none { it.isConsumed || it.isOutOfBounds(size, extendedTouchPadding) }
                }
            } else detectTapGestures(onPress = { at ->
                val on = PressInteraction.Press(at)
                keyboard.emit(on)
                keyboard.emit(if (tryAwaitRelease()) PressInteraction.Release(on) else PressInteraction.Cancel(on))
            }) { (tap ?: press)() }
        }
        .onKeyEvent { e ->
            val key = e.presses
            if (key && down && e.type == KeyEventType.KeyUp) press()
            if (key) down = e.type == KeyEventType.KeyDown
            key
        }
        .onFocusChanged { if (had[0] && !it.isFocused) heir?.invoke { gone[0] }; had[0] = it.isFocused }
        .focusProperties { canFocus = input.inputMode != InputMode.Touch && lens?.dark != true }
        .focusable(interactionSource = keyboard)
}

/** The same out in the open: a keyboard that has walked to it sees that by a frame in [ring]. */
@Composable
internal fun Modifier.pressable(what: String, ring: Color, onPress: () -> Unit): Modifier = pressable(what, ring, behind = false, onPress)

@Composable
internal fun Modifier.pressable(what: String, ring: Color, behind: Boolean, onPress: () -> Unit): Modifier {
    val keyboard = remember { MutableInteractionSource() }
    val focused by keyboard.collectIsFocusedAsState()
    return then(if (focused && points()) Modifier.ringed(ring, Scale.radiusCard) else Modifier).pressable(what, keyboard, null, onPress, behind)
}

/**
 * Whatever lies under this hears of a finger here as well, if [so].
 *
 * ⚠ BOTH what is pressed and the outermost box round it, up to where that lies beside the other thing, have to say so: the Compose of a phone asks
 * that box, and the one of a desktop whatever the finger has reached. And neither hears it of the first modifier of a layout.
 */
internal fun Modifier.letsThrough(so: Boolean): Modifier = if (so) this then LetsThrough else this

private object LetsThrough : ModifierNodeElement<LetsThroughNode>() {
    override fun create() = LetsThroughNode()
    override fun update(node: LetsThroughNode) = Unit
    override fun hashCode() = 0
    override fun equals(other: Any?) = other === this
}

private class LetsThroughNode : Modifier.Node(), PointerInputModifierNode {
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = Unit
    override fun onCancelPointerInput() = Unit
    override fun sharePointerInputWithSiblings() = true
}

/** A frame in [ring], and inside that one in a colour far from it: whatever it goes round, one of the two can be told from that. */
internal fun Modifier.ringed(ring: Color, radius: Dp): Modifier = RoundedCornerShape(radius).let { shape ->
    border(2.dp, ring, shape).border(3.5.dp, if (ring.luminance() < 0.5f) Color(0xFFFFFAF0) else Color(0xFF1D2A2A), shape)
}

/** A yes and a no, for all to see what they are, and one under the other where the panel is too narrow for both. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answers(yes: Pair<String, () -> Unit>, no: Pair<String, () -> Unit>?, tag: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Scale.s8)) {
        SaidButton(yes.first, "$BUDDY_SECTION_TAG.$tag", first = true, snug = true, onPress = yes.second)
        if (no != null) SaidButton(no.first, "$BUDDY_SECTION_TAG.notNow", first = false, snug = true, onPress = no.second)
    }
}

/**
 * What it says, in a round bubble whose tail points at its head, and with [answers] to that in there with it. It stands beside the buddy, or [over] it.
 *
 * @param named it begins with a name, and that is easy to find
 * @param gone the buddy has come so far from its place, and the bubble over it is [along] as much of its own way, from one end of the section to the other
 */
@Composable
fun SpeechBubble(text: String, modifier: Modifier = Modifier, over: Boolean = false, named: Boolean = false, gone: () -> Dp = { 0.dp }, along: () -> Float = { 0f }, answers: @Composable () -> Unit = {}) {
    val edge = MaterialTheme.colorScheme.outlineVariant
    var beside by remember { mutableIntStateOf(0) }
    Column(
        modifier.layout { it, room -> it.measure(room).run { beside = room.maxWidth - width; layout(width, height) { place(0, 0) } } }.drawBehind {
            val high = if (over) size.height - TAIL.toPx() else size.height
            val left = if (over) 0f else TAIL.toPx()
            val tail = Path().apply {
                if (over) {
                    // Its head is under this, a little to the left.
                    val x = (HEAD.toPx() + gone().toPx() - along() * beside).coerceIn(20.dp.toPx(), maxOf(20.dp.toPx(), size.width - 30.dp.toPx()))
                    moveTo(x - 4.dp.toPx(), high - 6.dp.toPx())
                    quadraticTo(x - 2.dp.toPx(), high + 4.dp.toPx(), x - 5.dp.toPx(), size.height - 0.5f)
                    quadraticTo(x + 8.dp.toPx(), high + 5.dp.toPx(), x + 13.dp.toPx(), high - 6.dp.toPx())
                } else {
                    // It is beside it, and the head is where this ends below.
                    val foot = size.height - 8.dp.toPx()
                    moveTo(left + 14.dp.toPx(), foot - 16.dp.toPx())
                    quadraticTo(left * 0.9f, foot - 7.dp.toPx(), 1f, foot + 2.dp.toPx())
                    quadraticTo(left * 0.9f, foot + 5.dp.toPx(), left + 18.dp.toPx(), foot + 2.dp.toPx())
                }
                close()
            }
            val round = 16.dp.toPx().coerceAtMost(high / 2)
            val all = Path().apply { op(Path().apply { addRoundRect(RoundRect(left, 0f, size.width, high, round, round)) }, tail, PathOperation.Union) }
            drawPath(all, SAID_PAPER)
            drawPath(all, edge, style = Stroke(1.dp.toPx()))
        }.padding(start = if (over) 0.dp else TAIL, bottom = if (over) TAIL else 0.dp).padding(horizontal = SAID_SIDE, vertical = Scale.s8),
    ) {
        Text(
            text, style = MaterialTheme.typography.bodySmall.let { if (named) it.merge(NAMED) else it }.copy(color = SAID_INK), modifier = Modifier.testTag("$BUDDY_SECTION_TAG.said"),
            maxLines = if (named) NOTICE_LINES else Int.MAX_VALUE, overflow = if (named) TextOverflow.Ellipsis else TextOverflow.Clip,
        )
        answers()
    }
}

/** From the left end of one that is over it to its head. */
private val HEAD = 48.dp
private val SAID_SIDE = Scale.s12
private val TAIL = 9.dp

// ------------------------------------------------------------ what there is room for

/** Something it says or asks, or that the app asks for it, and the two [replies] to that. Or a [notice], with [more] to it than its title. */
private class Spoken(val text: String, val replies: List<String> = emptyList(), val more: String? = null, val notice: BuddyNotice? = null, val answers: @Composable () -> Unit = {})

/**
 * What the buddy tells in this window, as it does on the desktop for whoever is at something else: [title], and under that some [words]: what the news is, or who else waits.
 *
 * @param onOpen a press on that, which is what one on the buddy itself is for meanwhile
 * @param onReads the pointer is on it, or is not any more
 */
class BuddyNotice(val title: String, val words: String?, val onOpen: () -> Unit, val onReads: (Boolean) -> Unit)

/** A press on all of it goes where that is. */
@Composable
private fun Modifier.opens(notice: BuddyNotice): Modifier {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val reads by rememberUpdatedState(notice.onReads)
    if (pointed) DisposableEffect(Unit) { reads(true); onDispose { reads(false) } }
    return hoverable(hand).pointerHoverIcon(PointerIcon.Hand).pressable(notice.title, hand, notice.onOpen).testTag("$BUDDY_SECTION_TAG.notice")
}

/** No more rows than this of a name or of news: all of it is where a press goes. */
private const val NOTICE_LINES = 2

@Composable
private fun spoken(state: BuddyState, view: BuddyView, talks: Boolean, nowMs: Long, question: BuddyQuestion?, onIdea: (Boolean) -> Unit): Spoken? {
    if (!talks) return null
    val news = state.said(nowMs)?.text
    // What it asks stays there until it is answered, under whatever is news. Its egg comes first.
    val asks = state.asks?.takeIf { !view.canHatch && (news == null || news == it.text) }
    if (asks != null) return Spoken(asks.text, listOf("Go on", "Not now")) {
        meant(asks.seq).let { meant -> Answers("Go on" to { if (meant()) onIdea(true) }, "Not now" to { if (meant()) onIdea(false) }, "idea") }
    }
    if (news != null) return Spoken(news)
    return question?.takeIf { !view.canHatch }?.let { wants ->
        Spoken(wants.words, listOf("Yes", "No")) { meant(wants.words).let { meant -> Answers("Yes" to { if (meant()) wants.onAnswer(true) }, "No" to { if (meant()) wants.onAnswer(false) }, "question") } }
    }
}

/** Its [name], alone or with how it is, and the [line] under that. */
private data class Two(val name: String, val line: String?)

/** What stands beside it now ([shown]), what does while nobody points at it and while somebody does, and the least that has to: each from all there is to say to the fewest words for it. */
private class SectionLines(val shown: List<Two>, val rests: List<Two>, val told: List<Two>, val little: Boolean, val quiet: Boolean, val least: List<Two>)

/**
 * @param whyNot what the last press on one of its bubbles has been answered with
 * @param little there is something else beside it, and less room
 * @param quiet it has nothing under its name unless somebody asks
 * @param eggWaits there is no room for the picture of its egg: that there is one is said, unless somebody waits for them
 */
private fun sectionLines(buddy: Buddy, view: BuddyView, nowMs: Long, pointed: Boolean, whyNot: String?, little: Boolean, quiet: Boolean, eggWaits: Boolean): SectionLines {
    val feels = BuddyMoodWords.of(buddy, view.outing, view.busy)
    val making = listOfNotNull(BuddyWords.treat(view.treat, nowMs), BuddyWords.treatInBrief(view.treat, nowMs)).distinct()
    val egg = BuddyWords.EGG_WAITS.takeIf { eggWaits && buddy.mood?.sign == null }
    val rests = making.ifEmpty { if (egg != null) listOf(egg) else if (quiet) emptyList() else BuddyWords.rests(view) }.map { Two(buddy.name, it) } + Two(buddy.name, null)
    val left = BuddyWords.left(buddy.mood).takeIf { !little }
    // Where there is no room for all of it why it is so goes first, and then the longer words for where it is and what it does.
    val told = when {
        making.isNotEmpty() -> making.flatMap { listOf(Two(feels.how, it), Two(feels.brief, it)) } + Two(feels.brief, null)
        quiet -> listOf(Two(feels.how, null), Two(feels.brief, null))
        else -> listOf(Two(feels.how, listOfNotNull(feels.why, left).joinToString(" ").ifEmpty { null }), Two(feels.how, feels.why ?: left), Two(feels.how, null), Two(feels.brief, feels.why ?: left), Two(feels.brief, null))
    }.distinct()
    val shown = if (whyNot != null) listOf(Two(feels.how, whyNot), Two(feels.brief, whyNot), Two(buddy.name, whyNot)) else if (pointed) told else rests
    return SectionLines(shown, rests, told, little, quiet, listOfNotNull(Two(feels.brief, null), egg?.let { Two(buddy.name, it) }))
}

/** How that is put there: [it] in letters so large, [down] from the top of the [room] it has. [all] is what there is to say when there is more to it. */
private class SectionPlan(val over: Boolean, val it: Two, val large: Float, val room: Dp, val down: Dp, val all: Two?, val name: TextStyle, val line: TextStyle) {
    @Composable
    fun Shown(more: String?, tip: @Composable (text: String, content: @Composable () -> Unit) -> Unit) {
        val whole = more ?: all?.let { listOfNotNull(it.name.takeIf { name -> name != this.it.name }, it.line).joinToString(". ") }
        Box(Modifier.fillMaxWidth().height(room).padding(top = down)) {
            tip(whole.orEmpty()) {
                Column(Modifier.fillMaxWidth()) {
                    Text(it.name, style = name.sized(large), modifier = Modifier.testTag("$BUDDY_SECTION_TAG.name"))
                    it.line?.let { Text(it, style = line.sized(large), modifier = (if (whole == null) Modifier else Modifier.semantics { contentDescription = more ?: all?.line ?: it }).testTag("$BUDDY_SECTION_TAG.state")) }
                }
            }
        }
    }
}

private fun TextStyle.sized(large: Float) = if (large == 1f) this else copy(fontSize = fontSize * large, lineHeight = lineHeight * large)

/**
 * Finds what there is room for. The section is as high in a wide list as in a narrow one, and as high while somebody points at it: only
 * what it says makes it higher. Where that does not go beside it, it goes over it, as wide as all of this is.
 *
 * @param buttons so many are under the words, which then have less room
 * @param wide so wide is what stands beside it, and [whole] all of the section
 * @param air so much over its head is free for the bubble there
 */
@Composable
private fun fitted(of: SectionLines, says: Spoken?, buttons: Int, wide: Dp, whole: Dp, air: Dp): SectionPlan {
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val density = LocalDensity.current
    val name = MaterialTheme.typography.titleSmall
    val line = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val label = MaterialTheme.typography.labelLarge
    return remember(of.shown, of.rests, of.told, of.least, says?.text, says?.replies, says?.more, says?.notice != null, buttons, wide, whole, air, density, name, line) {
        with(density) {
            fun high(words: String, style: TextStyle, within: Dp, most: Int = Int.MAX_VALUE): Dp =
                measurer.measure(words, style, TextOverflow.Ellipsis, maxLines = most, constraints = Constraints(maxWidth = within.roundToPx().coerceAtLeast(1))).size.height.toDp()
            fun high(it: Two, large: Float = 1f): Dp = high(it.name, name.sized(large), wide) + (it.line?.let { high(it, line.sized(large), wide) } ?: 0.dp)
            fun bubble(within: Dp): Dp {
                val room = within - SAID_SIDE * 2
                if (says!!.notice != null) return high(says.text, line.merge(NAMED), room, NOTICE_LINES) + (says.more?.let { high(it, line, room, NOTICE_LINES) } ?: 0.dp) + Scale.s8 * 2
                val answers = says.replies.map { measurer.measure(it, label).size.width.toDp() + Scale.s12 * 2 }
                val rows = if (answers.isEmpty()) 0 else if (answers.reduce { a, b -> a + b } + Scale.s8 <= room) 1 else answers.size
                return high(says.text, line, room) + Scale.s8 * 2 + 48.dp * rows
            }
            val (row, small) = name.lineHeight.toDp() to line.lineHeight.toDp()
            val least = of.least.maxOf { high(it) }
            val button = (48.dp + Scale.s4) * buttons
            val quiet = if (buttons > 0) row + small else row * 2 + small * 3
            val spoken = maxOf(if (of.quiet) row else row + small, least)
            // How high all of it would be, with the bubble beside the buddy and over it.
            val beside = if (says == null) 0.dp else Scale.s8 * 2 + bubble(wide - TAIL) + Scale.s4 + spoken + button
            val above = if (says == null) 0.dp else {
                val words = Scale.s8 * 2 + maxOf(spoken, if (of.quiet) row else row + small * 2) + button
                bubble(whole) + TAIL + maxOf(FIGURE_ROOM, words) - minOf(air, maxOf(FIGURE_ROOM, words) - words).coerceAtLeast(0.dp)
            }
            val over = says != null && (says.notice != null || beside > FIGURE_ROOM && above < beside)
            var room = if (says == null) maxOf(quiet, least) else if (over) maxOf(spoken, if (of.quiet) row else row + small * 2) else spoken
            fun fit(all: List<Two>): Pair<Two, Float> {
                all.firstOrNull { high(it) <= room }?.let { return it to 1f }
                val last = all.last()
                return last to (LETTERS.firstOrNull { high(last, it) <= room } ?: LETTERS.last())
            }
            val (shown, large) = fit(of.shown)
            val both = listOf(fit(of.rests), fit(of.told)).maxOf { (it, large) -> high(it, large) }
            room = maxOf(room, both, high(shown, large))
            SectionPlan(over, shown, large, room, minOf(room - both, room - high(shown, large)), of.shown.first().takeIf { it != shown }, name, line)
        }
    }
}

/** Where even the fewest words do not fit they are written smaller, down to this. */
private val LETTERS = listOf(0.95f, 0.9f, 0.85f, 0.8f, 0.75f, 0.7f)
private val FIGURE_ROOM = BUDDY_SIZE + Scale.s8
