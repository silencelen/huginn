package com.silencelen.huginn.desktop.ui.common

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.ui.text.TextRange
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.Composer
import com.silencelen.huginn.desktop.ComposerLayout
import com.silencelen.huginn.desktop.ControlSeg
import com.silencelen.huginn.desktop.Verb
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.system.shellTint
import com.silencelen.huginn.ui.system.focusMark
import com.silencelen.huginn.desktop.Early
import com.silencelen.huginn.desktop.KeyboardWish
import com.silencelen.huginn.desktop.clipboardWords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState

/**
 * The frame both composers are drawn in: the chat's and the session's.
 *
 * LAYOUT C, chosen by the owner from a width mockup. The box is ONE LINE tall
 * until its text needs more (up to [Composer.fieldMaxHeight]); the paperclip
 * sits INSIDE it at the left (centred while the box is one line, top left once it
 * grows, the owner's own rule, see [Composer.attachAnchor]); Interrupt and Send
 * are one combined control to the right of the box. The control's words become
 * icons below [ComposerLayout.COMPACT_BELOW_DP] of composer width, and below
 * [ComposerLayout.INTERRUPT_INSIDE_BELOW_DP] Interrupt moves inside the box too,
 * leaving only Send outside. What each segment is, and when, is
 * [Composer.controls], pure and tested; this file only draws that plan.
 *
 * The field is a plain BasicTextField in a bordered Row, as the phone's composer
 * is, because Material's OutlinedTextField is 56dp tall at minimum and cannot hold
 * a clip at its edge. The phone composer lives in the shared ui module and is not
 * touched.
 *
 * ONE composable for both views, because the two composers have drifted once.
 * The caller keeps the keyboard (Enter, Shift+Enter, Tab, paste) in [fieldModifier].
 */
@Composable
fun ComposerFrame(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: (ComposerLayout) -> String,
    attach: @Composable () -> Unit,
    interruptLabel: String,
    showInterrupt: Boolean,
    onInterrupt: () -> Unit,
    canSend: Boolean,
    onSend: () -> Unit,
    fieldModifier: Modifier = Modifier,
    isError: Boolean = false,
    /** Whose box is to have the keyboard. It is this one's turn when that says [wishKey]. */
    wish: KeyboardWish? = null,
    wishKey: String = "",
    /** What the box holds by now, which may not have been drawn yet. */
    held: () -> String = { value.text },
    /** Makes that all that it holds. [onValueChange] is for what the field itself says, which knows only what has been drawn. */
    puts: (String) -> Unit = { onValueChange(TextFieldValue(it, TextRange(it.length))) },
    /** Pastes what the clipboard holds and is no text: a picture, a file. False when it holds none. */
    onPaste: () -> Boolean = { false },
) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val turn = wish != null && wish.of.collectAsState().value == wishKey
    val now by rememberUpdatedState(value)
    val says by rememberUpdatedState(puts)
    val send by rememberUpdatedState(onSend)
    val paste by rememberUpdatedState(onPaste)
    val holds by rememberUpdatedState(held)
    DisposableEffect(wish, wishKey) { onDispose { wish?.drawn?.run { if (box == wishKey) box = null } } }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // In here, for the field is made with this and not before, and once more should it not be there yet.
        LaunchedEffect(turn) {
            if (!turn || wish == null) return@LaunchedEffect
            if (wish.elsewhere) { wish.done(wishKey); return@LaunchedEffect }
            while (runCatching { focus.requestFocus() }.isFailure) withFrameNanos { }
            // Keys go to the field only once it has been drawn with all of them: the next one would write over what it does not show yet. And
            // what has been sent may be drawn once more before it goes, so twice in a row. Not for ever, and not by the drawings alone: a
            // computer that has stood still makes sixty of them in no time. Where a message comes back meanwhile, the box holds something
            // else from then on, and is drawn with it again and again. What has just been sent is not.
            suspend fun shows(text: String) {
                val end = System.nanoTime() + SHOWS_MS * 1_000_000; var n = 0; var calm = 0; var other = 0
                while (n++ < 60 || System.nanoTime() < end) {
                    withFrameNanos { }
                    calm = if (now.text == text) calm + 1 else 0
                    other = if (calm == 0 && now.text == holds()) other + 1 else 0
                    if (calm == 2 || other == OTHER) return
                }
            }
            // What was in it before has not been seen by whoever pressed Enter then: it is not sent along.
            val before = holds().isNotEmpty(); var line = false
            while (true) {
                val typed = wish.ahead.takes(wishKey) ?: break
                var text = holds()
                if (typed.isNotEmpty()) { text += if (line && holds().isNotEmpty()) "\n$typed" else typed; says(text); line = false }
                when (wish.ahead.next()) {
                    // What comes after it is a line of its own, also where the message has come back by then because it was refused.
                    Early.Then.SEND -> { line = true; if (!before) { send(); text = "" } }
                    Early.Then.PASTE -> if (paste()) text = holds() else { text += withContext(Dispatchers.IO) { clipboardWords() }.orEmpty(); says(text) }
                    Early.Then.ERASE -> if (text.isNotEmpty()) { text = text.dropLast(Character.charCount(text.codePointBefore(text.length))); says(text) }
                    null -> Unit
                }
                shows(text)
            }
            wish.done(wishKey)
        }
        val layout = ComposerLayout.of(maxWidth.value)
        val plan = Composer.controls(layout, showInterrupt, canSend)
        val cap = Composer.fieldMaxHeight(maxHeight.value).dp
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // CAP BEFORE FILL (the weight hands down a fixed width).
            ComposerBox(
                value, onValueChange, placeholder(layout), attach, plan.inBox,
                interruptLabel, onInterrupt, isError, cap, layout,
                Modifier.widthIn(max = Composer.FIELD_MAX_WIDTH_DP.dp).weight(1f),
                Modifier.onFocusChanged { at -> wish?.drawn?.run { if (at.isFocused) box = wishKey else if (box == wishKey) box = null } }.then(fieldModifier), focus, held,
            )
            ControlPill(plan.pill, plan.outside, interruptLabel, onInterrupt, onSend)
        }
    }
}

/** So long at least a box is given to show what it holds. */
private const val SHOWS_MS = 1_000L
/** So many drawings in a row with something else than was put there: that is what it holds now. */
private const val OTHER = 10

@Composable
private fun ComposerBox(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    attach: @Composable () -> Unit,
    inBox: List<ControlSeg>,
    interruptLabel: String,
    onInterrupt: () -> Unit,
    isError: Boolean,
    cap: androidx.compose.ui.unit.Dp,
    layout: ComposerLayout,
    modifier: Modifier,
    fieldModifier: Modifier,
    focus: androidx.compose.ui.focus.FocusRequester,
    held: () -> String,
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val density = LocalDensity.current
    var lines by remember { mutableIntStateOf(1) }
    var rowOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var fieldRect by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    val latest = androidx.compose.runtime.rememberUpdatedState(held)
    val latestChange = androidx.compose.runtime.rememberUpdatedState(onValueChange)
    var boxDp by remember { mutableStateOf(Composer.FIELD_MIN_DP) }
    val edge = when {
        isError -> shellTint()
        focused -> scheme.primary
        else -> scheme.outline
    }
    // Both edge controls take the SAME offset: centred on one line, top left grown.
    val top = Composer.attachTop(boxDp, lines).dp
    Row(
        modifier
            .heightIn(min = Composer.FIELD_MIN_DP.dp, max = cap)
            .onSizeChanged { boxDp = with(density) { it.height.toDp().value } }
            // A click anywhere in the box that no control took (padding, the empty
            // area of a grown box) focuses the field with the cursor at the end.
            // The paperclip and Interrupt consume their own taps first.
            .onGloballyPositioned { rowOrigin = it.positionInRoot() }
            .pointerInput(Unit) {
                detectTapGestures { at ->
                    focus.requestFocus()
                    // On the text itself the field places the cursor where it was clicked.
                    if (fieldRect.contains(at + rowOrigin)) return@detectTapGestures
                    // Of what it holds by now: what has been typed since the last drawing is not in [value] yet.
                    val now = latest.value()
                    latestChange.value(TextFieldValue(now, TextRange(now.length)))
                }
            }
            .border(if (focused) 2.dp else 1.dp, edge, RoundedCornerShape(Scale.s20))
            .testTag("composer.box"),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(start = Composer.controlInset().dp, top = top)) { attach() }
        Box(
            Modifier.weight(1f).padding(
                start = Composer.controlInset().dp,
                end = if (inBox.isEmpty()) Scale.s16 else Composer.controlInset().dp,
                top = Composer.controlInset().dp + 6.dp,
                bottom = Composer.controlInset().dp + 6.dp,
            ),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
                    .onGloballyPositioned { fieldRect = it.boundsInRoot() }.then(fieldModifier),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                cursorBrush = SolidColor(scheme.primary),
                interactionSource = interaction,
                onTextLayout = { lines = it.lineCount },
                decorationBox = { inner ->
                    Box {
                        if (value.text.isEmpty()) {
                            Text(
                                placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        if (inBox.isNotEmpty()) {
            Box(Modifier.padding(end = Composer.controlInset().dp, top = top)) {
                inBox.forEach { seg ->
                    if (seg.verb == Verb.INTERRUPT) {
                        Tip(interruptLabel) {
                            IconButton(
                                onClick = onInterrupt,
                                modifier = Modifier.size(Composer.CONTROL_DP.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.Stop,
                                    contentDescription = interruptLabel,
                                    tint = scheme.onSurface,
                                    modifier = Modifier.size(Composer.CONTROL_GLYPH_DP.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The combined control right of the box: Interrupt then Send in ONE outlined pill,
 * or Send alone as a circle when [pill] is false. Each segment keeps its own verb.
 */
@Composable
private fun ControlPill(
    pill: Boolean,
    segs: List<ControlSeg>,
    interruptLabel: String,
    onInterrupt: () -> Unit,
    onSend: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = CircleShape
    Row(
        Modifier
            .height(Composer.FIELD_MIN_DP.dp.forText)
            .clip(shape)
            .then(if (pill) Modifier.border(1.dp, scheme.outline, shape) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segs.forEachIndexed { i, seg ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(scheme.outline))
            when (seg.verb) {
                Verb.INTERRUPT -> Segment(
                    interruptLabel, Icons.Outlined.Stop, seg, onInterrupt,
                    fill = null, ink = scheme.onSurface,
                )
                Verb.SEND -> Segment(
                    "Send", Icons.AutoMirrored.Outlined.Send, seg, onSend,
                    fill = if (seg.enabled) scheme.primary else scheme.onSurface.copy(alpha = 0.12f),
                    ink = if (seg.enabled) scheme.onPrimary else scheme.onSurface.copy(alpha = 0.38f),
                )
            }
        }
    }
}

@Composable
private fun Segment(
    label: String,
    icon: ImageVector,
    seg: ControlSeg,
    onClick: () -> Unit,
    fill: androidx.compose.ui.graphics.Color?,
    ink: androidx.compose.ui.graphics.Color,
) {
    val body: @Composable () -> Unit = {
        Row(
            Modifier
                .fillMaxHeight()
                .widthIn(min = if (seg.words) Composer.FIELD_MIN_DP.dp else Composer.PILL_ICON_DP.dp)
                .then(if (fill != null) Modifier.background(fill) else Modifier)
                .focusMark(CircleShape, ink, inset = 2.5.dp).clickable(enabled = seg.enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = if (seg.words) 14.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(
                icon,
                contentDescription = if (seg.words) null else label,
                tint = ink,
                modifier = Modifier.size(Composer.CONTROL_GLYPH_DP.dp),
            )
            if (seg.words) Text(label, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
    // The word is on the control itself in the full shape; as an icon it is in the tooltip.
    if (seg.words) body() else Tip(label) { body() }
}

/**
 * What is riding out with this message: the page reference, the attached file.
 *
 * ONE wrapping line rather than a stack of full-width Rows holding one chip each.
 * Two chips sit side by side where there is room and stack where there is not,
 * which is the difference between a composer that costs 12dp of band for its
 * attachments and one that costs 24 — on the window shape where the band was
 * already the complaint.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposerChips(content: @Composable RowScope.() -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        content()
    }
}

