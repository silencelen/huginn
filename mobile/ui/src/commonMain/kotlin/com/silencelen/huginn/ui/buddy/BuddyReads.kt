package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalWindowInfo
import com.silencelen.huginn.data.BuddyLine
import kotlinx.coroutines.delay

/** So long it takes to read [words] once somebody has looked there, which they do within [least]. Longer for whoever has told their device that they need longer. */
@Composable
internal fun readingMs(words: String, least: Long): Long =
    (least + words.length * LETTER_MS).let { ms -> LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(ms, containsText = true) ?: ms }

/**
 * What it says beside something else, as under the list, need not stand there for long: once this window has been before somebody for as
 * long as it takes to come upon [line] and to read it, [onRead] hears of that. In the back, or with nobody there ([attended]), it waits.
 */
@Composable
internal fun ReadInTime(line: BuddyLine?, attended: Boolean, onRead: (Long) -> Unit) {
    val reads by rememberUpdatedState(onRead)
    if (line == null || !attended || !LocalWindowInfo.current.isWindowFocused) return
    val ms = readingMs(line.text, BESIDE_MS)
    LaunchedEffect(line.seq, ms) { delay(ms); reads(line.seq) }
}

/** Whoever has a list or a chat before them comes upon it within this. */
internal const val BESIDE_MS = 20_000L
private const val LETTER_MS = 60L
