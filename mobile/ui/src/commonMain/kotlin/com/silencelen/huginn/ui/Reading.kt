package com.silencelen.huginn.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Which line of a conversation stands at the upper edge of the list, for when every row gets another height at once: with the text size, or with
 * the width of the window.
 *
 * ⚠ A LazyColumn keeps its first row, and how many PIXELS of it are above the edge. In a row that has become higher that is another line: somebody
 * in the middle of one long answer was half of it further up at 150 %.
 *
 * So what is kept is how far into the row they are; and in an answer, how far into the paragraph or the code at the edge ([landmark]): with another
 * width a paragraph has more lines and code has as many as before. As long as nobody scrolls it is the same place whatever the size becomes, so that
 * a way there and back ends on the line where it began.
 *
 * The list says when it is about to be laid out anew ([keepsReading]), and is put right before that is drawn. A list without that is put right by
 * [FollowNewest] one frame later, and only after a change of the text size.
 */
@Stable
class Reading(internal val list: LazyListState) {

    /** @param above so many pixels of the row were above the edge; below 0: it began that far under it. */
    private class Place(val key: Any, val index: Int, val above: Int, val part: Float, val mark: Int, val marks: Int, val into: Float)

    internal var node: ReadingNode? = null

    /** They are at the newest, and stay with that: there is no line to keep. */
    internal var atNewest: () -> Boolean = { false }

    /** The list has been put back to a line that is not its end. */
    internal var onKept: () -> Unit = {}

    private var place: Place? = null
    private var left: Pair<Int, Int>? = null
    private var width = 0
    private var scale = 0f
    private var due = false
    private var busy = false

    private fun top() = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset

    /** The list is about to be laid out for this. Everything is still where it was. */
    internal fun before(width: Int = this.width, scale: Float = this.scale) = Snapshot.withoutReadObservation {
        if (width == this.width && scale == this.scale) return@withoutReadObservation
        // The first time it is told of either, nothing has changed.
        val known = (width == this.width || this.width > 0) && (scale == this.scale || this.scale > 0f)
        this.width = width
        this.scale = scale
        if (!known) return@withoutReadObservation
        // Nobody has scrolled since it was put there: it is still about that line, even if the list has come to its end meanwhile.
        if (place == null || left != top()) place = if (atNewest() || list.isAtTail()) null else here()
        due = place != null
    }

    /** It has been. */
    internal fun after() = Snapshot.withoutReadObservation {
        val to = place
        // Without a row it has not got its conversation yet: a window that was made anew.
        if (!due || busy || to == null || list.layoutInfo.visibleItemsInfo.isEmpty()) return@withoutReadObservation
        due = false
        busy = true
        try { back(to) } finally { busy = false }
        left = top()
        if (!list.isAtTail()) onKept()
    }

    private fun here(): Place? {
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.offset + it.size > 0 } ?: return null
        val above = -row.offset
        val marks = marks(row.offset, row.size)
        val mark = marks.indexOfLast { it.first <= 0f }
        val into = marks.getOrNull(mark)?.let { (y, high) -> if (high > 0) (-y / high).coerceAtMost(1f) else 0f } ?: 0f
        return Place(row.key, row.index, above, if (row.size > 0) above.toFloat() / row.size else 0f, mark, marks.size, into)
    }

    /**
     * The blocks of the row that stands there, from the top down: where each is, counted as the rows are, and how high.
     *
     * ⚠ Asked by the row they are in, not by where they are: a row that larger letters have just pushed out of the list still says that it stands
     * where it stood, and that is in the middle of an answer that has grown. Counted along, they made another number of blocks of the same answer,
     * and the line was lost.
     */
    private fun marks(from: Int, size: Int): List<Pair<Float, Int>> {
        val node = node ?: return emptyList()
        val ground = node.ground?.takeIf { it.isAttached } ?: return emptyList()
        val padding = list.layoutInfo.beforeContentPadding
        val rows = node.landmarks.mapNotNull { m -> m.at?.takeIf { it.isAttached } }.groupBy { it.rowIn(ground) }
        fun away(row: LayoutCoordinates) = abs(ground.localPositionOf(row, Offset.Zero).y - padding - from)
        val row = rows.keys.filter { it.size.height == size && away(it) < size }.minByOrNull(::away) ?: return emptyList()
        return rows.getValue(row).map { from + row.localPositionOf(it, Offset.Zero).y to it.size.height }.sortedBy { it.first }
    }

    /** The row of the list that this is in, or is, with what is around it: its padding too. [ground] is the list's own. */
    private fun LayoutCoordinates.rowIn(ground: LayoutCoordinates): LayoutCoordinates {
        val above = ground.parentLayoutCoordinates
        var row = this
        while (true) {
            val next = row.parentCoordinates ?: return row
            if (next.parentLayoutCoordinates == above) return row
            row = next
        }
    }

    private fun back(to: Place) {
        // It has become lower than what of it was above the edge, and has gone out at the top: back up to its last line.
        for (i in 0 until ROWS_BACK) {
            val info = list.layoutInfo
            val first = info.visibleItemsInfo.firstOrNull() ?: return
            if (first.index <= to.index || info.visibleItemsInfo.any { it.key == to.key }) break
            if (list.dispatchRawDelta(first.offset - info.mainAxisItemSpacing - 1f) == 0f) break
        }
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == to.key } ?: return
        val marks = marks(row.offset, row.size)
        val above = when {
            to.above <= 0 -> to.above.toFloat()
            to.mark >= 0 && marks.size == to.marks -> marks[to.mark].let { (y, high) -> y - row.offset + to.into * high }
            else -> to.part * row.size
        }
        val by = (row.offset + above).roundToInt()
        if (by != 0) list.dispatchRawDelta(by.toFloat())
    }

    /** What a window that is made anew needs: a phone that is unfolded, or whose letters are made larger, makes one. */
    private fun kept(): List<Any>? = Snapshot.withoutReadObservation {
        if (width <= 0 || due) return@withoutReadObservation null
        val it = place?.takeIf { left == top() } ?: if (atNewest() || list.isAtTail()) null else here()
        it?.run { listOf(key, index, above, part, mark, marks, into, width, scale, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }
    }

    companion object {
        /** What is kept of it goes into another list of the same conversation, which begins at the same pixel. */
        internal fun saver(list: LazyListState): Saver<Reading, Any> = Saver(
            save = { it.kept() },
            restore = { was ->
                Reading(list).apply {
                    @Suppress("UNCHECKED_CAST")
                    val v = was as List<Any>
                    fun int(n: Int) = (v[n] as Number).toInt()
                    fun float(n: Int) = (v[n] as Number).toFloat()
                    place = Place(v[0], int(1), int(2), float(3), int(4), int(5), float(6))
                    width = int(7)
                    scale = float(8)
                    left = int(9) to int(10)
                }
            },
        )

        /** More rows than that never leave at the top at once: each is at least a line, and only what was above the edge of one can go. */
        private const val ROWS_BACK = 64
    }
}

/** The [Reading] of the conversation [key] in [list], which is there again with it when the window is made anew. */
@Composable
fun rememberReading(list: LazyListState, key: Any?): Reading = rememberSaveable(key, saver = Reading.saver(list)) { Reading(list) }

private const val READING = "com.silencelen.huginn.ui.Reading"

/** On the list itself: [reading] knows its lines. */
fun Modifier.keepsReading(reading: Reading): Modifier = this then ReadingElement(reading)

/** A piece of a row whose lines stay together: a paragraph, a list's item, a piece of code. */
fun Modifier.landmark(): Modifier = this then LandmarkElement

private data class ReadingElement(val reading: Reading) : ModifierNodeElement<ReadingNode>() {
    override fun create() = ReadingNode(reading)
    override fun update(node: ReadingNode) = node.follow(reading)
    override fun InspectorInfo.inspectableProperties() { name = "keepsReading" }
}

internal class ReadingNode(private var reading: Reading) : Modifier.Node(), LayoutModifierNode, GlobalPositionAwareModifierNode, TraversableNode {
    override val traverseKey: Any get() = READING
    val landmarks = LinkedHashSet<LandmarkNode>()
    var ground: LayoutCoordinates? = null
        private set

    fun follow(other: Reading) {
        if (other === reading) return
        if (reading.node === this) reading.node = null
        reading = other
        if (isAttached) reading.node = this
    }

    override fun onAttach() { reading.node = this }

    override fun onDetach() {
        if (reading.node === this) reading.node = null
        ground = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        if (constraints.hasBoundedWidth) reading.before(constraints.maxWidth, density * fontScale)
        val it = measurable.measure(constraints)
        return layout(it.width, it.height) { it.place(0, 0) }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        ground = coordinates
        reading.after()
    }
}

private data object LandmarkElement : ModifierNodeElement<LandmarkNode>() {
    override fun create() = LandmarkNode()
    override fun update(node: LandmarkNode) = Unit
    override fun InspectorInfo.inspectableProperties() { name = "landmark" }
}

internal class LandmarkNode : Modifier.Node(), LayoutAwareModifierNode {
    var at: LayoutCoordinates? = null
        private set
    private var list: ReadingNode? = null

    override fun onAttach() { list = (findNearestAncestor(READING) as? ReadingNode)?.also { it.landmarks += this } }

    /**
     * ⚠ [at] stays: a row that is scrolled away and back is the same one, and nothing in it is placed anew ([onPlaced] is not called), so an answer
     * somebody came back to had no blocks. Whether it stands anywhere, [at] says itself.
     */
    override fun onDetach() {
        list?.landmarks?.remove(this)
        list = null
    }

    override fun onPlaced(coordinates: LayoutCoordinates) { at = coordinates }
}
