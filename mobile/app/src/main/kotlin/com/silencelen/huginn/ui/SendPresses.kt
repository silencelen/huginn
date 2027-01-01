package com.silencelen.huginn.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A press of Send, from the tap until its message is composed.
 *
 * ⚠⚠ THE BOX EMPTIES AT THE PRESS, AND A COMPOSER SENDS ONE PRESS AT A TIME.
 * A send waits for its composer's uploads to land before the message is composed
 * (up to [AttachmentSlots.SETTLE_TIMEOUT_MS]), and it used to wait with the text
 * still in the box and nothing marked. The tap looked like it had done nothing, a
 * second tap started a second send, and when the photo landed both went out: the
 * first with the photo, the second with the same words alone, so Claude was told
 * to do the thing twice. Words typed during the wait were then wiped, unsent, by
 * the clear that followed it.
 *
 * Now the box is emptied at the press, which is the desktop's rule (the send
 * carries the text, and a refused send puts it back), and a press waits its turn
 * behind an earlier press on the SAME composer instead of racing it for the
 * attachments. A second tap therefore sends only what was typed after the first,
 * and the photo rides the message it was attached for. Other composers are not
 * held up.
 *
 * ⚠ WHAT IS STAGED AT THE PRESS IS THIS MESSAGE'S, and nobody else's: not the
 * next one's, and not the screen's, which gives up what is staged as it goes.
 * Whoever sent a photo and went on to something else sent the words without it.
 *
 * A plain class for the reason [AttachmentSlots] is one: the view model is an
 * `AndroidViewModel`, and nothing that needs an `Application` can be tested here.
 */
class SendPresses(private val slots: AttachmentSlots) {

    private val turns = HashMap<String, Mutex>()

    private fun turnFor(owner: String): Mutex = synchronized(turns) { turns.getOrPut(owner) { Mutex() } }

    /** The composer [from] is called [to] from now on. What is sent there still waits for what was sent before. */
    fun renamed(from: String, to: String) = synchronized(turns) { turns.remove(from)?.let { turns[to] = it }; Unit }

    /** What [owner]'s composer sends to has ended. The next one can have its name, and waits for nothing that was sent to this one. */
    fun ended(owner: String) = synchronized(turns) { turns.remove(owner); Unit }

    /**
     * Presses Send on [owner]'s composer. [clearDraft] runs now; [send] runs after
     * any earlier press on this composer has gone, once this message's uploads
     * have settled, and is where they are taken ([AttachmentSlots.take]) and the
     * message built. Without [withFiles] what is staged stays there for the next one.
     */
    fun press(scope: CoroutineScope, owner: String, clearDraft: () -> Unit, withFiles: Boolean = true, send: suspend (files: Set<String>) -> Unit): Job {
        clearDraft()
        val files = if (withFiles) slots.claim(owner) else emptySet()
        val turn = turnFor(owner)
        return scope.launch {
            turn.withLock {
                slots.settle(owner, its = files)
                send(files)
            }
        }
    }
}
