package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import com.silencelen.huginn.ui.system.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The lock screen's title. Named so a test can find it. */
const val LOCKED_TITLE: String = "Huginn is locked"

/**
 * What a locked app shows: nothing. No chat titles, no session names — the lock
 * would mean little if the surface underneath kept narrating.
 *
 * ⚠ ITS OWN SURFACE. The lock replaces the whole app tree, scaffold included, so
 * nothing above it handed its text a colour: the title fell back to plain black
 * and, on the dark theme's black window, read black on black (contrast 1.0,
 * LockedScreenContrastTest). The surface paints the theme's background and gives
 * everything on it the matching text colour, in both themes.
 */
@Composable
fun LockedScreen(error: String?, onUnlock: () -> Unit) {
    // Offer the sheet as soon as the screen appears; the button is for after a
    // dismissal, not the primary path.
    LaunchedEffect(Unit) { onUnlock() }
    Surface(
        Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Text(LOCKED_TITLE, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            // A prompt that cannot show must SAY so: an invisible failure here is
            // exactly how the first version of this feature disappeared.
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(18.dp))
            Button(onClick = onUnlock) { Text("Unlock") }
        }
    } }
}
