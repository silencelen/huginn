package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.Device
import com.silencelen.huginn.device.DevicePolicy
import com.silencelen.huginn.ui.system.ListHeader
import com.silencelen.huginn.ui.system.LocalRowMetrics
import com.silencelen.huginn.ui.system.Scale

/**
 * The machines that have offered themselves to huginn.
 *
 * NOT a management console, and the difference is the security model rather than
 * a scoping decision. What a device is willing to do is decided ON that device —
 * that is the whole reason a leaked token here does not become somebody's PC — so
 * this surface reads state, starts work, and can take away exactly one thing: the
 * enrolment. A scope control drawn here would be a lie about where the decision is
 * made, and the lie would only surface the day it mattered.
 *
 * Shared by the phone and the desktop so a device does not read as one thing on a
 * screen and another on a laptop. Same shape as [RoundsSection] beside it: one
 * small state dot by the title, and no accent rail down the card.
 */
@Composable
fun DevicesSection(
    devices: List<Device>,
    onStart: (Device, String) -> Unit,
    onForget: (MachineGroup) -> Unit,
    modifier: Modifier = Modifier,
    header: String? = "Devices",
    /**
     * The reader's own machine key (the daemon's normalised-hostname grouping
     * key), so their machine's card can say so. Null — a phone, which never
     * enrols — marks nothing.
     */
    thisMachine: String? = null,
    /**
     * The shell's clock, so an unreachable machine can say how long it has been
     * that way. Passed in rather than read here for the same reason [PlanSection]
     * takes one: this module is multiplatform and owns no clock, and a shell that
     * has none (or does not want the line) simply leaves it null.
     */
    nowMs: Long? = null,
) {
    if (devices.isEmpty()) return
    val groups = groupByMachine(devices)
    val inset = LocalRowMetrics.current.inset
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Scale.s8)) {
        if (header != null) {
            // The house header, counted in machines: a person owns a box, not a credential.
            ListHeader(header, count = groups.size, hairline = false)
        }
        groups.forEach { g ->
            MachineCard(
                group = g,
                isThis = g.isThisMachine(thisMachine),
                onStart = onStart,
                onForget = onForget,
                nowMs = nowMs,
            )
        }
        // Said once, under the list, because the commonest question this screen
        // raises is "where do I change the scope" and the answer is a property
        // worth teaching rather than a limitation worth hiding.
        Text(
            "What a computer may do is set on that computer, not here.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = inset, end = inset, bottom = Scale.s4),
        )
    }
}

/**
 * One MACHINE, seen whole. A box that both runs claude work and serves local
 * models holds two enrolments on purpose — authority is decided per-row, and
 * the serving credential must never gain claude reach — but a person owns a
 * box, not a credential. Rows sharing the daemon's machine key fold into one
 * group; the `-llm` row becomes the "serves local AI" facet of its machine.
 */
data class MachineGroup(val rows: List<Device>) {
    val claude: List<Device> = rows.filter { it.scope != DeviceRules.SERVING_SCOPE }
    val serving: List<Device> = rows.filter { it.scope == DeviceRules.SERVING_SCOPE }
    /** The name a person knows the box by — its claude row's, when it has one. */
    val head: Device = claude.firstOrNull() ?: rows.first()

    /**
     * ⚠ [DeviceRules.reachable], NOT `rows.any { it.online }`. This used to count
     * an always-up `-llm` serving row as the machine being reachable, while the
     * card's own per-row line — read off the claude row — said "not reachable".
     * The rail tooltip and this card are the two readers and they disagreed. See
     * `DeviceRulesTest`.
     */
    val online: Boolean = DeviceRules.reachable(rows)

    /** Whether this card IS the machine the reader is sitting at. */
    fun isThisMachine(machineKey: String?): Boolean =
        machineKey != null && rows.any { it.machine == machineKey }
}

fun groupByMachine(devices: List<Device>): List<MachineGroup> {
    val groups = LinkedHashMap<String, MutableList<Device>>()
    for (d in devices) {
        groups.getOrPut(d.machine?.takeIf { it.isNotBlank() } ?: d.id) { mutableListOf() }.add(d)
    }
    return groups.values.map { MachineGroup(it) }
}

/**
 * The line box of a machine's name — Material 3's `bodyLarge` line height.
 *
 * Written down because the state dot is centred inside it rather than against
 * the card: see [MachineCard]. A number rather than a measurement because the
 * alternative is `onTextLayout` plumbing for 24dp that has not moved since M3
 * shipped, and a dot 2dp out of place is invisible where a dot on the wrong LINE
 * is what P-36 was.
 */
private val MACHINE_TITLE_LINE = 24.dp

@Composable
private fun MachineCard(
    group: MachineGroup,
    isThis: Boolean,
    onStart: (Device, String) -> Unit,
    onForget: (MachineGroup) -> Unit,
    nowMs: Long? = null,
) {
    // A CARD, not a row: it carries verbs. Tier 2 (surfaceContainer) on the
    // card radius, inset to the platform's row inset (UI-AUDIT section 3).
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(Scale.radiusCard),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Scale.s8),
    ) {
        Column(Modifier.padding(start = Scale.s12, end = Scale.s4, top = Scale.s12, bottom = Scale.s4)) {
            // ⚠⚠ THE DOT BELONGS TO THE TITLE, NOT TO THE CARD (P-36). Centred
            // against the whole column it landed ON the name for a machine with
            // one capability line and FLOATED between two lines for a machine
            // with several — so `buildbox` and `huginn` were marked one way and
            // DESKPC, PC01 and RIG another, in a list read top to
            // bottom for exactly that mark. Pinned to the top and centred inside
            // the title's own line box, every card is marked in the same place
            // whatever it goes on to say.
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.height(MACHINE_TITLE_LINE),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        // Reachable is not working: the quiet step of the ladder,
                        // and the accent stays for a machine that is doing something.
                        color = if (group.online) LocalHuginnColors.current.stateIdle
                        else MaterialTheme.colorScheme.outline,
                        shape = CircleShape,
                        modifier = Modifier.size(if (group.online) Scale.dot else Scale.dotQuiet),
                    ) {}
                }
                Column(Modifier.padding(start = Scale.s12).weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            group.head.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isThis) {
                            // Muted and in the words a person would use — the
                            // machine they are sitting at, said once, no badge.
                            Text(
                                " (this device)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    // Each capability on its own line: what it will DO (claude),
                    // then what it SERVES. Two facets of one machine, never two
                    // machines.
                    group.claude.forEach { d ->
                        Text(
                            describeDevice(d, nowMs = nowMs?.let { ageNow(it, d.lastSeen) }),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    group.serving.forEach { d ->
                        Text(
                            describeDevice(d, includePlatform = group.claude.isEmpty(), nowMs = nowMs?.let { ageNow(it, d.lastSeen) }),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            group.claude.forEach { d ->
                d.root?.takeIf { it.isNotBlank() }?.let { root ->
                    // Said plainly, because the word "work" invites exactly the wrong
                    // assumption: this is where a run STARTS, not a fence it stays behind.
                    Text(
                        "work starts in $root, but can reach any folder",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        // Under the name: the dot's column plus the house gap.
                        modifier = Modifier.padding(start = Scale.s20, top = Scale.s4),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = Scale.s4),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Ask/Act belong to the claude capability — a serving facet can
                // never start a claude run, so a machine without that capability
                // shows no such buttons (one that always fails is worse than
                // none); the line below answers "so how do I use it" instead.
                group.claude.firstOrNull()?.let { d ->
                    // Enabled from what the machine will do RIGHT NOW, not from what it
                    // is enrolled at: a locked machine offering an Act button that always
                    // fails is worse than no button at all.
                    TextButton(
                        onClick = { onStart(d, "ask") },
                        enabled = d.online && !d.running &&
                            DevicePolicy.allows(DevicePolicy.parse(d.effectiveScope), "ask"),
                    ) { Text("Ask here") }
                    TextButton(
                        onClick = { onStart(d, "act") },
                        enabled = d.online && !d.running &&
                            DevicePolicy.allows(DevicePolicy.parse(d.effectiveScope), "act"),
                    ) { Text("Act here") }
                }
                // One Forget for the machine: it takes away every credential the
                // box holds, because forgetting half a machine is a state nobody
                // asks for by pressing a button called Forget. The GROUP goes to
                // the dialog — the audit caught the per-row callbacks racing a
                // single-slot confirm, which kept only the last row.
                TextButton(onClick = { onForget(group) }) { Text("Forget") }
            }
            if (group.serving.isNotEmpty()) {
                // "any chat" was a lie the daemon corrected with a 409: a chat
                // with history is pinned to its family and machine. A NEW chat
                // is the door that always opens.
                Text(
                    "Chat with its local AI: start a new chat and pick its model.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * One line saying what this machine is and what it will do.
 *
 * Enrolled scope AND effective scope, when they differ: "own, read-only while
 * locked" is a different situation from "enrolled read-only", and showing only the
 * second makes a locked machine look misconfigured by somebody.
 */
fun describeDevice(device: Device, includePlatform: Boolean = true, nowMs: Long? = null): String {
    // A serving row says what it IS: the lock never changes what it will do
    // (generate is exclusive and ignores the lock drop), so no locked clause.
    // Inside a merged machine card the claude facet already named the platform,
    // so the serving line may drop it rather than say "windows" twice.
    if (device.scope == "generate") {
        val parts = mutableListOf<String>()
        if (includePlatform) parts += device.platform
        parts += "serves local models"
        if (device.models.isNotEmpty()) parts += device.models.joinToString(", ") { it.display.ifBlank { it.slug } }
        // Whether this box serves when nobody is logged in. The INFORMATIVE
        // half is the negative one: a machine that only serves while its owner
        // is sitting at it looks identical here to one that serves at 3am, and
        // the whole point of a serving row is that other clients can use it.
        // A row that never said renders nothing rather than a guess.
        when (device.persistent) {
            true -> parts += "always on"
            false -> parts += "only while someone is logged in"
            null -> Unit
        }
        parts += when {
            !device.online -> "not reachable"
            device.running -> "generating"
            else -> "serving"
        }
        if (!device.online) lastSeenClause(device, nowMs)?.let { parts += it }
        device.version?.takeIf { it.isNotBlank() }?.let { parts += "v$it" }
        return parts.joinToString(" · ")
    }
    val parts = mutableListOf<String>()
    parts += device.platform
    parts += when {
        device.scope != device.effectiveScope -> "${device.scope}, ${device.effectiveScope} while locked"
        // ⚠ THE SCOPES MATCHING IS NOT THE SAME FACT TWICE. On a machine whose
        // owner turned "Keep act mode while locked" on they match BECAUSE the
        // lock withdraws nothing — so without this clause a locked box running
        // unattended would read exactly like one somebody is sitting at, and the
        // one question this line exists to answer would be the one it dropped.
        device.locked && device.actWhileLocked == true -> "${device.scope}, acting while locked"
        else -> device.scope
    }
    parts += when {
        device.running -> "running something"
        !device.online -> "not reachable"
        device.queued > 0 -> "${device.queued} queued"
        // Said as a QUESTION, because that is the honest shape of it. Claiming
        // "idle" here is what let the daemon hand work to a machine that was
        // still finishing an earlier job, where it sat undelivered until it was
        // declared "no word for 5 minutes".
        device.awaitingPoll -> "has not asked for work since the server restarted"
        else -> "idle"
    }
    if (!device.online) lastSeenClause(device, nowMs)?.let { parts += it }
    device.version?.takeIf { it.isNotBlank() }?.let { parts += "v$it" }
    return parts.joinToString(" · ")
}

/**
 * "last seen 3 days ago", or nothing at all.
 *
 * Only beside "not reachable", because that is the one state where the reader's
 * next question is always the same one: is this machine asleep, or did it leave
 * in June? Without it every absent row reads identically whether it went quiet
 * four minutes ago or four weeks ago, which is exactly the gap a stale enrolment
 * hides in.
 *
 * Nullable at BOTH ends on purpose. A daemon older than the field sends no
 * `lastSeen`, and a caller with no clock passes no `nowMs`; either way the line
 * says less rather than guessing. Never a bare "last seen" with nothing after it.
 */
private fun lastSeenClause(device: Device, nowMs: Long?): String? {
    if (nowMs == null || nowMs <= 0L) return null
    return agoWordsMs(device.lastSeen, nowMs).takeIf { it.isNotBlank() }?.let { "last seen $it" }
}
