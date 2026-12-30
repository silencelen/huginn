package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * How the cause behind a sentence of [LinkWords] is shown to whoever looks for it. The desktop hangs its tip here; there is no pointer to
 * rest on a word on the phone, where nothing is hung.
 */
val LocalCauseTip = staticCompositionLocalOf<@Composable (cause: String, modifier: Modifier, content: @Composable () -> Unit) -> Unit> {
    { _, modifier, content -> Box(modifier) { content() } }
}

/** [content] shows [said]. If that is one of [LinkWords]' sentences, or has one in it, what the network said is behind it. */
@Composable
fun WithCause(said: String?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val cause = LinkWords.causeOf(said)
    if (cause == null) Box(modifier) { content() } else LocalCauseTip.current(cause, modifier, content)
}
