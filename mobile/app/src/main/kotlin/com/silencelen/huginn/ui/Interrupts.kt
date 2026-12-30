package com.silencelen.huginn.ui

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.TranscriptPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Interrupts a session the way Esc does at the keyboard. ⚠ NEVER AT A QUESTION: Esc is an answer there, and the answer is no ([InterruptWords]).
 * The button is there for as long as the session was at work when it was last looked at, and the menu always, so the server looks once more
 * and presses nothing then. An older server does not know that word, and presses: what this phone sees of a question itself comes first.
 *
 * @param asks whether this phone knows of a question that waits in that session
 */
class Interrupts(
    private val scope: CoroutineScope,
    private val client: () -> HuginnClient,
    private val asks: (String) -> Boolean,
    private val tells: (String) -> Unit,
    private val refused: (Throwable) -> Unit,
) {
    /** The session that somebody wants to interrupt and that waits for an answer. */
    private val _asking = MutableStateFlow<String?>(null)
    val asking: StateFlow<String?> = _asking.asStateFlow()

    fun leaves() { _asking.value = null }

    fun presses(name: String) { if (asks(name)) _asking.value = name else sends(name, unlessAsking = true) }

    /** Esc whatever is there: for the one who was told of the question. */
    fun anyway(name: String) { leaves(); sends(name, unlessAsking = false) }

    private fun sends(name: String, unlessAsking: Boolean) {
        scope.launch {
            runCatching { client().sendKeys(name, keys = listOf("Escape"), unlessAsking = unlessAsking) }
                .onSuccess { tells("Sent Esc to $name") }
                .onFailure { if (unlessAsking && (it as? HuginnClient.HuginnException)?.reason == "asking") _asking.value = name else refused(it) }
        }
    }

    companion object {
        /** Of the list's [row], and of what the session itself says where it is open: the list stands still beside that on a folded phone. */
        fun known(row: Session?, page: TranscriptPage?, shows: Screen?): Boolean =
            row?.state == "attention" || page?.state == "attention" ||
                shows != null && PromptGate.hasQuestion(shows.prompt, shows.ask, shows.planPending, shows.questions)
    }
}
