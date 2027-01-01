package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity

/** A window lower than this is a phone held sideways. */
const val LOW_WINDOW_DP = 480

/**
 * Whether the keyboard is up in a low window. Title, tabs and settings left the message box a strip of some 20 dp there, and nobody saw what they typed. So what stands
 * over a conversation goes while this is true, and is there again with the keyboard gone.
 */
@Composable
fun typingInLowWindow(): Boolean {
    val keyboard = WindowInsets.ime; val bar = WindowInsets.navigationBars; val density = LocalDensity.current
    // Asked once for the whole way up, and not at each step of it.
    val up by remember(keyboard, bar, density) { derivedStateOf { keyboard.getBottom(density) > bar.getBottom(density) } }
    return up && LocalConfiguration.current.screenHeightDp < LOW_WINDOW_DP
}
