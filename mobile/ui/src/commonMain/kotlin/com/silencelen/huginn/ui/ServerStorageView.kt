package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.silencelen.huginn.ui.system.Button
import com.silencelen.huginn.ui.system.Checkbox
import com.silencelen.huginn.ui.system.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import com.silencelen.huginn.ui.system.OutlinedButton
import com.silencelen.huginn.ui.system.Switch
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CleanupDeleteResult
import com.silencelen.huginn.data.CleanupItem
import com.silencelen.huginn.data.CleanupReport
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.settings.controlRow
import com.silencelen.huginn.ui.settings.controlSize
import com.silencelen.huginn.ui.settings.switchColors

/** The testTag on the page's outer column: a page test walks the texts under it. */
const val STORAGE_ROOT_TAG: String = "storage.root"

/**
 * Settings → Server storage, both shells: [controller] holds the state and
 * talks to the daemon; this collects it and draws [ServerStorageView].
 *
 * @param onReview starts a session that READS the report and proposes; null
 *   where the shell has no way to start one.
 */
@Composable
fun ServerStoragePage(controller: CleanupController, nowMs: Long, onReview: (() -> Unit)?, modifier: Modifier = Modifier) {
    // Polling a running scan belongs to the page being on screen: leaving it stops.
    DisposableEffect(controller) {
        controller.refresh()
        onDispose { controller.stop() }
    }
    val ui by controller.state.collectAsState()
    ServerStorageView(
        ui = ui,
        nowMs = nowMs,
        onScan = controller::scan,
        onRefresh = controller::refresh,
        onToggle = controller::toggle,
        onDelete = controller::deleteSelected,
        onTranscripts = controller::transcripts,
        onAutoEnabled = controller::setAutoEnabled,
        onCompressTranscripts = controller::setCompressTranscripts,
        onReview = onReview,
        modifier = modifier,
    )
}

/**
 * The page itself, from [ui] alone. 390 dp first: every row is a checkbox, a
 * column that takes what is left, and a size that is measured FIRST so it is
 * never the thing cut; a long path loses its middle, never its start or its
 * file name. No accent bars, no colour for state — a result is a muted line
 * under the item it is about.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerStorageView(
    ui: CleanupUi,
    nowMs: Long,
    onScan: () -> Unit,
    onRefresh: () -> Unit,
    onToggle: (String) -> Unit,
    onDelete: () -> Unit,
    onTranscripts: (Int, String) -> Unit,
    onAutoEnabled: (Boolean) -> Unit,
    onCompressTranscripts: (Boolean) -> Unit,
    onReview: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().testTag(STORAGE_ROOT_TAG), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (ui.phase) {
            CleanupPhase.UNSUPPORTED -> {
                Body(CleanupWords.UPDATE_NEEDED, Modifier.testTag("storage.unsupported"))
                return@Column
            }
            CleanupPhase.LOADING -> {
                Muted("Reading the report…")
                return@Column
            }
            CleanupPhase.FAILED -> {
                ui.message?.let { Body(it) }
                TextButton(onClick = onRefresh, modifier = Modifier.testTag("storage.retry")) { Text("Try again") }
                return@Column
            }
            CleanupPhase.NO_REPORT -> {
                Body(CleanupWords.NO_REPORT)
                if (ui.scanning) {
                    Muted(CleanupWords.scanningLine(ui.scanStartedAt, nowMs, localTimeFormat(nowMs)), Modifier.testTag("storage.scanning"))
                }
                ui.scanError?.takeIf { it.isNotBlank() }?.let { Muted(CleanupWords.scanFailed(it), Modifier.testTag("storage.scan-error")) }
                ScanButton(ui, onScan)
                ui.message?.let { Muted(it) }
                return@Column
            }
            CleanupPhase.READY -> Unit
        }
        val r = ui.report ?: return@Column

        // ---- the disk
        r.disk?.let { d ->
            LinearProgressIndicator(
                progress = { (d.percent / 100.0).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("storage.disk.bar"),
            )
            Body(CleanupWords.disk(d))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Muted(CleanupWords.scanned(r.scannedAt, nowMs, localTimeFormat(nowMs)), Modifier.weight(1f))
            ScanButton(ui, onScan)
        }
        if (ui.scanning) {
            Muted(CleanupWords.scanningLine(ui.scanStartedAt, nowMs, localTimeFormat(nowMs)), Modifier.testTag("storage.scanning"))
        }
        (ui.scanError ?: r.scanError)?.takeIf { it.isNotBlank() }?.let { Muted(CleanupWords.scanFailed(it), Modifier.testTag("storage.scan-error")) }
        ui.message?.let { Body(it, Modifier.testTag("storage.message")) }
        r.errors.forEach { Muted(it) }

        // ---- what ran on its own
        Heading(CleanupWords.autoHeading(r.auto), Modifier.testTag("storage.auto.heading"))
        val nightly = ui.settings.autoEnabled && !ui.settings.autoDisabledByEnv
        Row(
            Modifier.testTag("storage.auto").controlRow(nightly, onAutoEnabled, enabled = !ui.settings.autoDisabledByEnv),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Body("Clean automatically every night", Modifier.weight(1f))
            Switch(checked = nightly, onCheckedChange = null, colors = switchColors(), enabled = !ui.settings.autoDisabledByEnv, modifier = Modifier.controlSize())
        }
        if (ui.settings.autoDisabledByEnv) Muted(CleanupWords.AUTO_ENV_OFF)
        if (!r.auto.enabled && !ui.settings.autoDisabledByEnv) Muted(if (nightly) CleanupWords.AUTO_WAS_OFF else CleanupWords.AUTO_OFF)
        r.auto.actions.forEach { a ->
            SizedLine(CleanupWords.actionLine(a), a.bytes)
        }

        // ---- waiting for approval
        val approval = CleanupRules.approvalItems(r)
        val transcriptItems = CleanupRules.transcriptItems(r)
        Heading("Waiting for your approval")
        if (approval.isEmpty() && transcriptItems.isEmpty()) {
            Body(CleanupWords.NOTHING_TO_APPROVE, Modifier.testTag("storage.nothing"))
        }
        approval.forEach { ItemRow(it, it.id in ui.selected, ui.results[it.id], ui.canChange, onToggle) }

        // ---- transcripts, one block
        if (r.transcripts != null || transcriptItems.isNotEmpty()) {
            TranscriptsBlock(r, ui, transcriptItems, onToggle, onTranscripts, onCompressTranscripts)
        }

        // ---- the one destructive button, behind a confirm naming the total
        if (approval.isNotEmpty() || transcriptItems.isNotEmpty()) {
            var confirming by remember { mutableStateOf(false) }
            Button(
                onClick = { confirming = true },
                enabled = ui.canDelete,
                modifier = Modifier.padding(top = 8.dp).testTag("storage.delete"),
            ) {
                Text(CleanupWords.deleteButton(ui.selectedBytes), Modifier.testTag("storage.delete.label"), softWrap = false)
            }
            if (confirming) {
                ConfirmLine(
                    text = CleanupWords.confirmDelete(ui.selectedCount, ui.selectedBytes),
                    verb = "Delete",
                    enabled = ui.canDelete,
                    tag = "storage.delete.confirm",
                    onConfirm = { confirming = false; onDelete() },
                    onCancel = { confirming = false },
                )
            }
        }

        // ---- Claude reads and proposes; deleting still comes back here
        onReview?.let { review ->
            OutlinedButton(onClick = review, modifier = Modifier.padding(top = 8.dp).testTag("storage.review")) {
                Text("Review with Claude")
            }
            Muted("Claude reads the report and proposes what to delete. Nothing is deleted until you approve it here.")
        }
    }
}

@Composable
private fun ScanButton(ui: CleanupUi, onScan: () -> Unit) {
    TextButton(onClick = onScan, enabled = ui.canScan, modifier = Modifier.testTag("storage.scan")) {
        Text(if (ui.scanning) "Scanning…" else "Scan now", softWrap = false)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranscriptsBlock(
    r: CleanupReport,
    ui: CleanupUi,
    items: List<CleanupItem>,
    onToggle: (String) -> Unit,
    onTranscripts: (Int, String) -> Unit,
    onCompressTranscripts: (Boolean) -> Unit,
) {
    val t = r.transcripts
    Heading(
        t?.let { CleanupWords.transcriptsHeading(it) }
            ?: CleanupWords.transcriptsHeading(com.silencelen.huginn.data.CleanupTranscripts(totalBytes = items.sumOf { it.bytes })),
        Modifier.testTag("storage.transcripts"),
    )
    t?.let { CleanupWords.liveLine(it.live) }?.let { Muted(it, Modifier.testTag("storage.transcripts.live")) }
    CleanupWords.keptLine(t?.kept)?.let { Muted(it, Modifier.testTag("storage.transcripts.kept")) }
    CleanupWords.claudePeriod(r.host.claudeCleanupPeriodDays)?.let { Muted(it) }
    items.forEach { ItemRow(it, it.id in ui.selected, ui.results[it.id], ui.canChange, onToggle) }

    // Only the ages that would remove something; the route takes 7/14/30/60/90.
    val choices = CleanupRules.ageChoices(t)
    var picked by remember { mutableStateOf<Int?>(null) }
    val age = picked?.takeIf { p -> choices.any { it.olderThanDays == p } } ?: CleanupRules.defaultAge(choices)
    val compress = CleanupRules.canCompressTranscripts(r)
    var confirming by remember { mutableStateOf<String?>(null) }
    if (age == null) {
        Muted("No conversation of an ended session is old enough yet.", Modifier.testTag("storage.transcripts.none"))
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { b ->
                FilterChip(
                    selected = age == b.olderThanDays,
                    onClick = { picked = b.olderThanDays },
                    label = { Text(CleanupWords.ageChoice(b.olderThanDays, b.bytes), softWrap = false) },
                    modifier = Modifier.testTag("storage.transcripts.age.${b.olderThanDays}"),
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { confirming = "delete" },
                enabled = ui.canChange,
                modifier = Modifier.testTag("storage.transcripts.delete"),
            ) { Text("Delete", softWrap = false) }
            if (compress) {
                OutlinedButton(
                    onClick = { confirming = "compress" },
                    enabled = ui.canChange,
                    modifier = Modifier.testTag("storage.transcripts.compress"),
                ) { Text("Compress", softWrap = false) }
            }
        }
    }
    if (compress) {
        Row(
            Modifier.testTag("storage.transcripts.prefer-compress").controlRow(ui.settings.compressTranscripts, onCompressTranscripts),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Body("Compress rather than delete by default", Modifier.weight(1f))
            Switch(checked = ui.settings.compressTranscripts, onCheckedChange = null, colors = switchColors(), modifier = Modifier.controlSize())
        }
    }
    if (age != null) confirming?.let { action ->
        val size = CleanupRules.bucketBytes(t, age)?.let { " (${CleanupWords.bytes(it)})" } ?: ""
        ConfirmLine(
            // A server that says what it keeps leaves the chats theirs. An older one does not know a chat's from an ended session's.
            text = if (t?.kept != null) {
                if (action == "compress") "Compress the conversations of ended sessions older than $age days$size? They can be restored. Chats keep theirs."
                else "Delete the conversations of ended sessions older than $age days$size? This cannot be undone. Chats keep theirs."
            } else {
                if (action == "compress") "Compress the conversations of ended sessions and of chats older than $age days$size? They can be restored."
                else "Delete the conversations of ended sessions and of chats older than $age days$size? This cannot be undone."
            },
            verb = if (action == "compress") "Compress" else "Delete",
            enabled = ui.canChange,
            tag = "storage.transcripts.confirm",
            onConfirm = { confirming = null; onTranscripts(age, action) },
            onCancel = { confirming = null },
        )
    }
}

/**
 * The confirm, IN PLACE under the button rather than a dialog: at 390 dp a
 * dialog covers the list it is asking about, and the sentence names the total
 * the reader is agreeing to.
 */
@Composable
private fun ConfirmLine(text: String, verb: String, enabled: Boolean, tag: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 8.dp)) {
        Body(text, Modifier.testTag("$tag.text"))
        Row {
            TextButton(onClick = onConfirm, enabled = enabled, modifier = Modifier.testTag(tag)) { Text(verb) }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun ItemRow(item: CleanupItem, checked: Boolean, result: CleanupDeleteResult?, enabled: Boolean, onToggle: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("storage.item.${item.id}")
            .controlRow(checked, { onToggle(item.id) }, enabled = enabled, role = Role.Checkbox),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.controlSize())
        Column(Modifier.weight(1f).padding(top = 12.dp, end = 8.dp)) {
            Text(
                item.title.ifBlank { CleanupWords.kindLabel(item.kind) },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Muted("${CleanupWords.kindLabel(item.kind)} · ${CleanupWords.age(item.ageDays)}")
            if (item.path.isNotBlank()) {
                MiddleEllipsisText(
                    item.path,
                    MaterialTheme.typography.labelSmall,
                    Modifier.testTag("storage.path.${item.id}"),
                )
            }
            if (item.detail.isNotBlank()) Muted(item.detail)
            result?.let { Muted(CleanupWords.resultLine(it), Modifier.testTag("storage.result.${item.id}")) }
        }
        // Measured before the weighted column: the size is never what gets cut.
        Text(
            CleanupWords.bytes(item.bytes),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(top = 12.dp).testTag("storage.size.${item.id}"),
        )
    }
}

/** A label and a size on one line; the size never truncates. */
@Composable
private fun SizedLine(label: String, bytes: Long) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(CleanupWords.bytes(bytes), style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false)
    }
}

/**
 * One line that, when it does not fit, loses its MIDDLE: the start says where
 * it is and the end says what it is, so both stay. Measured, not counted —
 * a character budget is wrong for every font but the one it was tuned on.
 */
@Composable
fun MiddleEllipsisText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    BoxWithConstraints {
        val measurer = rememberTextMeasurer()
        val max = constraints.maxWidth
        val resolved = LocalTextStyle.current.merge(style)
        val shown = remember(text, resolved, max) {
            // The same question Text itself answers, at the same width.
            fun fits(s: String) = !measurer.measure(
                s, resolved, overflow = TextOverflow.Clip, softWrap = false, maxLines = 1,
                constraints = Constraints(maxWidth = max),
            ).hasVisualOverflow
            if (!constraints.hasBoundedWidth || fits(text)) {
                text
            } else {
                var lo = 0
                var hi = text.length
                var best = "…"
                while (lo <= hi) {
                    val keep = (lo + hi) / 2
                    val candidate = middleCut(text, keep)
                    if (fits(candidate)) { best = candidate; lo = keep + 1 } else hi = keep - 1
                }
                best
            }
        }
        Text(
            shown,
            style = resolved,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = modifier,
        )
    }
}

/** [text] with all but [keep] characters cut from its middle; the end keeps the larger share. */
internal fun middleCut(text: String, keep: Int): String {
    if (keep >= text.length) return text
    val head = keep * 2 / 5
    val tail = keep - head
    return text.take(head) + "…" + text.takeLast(tail)
}

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = modifier.padding(top = 12.dp))
}

@Composable
private fun Body(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = modifier)
}

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
