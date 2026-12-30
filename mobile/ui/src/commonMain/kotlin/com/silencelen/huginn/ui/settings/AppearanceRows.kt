package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.settings.TextSize
import com.silencelen.huginn.settings.ThemeChoice
import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.OutlinedButton
import com.silencelen.huginn.ui.system.RadioButton
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.system.TextButton

const val THEME_ROW_ID: String = "appearance.theme"
const val TEXT_SIZE_ROW_ID: String = "appearance.text-size"

/** A title, what it is about, and its own controls under it: the frame of a choice. */
@Composable
private fun ChoiceFrame(id: String, title: String, summary: String, highlighted: Boolean, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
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
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium)
        Text(summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

/**
 * Light, dark, or as the machine is. [machine] is what people call it ("computer", "phone"), [systemNote] a sentence on what that is
 * at the moment, where it is known.
 */
@Composable
fun ThemeRow(choice: ThemeChoice, machine: String, systemNote: String?, onChoose: (ThemeChoice) -> Unit, modifier: Modifier = Modifier, summary: String = "Light or dark.", highlighted: Boolean = false) =
    ChoiceFrame(THEME_ROW_ID, "Theme", summary, highlighted, modifier) {
        for (c in ThemeChoice.entries) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp).fillMaxWidth().choiceRow(choice == c, { onChoose(c) })) {
                RadioButton(selected = choice == c, onClick = null, modifier = Modifier.controlSize())
                Column(Modifier.padding(start = 6.dp)) {
                    Text(themeWord(c, machine), style = MaterialTheme.typography.bodyMedium)
                    if (c == ThemeChoice.SYSTEM && systemNote != null) Text(systemNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

fun themeWord(choice: ThemeChoice, machine: String): String = when (choice) {
    ThemeChoice.SYSTEM -> "As the $machine is set"
    ThemeChoice.LIGHT -> "Light"
    ThemeChoice.DARK -> "Dark"
}

/** The text size of the whole window. The buttons stand still while the size changes under them: their words set their width. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TextSizeRow(percent: Int, onSize: (Int) -> Unit, modifier: Modifier = Modifier, highlighted: Boolean = false) =
    ChoiceFrame(TEXT_SIZE_ROW_ID, "Text size", "For everything in this window. Ctrl + and Ctrl - change it, too, and Ctrl 0 goes back to ${TextSize.USUAL} %.", highlighted, modifier) {
        FlowRow(
            Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = { onSize(TextSize.smaller(percent)) }, enabled = percent > TextSize.LEAST, modifier = Modifier.semantics { contentDescription = "Smaller text" }) { Text("A−") }
            Text("$percent %", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.align(Alignment.CenterVertically).testTag("$TEXT_SIZE_ROW_ID.now").semantics { liveRegion = LiveRegionMode.Polite })
            OutlinedButton(onClick = { onSize(TextSize.larger(percent)) }, enabled = percent < TextSize.MOST, modifier = Modifier.semantics { contentDescription = "Larger text" }) { Text("A+") }
            if (percent != TextSize.USUAL) TextButton(onClick = { onSize(TextSize.USUAL) }) { Text("Back to ${TextSize.USUAL} %") }
        }
    }
