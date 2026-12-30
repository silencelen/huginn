package com.silencelen.huginn.ui

import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.KeyEvent

internal actual fun pressNow(): Long = System.currentTimeMillis()

internal actual fun keyMadeAt(event: KeyEvent): Long = event.awtEventOrNull?.`when` ?: pressNow()

internal actual val pressesInTurn: Boolean = true

internal actual val newWhenBack: Boolean = false
