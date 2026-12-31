package com.silencelen.huginn.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.silencelen.huginn.data.Round
import com.silencelen.huginn.ui.RoundDraft
import com.silencelen.huginn.ui.toDraft

/**
 * The rounds somebody is writing: a new one, and changes to those there are. The app keeps them, as it keeps what is half written in every
 * message box: Escape and a look at another page leave the editor and lose nothing. Cancel, Save and Delete are done with it.
 */
class RoundEdits {
    /** One of them. [round] is null for a new one, and [was] is what the fields held before anybody wrote in them. */
    class Edit internal constructor(val round: Round?, private val was: RoundDraft, draft: RoundDraft) {
        var draft by mutableStateOf(draft)
        var saving by mutableStateOf(false)
        var error by mutableStateOf<String?>(null)

        /** The same writing over what the round is by now: a field nobody wrote in is as the round has it, or saving would put that back. */
        internal fun over(now: Round): Edit {
            val its = now.toDraft()
            fun <T> of(field: (RoundDraft) -> T): T = if (field(draft) != field(was)) field(draft) else field(its)
            return Edit(now, its, RoundDraft(
                title = of { it.title }, prompt = of { it.prompt }, goal = of { it.goal }, kind = of { it.kind }, at = of { it.at }, days = of { it.days },
                dates = of { it.dates }, everyMinutes = of { it.everyMinutes }, tz = of { it.tz }, mode = of { it.mode }, notifyWhen = of { it.notifyWhen }, host = of { it.host },
            )).also { it.error = error }
        }
    }

    /** The one the page shows, or null: then it shows the list. */
    var open by mutableStateOf<Edit?>(null)
        private set
    private val kept = HashMap<String?, Edit>()

    /** Opens [round], or a new one, with what was written in it before. */
    fun opens(round: Round?, tz: String?) {
        val had = kept[round?.id]
        val edit = when {
            // Its answer is still to come, and is for this one.
            had != null && (round == null || had.saving) -> had
            had != null && round != null -> had.over(round)
            else -> (round?.toDraft() ?: RoundDraft(tz = tz)).let { Edit(round, it, it) }
        }
        kept[round?.id] = edit
        open = edit
    }

    /** Back to the list, and what is written stays. False where none is open. */
    fun leaves(): Boolean = (open != null).also { open = null }

    /** Done with [edit]: it was saved, or nobody wants it. */
    fun ends(edit: Edit) {
        kept.remove(edit.round?.id, edit)
        if (open === edit) open = null
    }

    /** Another server has other rounds. */
    fun clear() { kept.clear(); open = null }
}
