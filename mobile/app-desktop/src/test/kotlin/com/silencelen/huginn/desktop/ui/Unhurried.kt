package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.silencelen.huginn.ui.LocalPressClock

private var looks = 9_000_000_000L

/** For tests of what a card does, not of when it may be pressed: a second passes between any two looks at the clock its presses are judged by. */
@Composable
internal fun Unhurried(content: @Composable () -> Unit) = CompositionLocalProvider(LocalPressClock provides { looks += 1_000; looks }, content = content)
