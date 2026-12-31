package com.silencelen.huginn.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * One thing a session is asking, as the daemon's request registry serves it
 * (`GET /v1/sessions/:name/questions`, and `Screen.questions`).
 *
 * This is the REQUEST, not the pane: Claude Code's own PermissionRequest hook
 * parked it, so the card has the exact tool input — every question of an
 * AskUserQuestion with its options and descriptions, the command a Bash prompt
 * wants to run, the plan text — whatever the terminal happens to be wide enough
 * to draw. Answering goes back to that hook by [id]; the [fingerprint] is the
 * request's identity (its kind, tool and exact input) and travels with the answer
 * so the daemon can refuse one meant for a request that has since changed.
 *
 * @property kind `ask` (AskUserQuestion), `permission` (any other tool), `plan` (ExitPlanMode),
 *   `session` (Claude's own `start_session` tool asking for a new session; appd 3.17).
 * @property input the tool's exact input: `{questions: [...]}` for an ask, the
 *   tool's own fields for a permission, `{plan, planFilePath}` for a plan,
 *   `{directory, prompt, name}` for a session request.
 * @property requester who asked a session request: the session's name, or the
 *   chat's id, whichever it came from. Null on every other kind.
 * @property expiresAt when a session request is withdrawn by the daemon (ms), an
 *   hour after it was asked. Null on every other kind.
 * @property waitsUntil until when Claude Code waits before it blocks a permission by itself (ms), where its dialog counts down.
 * @property note what Claude Code itself says over a permission's question of why it asks, where it says that: its safety check flagged it,
 *   or it is out of reach. Null from an older server.
 * @property planCut the plan in [input] is the start of one of [planLength] characters: the rest is at `…/questions/:id/plan`
 *   ([WholePlan]). False from an older server, which does not say it.
 * @property always what [suggestions] allow, in the server's words. Null where nothing is offered, and from an older server.
 * @property suggestions the CLI's own permission suggestions, what "Always allow"
 *   would write; passed back verbatim, never composed here.
 * @property bound answerable from the card (through the hook, or the keys for a
 *   plan's approval). False with [fallback] `screen` means: steer to the Screen tab.
 */
@Serializable
data class SessionQuestion(
    val id: String = "",
    val kind: String = "",
    val toolName: String = "",
    val agentId: String? = null,
    val agentType: String? = null,
    val mcpServer: String? = null,
    val input: JsonObject? = null,
    val suggestions: List<JsonElement>? = null,
    val fingerprint: String? = null,
    val since: Long = 0,
    val bound: Boolean = false,
    val fallback: String? = null,
    val requester: QuestionRequester? = null,
    val expiresAt: Long? = null,
    val waitsUntil: Long? = null,
    val note: String? = null,
    val planCut: Boolean = false,
    val planLength: Int? = null,
    val always: AlwaysAllowed? = null,
) {
    val isAsk: Boolean get() = kind == KIND_ASK
    val isPermission: Boolean get() = kind == KIND_PERMISSION
    val isPlan: Boolean get() = kind == KIND_PLAN
    val isSession: Boolean get() = kind == KIND_SESSION

    /** The session request, typed; null for anything else or a malformed input. */
    fun sessionRequest(): SessionRequestSpec? {
        if (!isSession) return null
        val input = input ?: return null
        return runCatching { QuestionJson.decodeFromJsonElement(SessionRequestSpec.serializer(), input) }.getOrNull()
    }

    /**
     * Who asked a session request, in words: "asked by <session>", "asked from a
     * chat", or null when the daemon did not say. The chat id is not shown — it
     * is an opaque key and a reader cannot act on it from here.
     */
    fun requesterWords(): String? {
        val r = requester ?: return null
        r.sessionName?.takeIf { it.isNotBlank() }?.let { return "asked by $it" }
        if (!r.chatId.isNullOrBlank()) return "asked from a chat"
        return null
    }

    /** "expires in 42m" / "expires in 1h" / "expired", or null without a deadline. */
    fun expiryWords(nowMs: Long): String? {
        val at = expiresAt ?: return null
        val s = (at - nowMs) / 1000
        return when {
            s <= 0 -> "expired"
            s < 60 -> "expires in under a minute"
            s < 3600 -> "expires in ${s / 60}m"
            else -> "expires in ${s / 3600}h"
        }
    }

    /** The questions of an ask, typed; empty for anything else or a malformed input. */
    fun askQuestions(): List<AskQuestionSpec> {
        if (!isAsk) return emptyList()
        val input = input ?: return emptyList()
        return runCatching { QuestionJson.decodeFromJsonElement(AskInputSpec.serializer(), input).questions }
            .getOrDefault(emptyList())
    }

    /** The plan's markdown, when the runtime shipped it. */
    fun planText(): String? = input?.get("plan")?.stringOrNull()?.takeIf { it.isNotBlank() }

    /** Whether the plan goes on after what is here. An older server does not say that it cut one: it sends the first 8,000 characters. */
    fun planGoesOn(): Boolean = planCut || planLength == null && input?.get("plan")?.stringOrNull()?.length == PLAN_SENT_MAX

    /** The plan, or its start, where its card can show all of it: it is all here, or the server has the rest and this app can [ask] for it. */
    fun planShownWhole(ask: Boolean): String? = if (isPlan && (!planGoesOn() || planCut && ask)) planText() else null

    fun planFilePath(): String? = input?.get("planFilePath")?.stringOrNull()?.takeIf { it.isNotBlank() }

    /**
     * One line saying what is asked: the first question, "Plan ready", or the
     * tool and the one field a person looks at (the command, the file, the URL).
     */
    fun headline(): String = when {
        isAsk -> askQuestions().firstOrNull()?.question ?: "Claude is asking a question"
        isPlan -> "The plan is ready. Approve it to go on."
        isSession -> sessionRequest()?.directory?.takeIf { it.isNotBlank() }
            ?.let { "Claude wants to start a session in $it" } ?: "Claude wants to start a session"
        else -> {
            val detail = permissionDetail()
            val head = mcpServer?.let { "$it · ${toolName.removePrefix("mcp__${it}__")}" } ?: toolName
            if (detail.isNullOrBlank()) head else "$head: ${detail.replace(Regex("\\s+"), " ").take(200)}"
        }
    }

    /**
     * The field of a permission's input a person actually reviews: the command,
     * else the path, the URL, the pattern, else the first string field.
     */
    fun permissionDetail(): String? = shownFirst()?.value?.stringOrNull()

    private fun shownFirst(): Map.Entry<String, JsonElement>? {
        fun says(e: Map.Entry<String, JsonElement>) = !e.value.stringOrNull().isNullOrBlank()
        val i = input?.entries ?: return null
        return listOf("command", "file_path", "url", "pattern", "query", "prompt").firstNotNullOfOrNull { k -> i.firstOrNull { it.key == k && says(it) } } ?: i.firstOrNull(::says)
    }

    /**
     * The rest of a permission's input, for the folded detail under the headline:
     * every field but the one [permissionDetail] already showed, as `key: value`
     * lines, long values clipped. An Edit's old/new text is what you want to read
     * before saying yes; a 40 KB field is not.
     */
    fun permissionLines(): List<String> {
        val i = input ?: return emptyList()
        val shown = shownFirst()?.key
        return i.entries
            .filter { (k, _) -> k != shown }
            .map { (k, v) -> "$k: ${(v.stringOrNull() ?: v.toString()).take(DETAIL_CLIP)}" }
    }

    /** What [permissionLines] lists, all of it: nothing on a card that asks for a yes is cut without a word. Null where there is no more. */
    fun permissionRest(): String? {
        val i = input ?: return null
        val shown = shownFirst()?.key
        return i.entries.filter { (k, _) -> k != shown }
            .joinToString("\n") { (k, v) -> (v.stringOrNull() ?: v.toString()).let { if ('\n' in it) "$k:\n$it" else "$k: $it" } }.takeIf { it.isNotEmpty() }
    }

    /** The question as a card holds it: another [fingerprint] under the same id is another question, and nothing of the old card is left. */
    val cardKey: String get() = "$id:${fingerprint.orEmpty()}"

    companion object {
        private const val PLAN_SENT_MAX = 8_000

        const val KIND_ASK = "ask"
        const val KIND_PERMISSION = "permission"
        const val KIND_PLAN = "plan"
        const val KIND_SESSION = "session"
        const val DETAIL_CLIP = 2000
    }
}

/**
 * What "Always allow" allows, for how long and where, in words.
 *
 * @property known false where some of it is not known in words: that line is what Claude Code sent.
 * @property lead stands over [lines], one for each thing.
 */
@Serializable
data class AlwaysAllowed(
    val known: Boolean = false,
    val lead: String = "",
    val lines: List<String> = emptyList(),
)

/** `GET /v1/sessions/:name/questions/:id/plan`. [fingerprint] is the question's: a yes with it is one to the plan that was read. */
@Serializable
data class WholePlan(
    val id: String = "",
    val fingerprint: String = "",
    val plan: String = "",
    val planLength: Int = 0,
    val planCut: Boolean = false,
)

private fun JsonElement.stringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private val QuestionJson = Json { ignoreUnknownKeys = true; isLenient = true }

@Serializable
private data class AskInputSpec(val questions: List<AskQuestionSpec> = emptyList())

/**
 * A `start_session` request's input, as the tool was called: where the new
 * session should run, the WHOLE first prompt it would be given, and the name
 * Claude suggested — null when it left the choice to the person.
 */
@Serializable
data class SessionRequestSpec(
    val directory: String = "",
    val prompt: String = "",
    val name: String? = null,
)

/** Who parked a session request: a session by name, or a chat by id. */
@Serializable
data class QuestionRequester(
    val sessionName: String? = null,
    val chatId: String? = null,
)

/**
 * One question of an AskUserQuestion, as the tool was called (Claude Code
 * 2.1.306's schema). [kind] is `choice` unless the tool said `text` (a free
 * box, [placeholder]) or `number` ([min]..[max] by [step], [default], [unit]);
 * those two are gated in the CLI and arrive rarely, but a card must draw them
 * rather than drop the question.
 */
@Serializable
data class AskQuestionSpec(
    val question: String = "",
    val header: String? = null,
    val kind: String = "choice",
    val description: String? = null,
    val options: List<AskOptionSpec> = emptyList(),
    val multiSelect: Boolean = false,
    val placeholder: String? = null,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val default: Double? = null,
    val unit: String? = null,
) {
    val isChoice: Boolean get() = kind == "choice" || kind.isBlank()
    val isText: Boolean get() = kind == "text"
    val isNumber: Boolean get() = kind == "number"
}

/** One option: its label, the explanation, and a preview shown when it is focused. */
@Serializable
data class AskOptionSpec(
    val label: String = "",
    val description: String? = null,
    val preview: String? = null,
)

/**
 * What a person chose for one question, collected by the card's stepper.
 * [One] a label (or "Other…" text — the daemon does not care which), [Many]
 * the labels of a multi-select, [Text] the words of a text or number question.
 */
sealed class AnswerValue {
    data class One(val label: String) : AnswerValue()
    data class Many(val labels: List<String>) : AnswerValue()
    data class Text(val text: String) : AnswerValue()
}

/** `GET /v1/sessions/:name/questions`. */
@Serializable
data class SessionQuestions(val questions: List<SessionQuestion> = emptyList())

/**
 * What `POST /v1/sessions/:name/questions/:id` (and a chat's `/questions/:qid`)
 * reports back; a 409 decodes here too, and so does a session request's create
 * refusal (400/409 with [question] still waiting).
 */
@Serializable
data class QuestionAnswerResult(
    val ok: Boolean = false,
    /** `hook` when Claude Code's own hook took the decision, `keys` when the pane was typed into, `daemon` for a session request. */
    val via: String? = null,
    /** `gone`, `changed` or `unbound` on a refusal; ordinary, never retried. */
    override val reason: String? = null,
    override val error: String? = null,
    override val ended: String? = null,
    /** A session request: whether the session was created. Null on every other kind. */
    val started: Boolean? = null,
    /** The name the created session actually got. */
    val name: String? = null,
    val cwd: String? = null,
    /**
     * A session request whose create was refused (the name is taken, the
     * directory is gone) comes back WITH the still-waiting question, so the card
     * stays up, shows [error], and can be answered again with another name.
     */
    val question: SessionQuestion? = null,
) : AnswerRefused

/**
 * The answer bodies, built in one place so both apps send the same bytes.
 *
 * Pure, and the rules are the daemon's (lib/questions.js): an ask is answered
 * WHOLE — every question present, a string for one choice or typed text, an
 * array only for a multi-select (labels holding `, ` are safe that way, which
 * is why nothing here joins them); a permission is `allow` (with the prompt's
 * own suggestions when "always" was asked) or `deny` with the person's words;
 * a plan is approved, or sent back with what should change.
 */
object QuestionAnswers {
    /**
     * The ask body, or null when a question has no answer yet — the card keeps
     * the stepper open rather than sending half an answer the daemon refuses.
     */
    fun askBody(question: SessionQuestion, answers: Map<String, AnswerValue>, response: String? = null): JsonObject? {
        val specs = question.askQuestions()
        if (specs.isEmpty()) return null
        val out = buildJsonObject {
            for (spec in specs) {
                val v = answers[spec.question] ?: return null
                when (v) {
                    is AnswerValue.One -> put(spec.question, JsonPrimitive(v.label))
                    is AnswerValue.Text -> put(spec.question, JsonPrimitive(v.text))
                    is AnswerValue.Many -> {
                        if (!spec.multiSelect) return null
                        put(spec.question, JsonArray(v.labels.map { JsonPrimitive(it) }))
                    }
                }
            }
        }
        return buildJsonObject {
            put("answers", out)
            response?.takeIf { it.isNotBlank() }?.let { put("response", JsonPrimitive(it)) }
        }
    }

    /**
     * A permission. [always] passes the CLI's own [SessionQuestion.suggestions]
     * back as `updatedPermissions`; with none offered it is a plain allow.
     * [message] turns a No into "No, tell Claude what to change".
     */
    fun permissionBody(question: SessionQuestion, allow: Boolean, always: Boolean = false, message: String? = null): JsonObject =
        buildJsonObject {
            put("behavior", JsonPrimitive(if (allow) "allow" else "deny"))
            if (allow && always) {
                question.suggestions?.takeIf { it.isNotEmpty() }?.let { put("updatedPermissions", JsonArray(it)) }
            }
            if (!allow) message?.trim()?.takeIf { it.isNotEmpty() }?.let { put("message", JsonPrimitive(it)) }
        }

    /** A plan: approve (keeping the mode unless [autoMode]), or feedback, which needs words. */
    fun planBody(approve: Boolean, message: String? = null, autoMode: Boolean = false): JsonObject? {
        if (approve) {
            return buildJsonObject {
                put("behavior", JsonPrimitive("allow"))
                if (autoMode) put("mode", JsonPrimitive("auto"))
            }
        }
        val words = message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return buildJsonObject {
            put("behavior", JsonPrimitive("deny"))
            put("message", JsonPrimitive(words))
        }
    }

    /**
     * A session request: Start, with the name the person settled on (blank or
     * null means "the one Claude suggested, else the directory's"); or Decline
     * with the optional words, which the tool reads back as `declined: <words>`.
     *
     * ⚠ START CARRIES `start: true` AND THE QUESTION'S ID (fourth security scan
     * 2026-11-03, F1). The daemon (appd 3.17) accepts a session start ONLY in
     * this shape: it is what proves the answer came from the card that showed
     * the whole prompt, and not from a generic permission card, a notification
     * button or the row-number route. A bare `{behavior:"allow"}` is refused
     * `409 unsupported` and the request stays on the card. Decline is unchanged.
     */
    fun sessionBody(question: SessionQuestion, allow: Boolean, name: String? = null, message: String? = null): JsonObject =
        buildJsonObject {
            put("behavior", JsonPrimitive(if (allow) "allow" else "deny"))
            if (allow) {
                put("start", JsonPrimitive(true))
                put("id", JsonPrimitive(question.id))
                name?.trim()?.takeIf { it.isNotEmpty() }?.let { put("name", JsonPrimitive(it)) }
            }
            if (!allow) message?.trim()?.takeIf { it.isNotEmpty() }?.let { put("message", JsonPrimitive(it)) }
        }

    /** True when every question of an ask has an answer, so the stepper may submit. */
    fun complete(question: SessionQuestion, answers: Map<String, AnswerValue>): Boolean =
        question.askQuestions().let { specs -> specs.isNotEmpty() && specs.all { answers.containsKey(it.question) } }

    /** How a chosen label reads back in the "1 of 2" summary. */
    fun summary(value: AnswerValue): String = when (value) {
        is AnswerValue.One -> value.label
        is AnswerValue.Text -> value.text
        is AnswerValue.Many -> if (value.labels.isEmpty()) "none" else value.labels.joinToString(", ")
    }
}

/** The one place a question's `since` becomes "waiting for 2m". */
fun SessionQuestion.waitingFor(nowMs: Long): String {
    val s = ((nowMs - since) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60}m"
        else -> "${s / 3600}h"
    }
}

/** A JSON object is what the daemon takes; the HTTP layer adds the fingerprint. */
typealias AnswerBody = JsonObject
