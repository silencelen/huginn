package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import com.silencelen.huginn.ui.system.HouseDialog
import com.silencelen.huginn.ui.system.takesKeyboard

/**
 * What a session is to be called, from what stands in the field: [to] as the server takes it, or null where there is nothing to rename,
 * with the [problem] if what is written cannot be a name. It is never made into another one: "blue-roof" became "blue_roof" that way.
 */
class SessionRename private constructor(val to: String?, val problem: String?) {
    companion object {
        fun of(from: String, written: String): SessionRename {
            val to = written.trim().lowercase()
            // An older session has a name that a new one could not have, and nobody has written that now.
            if (to.isEmpty() || to == from.lowercase()) return SessionRename(null, null)
            val problem = SessionNameRules.nameProblem(written)
            return SessionRename(to.takeIf { problem == null }, problem)
        }
    }
}

/** The one dialog for it, in the open session and in the list. */
@Composable
fun RenameSessionDialog(from: String, onDismiss: () -> Unit, onRename: (String) -> Unit) =
    RenameDialog("Rename $from", from, SessionNameRules.HINT, onDismiss, { SessionRename.of(from, it).run { to to problem } }, onRename)

@Composable
fun RenameChatDialog(now: String, onDismiss: () -> Unit, onRename: (String) -> Unit) =
    RenameDialog("Rename chat", now, null, onDismiss, { it.trim().takeIf { to -> to.isNotEmpty() && to != now.trim() } to null }, onRename)

/** @param reads what is written, as the new name and what is wrong with it */
@Composable
private fun RenameDialog(title: String, now: String, hint: String?, onDismiss: () -> Unit, reads: (String) -> Pair<String?, String?>, onRename: (String) -> Unit) {
    var written by remember(now) { mutableStateOf(TextFieldValue(now, TextRange(now.length))) }
    val (to, problem) = reads(written.text)
    HouseDialog(
        title = title,
        onDismiss = onDismiss,
        confirmLabel = "Rename",
        onConfirm = { to?.let(onRename) },
        confirmEnabled = to != null,
        text = {
            Column {
                OutlinedTextField(
                    value = written,
                    onValueChange = { written = it },
                    singleLine = true,
                    label = { Text("New name") },
                    isError = problem != null,
                    supportingText = (problem ?: hint)?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { to?.let(onRename) }),
                    modifier = Modifier.takesKeyboard(onPhoneToo = true),
                )
            }
        },
    )
}
