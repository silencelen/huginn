package com.silencelen.huginn.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.GraphAgent
import com.silencelen.huginn.data.GraphNode
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.system.tabGoesOn
import com.silencelen.huginn.ui.work.PulseDot
import com.silencelen.huginn.ui.work.SettledDot
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import com.silencelen.huginn.ui.theme.Faint
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.system.focusMark
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * A place to rest during a long run.
 *
 * One glance is enough: what the session does now, its last day as a picture, three figures, and what
 * its person told themselves they were doing (OverviewTimeView.kt). Everything else is one tap away, under "More": all
 * that is counted, where the pace lands, and a map of what it has been doing. A server that does not say what the
 * picture is made of has the figures first and all of it open, as it always was.
 *
 * The map is the part worth explaining. It is a spine of BLOCKS — one per batch
 * of work, one per thing the person said, a hairline where the context was
 * compacted — with agent lifelines in a gutter to the right: a line leaves the
 * block that spawned an agent and curves back into the block its result came
 * home to. Which column each line gets is decided in [GraphLayout], in `:core`,
 * where it is tested; nothing here decides anything.
 *
 * House rules observed: no left accent bars anywhere, a breathing dot rather than
 * a badge for live work, and every estimate says out loud that it is one — the
 * pace line hedges in words, and the API-list-rate cost never appears without the
 * caption that says whose money it is not.
 */

enum class OverviewDensity { COMPACT, COMFORTABLE }

/**
 * How a block is tinted. A ROLE rather than a colour: the mapping to the scheme
 * belongs to the renderer, and the decision — which is what a reader is reading —
 * belongs somewhere it can be asserted.
 */
enum class BlockTone {
    /** Something the person said. The one kind that is not the session working. */
    SAID,
    WORK,
    SPOKE,

    /** A break in the conversation. Drawn as a hairline, not as a block. */
    BREAK,
}

/** What a lifeline's colour is SAYING, before it is a colour. */
enum class LaneTone {
    /** Still going. The one that gets the live tint. */
    LIVE,

    /** Came back an error. */
    FAILED,

    /** Ran, but nothing ever recorded how it ended, or where it belongs. */
    LOOSE,

    /** Settled normally: its own hue, so a fan-out reads as one thing. */
    OWN,
}

fun blockTone(kind: String): BlockTone = when (kind) {
    "user" -> BlockTone.SAID
    "response" -> BlockTone.SPOKE
    "compact" -> BlockTone.BREAK
    // Anything a newer daemon invents is still work that happened; drawing it as
    // a plain block beats leaving a hole in the map.
    else -> BlockTone.WORK
}

fun laneTone(status: String): LaneTone = when (status) {
    "running" -> LaneTone.LIVE
    "failed" -> LaneTone.FAILED
    "stalled", "orphan" -> LaneTone.LOOSE
    else -> LaneTone.OWN
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionOverviewView(
    overview: SessionOverview?,
    graph: SessionGraph?,
    plan: Plan?,
    nowMs: Long,
    goals: String,
    notes: String,
    saveState: SessionMetaSaver.State,
    density: OverviewDensity,
    onGoals: (String) -> Unit,
    onNotes: (String) -> Unit,
    onDensity: (OverviewDensity) -> Unit,
    modifier: Modifier = Modifier,
    /** Why there is nothing to show — a plain shell, or a first prompt not yet sent. */
    unavailable: String? = null,
    note: String? = null,
    onDismissNote: () -> Unit = {},
    /**
     * Hoisted by the shells so leaving the tab and coming back does not put the
     * reader back at the top of a list that was rebuilt from nothing (owner,
     * 10-01). Defaulted, so a caller that does not care still compiles.
     */
    listState: LazyListState = rememberLazyListState(),
    /** The session's runtime cell: a stale one gets the one quiet line ([UpdateWaiting]) with [onRestartNow]. */
    runtime: com.silencelen.huginn.data.SessionRuntime? = null,
    onRestartNow: () -> Unit = {},
    /** What came of the last "Restart now", drawn under the line; null when there is nothing to say. */
    restartOutcome: String? = null,
    /** Whether the numbers are current, and what is to be said when they are not ([OverviewFacts.words]). */
    standing: MapStanding = MapStanding(),
    /** The session's row: what is known of it before anything is counted. */
    session: Session? = null,
    /** Where the map's lines go, which both apps have made off this thread (SessionMap.layout). Null: it is made here, for a small map. */
    layout: GraphLayout.Result? = null,
    /** What of it is open. Hoisted by the shells as [listState] is. */
    unfolded: OverviewOpen = remember { OverviewOpen() },
    /** SessionMap.older: it says nothing of which a picture could be made. */
    olderServer: Boolean = false,
) {
    val hands = remember { Hands() }
    @Suppress("NAME_SHADOWING")
    val (overview, graph, plan, standing, session, layout, runtime, unavailable, restartOutcome, olderServer) =
        hands.still(Brought(overview, graph, plan, standing, session, layout, runtime, unavailable, restartOutcome, olderServer))
    var open by remember { mutableStateOf<GraphNode?>(null) }
    val facts = remember(overview, graph, standing, session, plan) { OverviewFacts.of(overview, graph, standing, session, plan) }
    val totals = facts.totals
    // By the lists, which stay the same ones while only the numbers move.
    val map = layout ?: remember(graph?.nodes, graph?.agents) { graph?.let { GraphLayout.layout(it) } ?: GraphLayout.Result() }
    val agentsById = remember(graph?.agents) { graph?.agents.orEmpty().associateBy { it.id } }

    val words = facts.words(nowMs, localTimeFormat(nowMs))
    // Expected of a server that is not known to be an older one, and its place kept from the start, so that nothing jumps when it comes.
    val glance = if (facts.awaited) unavailable == null && !olderServer else facts.hasPicture
    val told = !glance || unfolded.more
    // What stands above the map, in its order. Each item has a key: an answer brings some of them and takes others away, and
    // whoever writes a goal below them keeps the field, with its cursor, only when the list knows it again.
    val head = buildList {
        if (UpdateWaiting.line(runtime) != null) add("update")
        if (unavailable != null) add("unavailable")
        if (words.isNotEmpty()) add("standing")
        if (glance) {
            add("now")
            // One that is counted and has no time in it has nothing to draw.
            if (facts.picture != null || totals == null) add("picture")
            add("figures")
        } else if (totals != null) {
            add("stats")
            if (facts.hasPace) add("pace")
        }
        add("notes")
        if (glance) {
            add("more")
            if (told) add("facts")
            if (told && facts.hasPace) add("pace below")
        }
        if (told && map.rows.isNotEmpty()) add("map")
    }
    val stands = hands.standing(head)
    HoldStill(listState, stands, hands, news = listOf(facts, words, stands, density))
    val scope = rememberCoroutineScope()

    val line = @Composable { part: String ->
        when (part) {
            "update" -> UpdateWaitingLine(runtime, onRestartNow, if (glance) Modifier.padding(horizontal = OVERVIEW_EDGE - 14.dp) else Modifier, restartOutcome)
            "unavailable" -> Quiet(unavailable.orEmpty(), Modifier.padding(horizontal = 14.dp, vertical = 18.dp))
            "standing" -> StandingLines(words, facts.modelLine.takeIf { totals == null }, if (glance) OVERVIEW_EDGE else 14.dp)
        }
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().under(hands), state = listState) {
            items(stands, key = { it }) { part ->
                if (part in ABOVE) Box(Modifier.asTall(hands, part)) {
                    // What is gone while somebody writes below it leaves its place empty until they are done.
                    if (part in head) when (part) {
                        in LINES -> line(part)
                        "stats" -> totals?.let { StatsHeader(it, facts.rate, facts.agentsNow ?: 0) }
                        "pace" -> Pace(facts, nowMs)
                        "now" -> NowLine(facts, nowMs)
                        "picture" -> TimeBlock(facts, nowMs, unfolded, held = { hands.writing })
                        "figures" -> FiguresBlock(facts, nowMs)
                    }
                } else when (part) {
                    "notes" -> NotesCard(
                        goals, notes, saveState, onGoals, onNotes, note, onDismissNote, listState,
                        (if (glance) Modifier.widthIn(max = OVERVIEW_WIDE).padding(horizontal = OVERVIEW_EDGE) else Modifier.padding(horizontal = 14.dp)).onFocusChanged { hands.focus(it.hasFocus) },
                    )
                    "more" -> MoreRow(unfolded.more) {
                        unfolded.more = !unfolded.more
                        // It opens below the edge of a phone: up it goes, so that what was asked for is seen.
                        if (unfolded.more) scope.launch { listState.animateScrollToItem(stands.indexOf("more")) }
                    }
                    "pace below" -> Pace(facts, nowMs)
                    "facts" -> MoreFacts(OverviewWords.more(facts, nowMs, localTimeFormat(nowMs)))
                    "map" -> MapHeader(density, onDensity)
                }
            }
            if ("map" in head) {
                // Keyed on the row INDEX, which GraphLayout assigns as the unique node
                // position — not on node.id, which the layout itself treats as possibly
                // duplicate (it dedupes with putIfAbsent). A repeated non-empty id would
                // otherwise throw "Key was already used" and abort the whole Overview list.
                items(map.rows, key = { it.index }) { row ->
                    MapRow(row, map.laneCount, density, facts.current) { open = row.node }
                }
                // Those that only had no room are counted beside the block that called them.
                if (map.lost > 0) {
                    item(key = "unplaced") {
                        Quiet(
                            if (map.lost == 1) "1 helper is not on the map: it began before the conversation was last compacted. Its tokens are counted above."
                            else "${map.lost} helpers are not on the map: they began before the conversation was last compacted. Their tokens are counted above.",
                            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    }
                }
            }
            item(key = "end") { Spacer(Modifier.height(28.dp)) }
        }
        val over = hands.over(head)
        if (over.isNotEmpty()) Column(Modifier.above("notes", listState).fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            over.forEach { line(it) }
            HorizontalDivider(Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
    }

    // The block as it is now; one that is gone, or another one under its id by now, stays as it was read.
    val seen = remember(open, graph?.nodes) {
        open?.let { was -> graph?.nodes?.let { n -> n.getOrNull(was.id.drop(1).toIntOrNull() ?: -1)?.takeIf { it.id == was.id } ?: n.firstOrNull { it.id == was.id } }?.takeIf { it.kind == was.kind && it.ts == was.ts } ?: was }
    }
    if (seen != null && seen !== open) SideEffect { open = seen }
    seen?.let { node ->
        DisableSelection {
            ModalBottomSheet(onDismissRequest = { open = null }) {
                // A block with twenty agents under it is ORDINARY here, and a sheet has
                // no more room than the window it opens in: uncapped and unscrolled,
                // the list simply ran past the bottom edge and the last agents could
                // not be reached at all. The cap is what gives the scroller something
                // to scroll INSIDE — a sheet that is only as tall as it needs to be
                // still is, because this is a maximum rather than a height.
                NodeDetail(
                    node = node,
                    agents = node.agents.mapNotNull { agentsById[it] },
                    current = facts.current,
                    modifier = Modifier
                        .heightIn(max = SHEET_MAX)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp)
                        .padding(bottom = 28.dp),
                )
            }
        }
    }
}

/** All that an answer can change on this page. */
private data class Brought(
    val overview: SessionOverview?, val graph: SessionGraph?, val plan: Plan?, val standing: MapStanding, val session: Session?,
    val layout: GraphLayout.Result?, val runtime: com.silencelen.huginn.data.SessionRuntime?, val unavailable: String?, val restartOutcome: String?, val olderServer: Boolean,
)

/** What can stand above the goals, in its order; first the lines that come and go. */
private val LINES = listOf("update", "unavailable", "standing")
private val ABOVE = LINES + listOf("now", "picture", "figures", "stats", "pace")

/**
 * What somebody has their hands on. While a finger is down the page stays as it was, and takes in what came when it is lifted: closed, the
 * page fits on one screen, and there is nothing to scroll that could make up for a line more or less above.
 *
 * While somebody writes, news come in, and what they write on stays where it is: nothing above it gets shorter or goes ([standing],
 * [asTall]), a line that comes is laid over the top of the page until they are done ([over]), and for what gets taller the list is moved
 * where it can be ([HoldStill]).
 */
private class Hands {
    /** Until the field is left, and until the finger that left it is lifted: what it is on must not move either. */
    var writing by mutableStateOf(false)
        private set
    private var focused = false
    private var down = false
    private var stood: List<String> = emptyList()
    private val tall = HashMap<String, Int>()
    private var shown: Brought? = null
    private var waits = false
    private var lifted by mutableStateOf(0)

    @Composable
    fun still(come: Brought): Brought {
        lifted
        val was = shown
        waits = down && was != null && was.session?.name == come.session?.name && was != come
        return if (waits) was!! else come.also { shown = it }
    }

    fun touched(now: Boolean) {
        down = now
        if (!now) writing = focused
        if (!now && waits) lifted++
    }

    fun focus(has: Boolean) {
        focused = has
        writing = has || writing && down
    }

    /** [head], and while somebody writes also what stood above the goals before it. */
    fun standing(head: List<String>): List<String> {
        val all = if (!writing || stood.isEmpty()) head else {
            val above = head.takeWhile { it != "notes" }
            ABOVE.filter { it in stood || it in above && it !in LINES } + head.drop(above.size)
        }
        return all.also { stood = it }
    }

    /** The lines of [head] that came while somebody writes. */
    fun over(head: List<String>): List<String> = LINES.filter { it in head && it !in stood }

    /** How tall [part] is to be that needs [needs]. */
    fun tall(part: String, needs: Int): Int = (if (writing) maxOf(needs, tall[part] ?: 0) else needs).also { tall[part] = it }
}

/** Over the list's top, and not at all where it would cover [part] of it, or that is not to be seen. */
private fun Modifier.above(part: String, list: LazyListState) = layout { what, room ->
    val it = what.measure(room)
    layout(it.width, it.height) { if ((list.layoutInfo.visibleItemsInfo.firstOrNull { i -> i.key == part }?.offset ?: 0) >= it.height) it.place(0, 0) }
}

private fun Modifier.asTall(hands: Hands, part: String) = layout { what, room ->
    val it = what.measure(room)
    layout(it.width, hands.tall(part, it.height)) { it.place(0, 0) }
}

private fun Modifier.under(hands: Hands) = pointerInput(hands) {
    awaitPointerEventScope {
        while (true) hands.touched(awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed })
    }
}

/**
 * [news] may make something in the list taller, bring a line or take one away. The goals and notes stay where they are then while
 * they are written.
 *
 * A line that comes above the list's first item is seen by whoever is at the very top. By itself the list holds on to the item
 * it showed first, and the line would stand out of sight above it. Further down nobody is moved.
 */
@Composable
private fun HoldStill(list: LazyListState, head: List<String>, hands: Hands, news: List<Any?>) {
    val was = remember(list) { arrayOf(news, head.first()) }
    if (was[0] == news) return
    val another = was[1] != head.first()
    was[0] = news
    was[1] = head.first()
    Snapshot.withoutReadObservation {
        if (another && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        else if (hands.writing && !list.isScrollInProgress) list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "notes" }?.let { list.requestScrollToItem(head.indexOf("notes"), -it.offset) }
    }
}

// ------------------------------------------------------------------- header

/** Why there are no figures yet, or since when they stand still, and meanwhile what is known without counting. */
@Composable
private fun StandingLines(words: List<String>, known: String?, edge: Dp) {
    Column(Modifier.fillMaxWidth().padding(horizontal = edge).padding(top = 14.dp).testTag("overview.standing")) {
        words.forEachIndexed { i, line ->
            Text(
                line,
                style = if (i == 0) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                color = if (i == 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        known?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StatsHeader(
    totals: com.silencelen.huginn.data.GraphTotals,
    rate: com.silencelen.huginn.data.GraphRate?,
    /** How many agents work now. None are said to while the numbers are old. */
    agentsNow: Int,
    /** Some of what belongs to it is still being counted: the cost is what is known so far. */
    soFar: Boolean = false,
) {
    // Null when nothing in the transcript carried usage — then there is no chip
    // and no caption, rather than a $0.00 nobody could stand behind.
    val cost = OverviewFormat.costStat(totals.estCost, totals.agentEstCostUsd)
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (rate?.activeRecently == true) PulseDot(MaterialTheme.colorScheme.primary) else SettledDot()
            Spacer(Modifier.width(9.dp))
            Text(
                OverviewFormat.durationWords(totals.wallMs),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                PlanFormat.compactTokens(totals.tokens.all),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Stat("turns", totals.turns.toString())
            Stat("you said", totals.userMessages.toString())
            Stat("tools", totals.toolCalls.toString())
            if (totals.filesTouched > 0) Stat("files", totals.filesTouched.toString())
            if (totals.agentCount > 0) {
                Stat(if (totals.agentCount == 1) "helper" else "helpers",
                    if (agentsNow > 0) "${totals.agentCount} · $agentsNow at work"
                    else totals.agentCount.toString())
            }
            if (totals.compactions > 0) {
                Stat("compacted", "${totals.compactions}× · ${PlanFormat.compactTokens(totals.droppedTokens)} dropped")
            }
            if (totals.errors > 0) Stat("tool errors", totals.errors.toString())
            // Last because it is the widest chip by far — the agents' share rides
            // in the value the way "3 · 1 live" does — so it wraps to its own row
            // instead of shunting the short ones into a ragged one.
            cost?.let { Stat(if (soFar) "api cost so far" else "api cost", it.statValue) }
        }
        Spacer(Modifier.height(6.dp))
        // The cache share is stated because it is most of the total and almost
        // none of the work: "620M tokens" with no note that 99% was a re-read of
        // context already paid for is a number that starts arguments.
        Text(
            buildString {
                append(PlanFormat.compactTokens(totals.tokens.written)).append(" written · ")
                append(OverviewFormat.cacheShare(totals.tokens.cacheRead, totals.tokens.all))
                append(" of the total was read again from the cache")
                if (totals.agentTokens.all > 0) {
                    append(" · ").append(PlanFormat.compactTokens(totals.agentTokens.all)).append(" of it by helpers")
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // The caption belongs beside the share line and in the same voice: quiet,
        // no icon, no colour. It is the reason the figure is allowed on a screen
        // at all, and a warning tint would make a subscription-covered estimate
        // look like a charge to answer for.
        cost?.let {
            Text(
                it.captionLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        OverviewFormat.modelLine(totals.models.map { ModelLabels.named(it) }.distinct(), totals.efforts)?.let { line ->
            Text(
                line,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(Modifier.padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Pace(facts: OverviewFacts, nowMs: Long) {
    facts.totals?.let { ProjectionsCard(facts.rate, facts.limits, facts.serverNowMs(nowMs), it.wallMs) }
}

@Composable
internal fun ProjectionsCard(
    rate: com.silencelen.huginn.data.GraphRate?,
    plan: Plan?,
    nowMs: Long,
    /** How long this session has been running — see [OverviewFormat.MIN_SAMPLE_MS]. */
    sampleMs: Long,
) {
    if (rate == null) return
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("Pace", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row {
                Text(
                    "${OverviewFormat.burnWords(rate.tokensPerMin10)} over 10m",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "${OverviewFormat.burnWords(rate.tokensPerMin60)} over 1h",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OverviewFormat.pace(rate, plan, nowMs, sampleMs)?.let { pace ->
                Spacer(Modifier.height(6.dp))
                Text(pace.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // The hedge is a separate line rather than more words in the
                // sentence: a straight line drawn through ten minutes is not a
                // forecast, and the sentence is long enough already.
                //
                // ⚠ AND ONLY UNDER A PROJECTION (P-28). Under the measuring line
                // it would be hedging a number that is not on the card.
                if (pace.projected) {
                    Text(
                        "an estimate, from the current rate",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            plan?.limits.orEmpty().filter { it.resetsAt != null }.take(3).forEach { limit ->
                PlanFormat.resetLabel(limit.resetsAt, nowMs)?.let { words ->
                    Text(
                        "${limit.label.replaceFirstChar { it.uppercase() }}: ${limit.percent.toInt()}% used, $words",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

// -------------------------------------------------------------------- notes

/** IDLE says nothing: "Saved" over text nobody touched is a claim about work that never happened. */
fun metaSaveWords(state: SessionMetaSaver.State): String = when (state) {
    SessionMetaSaver.State.IDLE -> ""
    SessionMetaSaver.State.PENDING -> "Editing…"
    SessionMetaSaver.State.SAVING -> "Saving…"
    SessionMetaSaver.State.SAVED -> "Saved"
    SessionMetaSaver.State.FAILED -> "Not saved"
}

/**
 * A field whose line with the cursor stays in sight when the [page] gets lower under it. By itself the page keeps the
 * nearer edge of a field that is too tall for it. When a keyboard comes that is the lower one, and the line one writes on is above.
 */
@Composable
private fun WrittenField(value: String, onValue: (String) -> Unit, hint: String, page: LazyListState, top: (LayoutCoordinates) -> Float, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    // As a field that is given a plain text does it: the text is the one that was given, the cursor is the field's own.
    var kept by remember { mutableStateOf(TextFieldValue(value)) }
    val said = if (kept.text == value) kept else kept.copy(value)
    SideEffect { if (kept.selection != said.selection || kept.composition != said.composition) kept = said }
    var given by remember(value) { mutableStateOf(value) }

    val style = MaterialTheme.typography.bodyMedium
    val measurer = rememberTextMeasurer(1)
    val edge = with(LocalDensity.current) { FIELD_EDGE.toPx() }
    var field by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var written by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(said)
    val dragged by page.interactionSource.collectIsDraggedAsState()
    if (written) LaunchedEffect(page, style, edge) {
        var was = page.layoutInfo.viewportSize.height
        snapshotFlow { page.layoutInfo.viewportSize.height }.collect { tall ->
            val less = tall < was
            was = tall
            if (!less) return@collect
            // Once the page has come to rest. Whoever took it away with a finger meanwhile has it where they want it.
            var taken = false
            do { withFrameNanos { }; taken = taken || dragged } while (page.isScrollInProgress)
            val at = field?.takeIf { it.isAttached } ?: return@collect
            val item = page.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "notes" } ?: return@collect
            if (taken || at.size.width <= 2 * edge) return@collect
            val line = measurer.measure(now.text, style, constraints = Constraints(maxWidth = at.size.width - 2 * edge.toInt())).getCursorRect(now.selection.max.coerceIn(0, now.text.length))
            // A field that shows a few lines of many scrolls in itself, and the cursor is no further down than its end.
            val end = item.offset + top(at) + minOf(line.bottom + edge, at.size.height - edge) + edge / 4
            val start = end - line.height - edge / 2
            val by = if (start < page.layoutInfo.viewportStartOffset) start - page.layoutInfo.viewportStartOffset else maxOf(0f, end - page.layoutInfo.viewportEndOffset)
            // A finger may stop this too, and the next time the page gets lower it is done again.
            if (by != 0f) coroutineScope { launch { page.animateScrollBy(by) } }
        }
    }
    OutlinedTextField(
        value = said,
        onValueChange = {
            kept = it
            val new = given != it.text
            given = it.text
            if (new) onValue(it.text)
        },
        modifier = Modifier.fillMaxWidth().tabGoesOn().then(modifier).onGloballyPositioned { field = it }.onFocusChanged { written = it.hasFocus },
        placeholder = { Text(hint) },
        textStyle = style,
        maxLines = maxLines,
    )
}

/** What an outlined field has around its text. */
private val FIELD_EDGE = 16.dp

@Composable
private fun NotesCard(
    goals: String,
    notes: String,
    saveState: SessionMetaSaver.State,
    onGoals: (String) -> Unit,
    onNotes: (String) -> Unit,
    note: String?,
    onDismissNote: () -> Unit,
    page: LazyListState,
    modifier: Modifier,
) {
    var card by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val top = { field: LayoutCoordinates -> card?.takeIf { it.isAttached }?.localPositionOf(field, Offset.Zero)?.y ?: 0f }
    Column(Modifier.onGloballyPositioned { card = it }.then(modifier).fillMaxWidth().padding(vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Goals & notes", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                metaSaveWords(saveState),
                style = MaterialTheme.typography.labelSmall,
                color = if (saveState == SessionMetaSaver.State.FAILED) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        WrittenField(goals, onGoals, "What this run is for", page, top, maxLines = 3)
        Spacer(Modifier.height(8.dp))
        WrittenField(notes, onNotes, "Anything worth remembering when you come back", page, top, Modifier.heightIn(min = 96.dp))
        note?.let {
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismissNote) { Text("ok") }
            }
        }
    }
}

// ---------------------------------------------------------------- the map

@Composable
private fun MapHeader(
    density: OverviewDensity,
    onDensity: (OverviewDensity) -> Unit,
) {
    Column {
        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("The session so far", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            // One control, two states, same verb — the house rule about controls
            // that unify rather than a pair of buttons only one of which does
            // anything at a time.
            TextButton(onClick = {
                onDensity(if (density == OverviewDensity.COMPACT) OverviewDensity.COMFORTABLE else OverviewDensity.COMPACT)
            }) {
                Text(if (density == OverviewDensity.COMPACT) "Roomier" else "Tighter")
            }
        }
    }
}

private val LANE_W = 14.dp
private val INDENT_W = 3.dp

/**
 * The map's own margin from the right edge of the pane.
 *
 * The gutter used to end exactly ON it: the outermost lane sits half a lane width
 * in, so its stroke landed within a pixel of the column edge and a workflow
 * bracket — the widest thing the gutter ever draws — read as part of the window
 * frame rather than as part of the map.
 */
private val MAP_END = 8.dp

/**
 * Between a block's right edge and the lifeline that leaves it.
 *
 * Without it the connector starts flush against the row's token count, and a
 * hairline touching the end of "83.1k" is a strikethrough, not a branch.
 */
private val LANE_GAP = 5.dp

/**
 * How far the connector's control point is pushed off the chord.
 *
 * Small on purpose. This is the whole difference between a branch and a line
 * through the numbers, and a quadratic deviates half its control offset at the
 * midpoint — so the drawn bow is half of this.
 */
private val LANE_BOW = 6.dp

@Composable
private fun MapRow(
    row: GraphLayout.Row,
    laneCount: Int,
    density: OverviewDensity,
    /** The numbers are those of now: nobody knows what an agent of hours ago does. */
    current: Boolean,
    onClick: () -> Unit,
) {
    val node = row.node
    val compact = blockTone(node.kind) == BlockTone.BREAK
    val height: Dp = when {
        compact -> 26.dp
        density == OverviewDensity.COMPACT -> 46.dp
        else -> 64.dp
    }
    val scheme = MaterialTheme.colorScheme
    // Lanes on two quiet inks, not the syntax rainbow (BRAND.md: monochrome first; failed = error, live = primary). What is written is
    // darker than any of them: eight helpers at once are not what the row is about.
    val hues = remember(scheme) { listOf(scheme.outline, scheme.onSurfaceVariant.copy(alpha = 0.8f)) }
    val gutter = LANE_W * laneCount
    val tone = blockTone(node.kind)
    val fill = when (tone) {
        BlockTone.SAID -> scheme.primary.copy(alpha = 0.16f)
        BlockTone.WORK -> scheme.surfaceContainer
        BlockTone.SPOKE -> scheme.surfaceContainerLow
        BlockTone.BREAK -> Color.Transparent
    }
    val edge = if (node.errors > 0) scheme.error.copy(alpha = Faint.FAILED) else Color.Transparent

    /** How wide the word on a hairline is, once it is known. */
    var word by remember { mutableIntStateOf(0) }

    Box(Modifier.fillMaxWidth().height(height).focusMark().clickable(role = Role.Button, onClick = onClick)) {
        Canvas(Modifier.fillMaxSize()) {
            val gutterPx = gutter.toPx()
            val endPx = MAP_END.toPx()
            val right = size.width - 14.dp.toPx() - gutterPx - endPx
            val top = 3.dp.toPx()
            val bottom = size.height - 3.dp.toPx()
            val left = 14.dp.toPx()
            val mid = size.height / 2f

            if (compact) {
                // A hairline, not a block. The context break is a fact about the
                // conversation rather than something the session DID. It begins
                // behind its word: through it, the word reads as struck out.
                val from = if (word == 0) left else MAP_WORDS.toPx() + word + 8.dp.toPx()
                if (from < right) drawLine(scheme.outline, Offset(from, mid), Offset(right, mid), strokeWidth = 1f)
            } else {
                val corner = CornerRadius(9.dp.toPx())
                drawRoundRect(
                    color = fill,
                    topLeft = Offset(left, top),
                    size = Size(right - left, bottom - top),
                    cornerRadius = corner,
                )
                if (edge != Color.Transparent) {
                    drawRoundRect(
                        color = edge,
                        topLeft = Offset(left, top),
                        size = Size(right - left, bottom - top),
                        cornerRadius = corner,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }

            // The connector starts CLEAR of the block, not on its edge: the
            // row's token count is drawn hard against that edge, so a line
            // beginning there strikes through it.
            drawLanes(
                row.lanes, right + LANE_GAP.toPx(), mid, quiet = scheme.outline, width = 1.6.dp.toPx(),
                x = { lane -> size.width - endPx - gutterPx + lane.lane * LANE_W.toPx() + LANE_W.toPx() / 2f + lane.indent * INDENT_W.toPx() },
                color = { lane ->
                    when (laneTone(lane.status).let { if (it == LaneTone.LIVE && !current) LaneTone.OWN else it }) {
                        LaneTone.FAILED -> scheme.error
                        LaneTone.LIVE -> scheme.primary
                        LaneTone.LOOSE -> scheme.outline
                        LaneTone.OWN -> hues[lane.hue % hues.size]
                    }
                },
            )
        }
        Row(
            // The end inset lands the text INSIDE the block rather than 4dp past
            // its rounded corner, which is where the token count used to sit — and
            // is why the lifeline leaving that block appeared to cross it.
            Modifier.fillMaxSize().padding(start = MAP_WORDS, end = 18.dp + MAP_END + gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    // ⚠ BlockLabel, NOT the raw label (P-29). A turn whose reply
                    // opens with a markdown table was labelled `| Host | Role |`.
                    BlockLabel.words(node.label).ifEmpty { node.kind },
                    style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
                    fontWeight = if (node.kind == "user") FontWeight.SemiBold else FontWeight.Normal,
                    color = if (compact) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = if (density == OverviewDensity.COMFORTABLE && !compact) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (compact) Modifier.onSizeChanged { word = it.width } else Modifier,
                )
                if (!compact && density == OverviewDensity.COMFORTABLE) {
                    node.detail?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (!compact && node.tokens.written > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    PlanFormat.compactTokens(node.tokens.written).removeSuffix(" tokens"),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = com.silencelen.huginn.ui.theme.LocalMonoStyle.current.fontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // For how many there is no lane, over the end of the connector; on the page's own ground, because other lines may pass there.
        if (row.more > 0) Text(
            "+${OverviewWords.grouped(row.more.toLong())}",
            Modifier.align(Alignment.TopEnd).padding(end = MAP_END + 2.dp).background(scheme.background).padding(horizontal = 2.dp).semantics { contentDescription = "and ${row.more} more" },
            style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1,
        )
    }
}

/** Where the words of a row begin. */
private val MAP_WORDS = 24.dp

/** The dot that a helper begins with. */
private val LANE_DOT = 2.6.dp

/**
 * What one row shows of its lifelines: down the gutter straight, and out of the block to those that begin or end here.
 *
 * One of these has a curve of its own. Several have ONE connector between them, straight, as far as the furthest: a curve for each is a
 * tangle, eight of them on one another. Each that begins is a dot on it, and that is how many there are.
 */
private fun DrawScope.drawLanes(lanes: List<GraphLayout.Lane>, blockRight: Float, mid: Float, quiet: Color, width: Float, x: (GraphLayout.Lane) -> Float, color: (GraphLayout.Lane) -> Color) {
    val here = lanes.filter { it.phase != GraphLayout.Phase.PASS }
    for (lane in lanes) {
        val top = if (lane.phase == GraphLayout.Phase.PASS || lane.phase == GraphLayout.Phase.END) 0f else mid
        val bottom = if (lane.phase == GraphLayout.Phase.PASS || lane.phase == GraphLayout.Phase.START) size.height else mid
        if (bottom > top) drawLine(color(lane), Offset(x(lane), top), Offset(x(lane), bottom), strokeWidth = width)
    }
    val one = here.singleOrNull()
    // Which way the lifeline is HEADING, which is what the connector should lean towards: down the gutter after a spawn, up out of it
    // into a merge.
    if (one != null) drawPath(curve(blockRight, mid, x(one), LANE_BOW.toPx() * if (one.phase == GraphLayout.Phase.END) -1 else 1), color(one), style = Stroke(width = width))
    else if (here.isNotEmpty()) drawLine(quiet, Offset(blockRight, mid), Offset(here.maxOf(x), mid), strokeWidth = width)
    for (lane in here) if (lane.phase == GraphLayout.Phase.POINT || lane.phase == GraphLayout.Phase.START && one == null) drawCircle(color(lane), radius = LANE_DOT.toPx(), center = Offset(x(lane), mid))
}

/**
 * The connector between a block's edge and the one lifeline that leaves it.
 *
 * [bow] is the control point's offset OFF THE CHORD, and it is the whole of this
 * function's reason to exist: with the control point on the chord — which is what
 * this shipped with — `quadraticTo` draws a perfectly straight horizontal line,
 * so every branch on the map was a hairline through the row rather than the curve
 * the code above says it is. Signed, because a spawn and a merge lean opposite
 * ways.
 */
private fun curve(fromX: Float, y: Float, toX: Float, bow: Float): Path = Path().apply {
    moveTo(fromX, y)
    quadraticTo((fromX + toX) / 2f, y + bow, toX, y)
}

// ------------------------------------------------------------------ detail

/**
 * How tall the node sheet is allowed to get.
 *
 * A ceiling rather than a height: a block with one tool call still draws a short
 * sheet. It is deliberately shorter than any window this runs in, so the sheet
 * always ENDS somewhere the reader can see — a sheet clipped by the window edge
 * gives no sign that there is more of it.
 */
private val SHEET_MAX = 420.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NodeDetail(node: GraphNode, agents: List<GraphAgent>, current: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            // The sheet's heading is the row's heading — one spelling of one
            // label, or the sheet re-introduces the pipes the row stopped drawing.
            BlockLabel.words(node.label).ifEmpty { node.kind },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        val facts = buildList {
            if (node.durMs > 0) add(OverviewFormat.durationWords(node.durMs))
            if (node.toolCalls > 0) add("${node.toolCalls} tool calls")
            if (node.files > 0) add("${node.files} files")
            if (node.errors > 0) add("${node.errors} failed")
            if (node.tokens.written > 0) add("${PlanFormat.compactTokens(node.tokens.written)} written")
            if (node.tokens.cacheRead > 0) add("${PlanFormat.compactTokens(node.tokens.cacheRead)} cache read")
            node.dropped?.let { add("${PlanFormat.compactTokens(it)} dropped") }
        }
        if (facts.isNotEmpty()) {
            Text(
                facts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (node.kind != "action" && !node.detail.isNullOrBlank() && node.detail != node.label) {
            Text(node.detail!!, style = MaterialTheme.typography.bodySmall)
        }
        if (node.tools.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.tools.forEach { Stat(it.name, it.count.toString()) }
            }
        }
        if (agents.isNotEmpty()) {
            Text(
                "${agents.size} helper${if (agents.size == 1) "" else "s"} from here",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            agents.forEach { GraphAgentCard(it, current) }
        }
    }
}

@Composable
private fun GraphAgentCard(a: GraphAgent, current: Boolean) {
    val running = a.status == "running" && current
    Surface(
        color = if (running) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (running) PulseDot(MaterialTheme.colorScheme.primary) else SettledDot()
                Spacer(Modifier.width(8.dp))
                Text(
                    if (a.status == "running" && !current) "was working" else statusWords(a.status),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = when (laneTone(a.status)) {
                        LaneTone.FAILED -> MaterialTheme.colorScheme.error
                        LaneTone.LIVE -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                a.agentType?.let {
                    Spacer(Modifier.width(8.dp))
                    Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                a.workflowId?.let { wf ->
                    Spacer(Modifier.width(8.dp))
                    Text(
                        // wf_b3db6247-567 → b3db6247: enough to tell runs apart.
                        wf.removePrefix("wf_").substringBefore("-"),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = com.silencelen.huginn.ui.theme.LocalMonoStyle.current.fontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (a.tokens.written > 0) {
                    Text(
                        PlanFormat.compactTokens(a.tokens.written).removeSuffix(" tokens"),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = com.silencelen.huginn.ui.theme.LocalMonoStyle.current.fontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            (a.summary ?: a.description)?.let {
                Spacer(Modifier.height(3.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * `stalled` and `orphan` are not failures and must not read as them: a workflow
 * member whose journal never recorded a result, and an agent whose join did not
 * survive a compaction. But neither is "done", and saying so is the difference
 * between a map and a guess.
 */
fun statusWords(status: String) = when (status) {
    "running" -> "working"
    "failed" -> "failed"
    "stalled" -> "stopped without a result"
    "orphan" -> "ran, unplaced"
    else -> "settled"
}

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}
