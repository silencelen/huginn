package com.silencelen.huginn.ui.settings

import com.silencelen.huginn.ui.system.focusMark
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.silencelen.huginn.ui.system.Scale

/** From this many lines on an explanation would push the page apart, and its rest waits behind "More". */
internal const val EXPLANATION_LINES: Int = 8

/**
 * What a setting does, WHOLE. It was cut after three lines, on every page and at normal text size, with nowhere to read the rest.
 * Only one that runs past [EXPLANATION_LINES] is shortened, and "More" opens the rest in place.
 */
@Composable
internal fun Explanation(text: String, modifier: Modifier = Modifier) {
    // Neither goes by the text: "365 sent so far" becomes 366 while somebody reads it, and the explanation must not shut itself.
    var open by rememberSaveable { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) Int.MAX_VALUE else EXPLANATION_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { long = if (open) it.lineCount > EXPLANATION_LINES else it.hasVisualOverflow },
        )
        if (long) {
            Text(
                if (open) "Less" else "More",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .focusMark().clickable(role = Role.Button) { open = !open }
                    .padding(vertical = Scale.s12, horizontal = Scale.s4),
            )
        }
    }
}
