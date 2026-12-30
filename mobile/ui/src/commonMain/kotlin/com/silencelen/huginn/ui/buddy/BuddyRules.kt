package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.Surface
import com.silencelen.huginn.ui.BuddyRuleWords
import com.silencelen.huginn.ui.settings.scopeTag
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first

/*
 * How the buddy lives with somebody: a sheet of cream paper with a row for each thing there is to say about that, and a round mark at its
 * end, green where it is so. An app has it on its page about the buddy in the settings, and over everything in the buddy's own world
 * ([BuddyRulesOver]). Which rows there are is the app's to say.
 *
 * It is paper by day and by night, as all paper of the buddy's is.
 */

const val RULES_TAG = "rules"

/** The paper, and what is written on it. The one that it holds up to whoever comes back ([BuddyPaper]) is from the same pad. */
internal val NOTE_PAPER = Color(0xFFFFF8E6)
internal val NOTE_INK = Color(0xFF3A2C1A)
internal val NOTE_SOFT = Color(0xFF6D5A3C)
internal val NOTE_LINE = Color(0xFFE6D5AE)
/** Its edge, which sets it off from a page that is as light as it is. It is as thick as a card, and that is seen at its foot. */
private val LIP = Color(0xFFD9C79D)
private val MARK = Color(0xFF8A6A3C)
private val SO = Color(0xFF4D8A3A)
/** Under the row that has the cursor or a finger on it, and under one that somebody has searched for. */
private val TOUCHED = Color(0xFFF8ECCD)
private val SOUGHT = Color(0xFFF3E2B4)

/** So wide it is at the most, in letters of the usual size, and so much of the window is left free round it. */
private val WIDE = 440.dp
private val AROUND = 12.dp
/** Beside what is written on it. Large letters need some of that. */
internal val ruleSide: Dp @Composable get() = if (largeLetters) 12.dp else 16.dp
/** From here on what stands beside the words of a row leaves too little for those. */
internal val largeLetters: Boolean @Composable get() = LocalDensity.current.fontScale > 1.3f
/** In a window that is lower than this, for letters of the usual size, its title would leave too little for its rows. */
private val LOW = 290.dp
/** What shows where somebody is goes so far beyond the words. */
private val BESIDE = 8.dp
/** A thumb can hit it. */
private val TALL = 48.dp
private val STEP = 6.dp

/** Its corners go in steps, like everything in the buddy's world that is made of its large pixels. */
private class Stepped(private val by: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val b = with(density) { by.toPx() }
        val (w, h) = size
        return Outline.Generic(Path().apply {
            moveTo(0f, b)
            for ((x, y) in listOf(b to b, b to 0f, w - b to 0f, w - b to b, w to b, w to h - b, w - b to h - b, w - b to h, b to h, b to h - b, 0f to h - b)) lineTo(x, y)
            close()
        })
    }
}
private val SHEET = Stepped(STEP)
private val ROW = Stepped(3.dp)

/**
 * Whether that sheet is open over an app, in which family. An app has one of these beside its screen, so that a phone that is turned has
 * the sheet open still, and shows it with [BuddyRulesOver].
 *
 * @param onClosed what has been opened from it goes with it
 */
@Stable
class BuddyRules(internal val keeper: BuddyKeeper, private val onClosed: () -> Unit = {}) {
    internal data class Open(val family: String?)

    internal var on by mutableStateOf<Open?>(null)
        private set
    val open: Boolean get() = on != null

    fun show() { on = Open(keeper.state.value.view?.family) }
    fun close() { if (on != null) { on = null; onClosed() } }

    /** What opens it, among all that can be done with the buddy. */
    val opens = BuddyOwn(BuddyRuleWords.OPENS, BuddyRuleWords.TITLE, "gear", ::show)
}

/** What opens the sheet where this is. Null: nothing would show it. */
val LocalBuddyRules = staticCompositionLocalOf<BuddyRules?> { null }

/**
 * The [sheet], over whatever is on the screen, while it is open: Escape, back and a press beside it put it away. It goes with the buddy,
 * when there is another one and when it is hidden here ([shown]). Opened while it is hidden it is the way back.
 */
@Composable
fun BuddyRulesOver(rules: BuddyRules, shown: Boolean, sheet: @Composable () -> Unit) {
    val family = rules.keeper.state.collectAsState().value.view?.family
    val on = rules.on ?: return
    val lives by rememberUpdatedState(shown)
    LaunchedEffect(on) { snapshotFlow { lives }.drop(1).first { !it }; rules.close() }
    LaunchedEffect(on, family) { if (on.family != family) rules.close() }
    if (on.family != family) return
    Dialog(rules::close, DialogProperties(usePlatformDefaultWidth = false)) {
        DisableSelection {
            // There is nothing to press beside it for whoever cannot see that: they have its button, and the way back.
            Box(Modifier.fillMaxSize().pointerInput(rules) { detectTapGestures { rules.close() } }.padding(AROUND).testTag("$RULES_TAG.beside"), contentAlignment = Alignment.Center) { sheet() }
        }
    }
}

/** What is written on it is dark, in every theme. */
@Composable
private fun RuleInk(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(primary = MARK, surface = NOTE_PAPER, onSurface = NOTE_INK, onSurfaceVariant = NOTE_SOFT, outline = MARK, outlineVariant = NOTE_LINE),
    shapes = MaterialTheme.shapes, typography = MaterialTheme.typography,
) { CompositionLocalProvider(LocalContentColor provides NOTE_INK, content = content) }

/**
 * The sheet itself, with its [rows] ([BuddyRule], [BuddyTownRow]) and the headings over them ([BuddyRuleScope]).
 *
 * @param away puts it away: it lies over everything, comes up as a birth certificate does, and is scrolled by itself where there is no
 *   room for all of it. Null: it lies in the middle of a page, which has all that.
 */
@Composable
fun BuddyRulesPaper(still: Boolean, modifier: Modifier = Modifier, away: (() -> Unit)? = null, rows: @Composable ColumnScope.() -> Unit) = RuleInk {
    if (away == null) Paper(still, modifier, null, low = false, rows)
    else BoxWithConstraints(modifier, contentAlignment = Alignment.Center) { Paper(still, Modifier, away, low = maxHeight < LOW * LocalDensity.current.fontScale.coerceAtLeast(1f), rows) }
}

/** @param low its title is scrolled with its rows */
@Composable
private fun Paper(still: Boolean, modifier: Modifier, away: (() -> Unit)?, low: Boolean, rows: @Composable ColumnScope.() -> Unit) {
    val down = rememberScrollState()
    // With large letters it is a larger sheet, as far as there is room for that.
    val letters = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    Column(
        modifier.then(if (away == null) Modifier.fillMaxWidth().wrapContentWidth().padding(vertical = Scale.s4) else Modifier)
            .widthIn(max = WIDE * letters).fillMaxWidth()
            .then(if (away == null) Modifier else Modifier.comesUp(still, STEP).pointerInput(Unit) { detectTapGestures { } })
            .background(LIP, SHEET).padding(start = 1.dp, top = 1.dp, end = 1.dp, bottom = 3.dp).background(NOTE_PAPER, SHEET).clip(SHEET)
            .then(if (away == null) Modifier else Modifier.turnedByKey(down, still, rows = true).semantics { paneTitle = BuddyRuleWords.TITLE })
            .testTag(RULES_TAG),
    ) {
        if (!low) Title(away)
        if (away == null) Column(Modifier.padding(bottom = Scale.s12), content = rows)
        else Box(Modifier.weight(1f, fill = false)) {
            Column(Modifier.verticalScroll(down).padding(bottom = Scale.s12)) {
                if (low) Title(away)
                rows()
            }
            // It fades out where there is more of it.
            if (down.canScrollBackward) Fades(Modifier.align(Alignment.TopCenter), 12.dp, listOf(NOTE_PAPER, NOTE_PAPER.copy(alpha = 0f)))
            if (down.canScrollForward) Fades(Modifier.align(Alignment.BottomCenter), 36.dp, listOf(NOTE_PAPER.copy(alpha = 0f), NOTE_PAPER))
        }
    }
}

@Composable
private fun Title(away: (() -> Unit)?) = Row(Modifier.fillMaxWidth().heightIn(min = TALL).padding(start = ruleSide), verticalAlignment = Alignment.CenterVertically) {
    Text(
        BuddyRuleWords.TITLE, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
        modifier = Modifier.weight(1f).padding(top = Scale.s8).semantics { heading() },
    )
    if (away != null) IconButton(away, Modifier.testTag("$RULES_TAG.away")) { Icon(Icons.Outlined.Close, contentDescription = BuddyRuleWords.PUT_AWAY, tint = NOTE_SOFT, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun Fades(modifier: Modifier, tall: Dp, to: List<Color>) = Box(modifier.fillMaxWidth().height(tall).background(Brush.verticalGradient(to)))

/** Over some of its rows: whether what they say is so on this device [on], or everywhere. */
@Composable
fun BuddyRuleScope(scope: SettingScope, on: Surface) = Text(
    BuddyRuleWords.over(scope, on), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.testTag(scopeTag(scope)).padding(start = ruleSide, end = ruleSide, top = Scale.s12, bottom = Scale.s4).semantics { heading() },
)

/**
 * One thing that is so or not, and a switch all along its width.
 *
 * @param id its id in the settings catalog
 * @param line what that means as it is now
 * @param on what it is set to
 * @param whyNot why it is not so for now, whatever it is set to, and cannot be changed. It is said in the place of [line].
 * @param sought somebody has searched for it
 */
@Composable
fun BuddyRule(id: String, name: String, line: String, on: Boolean, onChange: (Boolean) -> Unit, still: Boolean, modifier: Modifier = Modifier, whyNot: String? = null, sought: Boolean = false) {
    val can = whyNot == null
    val so = on && can
    val hand = remember { MutableInteractionSource() }
    val pressed by hand.collectIsPressedAsState()
    val into: AnimationSpec<Float> = if (still) snap() else spring(dampingRatio = 0.45f, stiffness = 500f)
    val dot by animateFloatAsState(if (so) 1f else 0f, into)
    val held by animateFloatAsState(if (pressed && can && !still) 0.8f else 1f, into)
    Box(modifier.testTag(id)) {
        // One that cannot be changed is come to all the same, by the keys and by whoever has it read to them: they are to hear why.
        val press = Modifier.semantics { if (!can) disabled() }.toggleable(so, hand, indication = null, role = Role.Switch) { if (can) onChange(it) }
        RuleRow(name, whyNot ?: line, sought, hand, press, can) {
            Canvas(Modifier.size(20.dp).graphicsLayer { scaleX = held; scaleY = held; alpha = if (can) 1f else FAINT }) {
                drawCircle(MARK, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
                drawCircle(SO, 6.dp.toPx() * dot.coerceAtLeast(0f))
            }
        }
    }
}

/** What cannot be changed now is so much of what it is else. Why that is stays as easy to read as everything. */
private const val FAINT = 0.55f

/**
 * A line, and under it the [name] of something, what is said of that, and at the [end] how it is, or [under] all of that.
 *
 * @param press takes the press, on all of its width
 */
@Composable
internal fun RuleRow(name: String, line: String, sought: Boolean, hand: InteractionSource, press: Modifier, can: Boolean = true, under: (@Composable () -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
    val side = ruleSide
    val touched = hand.collectIsHoveredAsState().value || hand.collectIsPressedAsState().value
    val focused by hand.collectIsFocusedAsState()
    val ink = MaterialTheme.colorScheme
    Column(press.fillMaxWidth()) {
        Box(Modifier.padding(horizontal = side).fillMaxWidth().height(1.dp).background(ink.outlineVariant))
        Row(
            Modifier.fillMaxWidth().heightIn(min = TALL).padding(horizontal = side - BESIDE)
                .then(if (sought || touched && can) Modifier.background(if (sought) SOUGHT else TOUCHED, ROW) else Modifier)
                .then(if (focused) Modifier.border(2.dp, ink.outline, ROW) else Modifier)
                .padding(horizontal = BESIDE, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Scale.s12),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    name, style = MaterialTheme.typography.bodyLarge, fontWeight = if (sought) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (can) ink.onSurface else ink.onSurface.copy(alpha = FAINT),
                )
                Text(line, style = MaterialTheme.typography.bodySmall, color = ink.onSurfaceVariant)
                under?.invoke()
            }
            end()
        }
    }
}
