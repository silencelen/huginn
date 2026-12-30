package com.silencelen.huginn.ui

import android.os.SystemClock
import androidx.compose.ui.input.key.KeyEvent

internal actual fun pressNow(): Long = SystemClock.uptimeMillis()

internal actual fun keyMadeAt(event: KeyEvent): Long = event.nativeKeyEvent.downTime

internal actual val pressesInTurn: Boolean = false

internal actual val newWhenBack: Boolean = true
