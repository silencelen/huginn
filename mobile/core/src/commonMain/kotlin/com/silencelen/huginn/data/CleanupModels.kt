package com.silencelen.huginn.data

import kotlinx.serialization.Serializable

/*
 * Server storage: the report `huginn-cleanup` writes and appd serves at
 * `GET /v1/cleanup` (appd 3.23.0), in the shape of the cleanup contract.
 *
 * EVERY FIELD DEFAULTED. The server side was built in parallel with this
 * client and will keep growing: a field a newer daemon adds is ignored, one
 * an older or partial report leaves out falls back, and a `kind` this client
 * has never heard of still decodes (and draws as a generic row). Sizes are
 * allocated bytes; times are epoch MILLISECONDS.
 */

@Serializable
data class CleanupHost(
    /** Claude Code's own `cleanupPeriodDays` on the server, when it is known. */
    val claudeCleanupPeriodDays: Int? = null,
)

@Serializable
data class CleanupDisk(
    val path: String = "",
    val totalBytes: Long = 0,
    val usedBytes: Long = 0,
    val freeBytes: Long = 0,
    val percent: Double = 0.0,
)

/** One safe rule that ran on its own. */
@Serializable
data class CleanupAction(
    val rule: String = "",
    val label: String = "",
    val bytes: Long = 0,
    val count: Int = 0,
)

@Serializable
data class CleanupAuto(
    val ranAt: Long? = null,
    val enabled: Boolean = false,
    val freedBytes: Long = 0,
    val actions: List<CleanupAction> = emptyList(),
)

/**
 * One thing waiting for approval. [kind] is `transcripts`, `worktree`,
 * `big_file`, `cache`, `docker` or `coredump` today — kept as a string so a
 * newer kind is a row, not a decode failure.
 */
@Serializable
data class CleanupItem(
    val id: String = "",
    val kind: String = "",
    val title: String = "",
    val path: String = "",
    val bytes: Long = 0,
    val ageDays: Double = 0.0,
    val detail: String = "",
    val canCompress: Boolean = false,
)

@Serializable
data class CleanupAgeBucket(
    val olderThanDays: Int = 0,
    val bytes: Long = 0,
    val count: Int = 0,
)

/** Transcripts of ENDED sessions; [live] counts the ones that are never offered. */
@Serializable
data class CleanupTranscripts(
    val totalBytes: Long = 0,
    val count: Int = 0,
    val live: Int = 0,
    val byAge: List<CleanupAgeBucket> = emptyList(),
    /** The conversations that something in the lists still opens, which are left alone. Null from a server that takes a chat's for an ended session's. */
    val kept: CleanupKept? = null,
)

@Serializable
data class CleanupKept(val chats: Int = 0, val rounds: Int = 0, val projects: Int = 0, val archives: Int = 0) {
    val all: Int get() = chats + rounds + projects + archives
}

@Serializable
data class CleanupSettings(
    val autoEnabled: Boolean = true,
    val compressTranscripts: Boolean = false,
    val notifyPercent: Int = 85,
    val notifyReclaimableBytes: Long = 10_737_418_240,
    /** `HUGINN_CLEANUP=off` in the daemon's environment: the switch cannot turn it on from here. */
    val autoDisabledByEnv: Boolean = false,
)

@Serializable
data class CleanupReport(
    val v: Int = 1,
    val scannedAt: Long = 0,
    val durationMs: Long = 0,
    val host: CleanupHost = CleanupHost(),
    val disk: CleanupDisk? = null,
    val auto: CleanupAuto = CleanupAuto(),
    val items: List<CleanupItem> = emptyList(),
    val transcripts: CleanupTranscripts? = null,
    val reclaimableBytes: Long = 0,
    val errors: List<String> = emptyList(),
    /** `GET /v1/cleanup` answers the report with the settings beside it. */
    val settings: CleanupSettings? = null,
    /**
     * A background scan is running now (`GET /v1/cleanup` carries it beside the
     * LAST report, which stays valid to read). Clients poll until it is false.
     */
    val scanning: Boolean = false,
    val scanStartedAt: Long? = null,
    /** The last background scan's one-line failure, if it failed. */
    val scanError: String? = null,
)

/** `POST /v1/cleanup/scan`'s 202: the scan has started in the background. */
@Serializable
data class CleanupScanStart(
    val scanning: Boolean = true,
    val startedAt: Long? = null,
)

/** The scan fields of a `404 no_report` body: a first scan can be running before any report exists. */
@Serializable
internal data class CleanupNoReportBody(
    val error: String? = null,
    val scanning: Boolean = false,
    val scanStartedAt: Long? = null,
    val scanError: String? = null,
    val settings: CleanupSettings? = null,
)

/** One id's outcome from `POST /v1/cleanup/delete`. */
@Serializable
data class CleanupDeleteResult(
    val id: String = "",
    val ok: Boolean = false,
    val freedBytes: Long = 0,
    /** Why it was refused, in the server's plain words. */
    val error: String? = null,
)

@Serializable
data class CleanupDeleteAnswer(
    val results: List<CleanupDeleteResult> = emptyList(),
    val report: CleanupReport? = null,
)

@Serializable
data class CleanupTranscriptsAnswer(
    val ok: Boolean = false,
    val count: Int = 0,
    val freedBytes: Long = 0,
    val skippedLive: Int = 0,
    val errors: List<String> = emptyList(),
    val report: CleanupReport? = null,
    /** The job ended by starting a scan: the page enters its scanning state. */
    val scanning: Boolean = false,
)

/** What `GET /v1/cleanup` (and a scan) said. */
sealed interface CleanupLoad {
    data class Ready(val report: CleanupReport, val settings: CleanupSettings) : CleanupLoad

    /** The daemon has the feature and has not scanned yet: `404 {"error":"no_report"}`. */
    data class NoReport(
        val settings: CleanupSettings = CleanupSettings(),
        val scanning: Boolean = false,
        val scanStartedAt: Long? = null,
        val scanError: String? = null,
    ) : CleanupLoad

    /** The daemon has no such route (older than 3.23.0). */
    data object Unsupported : CleanupLoad
}

/**
 * The five cleanup routes as the Server storage page needs them, seamed so the
 * page's state machine is testable without a daemon. A null answer is a route
 * the daemon does not have.
 */
interface CleanupApi {
    suspend fun load(): CleanupLoad
    /** Starts a background scan; null: no such route. A scan already running throws a 409. */
    suspend fun scan(): CleanupScanStart?
    suspend fun delete(ids: List<String>): CleanupDeleteAnswer?
    suspend fun transcripts(olderThanDays: Int, action: String): CleanupTranscriptsAnswer?
    suspend fun setSettings(autoEnabled: Boolean? = null, compressTranscripts: Boolean? = null): CleanupSettings?
}

/** [CleanupApi] over a real client. */
fun HuginnClient.cleanupApi(): CleanupApi = object : CleanupApi {
    override suspend fun load() = cleanup()
    override suspend fun scan() = cleanupScan()
    override suspend fun delete(ids: List<String>) = cleanupDelete(ids)
    override suspend fun transcripts(olderThanDays: Int, action: String) = cleanupTranscripts(olderThanDays, action)
    override suspend fun setSettings(autoEnabled: Boolean?, compressTranscripts: Boolean?) =
        setCleanupSettings(autoEnabled, compressTranscripts)
}

/** `PATCH /v1/cleanup/settings` when it answers `{"settings":{…}}`. */
@Serializable
internal data class CleanupSettingsAnswer(val settings: CleanupSettings? = null)
