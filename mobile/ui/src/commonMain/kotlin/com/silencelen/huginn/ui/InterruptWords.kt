package com.silencelen.huginn.ui

import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.silencelen.huginn.ui.system.TextButton

/**
 * AN INTERRUPT NEVER SAYS NO TO A QUESTION. Esc stops Claude at work, and where a question waits it turns that down. So whoever presses
 * Interrupt then is told of the question and led to it, and Esc goes only to the one more press that is called that. The same words on every
 * client. The Esc of a Screen tab is a key, for whoever sees what is there.
 */
object InterruptWords {
    const val TITLE = "Interrupt"
    const val ASKS = "It waits for an answer from you. Esc turns down what it asks."
    const val SHOW = "Show the question"
    const val ESC = "Send Esc"
}

/** Says that session [name] waits for an answer, and leads to that. [onEsc] is Esc all the same. */
@Composable
fun InterruptAsksDialog(name: String, onShow: () -> Unit, onEsc: () -> Unit, onDismiss: () -> Unit) {
    DisableSelection {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { ConfirmTitle(InterruptWords.TITLE, name) },
            text = { Text(InterruptWords.ASKS) },
            confirmButton = { TextButton(onClick = onEsc) { Text(InterruptWords.ESC) } },
            dismissButton = { TextButton(onClick = onShow) { Text(InterruptWords.SHOW) } },
        )
    }
}
