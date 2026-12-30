package com.silencelen.huginn.ui.system

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.VerbTone
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.theme.Faint
import com.silencelen.huginn.ui.theme.verbInk

/**
 * ONE MENU ROW, platform-neutral (pr/03-row-system.md, "The house Menu").
 *
 * The phone's ⋮ menus were each a stock `DropdownMenu` with its own idea of how
 * a destructive verb looks — one tinted the kill, one left Delete in plain ink,
 * one forgot the icon. A row is now data: the label, an optional icon, the
 * [VerbTone] that says how hard it lands, and whether it can be pressed. The
 * desktop's `HuginnMenuItem` converts to and from this, so the two models cannot
 * drift (see `Menus.kt`).
 *
 * [selected] marks the current choice in a picker (semibold, the old
 * bold-for-current); [dividerBefore] draws a hairline above the row, for a
 * picker's "none" row set apart from the list.
 */
class HouseMenuItem(
    val label: String,
    val icon: ImageVector? = null,
    val tone: VerbTone = VerbTone.PLAIN,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val dividerBefore: Boolean = false,
    /**
     * A SECTION TITLE, not a verb: it names what the rows under it act on (a
     * member's menu and its project's, in one list). Drawn small and quiet,
     * never pressable; [onClick] is never called. See [MenuSectionTitle].
     */
    val header: Boolean = false,
    /** Why it cannot be done now, in a few words. It stands under the label, and goes with [enabled] = false. */
    val why: String? = null,
    val onClick: () -> Unit,
)

/** The test tag on every menu section title, in both the ⋮ menu and the desktop's right-click menu. */
const val HOUSE_MENU_SECTION_TAG: String = "house.menu.section"

/**
 * A section title inside a menu: the name of what the rows under it act on.
 * One drawing for the ⋮ menu and the desktop's right-click menu, so the two
 * cannot drift; it carries [HOUSE_MENU_SECTION_TAG] and no click.
 */
@Composable
fun MenuSectionTitle(label: String, modifier: Modifier = Modifier) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { heading() }.testTag(HOUSE_MENU_SECTION_TAG),
    )
}

/** The tighter picker row (owner, 10-01: the model/effort/mode lists were "loose"). */
private val DENSE_ROW_DP = 40.dp

/**
 * THE MENU. Tier 3 (`surfaceContainerHigh`, BRAND.md section 4: "dialogs,
 * menus") at the card radius; each label inked by [verbInk] for its tone, the
 * leading icon at [Scale.iconLarge] in the same ink (a plain verb's icon stays
 * the quieter `onSurfaceVariant`, Material's own default).
 *
 * A press closes the menu FIRST ([onDismiss]) and then runs the row, in that
 * order: a row that opens a second menu on the same anchor needs this one gone.
 *
 * [dense] is for pickers whose lists are long (40 dp rows, 12 dp inset).
 */
@Composable
fun HouseMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    items: List<HouseMenuItem>,
    modifier: Modifier = Modifier,
    dense: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier,
        shape = RoundedCornerShape(Scale.radiusCard),
        containerColor = scheme.surfaceContainerHigh,
    ) {
        // A menu row's text was never usefully selectable (the drag that would
        // select it dismisses it), and a menu opened under a SelectionContainer
        // on the desktop is the press that crashed — see the desktop's
        // OverlaysDisableSelectionTest.
        DisableSelection { HouseMenuRows(items, scheme, dense, onDismiss) }
    }
}

@Composable
private fun HouseMenuRows(
    items: List<HouseMenuItem>,
    scheme: ColorScheme,
    dense: Boolean,
    onDismiss: () -> Unit,
) {
    items.forEachIndexed { index, item ->
        if (item.dividerBefore) {
            HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        }
        if (item.header) {
            // A section's title: what the rows under it act on. Not a row, so not
            // a DropdownMenuItem — nothing to press, no hover, no focus stop. A
            // hairline sets every section after the first apart from the one above.
            if (index > 0 && !item.dividerBefore) {
                HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
            }
            MenuSectionTitle(item.label, Modifier.padding(horizontal = Scale.s12, vertical = Scale.s8))
            return@forEachIndexed
        }
        // Under the pointer the row's ground comes nearer to the red, which could not be read there any more.
        val touch = remember { MutableInteractionSource() }
        val held by touch.collectIsHoveredAsState()
        // What cannot be done now is no warning: that red made as faint as this was not to be read.
        val toneInk = when {
            !item.enabled -> scheme.onSurface
            held && item.tone == VerbTone.DESTRUCTIVE -> scheme.onErrorContainer
            else -> verbInk(item.tone, scheme)
        }
        val ink = if (item.enabled) toneInk else toneInk.copy(alpha = Faint.NOT_NOW)
        val iconInk = (if (item.tone == VerbTone.PLAIN) scheme.onSurfaceVariant else toneInk)
            .let { if (item.enabled) it else it.copy(alpha = Faint.NOT_NOW) }
        DropdownMenuItem(
            text = {
                val label = @Composable {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ink,
                        fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.why == null) label() else Column {
                    label()
                    Text(item.why, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
            },
            leadingIcon = item.icon?.let { icon ->
                {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = iconInk,
                        modifier = Modifier.size(Scale.iconLarge),
                    )
                }
            },
            enabled = item.enabled,
            onClick = { onDismiss(); item.onClick() },
            interactionSource = touch,
            modifier = if (dense) Modifier.height(DENSE_ROW_DP * LocalDensity.current.fontScale.coerceAtLeast(1f)) else Modifier,
            contentPadding = if (dense) PaddingValues(horizontal = Scale.s12) else MenuDefaults.DropdownMenuItemContentPadding,
        )
    }
}

/** The ⋮ button and its menu: the door every overflow on the phone uses. */
@Composable
fun HouseMenuButton(
    contentDescription: String,
    items: List<HouseMenuItem>,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Filled.MoreVert,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }) {
            Icon(icon, contentDescription = contentDescription)
        }
        HouseMenu(expanded = open, onDismiss = { open = false }, items = items)
    }
}
