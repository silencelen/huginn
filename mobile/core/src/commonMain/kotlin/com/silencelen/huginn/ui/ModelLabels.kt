package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Device
import com.silencelen.huginn.data.ModelChoice

/**
 * How a model and an effort level are written for a person, and which rows a
 * picker offers at each SITE.
 *
 * In `:core` because the two clients must not disagree about it — and because
 * the local-model rules are exactly the kind of thing that must not fork: a
 * session picker offering a local model would be a fake control (a session chip
 * types `/model` keystrokes into a live Claude pane), and a chat picker hiding
 * them would hide the feature.
 */
object ModelLabels {

    /** Where a model menu is rendered; it decides which rows exist. */
    enum class PickerSite { SESSION, CHAT }

    /** Used only until the host's own list arrives, and if discovery ever fails. */
    val FALLBACK_MODELS: List<Pair<String, String>> = listOf(
        "fable" to "Fable",
        "opus" to "Opus",
        "sonnet" to "Sonnet",
        "haiku" to "Haiku",
    )

    val EFFORTS: List<String> = listOf("low", "medium", "high", "xhigh", "max")

    /** The reason the mode control is pinned on a local chat. One string, both platforms. */
    const val LOCAL_ASK_ONLY = "local models only answer (Ask)"

    /**
     * A session's permission mode as people read it: Claude Code reports
     * "acceptEdits", "bypassPermissions", and the Mode button printed that with
     * its first letter raised ("AcceptEdits"). Unknown modes are split at their
     * capitals the same way, so a new one still reads as words.
     */
    fun permissionMode(mode: String?): String? {
        val m = mode?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when (m) {
            "default" -> "Default"
            "acceptEdits" -> "Accept edits"
            "plan" -> "Plan"
            "bypassPermissions" -> "Bypass permissions"
            "dontAsk" -> "Don't ask"
            "auto" -> "Auto"
            else -> m.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase().replaceFirstChar { it.uppercase() }
        }
    }

    /** `xhigh` reads as `Xhigh`; an unknown or missing level falls back to the word. */
    fun effort(effort: String?): String =
        effort?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() } ?: "Effort"

    /**
     * The label for the model control.
     *
     * Both sources already carry the version — the pane writes "Opus 5" and the
     * server formats ids into "Opus 4.8" — so this must NOT collapse them to a
     * family name. The phone's did once, which is why the control said "Opus"
     * when the difference between Opus 5 and Opus 4.8 is the whole question.
     * A local id shows its display name when the list carries it, and a Claude id the list lacks is called by its [named] name.
     */
    fun model(model: String?, models: List<ModelChoice> = emptyList()): String {
        val m = model?.trim()?.takeIf { it.isNotEmpty() } ?: return "Model"
        return models.firstOrNull { it.id == m }?.display?.takeIf { it.isNotBlank() } ?: named(m)
    }

    /** A Claude model's id as its name: "claude-opus-5-5" is "Opus 5.5", with or without a date behind it. Any other id stays as it is. */
    fun named(id: String): String {
        val parts = id.takeIf { it.startsWith("claude-") }?.removePrefix("claude-")?.removeSuffix("-latest")?.split("-")
            ?.filterNot { it.length == 8 && it.all(Char::isDigit) }?.filter { it.isNotEmpty() }.orEmpty()
        val (numbers, words) = parts.partition { it.first().isDigit() }
        if (words.isEmpty()) return id
        return (words.map { w -> w.replaceFirstChar { it.uppercase() } } + numbers.joinToString(".")).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /**
     * The rows a model menu offers.
     *
     * SESSION sites get Claude rows only — a session chip types `/model` into a
     * live pane, and a local row there could never work. CHAT sites also get
     * the AVAILABLE local rows (their display already names the machine, e.g.
     * "Qwen3 8B - DESKPC"); an unreachable machine's rows are absent, the
     * same way an offline device reads in its own list — a pickable row that
     * always fails would be the fake control this object exists to forbid.
     *
     * The same rule is why a STARTED chat's menu shrinks: the daemon pins a
     * chat with history to its family and machine (the transcript lives where
     * it ran), so a started local chat offers only its own machine's rows and
     * a started Claude chat offers no machines at all. An unstarted chat may
     * re-decide freely — the daemon accepts that since 2.77.0 — so its menu
     * stays whole. Callers that do not know the chat's state keep the old
     * behaviour by omission, which is only correct for creation-time menus.
     */
    fun options(
        models: List<ModelChoice>,
        site: PickerSite,
        current: String? = null,
        started: Boolean = false,
    ): List<Pair<String, String>> =
        // ⚠ A PENDING ROW IS NEVER AN OPTION: the installed CLI cannot run it, so
        // a session chip would type a `/model` the pane refuses and a chat would
        // 400. It is drawn by [pendingRows] instead, greyed.
        offered(models.filterNot { isPending(it) }, site, current, started)

    private fun offered(
        models: List<ModelChoice>,
        site: PickerSite,
        current: String?,
        started: Boolean,
    ): List<Pair<String, String>> {
        if (models.isEmpty()) return FALLBACK_MODELS
        val claude = models.filter { it.family != "local" }.map { it.id to it.display }
        if (site == PickerSite.SESSION) return claude.ifEmpty { FALLBACK_MODELS }
        if (started && isLocal(current, models)) {
            val host = models.firstOrNull { it.id == current }?.host
            val sameMachine = models
                .filter { it.family == "local" && it.available && it.host != null && it.host == host }
                // ⚠ AN EMBEDDER IS NEVER A CHAT MODEL (P-21) — except the one
                // already selected, which is a fact about this chat rather than
                // an offer, and removing it would leave a menu that cannot
                // describe its own state.
                .filter { !isEmbedding(it) || it.id == current }
                .map { it.id to it.display }
            // The machine vanished from the catalog: the only honest menu is
            // the current row itself — nothing else can be switched to.
            return sameMachine.ifEmpty { listOf((current ?: "") to model(current, models)) }
        }
        if (started) return claude.ifEmpty { FALLBACK_MODELS }
        // ⚠ EMBEDDERS ARE NOT OFFERED (P-21): `nomic-embed` was pickable as a
        // conversational model on two machines, and it answers a vector.
        val local = models.filter { it.family == "local" && it.available && !isEmbedding(it) }
            .map { it.id to it.display }
        return (claude.ifEmpty { FALLBACK_MODELS }) + local
    }

    /** Whether a row is one the host's installed Claude Code predates (see [ModelChoice.needs]). */
    fun isPending(model: ModelChoice): Boolean = !model.needs.isNullOrBlank()

    /**
     * The GREYED rows a model menu draws under its options: Claude models the
     * newest Claude Code offers and this host's CLI does not, each labelled with
     * the version it needs — e.g. `Fable 5.3 · needs Claude Code 2.1.330`.
     *
     * Shown at both sites, because both the session chip and the chat picker are
     * where somebody looks for a new model; never pickable at either (the shells
     * draw them disabled). Absent from a STARTED LOCAL chat, whose menu offers
     * only its own machine — a Claude row there, even a greyed one, describes a
     * switch the daemon would refuse for a reason the label does not give.
     */
    fun pendingRows(
        models: List<ModelChoice>,
        current: String? = null,
        started: Boolean = false,
    ): List<String> {
        if (started && isLocal(current, models)) return emptyList()
        return models.filter { isPending(it) && it.family != "local" }
            .map { "${it.display.ifBlank { it.id }} · needs Claude Code ${it.needs}" }
    }

    /** Whether this chat's model is a local-family row (machine-pinned, Ask-only). */
    fun isLocal(model: String?, models: List<ModelChoice> = emptyList()): Boolean {
        val m = model?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (m.startsWith("local-")) return true
        return models.any { it.family == "local" && it.id == m }
    }

    /** The effort menu, as (value, label) pairs like [options]. */
    fun effortOptions(): List<Pair<String, String>> =
        EFFORTS.map { it to it.replaceFirstChar { c -> c.uppercase() } }

    // ------------------------------------------------ the new-chat picker (P-03/P-21)

    /**
     * One row of the new-chat picker's WHERE IT RUNS / LOCAL AI lists, and
     * whether it can be picked.
     *
     * ⚠ REACHABILITY IS CARRIED, NOT INFERRED AT THE DRAW SITE. The phone's
     * dialog greyed the MACHINE `DESKPC` as "not reachable" and then drew
     * `Qwen3 8B - DESKPC` and `Nomic Embed - DESKPC` underneath it at full
     * brightness, as pickable options (P-21). Two rows about one machine,
     * disagreeing, four millimetres apart.
     */
    data class PickRow<T>(val row: T, val reachable: Boolean)

    /**
     * Whether a model row is an EMBEDDING model.
     *
     * ⚠ NEVER A CHAT MODEL, IN ANY STATE (P-21). `nomic-embed` was offered as a
     * conversational model on two machines. An embedder answers a vector, not a
     * sentence; picking one produces a chat that cannot work and a support
     * question about why. The serving catalog carries no capability field, so the
     * tell is the name — and "embed" does not appear in the name of any chat
     * model anybody ships.
     */
    fun isEmbedding(model: ModelChoice): Boolean =
        "embed" in model.id.lowercase() || "embed" in model.display.lowercase()

    /**
     * The machines a chat can run on, REACHABLE FIRST.
     *
     * Serving (`generate`) rows are absent: they are not places a claude run can
     * live — their machines are reached through the local-AI list — and their
     * `-llm` credential name is shown nowhere else in the product.
     *
     * ⚠ REACHABLE FIRST, AND STABLE WITHIN EACH HALF. The picker does not scroll
     * on a phone the size of the owner's (P-03: the eleventh option was off the
     * bottom and unreachable by any gesture), and the shells now scroll it — but
     * the option somebody actually wants should not be the one they have to
     * scroll for. `sortedBy` is stable in the standard library, so the daemon's
     * own order survives inside each group and the list does not reshuffle
     * whenever a machine checks in.
     */
    fun chatHosts(devices: List<Device>): List<PickRow<Device>> =
        devices.filter { it.scope != "generate" }
            .map { PickRow(it, it.online) }
            .sortedBy { if (it.reachable) 0 else 1 }

    /**
     * The local models a chat can be started on, reachable first, embedders gone.
     *
     * ⚠⚠ A MODEL IS AS REACHABLE AS ITS MACHINE, NOT AS ITS CREDENTIAL. A box
     * enrolled twice — a claude row and a `generate` row — is ONE machine wearing
     * two credentials, and the daemon says so with `Device.machine`. `available`
     * on the model row reflects only the serving credential's check-in, which is
     * how `DESKPC` could read "not reachable" as a machine while its models
     * read as live. A machine with a row that has stopped checking in is a
     * machine in an unknown state, and the picker says the same thing about every
     * row that names it.
     *
     * Unreachable rows are SHOWN and unselectable rather than hidden, the same
     * rule the machine list has always followed: a model that vanishes leaves the
     * reader wondering whether the enrolment is gone.
     */
    fun localChatRows(models: List<ModelChoice>, devices: List<Device>): List<PickRow<ModelChoice>> {
        val byId = devices.associateBy { it.id }
        // machine key -> is every row on that machine checking in
        val machineOk = HashMap<String, Boolean>()
        for (d in devices) {
            val key = d.machine ?: continue
            machineOk[key] = (machineOk[key] ?: true) && d.online
        }
        return models.asSequence()
            .filter { it.family == "local" }
            .filterNot { isEmbedding(it) }
            .map { m ->
                val serving = m.host?.let { byId[it] }
                val machine = serving?.machine
                val ok = m.available &&
                    (serving == null || serving.online) &&
                    (machine == null || machineOk[machine] != false)
                PickRow(m, ok)
            }
            .sortedBy { if (it.reachable) 0 else 1 }
            .toList()
    }
}

/**
 * The chat's fast-mode picker, in words both shells use — the same reason
 * [ModelLabels] exists: the labels are the half that must never disagree. The
 * value strings are the picker's own; [choice] maps them back to [ChatFast].
 */
object ChatFastLabels {
    const val DEFAULT_VALUE: String = ""
    const val ON_VALUE: String = "on"
    const val OFF_VALUE: String = "off"

    /** The chip reads as its current value, like the model and effort chips. */
    fun label(fast: Boolean?): String = when (fast) {
        null -> "Default speed"
        true -> "Fast"
        false -> "Normal speed"
    }

    // The menu row for a state reads as the chip does for that state (house rule:
    // one wording for one control), so the default is "Default speed" in both.
    fun options(): List<Pair<String, String>> = listOf(
        ON_VALUE to "Fast: Claude Code's fast mode, in this chat",
        OFF_VALUE to label(false),
        DEFAULT_VALUE to label(null),
    )

    fun choice(value: String): com.silencelen.huginn.data.ChatFast = when (value) {
        ON_VALUE -> com.silencelen.huginn.data.ChatFast.ON
        OFF_VALUE -> com.silencelen.huginn.data.ChatFast.OFF
        else -> com.silencelen.huginn.data.ChatFast.DEFAULT
    }
}
