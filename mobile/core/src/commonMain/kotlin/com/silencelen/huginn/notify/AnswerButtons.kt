package com.silencelen.huginn.notify

/** The buttons under a question in a notice that is not the buddy's, by the rule of that one ([AskTurns.buttons]): what does not fit is not there, and nothing is cut. */
object AnswerButtons {
    private const val ADVISED = "(Recommended)"

    /**
     * What goes on them, of [answers], numbered as in their session, in a row with room for [room], where each takes as much as [wide] says of its
     * words. Where one is left out [AskTurns.MORE] says so. None at all where there is no room for any: the notice itself opens the session.
     */
    fun of(answers: List<Ask.Answer>, room: Int, wide: (String) -> Int): List<Ask.Answer> {
        fun row(says: (String) -> String): List<Ask.Answer> {
            val all = answers.map { it.copy(label = "${it.number}. ${says(it.label.trim())}", goesOn = it.goesOn || it.label.trimEnd().endsWith(":")) }
            return AskTurns.buttons(all, room, wide) - AskTurns.LATER
        }
        // The mark of what is advised is no part of the answer, and goes before an answer does.
        return row { it }.takeIf { it.isNotEmpty() && AskTurns.MORE !in it } ?: row { it.removeSuffix(ADVISED).trimEnd() }
    }
}
