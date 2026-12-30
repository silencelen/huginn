package com.silencelen.huginn.data

import com.silencelen.huginn.ui.OverviewCadence
import kotlin.concurrent.Volatile
import kotlinx.coroutines.delay

/**
 * What is asked for a session's Overview at each look, for both clients. Each has a loop of its own around [pass], which it
 * begins anew when the session or its window comes on screen and at each change of tab (OverviewCadence has the pace).
 */
class OverviewAsks(
    private val map: SessionMap,
    private val meta: SessionMetaSaver,
    /** The person has the phone save its data. */
    private val savesData: () -> Boolean = { false },
) {
    /** The editors of the goals and notes stand open, and are empty because nothing has come for them yet. */
    @Volatile private var metaOwed = false

    /**
     * Opens the editors for [name], so that writing works the instant the tab is up; the server's copy arrives underneath and
     * never overwrites a field somebody is in ([SessionMetaSaver.refresh]). Only on the first visit: opened again they would
     * go back to what the last answer had, which after a save from here is the text before it was typed.
     */
    fun openMeta(name: String) {
        if (meta.session.value == name) return
        meta.open(name, SessionMeta())
        metaOwed = true
    }

    /**
     * One look.
     *
     * @param first the first one since the loop began.
     * @param graph with the cursor of the map that is held, or null for the whole of it.
     */
    suspend fun pass(name: String, onTab: Boolean, first: Boolean, header: suspend () -> SessionOverview, graph: suspend (GraphCursor?) -> SessionGraph) {
        // Behind another tab nothing goes while the phone saves data: arriving on this one asks at once.
        while (!OverviewCadence.asks(onTab, savesData())) delay(OverviewCadence.BACKGROUND_MS)
        // Taken before each question: the answer was read on the server at that moment, and a save of ours can land in
        // between. See SessionMetaSaver's invariant 1.
        var at = meta.generation()
        // The header on the first pass and on each arrival at the tab; after that the map's own answers are enough. Owed
        // goals count as no header: it brings them in a few hundred bytes, where the whole map would be sent for them.
        if (first && OverviewCadence.fetchHeader(onTab, map.overview.value != null && !metaOwed) || map.headerFirst) {
            map.header(name, header)?.let { came(name, it, at) }
            at = meta.generation()
        }
        // "Unchanged" of an older server has no goals: while they are owed the map is asked for without its cursor.
        map.map(name, news = { graph(if (metaOwed) null else map.graph.value?.cursor) }, whole = { graph(null) })?.let { came(name, it, at) }
    }

    private fun came(name: String, m: SessionMeta, at: Long) {
        meta.refresh(name, m, at)
        metaOwed = false
    }
}
