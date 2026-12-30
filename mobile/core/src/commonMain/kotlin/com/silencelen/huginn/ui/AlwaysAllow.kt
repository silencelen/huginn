package com.silencelen.huginn.ui

import com.silencelen.huginn.data.SessionQuestion
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What "Always allow" allows, in words: read from what the server offers for that choice, which is the very thing the answer sends back.
 *
 * Not taken from the terminal's own row ("Yes, and don't ask again for …"): nothing says which question that row belongs to when two of
 * them wait, and it is cut at its width. A part this app does not know is shown as the server sent it, and the card says so.
 *
 * @param lines one for each thing it allows.
 * @param lead stands over them.
 * @param known false where one of [lines] is not in words.
 */
data class AlwaysAllow(val lines: List<String>, val known: Boolean, val lead: String = if (known) LEAD else UNKNOWN) {
    companion object {
        const val LEAD = "“Always allow” also allows, from now on:"
        const val UNKNOWN = "The server does not say in words what “Always allow” allows. It sent:"

        /** By [question]: in the server's words, and in this app's own where an older server has none. Null where nothing is offered. */
        fun of(question: SessionQuestion): AlwaysAllow? {
            val own = of(question.suggestions) ?: return null
            val said = question.always ?: return own
            // Nothing in it: then nobody has said what the answer allows.
            if (said.lines.isEmpty()) return own.copy(known = false, lead = UNKNOWN, lines = question.suggestions.orEmpty().map { it.toString() })
            return AlwaysAllow(said.lines, said.known, said.lead.ifBlank { if (said.known) LEAD else UNKNOWN })
        }

        /** Null where that choice is not offered at all. */
        fun of(offered: List<JsonElement>?): AlwaysAllow? {
            if (offered.isNullOrEmpty()) return null
            val said = offered.map { words(it) }
            return AlwaysAllow(offered.indices.flatMap { said[it] ?: listOf(offered[it].toString()) }, said.all { it != null })
        }

        /** Null where any of it is not understood: half of what it allows would be a lie. */
        private fun words(e: JsonElement): List<String>? {
            val o = e as? JsonObject ?: return null
            val until = when (o.text("destination")) {
                "session" -> "until this session ends"
                "localSettings" -> "in this project, on this server"
                "projectSettings" -> "in this project, for everybody who works on it"
                "userSettings" -> "in every project on this server"
                else -> return null
            }
            val known = setOf("type", "destination")
            return when (o.text("type")) {
                "addRules" -> {
                    if (o.text("behavior") != "allow" || (o.keys - known - setOf("rules", "behavior")).isNotEmpty()) return null
                    val rules = (o["rules"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: return null
                    rules.map { r -> (r as? JsonObject)?.let(::rule)?.let { "$it, $until" } ?: return null }
                }
                "addDirectories" -> {
                    if ((o.keys - known - "directories").isNotEmpty()) return null
                    val dirs = (o["directories"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: return null
                    dirs.map { d -> (d as? JsonPrimitive)?.takeIf { it.isString }?.let { "files in ${it.content} and below, $until" } ?: return null }
                }
                "setMode" -> {
                    if ((o.keys - known - "mode").isNotEmpty()) return null
                    when (o.text("mode")) {
                        "acceptEdits" -> listOf("every change to files, without asking, $until")
                        "bypassPermissions" -> listOf("EVERYTHING, without asking, $until")
                        else -> null
                    }
                }
                else -> null
            }
        }

        /** `Bash` with `npm run build:*`: "commands that begin with npm run build". */
        private fun rule(r: JsonObject): String? {
            if ((r.keys - setOf("toolName", "ruleContent")).isNotEmpty()) return null
            val tool = r.text("toolName")?.takeIf { it.isNotBlank() } ?: return null
            val what = r["ruleContent"]
            val on = r.text("ruleContent")
            if (what != null && on == null && what.toString() != "null") return null
            val start = on?.let { if (it.endsWith(":*")) it.dropLast(2) else if (it.endsWith(" *")) it.dropLast(2) else null }
            return when {
                on.isNullOrBlank() || on.all { it in ANYTHING } -> "everything $tool does"
                tool != "Bash" -> "$tool for “$on”"
                start == null && '*' in on -> "commands like “$on”"
                start == null -> "the command “$on”"
                '*' in start -> "commands like “$on”"
                else -> "commands that begin with “$start”"
            }
        }

        /** A rule of nothing but these (`*`, `:*`) leaves nothing out. */
        private const val ANYTHING = "*: "

        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
