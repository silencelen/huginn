package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.silencelen.huginn.ui.WithCause
import com.silencelen.huginn.ui.system.focusMark
import com.silencelen.huginn.ui.system.NameLine
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import com.silencelen.huginn.ui.system.Button
import androidx.compose.material3.MaterialTheme
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import com.silencelen.huginn.ui.system.Switch
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.PinnedRoute
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.RouteGuard
import com.silencelen.huginn.data.DaemonChallenge
import com.silencelen.huginn.ui.REMOVE_ROUTE_BODY
import com.silencelen.huginn.ui.RemoveConfirmDialog
import com.silencelen.huginn.data.RouteHealth
import com.silencelen.huginn.settings.SettingScope
import com.silencelen.huginn.settings.Surface as SettingsSurface
import com.silencelen.huginn.settings.heading
import com.silencelen.huginn.ui.system.OutlinedButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.system.ListRow
import com.silencelen.huginn.ui.system.LocalRowMetrics
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ArrowDownward
import com.silencelen.huginn.ui.theme.StateSign
import com.silencelen.huginn.ui.system.takesKeyboard

/**
 * The five shapes a settings row can be, drawn once for both shells.
 *
 * Every one takes the catalog `id` and a `highlighted` flag, because arriving
 * from a search hit has to be able to say WHICH row was meant. Passing the id
 * rather than letting the caller position a marker keeps the mark and the row
 * inseparable: a row that moves takes its highlight with it.
 *
 * ⚠ NO LEFT ACCENT BARS. The owner's standing note, and [SettingsHouseRulesTest]
 * greps this file for the shape of one. The arrival target is what a selected
 * row is everywhere else in this product (UI-AUDIT section 3): the Low surface
 * tier plus a SemiBold title, nothing else. A rail down the side of a row is a
 * second vocabulary for the same bit.
 *
 * ⚠ CAP BEFORE FILL. `widthIn(max).fillMaxWidth()`, never the reverse —
 * `fillMaxWidth` hands down FIXED constraints and a `widthIn` inside them can
 * only coerce into them, so the cap is silently swallowed. `CapBeforeFillTest`
 * scans all four modules for the wrong order, this file included.
 */

/** How a row says "this is the one you searched for", in numbers a test can read. */
object SettingsRowStyle {

    /** The tint behind a highlighted row. Brief and low: a mark, not a selection. */
    const val HIGHLIGHT_ALPHA: Float = 0.14f

    /** The row's own reading cap, matching the page it sits on. */
    val ROW_MAX_WIDTH = 840.dp

    fun tintAlpha(highlighted: Boolean): Float = if (highlighted) HIGHLIGHT_ALPHA else 0f

    /** Exactly one row in a page is ever the arrival target. */
    fun isHighlighted(id: String, highlightItemId: String?): Boolean =
        highlightItemId != null && highlightItemId == id
}

/** The one state mark this product uses, in the text flow: a dot, or a cross for what has [failed]. Never a bar. */
@Composable
fun SettingsStateDot(color: Color, failed: Boolean = false) {
    StateSign(color, failed, Modifier.padding(end = 6.dp), 7.dp)
}

/**
 * Where the rows under it are kept: on huginn for every app, by huginn core on
 * this computer, or by this app alone ([SettingScope]).
 *
 * THE PHONE'S OWN GROUP LABEL, not a new mark: its Notifications page split
 * "From huginn" from "From this phone" with exactly this muted line, and the
 * scope is the same question asked of every page — so both clients now draw
 * this one, on every page, and those captions are its words. A word above a run
 * of rows rather than a badge on each one — the page reads as two or three
 * groups instead of every row repeating where it lives. No colour, no rule, no
 * bar.
 *
 * The words are [heading]'s, from `:core`, and the testTag is [scopeTag], which
 * is how a page test checks every row sits under its own scope.
 */
@Composable
fun SettingsScopeLabel(scope: SettingScope, surface: SettingsSurface, modifier: Modifier = Modifier) {
    Text(
        scope.heading(surface),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.testTag(scopeTag(scope)).padding(top = 14.dp, bottom = 2.dp, start = 8.dp),
    )
}

/** The testTag a [SettingsScopeLabel] carries. */
fun scopeTag(scope: SettingScope): String = "settings.scope.${scope.name.lowercase()}"

/**
 * The shared frame: the house [ListRow] under the id tag and the reading cap.
 * Every row below is this plus its own control.
 */
@Composable
private fun RowFrame(
    id: String,
    title: String,
    summary: String?,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    /** The row's own gesture and what it says of itself, where the row IS the control. */
    control: Modifier = Modifier,
    /** A value: beside the title while both fit, under it otherwise. */
    value: @Composable (() -> Unit)? = null,
    /** Under the explanation: a button that would leave the title no room beside it. */
    below: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    // THE HOUSE ROW (UI-AUDIT section 3, PR 3). The arrival target is the
    // house selection — surfaceContainerLow plus a SemiBold title — and nothing
    // else: no accent tint, no dot. The id tag and the reading cap stay here;
    // cap before fill (see the file comment).
    ListRow(
        title = title,
        titleWraps = true,
        metaLine = if (summary.isNullOrBlank() && below == null) null else ({
            if (!summary.isNullOrBlank()) Explanation(summary)
            below?.invoke()
        }),
        marks = if (value == null) null else ({ value() }),
        marksUnderTitle = true,
        selected = highlighted,
        onClick = onClick,
        modifier = modifier
            .testTag(id)
            .widthIn(max = SettingsRowStyle.ROW_MAX_WIDTH)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Scale.radiusCard))
            .then(control),
        trailing = if (trailing == null) null else ({ trailing() }),
    )
}

/**
 * A row that is ONE control: a screen reader hears its words and its state together, and a finger may land anywhere on it. The switch
 * or the tick box in it takes no press of its own (`onCheckedChange = null`) and has [controlSize] for the room it had.
 */
@Composable
fun Modifier.controlRow(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, role: Role = Role.Switch): Modifier =
    clip(RoundedCornerShape(Scale.radiusCard)).focusMark(RoundedCornerShape(Scale.radiusCard)).toggleable(value = checked, enabled = enabled, role = role, onValueChange = onChange)

/** The same for one of several to choose from. */
@Composable
fun Modifier.choiceRow(selected: Boolean, onChoose: () -> Unit, enabled: Boolean = true): Modifier =
    clip(RoundedCornerShape(Scale.radiusCard)).focusMark(RoundedCornerShape(Scale.radiusCard)).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onChoose)

/** The room a switch has as a control of its own. */
fun Modifier.controlSize(): Modifier = minimumInteractiveComponentSize()

/** A switch that is off has a knob to be seen as well: Material's own is as faint as its edge, on the darkest of its grounds. */
@Composable
fun switchColors(): SwitchColors = SwitchDefaults.colors(uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant)

/** From this size of text on, a button stands under its setting: beside it, it left the title one word to a line. */
private const val LARGE_TEXT = 1.3f

/** And from this one on a switch does as well: beside it, a title's longest word had no line to itself. */
private const val VERY_LARGE_TEXT = 1.8f

/**
 * A setting that is on or off. THE WHOLE ROW IS THE SWITCH: a screen reader hears its title, its explanation and its state as one
 * control (the switch alone had no name), and a finger may land anywhere on it.
 */
@Composable
fun SettingsToggleRow(
    id: String,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    highlighted: Boolean = false,
    enabled: Boolean = true,
) {
    // The row takes the press; the switch keeps the room it has as a control of its own.
    val switch: @Composable () -> Unit = { Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = switchColors(), modifier = Modifier.controlSize()) }
    val under = LocalDensity.current.fontScale >= VERY_LARGE_TEXT
    RowFrame(
        id, title, summary, highlighted, modifier,
        control = Modifier.focusMark().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        below = if (under) switch else null,
        trailing = if (under) null else switch,
    )
}

/**
 * A setting that is a string.
 *
 * The field sits UNDER the title rather than beside it: a label and a 280dp
 * minimum field in one Row is the shape that rendered "Add login" as a 32px
 * stripe with one letter per line on a narrow window.
 */
@Composable
fun SettingsFieldRow(
    id: String,
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    secret: Boolean = false,
    singleLine: Boolean = true,
    isError: Boolean = false,
    /** What Enter does in a field of one line; null: nothing. */
    onEnter: (() -> Unit)? = null,
    /** It is the field to begin with. */
    first: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    // Framed like [RowFrame]'s ListRow: the house inset, and the arrival target
    // is surfaceContainerLow plus SemiBold, nothing else.
    val metrics = LocalRowMetrics.current
    Column(
        modifier
            .testTag(id)
            .widthIn(max = SettingsRowStyle.ROW_MAX_WIDTH)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Scale.radiusCard))
            .background(if (highlighted) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
            .padding(horizontal = metrics.inset, vertical = metrics.vertical),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
        )
        if (!summary.isNullOrBlank()) Explanation(summary)
        Row(
            Modifier.padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                enabled = enabled,
                isError = isError,
                keyboardOptions = if (onEnter == null) KeyboardOptions.Default else KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = if (onEnter == null) KeyboardActions.Default else KeyboardActions(onGo = { onEnter() }),
                visualTransformation =
                    if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = (if (first) Modifier.takesKeyboard() else Modifier).weight(1f),
            )
            trailing?.invoke()
        }
    }
}

/** A setting that is a verb — "Lock now", "Copy diagnostics", "Check for updates". */
@Composable
fun SettingsActionRow(
    id: String,
    title: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    highlighted: Boolean = false,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val button: @Composable () -> Unit = {
        if (destructive) {
            // A TextButton in the error colour, not a filled one: the weight of a
            // primary button is an invitation, and this is not.
            TextButton(onClick = onAction, enabled = enabled) {
                Text(actionLabel, color = MaterialTheme.colorScheme.error)
            }
        } else {
            OutlinedButton(onClick = onAction, enabled = enabled) { Text(actionLabel) }
        }
    }
    val under = LocalDensity.current.fontScale >= LARGE_TEXT
    RowFrame(
        id, title, summary, highlighted, modifier,
        below = if (under) button else null,
        trailing = if (under) null else button,
    )
}

/** A setting that lives somewhere else — the fleet, the shortcut list, Status. */
@Composable
fun SettingsNavRow(
    id: String,
    title: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    highlighted: Boolean = false,
    trailingText: String? = null,
) {
    RowFrame(id, title, summary, highlighted, modifier, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!trailingText.isNullOrBlank()) {
                Text(
                    trailingText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp).size(Scale.iconLarge),
            )
        }
    }
}

/** A fact, not a control: the version, the log path, what the token is. */
@Composable
fun SettingsReadOnlyRow(
    id: String,
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    summary: String? = null,
    highlighted: Boolean = false,
    /**
     * How many lines the value may wrap onto. Two suits a version or a state
     * word; a PATH wants more, because the half that identifies it is the end.
     */
    maxLines: Int = 2,
    /**
     * Offered when the value is worth having in a paste buffer rather than only
     * on screen — a log path, an install directory, an id. Null draws nothing.
     */
    onCopy: (() -> Unit)? = null,
) {
    RowFrame(
        id, title, summary, highlighted, modifier,
        value = if (value.isNullOrBlank()) null else ({
            Text(
                value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 320.dp),
            )
        }),
        trailing = if (onCopy == null) null else ({ TextButton(onClick = onCopy) { Text("Copy") } }),
    )
}

// ------------------------------------------------------------- pinned routes

/**
 * What a shell can do to the route list, as one value rather than eight
 * callbacks in a signature.
 *
 * The same argument as [AccountsIo]: the vocabulary — what a rename does to a
 * blank name, what removing the active pin means, which refusal is worth
 * printing — is the part that must not be written twice, and it can only live in
 * one file if that file sees the shells' verbs rather than pre-composed strings.
 * Every one of these is a [RouteBook] operation the
 * shell persists; none of them decide anything.
 */
class RouteListActions(
    val activate: (String) -> Unit = {},
    val rename: (id: String, name: String) -> Unit = { _, _ -> },
    val setUrl: (id: String, url: String) -> Unit = { _, _ -> },
    val move: (id: String, delta: Int) -> Unit = { _, _ -> },
    val remove: (String) -> Unit = {},
    val add: (name: String, url: String) -> Unit = { _, _ -> },
    val setAutoSwitch: (Boolean) -> Unit = {},
    val findLive: () -> Unit = {},
    /**
     * ONE SAVE, ONE BOOK OPERATION — see [edit], which is what the form calls.
     *
     * Null for a shell that has not wired it, which then gets [rename] followed
     * by [setUrl]. That fallback is only correct because both shells serialise
     * their book edits: two fire-and-forget mutations from one Save, each
     * computed on the book as it stood before the other, silently dropped the
     * rename.
     */
    private val editBoth: ((id: String, name: String, url: String) -> Unit)? = null,
    /**
     * The route note (a refusal, or the outcome of a probe) is no longer true
     * once a form is opened or cancelled, and on the phone nothing else ever
     * clears it.
     */
    val clearNote: () -> Unit = {},
    /**
     * ADOPT AN OFFERED ROUTE — the person saying so that
     * [com.silencelen.huginn.data.RouteResolver.Choice.Stay.Candidate] waits for.
     *
     * Separate from [activate] because it is a different gesture with a different
     * consequence: activating is choosing between addresses the owner already
     * trusts, and this is granting trust to a plain-http address NOBODY TYPED —
     * one of the built-ins an upgrade seeds, whose literals are in a public repo.
     * The resolver will not take that step on its own at any point, ever; this
     * callback is the only way it is ever taken, which is why it has its own name
     * and why a shell that has not wired it offers nothing.
     */
    val useCandidate: (String) -> Unit = {},
) {
    /** A name and an address saved together, as ONE edit wherever it is wired. */
    fun edit(id: String, name: String, url: String) {
        val both = editBoth
        if (both != null) {
            both(id, name, url)
        } else {
            rename(id, name)
            setUrl(id, url)
        }
    }
}

/**
 * Why this address cannot be saved, or null when it can.
 *
 * ⚠ THE SAME RULES, NOT A SECOND COPY OF THEM: [RouteGuard.require] is the guard
 * that decides whether the bearer may travel over this address, and the cap and
 * the duplicate test are read off the [RouteBook] itself. The form asks BEFORE
 * it closes because the shells' route actions are fire-and-forget — every
 * refusal used to arrive after the form had already gone, taking what was typed
 * with it and leaving a note under a list the reader was no longer looking at.
 *
 * @param editingId the route being edited, so an address is never a duplicate of
 *   itself and editing one of eight pins is not adding a ninth.
 */
internal fun routeFormRefusal(book: RouteBook, editingId: String?, url: String): String? {
    if (editingId == null && book.isFull) return RouteBook.FULL
    val clean = runCatching { RouteGuard.require(url) }
        .getOrElse { return it.message ?: RouteGuard.REFUSED }
    if (book.routes.any { it.id != editingId && it.url == clean }) return RouteBook.DUPLICATE
    return null
}

/**
 * What one Save on a route's form does to the book.
 *
 * Extracted from the row so it can be asserted: the defect it exists to prevent
 * is arithmetic on the ORDER of writes, which no screenshot shows and no
 * composable test can reach.
 *
 * ⚠ AT MOST ONE OPERATION. Sending a rename and an address change as two
 * mutations means each is computed on the book the other has not landed in yet,
 * and the loser is silent — the route ends up with its new address under its old
 * name, persisted, surviving a force-stop.
 */
internal fun routeFormSave(
    actions: RouteListActions,
    id: String,
    was: String,
    wasUrl: String,
    name: String,
    url: String,
) {
    val renamed = name != was
    val readdressed = url != wasUrl
    when {
        renamed && readdressed -> actions.edit(id, name, url)
        renamed -> actions.rename(id, name)
        readdressed -> actions.setUrl(id, url)
    }
}

/**
 * THE ROUTE LIST — one composable, both shells.
 *
 * This is the row that replaced three different products. The phone had named
 * chips, a *Find live route* button, a pin/unpin toggle and a Base URL field;
 * the desktop had a flat `known routes: Tailscale http://… Yggdrasil http://…`
 * string and a bare address box with its own Save. Neither could hold a third
 * address, and both spelled Tailscale and Yggdrasil into the interface as if
 * they were the only two networks that would ever exist.
 *
 * WHAT IT SHOWS, and why each part is here rather than somewhere else:
 *
 * - **The owner's names**, editable, because *"Tailscale"* is a word this app
 *   chose and *"the mesh"* might be the word its reader uses.
 * - **A kind badge**, computed from the address by the same guard that decides
 *   whether plain HTTP may carry the bearer — so it costs nothing and cannot
 *   disagree with the rule.
 * - **A state dot** in the row's own text flow. The house mark. ⚠ NEVER a rail
 *   down the side of a row — [SettingsHouseRulesTest] greps this file for one.
 * - **The address under the name**, which is where "Base URL" went: editing a
 *   pin IS how an address is typed now, and the active one is always legible
 *   without opening anything.
 * - **Order controls**, because the order IS the preference — auto-switching
 *   takes the first route on this list that answers, not the fastest.
 *
 * ⚠ IT DECIDES NOTHING. Every action goes out through [RouteListActions] to a
 * shell that applies it to a `RouteBook` in `:core` and persists the result.
 * That is what keeps the cap, the guard and the duplicate rule out of the UI,
 * where they would exist twice and disagree once.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsRouteListRow(
    book: RouteBook,
    actions: RouteListActions,
    modifier: Modifier = Modifier,
    health: Map<String, RouteHealth> = emptyMap(),
    nowMs: Long = 0,
    id: String = "host.route",
    title: String = "Addresses",
    summary: String? = null,
    highlighted: Boolean = false,
    finding: Boolean = false,
    note: String? = null,
    /**
     * Ghost text for an EMPTY address field — the shape of an address, not one.
     *
     * ⚠ IT USED TO BE THE FIELD'S INITIAL VALUE, and the value was a real tailnet
     * IP compiled into the app. A fresh install anywhere but the owner's house
     * therefore opened its first form pre-filled with somebody else's machine, to
     * be deleted before anything could be typed — and pressing Add without
     * noticing pinned a route to a host that is not yours. See
     * [com.silencelen.huginn.data.HuginnSettings.ROUTE_URL_PLACEHOLDER].
     */
    suggestedUrl: String = "",
    /**
     * A route that ANSWERED and will not be adopted without a person saying so —
     * [com.silencelen.huginn.data.RouteResolver.Choice.Stay.Candidate].
     *
     * ⚠ AN OFFER, NOT A STATE. The connection is still on whatever the list says
     * is active; this line is the only place the candidate is ever mentioned, and
     * until somebody presses Use nothing about the connection changes. Null on a
     * shell that has not wired it, which then behaves exactly as it did before
     * the case existed — nothing is offered and nothing is adopted.
     */
    candidate: PinnedRoute? = null,
) {
    var editing by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }

    // Framed like [RowFrame]'s ListRow: the house inset, and the arrival target
    // is surfaceContainerLow plus SemiBold, nothing else.
    val metrics = LocalRowMetrics.current
    Column(
        modifier
            .testTag(id)
            .widthIn(max = SettingsRowStyle.ROW_MAX_WIDTH)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Scale.radiusCard))
            .background(if (highlighted) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent)
            .padding(horizontal = metrics.inset, vertical = metrics.vertical),
    ) {
        Text(
            title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
        )
        if (!summary.isNullOrBlank()) Explanation(summary)

        if (book.routes.isEmpty()) {
            // ⚠ THE EMPTY STATE IS THE CONNECT FLOW. A fresh install pins
            // nothing, so this sentence is the first thing a new owner reads
            // about connecting — it has to say what to type, not that a list is
            // empty.
            Text(
                "No address yet. Add the one at which your server answers.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        for ((index, route) in book.routes.withIndex()) {
            RouteRow(
                book = book,
                route = route,
                active = route.id == book.activeId,
                first = index == 0,
                last = index == book.routes.lastIndex,
                health = health[route.id],
                nowMs = nowMs,
                editing = editing == route.id,
                onEdit = {
                    editing = if (editing == route.id) null else route.id
                    actions.clearNote()
                },
                actions = actions,
            )
        }

        // One under the other where they have no room side by side: with large text "Try them all" stood there a letter to a line.
        FlowRow(
            Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ⚠⚠ ONE CANCEL, NOT TWO (P-31/D-12). This control used to turn
            // itself into a "Cancel" while ALSO rendering the form's own Cancel
            // 190 px below it — two identical verbs for one action, stacked, in
            // both the setup flow and Settings. The form owns the way out of the
            // form: its Cancel sits beside the Add it undoes, which is where a
            // person looks. So the opener simply stops being drawn while the
            // thing it opens is on screen.
            if (adding) {
                // Nothing. The form below is the whole control set.
            } else if (!book.isFull) {
                TextButton(onClick = { adding = true; actions.clearNote() }) {
                    Text("Add an address")
                }
            } else {
                Text(
                    "Eight addresses are the most there can be.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
            if (book.routes.isNotEmpty()) {
                TextButton(onClick = actions.findLive, enabled = !finding) {
                    Text(if (finding) "Looking…" else "Try them all")
                }
            }
        }

        if (adding) {
            RouteForm(
                initialName = "",
                initialUrl = "",
                urlPlaceholder = suggestedUrl,
                confirmLabel = "Add",
                refusal = { routeFormRefusal(book, null, it) },
                onConfirm = { name, url -> actions.add(name, url); adding = false },
                onCancel = { adding = false; actions.clearNote() },
            )
        }

        if (book.routes.isNotEmpty()) {
            SettingsToggleRow(
                id = "host.route.auto",
                title = "Switch automatically",
                checked = book.autoSwitch,
                onCheckedChange = actions.setAutoSwitch,
                summary = if (book.autoSwitch) {
                    "Uses the first address on this list that answers."
                } else {
                    "Stays on ${book.activeName.ifBlank { "the chosen route" }}, even when it does not answer."
                },
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        // ⚠ OFFERED, NEVER TAKEN. One line and one verb: the resolver found this
        // address answering and refused to move to it by itself, because moving
        // hands that host the daemon's bearer in cleartext and nobody typed it.
        // The sentence NAMES the route rather than describing the rule — the rule
        // is why there is a button instead of a switch.
        if (candidate != null) {
            Row(
                Modifier.padding(top = 6.dp, start = 8.dp).testTag("$id.candidate"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    routeCandidateOffer(candidate),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(
                    onClick = { actions.useCandidate(candidate.id) },
                    contentPadding = TIGHT,
                ) { Text("Use") }
            }
        }

        if (!note.isNullOrBlank()) {
            WithCause(note, Modifier.padding(top = 6.dp, start = 8.dp)) {
                Text(note, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/**
 * The offer's words, out here so they can be asserted without a composition.
 *
 * It says "answered", not "is faster" or "is better": the only fact the resolver
 * has about this address is that huginn replied on it, and the reader is being
 * asked to grant it the bearer, not to accept a recommendation.
 */
fun routeCandidateOffer(candidate: PinnedRoute): String =
    "${candidate.name.ifBlank { candidate.url }} answered — use it?"

/** Just enough room for a glyph or a short verb — see [RouteRow]. */
private val TIGHT = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 0.dp)

/** The state dot and its gap (7 and 6), which everything under a route's name is moved in by. */
private val ROUTE_INSET = 13.dp

/** One pinned route: the name, the badge, the state, the address, the handles. */
@Composable
private fun RouteRow(
    book: RouteBook,
    route: PinnedRoute,
    active: Boolean,
    first: Boolean,
    last: Boolean,
    health: RouteHealth?,
    nowMs: Long,
    editing: Boolean,
    onEdit: () -> Unit,
    actions: RouteListActions,
) {
    Column(Modifier.padding(top = 8.dp)) {
        // ⚠ THE NAME SHARES THIS ROW WITH THE CONTROLS; THE ADDRESS DOES NOT.
        // It used to: a `weight(1f)` column beside "in use"/"Use" and three
        // TextButtons, with the address at `maxLines = 1`, which on the owner's
        // phone rendered `http://192.168.1.20:8…`. The PORT is the half that
        // says whether this is the daemon's address at all, and the witness
        // clause joined onto the same line went with it — so the row lost "last
        // reached" at exactly the moment somebody is reading the list to find
        // out which route still works. A name is short and an address is not;
        // they do not belong in the same column.
        //
        // ⚠ AND THE NAME HAS THE FIRST WORD ([NameLine]). The controls took their widths first, so "Home" read "Ho / me" beside
        // "Localin use" on half an open foldable. Where the name, its two words and the controls do not fit on one line, the
        // words and the controls go under the name.
        NameLine(
            inset = ROUTE_INSET,
            name = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsStateDot(dotColour(health), failed = health?.reachable == false)
                    Text(
                        route.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        // Past two lines, Edit holds the whole of it in a field.
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            beside = {
                Text(
                    route.kind.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                // "In use" is a WORD, not a tint: the state dot already owns colour
                // in this row and a second colour-coded thing beside it would be two
                // vocabularies for two different facts.
                if (active) {
                    Text(
                        "in use",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.padding(start = Scale.s8),
                    )
                }
            },
            end = {
                if (!active) TextButton(onClick = { actions.activate(route.id) }, contentPadding = TIGHT) { Text("Use") }
                // ⚠ TIGHT CONTENT PADDING. A Material TextButton is 64dp wide at
                // minimum, and three of them at full width spread one route's controls
                // across a third of the page — the arrows end up further from the row
                // they reorder than from each other.
                TextButton(onClick = { actions.move(route.id, -1) }, enabled = !first, contentPadding = TIGHT) { Icon(Icons.Outlined.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(Scale.icon)) }
                TextButton(onClick = { actions.move(route.id, 1) }, enabled = !last, contentPadding = TIGHT) { Icon(Icons.Outlined.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(Scale.icon)) }
                TextButton(onClick = onEdit, contentPadding = TIGHT) { Text(if (editing) "Done" else "Edit") }
            },
        )
        Text(
            routeAddressLine(route.url, health, nowMs),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // As many lines as it takes at this size of text: a wrapped address is
            // readable where a cut one is not. [middleElide] is the backstop for one
            // that is long in itself, and it takes the MIDDLE.
            //
            // Indented past the state dot so it reads as this
            // route's address rather than as a line of its own.
            modifier = Modifier.padding(start = ROUTE_INSET, top = 1.dp),
        )
        if (editing) {
            RouteForm(
                initialName = route.name,
                initialUrl = route.url,
                confirmLabel = "Save",
                refusal = { routeFormRefusal(book, route.id, it) },
                onConfirm = { name, url ->
                    routeFormSave(actions, route.id, route.name, route.url, name, url)
                    onEdit()
                },
                onCancel = onEdit,
                onRemove = { actions.remove(route.id); onEdit() },
            )
        }
    }
}

/** The name and the address, together — adding one and editing one are the same form. */
@Composable
private fun RouteForm(
    initialName: String,
    initialUrl: String,
    confirmLabel: String,
    /** Shown while the field is empty. Never becomes the value. */
    urlPlaceholder: String = "",
    /** Why this address cannot be saved — asked BEFORE the form closes. */
    refusal: (String) -> String?,
    onConfirm: (String, String) -> Unit,
    onCancel: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    // ⚠ REMOVE ASKS FIRST (P-13/D-18, decision 60). It used to unpin the address
    // on the tap, with no dialog and no undo, while Kill session and Archive both
    // confirm by name — and P-02 is exactly why that matters. One dialog here
    // covers both shells: the form is shared.
    var confirmRemove by remember(initialUrl) { mutableStateOf(false) }
    // ⚠ THE FORM ASKS, THEN CLOSES — never the other way round. Confirm used to
    // run two unconditional statements, and since every route action returns
    // Unit into a fire-and-forget coroutine the form was gone before the outcome
    // existed: a refused address closed it, dropped the text (`remember` inside
    // the `if (adding)` subtree), and left a note under a list the reader had
    // stopped looking at. Reopening then offered the default address again.
    var refused by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(start = 20.dp, top = 6.dp, bottom = 4.dp)) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            label = { Text("Name") },
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it; refused = null },
            singleLine = true,
            label = { Text("Address") },
            placeholder = urlPlaceholder.takeIf { it.isNotBlank() }?.let {
                {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            },
            isError = refused != null,
            supportingText = refused?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            modifier = Modifier.padding(top = 6.dp).widthIn(max = 420.dp).fillMaxWidth(),
        )
        Row(
            Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    val no = refusal(url)
                    refused = no
                    if (no == null) onConfirm(name, url)
                },
                enabled = url.isNotBlank(),
            ) { Text(confirmLabel) }
            TextButton(onClick = onCancel) { Text("Cancel") }
            if (onRemove != null) {
                TextButton(onClick = { confirmRemove = true }) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (confirmRemove && onRemove != null) {
        RemoveConfirmDialog(
            verb = "Remove address",
            // The name the owner gave it, falling back to the address — never an
            // empty headline.
            name = name.ifBlank { url },
            body = REMOVE_ROUTE_BODY,
            onDismiss = { confirmRemove = false },
            onConfirm = { confirmRemove = false; onRemove() },
        )
    }
}

/**
 * Untried is a THIRD state and is drawn as one: a route nobody has probed yet is
 * not a route that failed, and colouring it red would make every fresh launch
 * look like an outage.
 */
@Composable
private fun dotColour(health: RouteHealth?): Color = when (health?.reachable) {
    true -> LocalHuginnColors.current.stateSuccess
    false -> MaterialTheme.colorScheme.error
    null -> MaterialTheme.colorScheme.outline
}

/**
 * How long an address may be before its middle is taken out.
 *
 * Sized for the shorter half of a phone in portrait at `labelSmall` across two
 * lines; anything past it is a magic-DNS name or an uncompressed IPv6 literal,
 * neither of which is read left-to-right anyway.
 */
internal const val ROUTE_URL_MAX: Int = 72

/**
 * An over-long address with its MIDDLE removed.
 *
 * ⚠ THE MIDDLE, NOT THE TAIL. Both informative halves of a route are at the
 * ends: the scheme says whether this path is plain http (which is the whole of
 * `RouteGuard`'s question) and the port says whether it is the daemon at all.
 * The ellipsis Compose gives for free eats the second of those.
 */
internal fun middleElide(text: String, max: Int = ROUTE_URL_MAX): String {
    if (max < 5 || text.length <= max) return text
    val keepEnd = (max - 1) / 2
    return text.take(max - 1 - keepEnd) + "…" + text.takeLast(keepEnd)
}

/**
 * "http://192.168.1.20:8787 · last reached 4m ago" — the address and its witness.
 *
 * ⚠ AND THE THIRD WITNESS (decision 58). A route where something huginn-shaped
 * answers but cannot produce the token proof is not "could not be reached" — that
 * sentence sends somebody to debug a network that is fine — and it is not reached
 * either. It says what it is, and that is also the sentence an impostor earns.
 */
internal fun routeAddressLine(url: String, health: RouteHealth?, nowMs: Long): String =
    listOfNotNull(
        middleElide(url).takeIf { it.isNotBlank() },
        if (health?.unproven == true) DaemonChallenge.NOT_PROVEN else reachedWords(health, nowMs),
        // ⚠ A RED DOT WITH NOTHING BESIDE IT IS A COLOUR, NOT A FACT (P-30). The
        // working route said "reached just now" and the failing ones said
        // NOTHING — the dot was the only thing that had noticed, and a reader who
        // has not learnt this app's dot vocabulary has no way in. Placed after
        // the witness so a route that once worked keeps both halves of its story.
        failedWords(health, nowMs),
    ).joinToString(" · ")

/**
 * Why the dot is red — "did not answer 2m ago" — or null.
 *
 * ⚠ ONLY WHEN THE LAST THING THAT HAPPENED WAS A FAILURE. A route reached a
 * second ago and probed unsuccessfully an hour before that is working; reciting
 * the old failure under it would be the row arguing with its own dot. And an
 * UNPROVEN route already has its own sentence ([DaemonChallenge.NOT_PROVEN]),
 * which is more specific than this one and says the same thing twice if both run.
 */
internal fun failedWords(health: RouteHealth?, nowMs: Long): String? {
    // ⚠ `reachable == false` IS THE DOT'S OWN QUESTION, asked of the same
    // property [dotColour] asks. Re-deriving "is it failing" here is how a row
    // ends up arguing with the mark beside it.
    if (health == null || health.reachable != false || health.unproven) return null
    val at = health.lastFailAt
    if (at <= 0 || nowMs <= 0) return null
    val secs = ((nowMs - at) / 1000).coerceAtLeast(0)
    val words = when {
        secs < 60 -> "just now"
        secs < 3600 -> "${secs / 60}m ago"
        secs < 86_400 -> "${secs / 3600}h ago"
        else -> "${secs / 86_400}d ago"
    }
    return "did not answer $words"
}

/** "last reached 4m ago", from either witness — and nothing at all before both. */
internal fun reachedWords(health: RouteHealth?, nowMs: Long): String? {
    val at = health?.lastWorkedAt ?: 0
    if (at <= 0 || nowMs <= 0) return null
    val secs = ((nowMs - at) / 1000).coerceAtLeast(0)
    val words = when {
        secs < 60 -> "just now"
        secs < 3600 -> "${secs / 60}m ago"
        secs < 86400 -> "${secs / 3600}h ago"
        else -> "${secs / 86400}d ago"
    }
    return if (words == "just now") "reached just now" else "last reached $words"
}
