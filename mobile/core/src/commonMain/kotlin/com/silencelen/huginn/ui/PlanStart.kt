package com.silencelen.huginn.ui

/**
 * The plan in the conversation's row of `ExitPlanMode`. The server sends the tool's input as one line of JSON, cut after some hundred
 * letters: read out of that, it can be drawn like any other text.
 *
 * @property cut the server sent no more than this.
 */
data class PlanStart(val text: String, val cut: Boolean) {
    /** Whether [plan] is this one and goes on after it. The last letter may be half of one: it was cut there. */
    fun startsIn(plan: String?): Boolean {
        fun letters(of: String) = of.filterNot { it.isWhitespace() }
        return plan != null && letters(plan).startsWith(letters(text).dropLast(1))
    }

    companion object {
        const val TOOL: String = "ExitPlanMode"
        const val CUT: String = "This is the start of the plan. The server keeps no more of it here."
        private const val FIELD = "\"plan\":\""

        /** Null where there is no plan in [input]: that is shown as it is. */
        fun of(input: String?): PlanStart? {
            val at = input?.indexOf(FIELD)?.takeIf { it >= 0 } ?: return null
            val out = StringBuilder()
            var i = at + FIELD.length
            while (i < input.length) {
                val c = input[i++]
                if (c == '"') return PlanStart(out.toString(), cut = false)
                if (c != '\\') { out.append(c); continue }
                when (val e = input.getOrNull(i++)) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> Unit
                    'b', 'f' -> out.append(' ')
                    'u' -> {
                        out.append(input.substring(i, minOf(i + 4, input.length)).takeIf { it.length == 4 }?.toIntOrNull(16)?.toChar() ?: break)
                        i += 4
                    }
                    null, '…' -> break
                    else -> out.append(e)
                }
            }
            return PlanStart(out.toString().removeSuffix("…"), cut = true)
        }
    }
}

/** How long a plan is, for somebody who is to read it: nobody has a feeling for 23,456 characters. */
object PlanPages {
    private const val PAGE = 2_000

    /** `about 12 pages`. */
    fun words(characters: Int): String {
        val pages = (characters + PAGE / 2) / PAGE
        return when { characters < PAGE * 3 / 4 -> "less than a page"; pages <= 1 -> "about 1 page"; else -> "about ${LongText.count(pages)} pages" }
    }
}
