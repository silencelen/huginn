package com.silencelen.huginn.ui

import com.silencelen.huginn.data.CleanupApi
import com.silencelen.huginn.data.CleanupDeleteResult
import com.silencelen.huginn.data.CleanupLoad
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.CleanupSettings
import com.silencelen.huginn.data.HuginnClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CleanupPhase { LOADING, READY, NO_REPORT, UNSUPPORTED, FAILED }

/** Everything the Server storage page draws. */
data class CleanupUi(
    val phase: CleanupPhase = CleanupPhase.LOADING,
    val report: CleanupReport? = null,
    val settings: CleanupSettings = CleanupSettings(),
    val selected: Set<String> = emptySet(),
    /** A background scan is running on the server (or this client just started one). */
    val scanning: Boolean = false,
    val scanStartedAt: Long? = null,
    /** The last scan's one-line failure, from the server. */
    val scanError: String? = null,
    /** The server said another cleanup job is running (409 `cleanup_running`): wait, polling. */
    val waiting: Boolean = false,
    val deleting: Boolean = false,
    val transcriptsBusy: Boolean = false,
    /** The last delete's outcome per id: drawn next to the item it is about. */
    val results: Map<String, CleanupDeleteResult> = emptyMap(),
    /** One plain sentence about the last action. */
    val message: String? = null,
) {
    val busy: Boolean get() = scanning || waiting || deleting || transcriptsBusy

    /** No scan over a change in flight, and nothing at all on a daemon without the routes. */
    val canScan: Boolean get() = !busy && phase != CleanupPhase.UNSUPPORTED && phase != CleanupPhase.LOADING

    /** ⚠ Never while a scan is replacing the report the ids came from. */
    val canDelete: Boolean get() = !busy && phase == CleanupPhase.READY && selectedCount > 0

    val canChange: Boolean get() = !busy && phase == CleanupPhase.READY

    val selectedCount: Int get() = report?.items?.count { it.id in selected } ?: 0

    val selectedBytes: Long get() = report?.let { CleanupRules.selectedBytes(it.items, selected) } ?: 0
}

/**
 * The page's state machine, shared by both shells. Every action is ignored
 * while another one is in flight — the busy flag is set before the call
 * leaves, so a second tap in the same frame finds it set.
 */
class CleanupController(
    private val api: CleanupApi,
    private val scope: CoroutineScope,
    /** How often a running scan is re-read: the contract's 3 s. */
    private val pollMs: Long = POLL_MS,
) {
    companion object {
        const val POLL_MS: Long = 3_000
    }

    private var poll: Job? = null

    private val _state = MutableStateFlow(CleanupUi())
    val state: StateFlow<CleanupUi> = _state.asStateFlow()

    fun refresh() {
        scope.launch {
            val got = attempt { api.load() } ?: return@launch
            apply(got, keepSettings = false)
            if (_state.value.scanning) startPolling()
        }
    }

    /**
     * Starts a scan on the server. It runs in the BACKGROUND there (minutes on a
     * real host): the POST answers at once, the last report stays on screen, and
     * the page re-reads `GET /v1/cleanup` every [pollMs] until it says the scan
     * is over. A 409 (one already running) is the same state.
     */
    fun scan() {
        if (!claim { it.canScan }) return
        _state.update { it.copy(scanning = true, scanStartedAt = null, message = null, results = emptyMap()) }
        scope.launch {
            val started = try {
                api.scan()
            } catch (e: CancellationException) {
                throw e
            } catch (e: HuginnClient.HuginnException) {
                if (e.code == 409) {
                    busyAnswer(e)
                } else {
                    _state.update { it.copy(scanning = false, message = "huginn refused: ${e.message}") }
                }
                return@launch
            } catch (e: Throwable) {
                _state.update { it.copy(scanning = false, message = "huginn did not answer: ${e.message ?: "no reason given"}") }
                return@launch
            }
            if (started == null) {
                _state.update { unsupported(it) }
                return@launch
            }
            _state.update { it.copy(scanStartedAt = started.startedAt ?: it.scanStartedAt) }
            startPolling()
        }
    }

    /** The page was left: no more polling. A scan on the server carries on regardless. */
    fun stop() {
        poll?.cancel()
        poll = null
    }

    private fun startPolling() {
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (true) {
                delay(pollMs)
                val got = try {
                    api.load()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    continue // a dropped poll is retried on the next tick
                }
                apply(got, keepSettings = true)
                // The server answered: a 409's wait is over (a scan keeps its own flag).
                _state.update { it.copy(waiting = false) }
                if (!_state.value.scanning) break
            }
        }
    }

    fun toggle(id: String) {
        _state.update { s -> s.copy(selected = if (id in s.selected) s.selected - id else s.selected + id) }
    }

    fun deleteSelected() {
        if (!claim { it.canDelete }) return
        val s0 = _state.value
        val ids = s0.report?.items?.filter { it.id in s0.selected }?.map { it.id }.orEmpty()
        _state.update { it.copy(deleting = true, message = null) }
        scope.launch {
            try {
                val ans = attempt { api.delete(ids) } ?: return@launch
                val okIds = ans.results.filter { it.ok }.map { it.id }.toSet()
                _state.update { s ->
                    val report = ans.report ?: s.report
                    val listed = report?.items?.map { it.id }?.toSet().orEmpty()
                    s.copy(
                        report = report,
                        settings = ans.report?.settings ?: s.settings,
                        selected = (s.selected - okIds).filter { it in listed }.toSet(),
                        results = ans.results.associateBy { it.id },
                        message = CleanupWords.deleteSummary(ans.results),
                    )
                }
            } finally {
                _state.update { it.copy(deleting = false) }
            }
        }
    }

    /** [action] is `delete` or `compress`. */
    fun transcripts(olderThanDays: Int, action: String) {
        if (!claim { it.canChange }) return
        _state.update { it.copy(transcriptsBusy = true, message = null) }
        scope.launch {
            try {
                val ans = attempt { api.transcripts(olderThanDays, action) } ?: return@launch
                val report = ans.report ?: (runCatching { api.load() }.getOrNull() as? CleanupLoad.Ready)?.report
                _state.update { s ->
                    s.copy(
                        report = report ?: s.report,
                        scanning = s.scanning || ans.scanning,
                        message = (listOf(CleanupWords.transcriptsDone(action, ans)) + ans.errors).joinToString(" "),
                    )
                }
                if (ans.scanning) startPolling()
            } finally {
                _state.update { it.copy(transcriptsBusy = false) }
            }
        }
    }

    fun setAutoEnabled(on: Boolean) = patch(autoEnabled = on)

    fun setCompressTranscripts(on: Boolean) = patch(compressTranscripts = on)

    private fun patch(autoEnabled: Boolean? = null, compressTranscripts: Boolean? = null) {
        if (_state.value.phase == CleanupPhase.UNSUPPORTED) return
        scope.launch {
            val s = try {
                attempt(busyOn409 = false) { api.setSettings(autoEnabled, compressTranscripts) }
            } catch (e: HuginnClient.HuginnException) {
                // The only 409 here: HUGINN_CLEANUP=off forbids turning auto on.
                _state.update { it.copy(message = CleanupWords.AUTO_ENV_OFF, settings = it.settings.copy(autoDisabledByEnv = true)) }
                return@launch
            } ?: return@launch
            _state.update { it.copy(settings = s) }
        }
    }

    /** Checks [ok] against the state as it is NOW; false means the tap is ignored. */
    private fun claim(ok: (CleanupUi) -> Boolean): Boolean = ok(_state.value)

    private fun apply(got: CleanupLoad, keepSettings: Boolean) {
        _state.update { s ->
            when (got) {
                is CleanupLoad.Ready -> {
                    val listed = got.report.items.map { it.id }.toSet()
                    s.copy(
                        phase = CleanupPhase.READY,
                        report = got.report,
                        scanning = got.report.scanning,
                        scanError = got.report.scanError,
                        scanStartedAt = got.report.scanStartedAt ?: s.scanStartedAt.takeIf { got.report.scanning },
                        settings = if (keepSettings && got.report.settings == null) s.settings else got.settings,
                        selected = s.selected.filter { it in listed }.toSet(),
                    )
                }
                is CleanupLoad.NoReport -> s.copy(
                    phase = CleanupPhase.NO_REPORT, report = null, selected = emptySet(),
                    scanning = got.scanning, scanStartedAt = got.scanStartedAt, scanError = got.scanError,
                    settings = if (keepSettings) s.settings else got.settings,
                )
                CleanupLoad.Unsupported -> unsupported(s)
            }
        }
    }

    private fun failed(s: CleanupUi, words: String) =
        if (s.phase == CleanupPhase.LOADING) s.copy(phase = CleanupPhase.FAILED, message = words) else s.copy(message = words)

    /**
     * A 409 is "wait", whichever job holds the server: `scan_running` is the
     * scanning state, `cleanup_running` (a delete or transcripts job) is
     * [CleanupUi.waiting]. Either way the actions go off and the page polls.
     */
    private fun busyAnswer(e: HuginnClient.HuginnException) {
        _state.update {
            if (e.message == "scan_running") {
                it.copy(scanning = true, message = CleanupWords.SCAN_RUNNING)
            } else {
                it.copy(waiting = true, message = CleanupWords.CLEANUP_RUNNING)
            }
        }
        startPolling()
    }

    private fun unsupported(s: CleanupUi) =
        s.copy(phase = CleanupPhase.UNSUPPORTED, report = null, selected = emptySet(), message = null, scanning = false)
            .also { stop() }

    /**
     * Runs one call. A null answer is a route this daemon does not have — the
     * page turns into the update sentence. A failure becomes the page's message
     * (or, before anything was loaded, the FAILED phase); a 409 on a scan is the
     * contract's `scan_running`.
     */
    private suspend fun <T : Any> attempt(busyOn409: Boolean = true, call: suspend () -> T?): T? {
        val got = try {
            call()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HuginnClient.HuginnException) {
            if (e.code != 409) {
                _state.update { s -> failed(s, "huginn refused: ${e.message}") }
                return null
            }
            if (!busyOn409) throw e
            busyAnswer(e)
            return null
        } catch (e: Throwable) {
            val words = when {
                else -> "huginn did not answer: ${e.message ?: "no reason given"}"
            }
            _state.update { s ->
                if (s.phase == CleanupPhase.LOADING) s.copy(phase = CleanupPhase.FAILED, message = words) else s.copy(message = words)
            }
            return null
        }
        if (got == null) {
            _state.update { unsupported(it) }
            return null
        }
        return got
    }
}
