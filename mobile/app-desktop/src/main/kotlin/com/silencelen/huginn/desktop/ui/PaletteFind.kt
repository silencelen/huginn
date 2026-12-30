package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What stands under what was typed, and in which order.
 *
 * Every word of it has to be found in a row, in whatever order they come: written out, begun, somewhere in the middle, or with a slip of the
 * finger. What fits better comes first.
 *
 * A verb of a session, a chat, a project or a round ([PaletteItem.Act]) is there only where one of the words is that verb: "orchard" is the
 * session, "orchard rename" what can be done to it. The verb alone is offered for what is [open] first and then for the others, in their order.
 *
 * ⚠ WHAT ENDS SOMETHING IS NEVER FIRST FOR ANOTHER WORD. Enter takes the first line. So a row that ends, archives or deletes comes first
 * only for its own verb, written out; for "archi", for "kil" or for a word that is like it, what it is about stands over it. And something
 * that is called exactly what was typed comes before any verb: a session can be named "end".
 *
 * @param open the [PaletteItem.key] of what the window shows
 */
fun filterPalette(items: List<PaletteItem>, query: String, open: String? = null): List<PaletteItem> {
    val typed = words(query)
    if (query.isBlank()) return items.filter { it !is PaletteItem.Act && it !is PaletteItem.OpenSetting }
    val q = query.trim().lowercase()
    val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val near = Near(tokens)
    val all = items.mapIndexedNotNull { n, item -> near.rank(item, n, q, typed, open)?.let { it to item } }
    // "orch" fits a name, and is "arch" only with a slip: then it is no verb of anything.
    val plain = all.any { (rank, item) -> item !is PaletteItem.Act && rank.miss < Near.SLIPPED }
    val found = (if (plain) all.filter { !it.first.slipped } else all)
        .sortedWith(compareBy({ it.first.tier }, { it.first.miss }, { it.first.group }, { it.first.long }, { it.first.at }))
    val first = found.firstOrNull()?.second as? PaletteItem.Act
    val list = namesRows(found.map { it.second }, near)
    if (first == null || !first.ends || tokens.any { it in first.own }) return list
    // Another harmless line that was found, or else the thing itself.
    val front = list.firstOrNull { it !is PaletteItem.Act || !it.ends } ?: items.firstOrNull { it.key == first.subject } ?: return list.filter { it !is PaletteItem.Act || !it.ends }
    return listOf(front) + list.filter { it !== front }
}

/**
 * [found] with the rows of Settings that fit best, a few, and without a page of Settings that was found only by the name of such a row: that
 * is said by the row itself, which is where somebody wants to go.
 */
private fun namesRows(found: List<PaletteItem>, near: Near): List<PaletteItem> {
    val rows = found.filterIsInstance<PaletteItem.OpenSetting>().take(SETTING_ROWS)
    if (rows.isEmpty()) return found
    val pages = rows.mapTo(HashSet()) { it.categoryId }
    return found.filter { if (it is PaletteItem.OpenSetting) it in rows else it !is PaletteItem.OpenSettings || it.categoryId !in pages || near.named(it) }
}

private const val SETTING_ROWS = 6

/**
 * Whether Enter may take [item] while nobody has chosen it. What only opens something may, and so may a verb that asks first. One that acts at
 * once has to be called by its own word, written out, and what it is done to by its name, the whole of it and without a slip; or that is what
 * the window shows, and nothing else was named. "stop builder2" is not said of builder1, and "update" is no word for the session behind it.
 */
internal fun meantByEnter(item: PaletteItem, query: String, open: String?, among: List<PaletteItem>): Boolean {
    if (item !is PaletteItem.Act || item.asks) return true
    val typed = words(query)
    fun List<String>.own() = count { it in item.own }
    // Of a session called "stop-gap" the "stop" is its name, and one more is the verb.
    if (typed.own() <= if (typed.any { it in item.nameWords && it !in item.own }) item.nameWords.own() else 0) return false
    val rest = typed.filter { it !in item.own && it !in item.verbWords }
    if (rest.isEmpty() && item.subject == open) return true
    val whole = item.nameWords.isNotEmpty() && typed.containsAll(item.nameWords) && rest.all { it in item.nameWords }
    // Sessions may differ in a sign alone: "pears-2" and "pears_2".
    val exact = item.what != "session" || item.name.lowercase() in query.lowercase().split(Regex("\\s+"))
    // A chat and a session can be called the same, and so can two chats.
    fun PaletteItem.asWell() = this is PaletteItem.Act && this !== item && !asks && nameWords == item.nameWords && typed.any { it in own }
    return whole && exact && (item.subject == open || among.none { it.asWell() })
}

/** Nothing was found: what comes closest to it, a few, and nothing that ends anything. */
fun closestInPalette(items: List<PaletteItem>, query: String): List<PaletteItem> {
    val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()
    val known = HashMap<String, Float>()
    fun far(word: String) = known.getOrPut(word) {
        tokens.minOf { t -> (if (t.length < 2) 1f else slips(t, word.take(t.length + 1), t.length).toFloat() / t.length) }
    }
    // Of the pages of Settings, not of each row: "wokr" is a session called work, and no setting.
    return items.filter { it !is PaletteItem.Act && it !is PaletteItem.OpenSetting }
        .mapNotNull { item -> (words(item.label) + item.words).minOfOrNull(::far)?.takeIf { it <= 0.5f }?.let { it to item } }
        // As close as each other: the thing itself before "open it in a terminal".
        .sortedWith(compareBy({ it.first }, { words(it.second.label).size })).take(CLOSEST).map { it.second }
}

private const val CLOSEST = 5

/** Words that nothing is looked for by alone: "or" is the beginning of orchard before it is the "or" of "Hide or show the list". */
private val JOINING = setOf("a", "and", "at", "in", "of", "on", "or", "the", "to")

/** @param slipped it is a verb by a slip alone, and nobody named what it is of */
private class Rank(val tier: Int, val miss: Int, val group: Int, val long: Int, val at: Int, val slipped: Boolean = false)

/** How near words are to what was typed. Each word is looked at once: three hundred sessions have the same ten verbs. */
private class Near(private val tokens: List<String>) {
    private val known = List(tokens.size) { HashMap<String, Int>() }

    private fun word(n: Int, w: String): Int = known[n].getOrPut(w) {
        val t = tokens[n]
        when {
            w == t -> EXACT
            w.startsWith(t) -> BEGUN
            t.length >= 4 && w.length >= 3 && slipped(t, w) -> SLIPPED
            // Of three letters only two that changed places: any other slip makes it another word.
            t.length == 3 && w.length >= 3 && t.toSet() == w.take(3).toSet() && slips(t, w.take(3), 1) <= 1 -> SLIPPED
            else -> NONE
        }
    }

    private fun slipped(t: String, w: String): Boolean {
        val may = if (t.length >= 8) 2 else 1
        return (t.length - 1..t.length + 1).any { slips(t, w.take(it), may) <= may }
    }

    private fun text(n: Int, text: String, of: List<String>): Int {
        val best = of.minOfOrNull { word(n, it) } ?: NONE
        if (best == EXACT && tokens.size == 1 && tokens[n] in JOINING) return WITHIN
        return if (best > WITHIN && text.contains(tokens[n])) WITHIN else best
    }

    /** Whether all that was typed is in what [item] is called. */
    fun named(item: PaletteItem): Boolean = item.label.lowercase().let { label -> words(label).let { of -> tokens.indices.all { text(it, label, of) < SLIPPED } } }

    /** A row of Settings has to be called so, or found by one of its words: there are so many of them that all else is by chance. */
    private fun setting(item: PaletteItem.OpenSetting, at: Int): Rank? {
        if (tokens.sumOf { it.length } < 3) return null
        val label = item.label.lowercase()
        val of = words(label)
        val page = words(item.detail)
        var miss = 0
        var own = false
        for (n in tokens.indices) {
            val name = text(n, label, of)
            val best = minOf(name, (item.words.minOfOrNull { word(n, it) } ?: NONE) + 1)
            if (best <= SLIPPED) { own = true; miss += best }
            else miss += (page.minOfOrNull { word(n, it) }?.takeIf { it <= BEGUN } ?: return null) + 1
        }
        return if (own) Rank(2, miss, 3, item.label.length, at) else null
    }

    fun rank(item: PaletteItem, at: Int, q: String, typed: List<String>, open: String?): Rank? {
        if (item is PaletteItem.Act) return act(item, at, open)
        if (item is PaletteItem.OpenSetting) return setting(item, at)
        val label = item.label.lowercase()
        val of = words(label)
        // "or" is how "orchard" begins, and nobody means "Hide or show the list" by it.
        fun List<String>.telling() = if (item is PaletteItem.Verb || item is PaletteItem.OpenSettings) filter { it !in SMALL } else this
        val telling = of.telling()
        val others = item.words.telling()
        val detail = item.detail.lowercase()
        var miss = 0
        for (n in tokens.indices) {
            val by = others.minOfOrNull { word(n, it) } ?: NONE
            val best = minOf(text(n, label, telling), if (by == NONE) NONE else by + 1)
            miss += when {
                best != NONE -> best
                tokens.size == 1 && inOrder(label, q) -> SCATTERED
                detail.contains(tokens[n]) -> TOLD
                else -> return null
            }
        }
        val same = label == q || of.isNotEmpty() && of == typed
        // A terminal on what is open is something to do only for somebody who types a word for a terminal. "orch" is the session.
        val command = item is PaletteItem.Verb || item is PaletteItem.OpenSettings ||
            item is PaletteItem.OpenTerminal && tokens.indices.any { n -> word(n, "terminal") <= BEGUN || item.words.any { word(n, it) <= BEGUN } }
        val tier = if (!same) 2 else if (command) 0 else 1
        return Rank(tier, miss, if (command) 1 else 2, label.length, at)
    }

    private fun act(item: PaletteItem.Act, at: Int, open: String?): Rank? {
        var miss = 0
        var verb = false
        var either = false
        var slipped = false
        var name = false
        for (n in tokens.indices) {
            val own = item.own.minOfOrNull { word(n, it) } ?: NONE
            // "session" of "Kill session" is no word for killing.
            val said = item.verbWords.minOfOrNull { word(n, it) }?.takeIf { it <= BEGUN }?.plus(WITHIN) ?: NONE
            val does = minOf(own, said)
            val named = text(n, item.name.lowercase(), item.nameWords)
            // What fits the name better is no verb: "orch" is orchard, and not "arch" with a slip.
            if (does < named) { verb = true; if (does >= SLIPPED) slipped = true }
            if (does == named && does != NONE) either = true
            if (named < does) name = true
            miss += minOf(does, named).also { if (it == NONE) return null }
        }
        if (!verb && !(either && name)) return null
        val here = item.subject == open
        // "kill end": of two that can be killed the one that is called "end" is meant, and not the first in the list, for which "end" is a verb, too.
        if (tokens.any { it in item.nameWords }) name = true
        // For the verb alone: what is open, then whatever is called like it, then all the others.
        return Rank(2, miss + if (name || here) 0 else 2, if (here) 0 else 3, if (name) item.name.length else 0, at, slipped = slipped && !name)
    }

    companion object {
        /** Words that say nothing of what a command does. */
        val SMALL = setOf("a", "and", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "with")
        const val EXACT = 0
        const val BEGUN = 1
        const val WITHIN = 3
        const val SLIPPED = 5
        const val SCATTERED = 6
        const val TOLD = 7
        const val NONE = 1000
    }
}

/** The words of a name or a label, without its signs. */
internal fun words(text: String): List<String> = buildList {
    var from = -1
    val t = text.lowercase()
    for (i in 0..t.length) {
        val part = i < t.length && (t[i].isLetterOrDigit() || Character.getType(t[i]).let { it == Character.NON_SPACING_MARK.toInt() } || t[i].isSurrogate())
        if (part && from < 0) from = i
        if (!part && from >= 0) { add(t.substring(from, i)); from = -1 }
    }
}

private fun inOrder(text: String, letters: String): Boolean {
    var i = 0
    for (c in text) if (i < letters.length && c == letters[i]) i++
    return i == letters.length
}

/** How many slips lie between two words: a letter wrong, too many, missing, or two that changed places. Not counted beyond [most]. */
internal fun slips(a: String, b: String, most: Int): Int {
    if (kotlin.math.abs(a.length - b.length) > most) return most + 1
    var before = IntArray(b.length + 1)
    var last = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val row = IntArray(b.length + 1)
        row[0] = i
        for (j in 1..b.length) {
            val same = if (a[i - 1] == b[j - 1]) 0 else 1
            row[j] = minOf(last[j] + 1, row[j - 1] + 1, last[j - 1] + same)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) row[j] = minOf(row[j], before[j - 2] + 1)
        }
        if (row.min() > most) return most + 1
        before = last; last = row
    }
    return last[b.length]
}

/** One line of the palette. [gone]: what it is about is there no longer. */
class PaletteLine(val key: String, val item: PaletteItem, val gone: Boolean = false) {
    /** Whether Enter does anything here. */
    val can: Boolean get() = !gone && (item as? PaletteItem.Act)?.why == null
}

/**
 * The palette while it is open.
 *
 * ⚠ WHAT IS SEEN IS WHAT ENTER TAKES. The lists come anew every few seconds, and with each of them the lines were made anew too: the one
 * under the finger became another between two letters. So as long as the same is typed every line stays where it is. One that has gone keeps
 * its place and says so, and what is new comes under the others.
 */
class PaletteState(items: List<PaletteItem>, open: String? = null) {
    private var items = items
    private var open = open
    var query by mutableStateOf("")
        private set
    var lines by mutableStateOf(ranked())
        private set

    /** Nothing was found, and [lines] is what comes closest. */
    var closest by mutableStateOf(false)
        private set

    /** The line that Enter takes; none at -1. */
    var at by mutableStateOf(0)
        private set

    fun type(text: String) {
        query = text
        fresh()
    }

    private fun fresh() {
        byKey()
        val found = ranked()
        closest = found.isEmpty() && query.isNotBlank()
        lines = if (closest) keyed(closestInPalette(items, query)) else found
        // What was not asked for has to be chosen first.
        at = if (closest || lines.isEmpty() || !meantByEnter(lines[0].item, query, open, lines.map { it.item })) -1 else 0
    }

    /** What there is now. */
    fun news(items: List<PaletteItem>, open: String?) {
        if (items === this.items && open == this.open) return
        this.items = items
        this.open = open
        if (lines.isEmpty() || closest && at < 0) return fresh()
        val now = keyed(items).associateBy { it.key }
        val stay = lines.map { was -> now[was.key] ?: PaletteLine(was.key, was.item, gone = true) }
        val seen = stay.mapTo(HashSet()) { it.key }
        lines = if (closest) stay else stay + ranked().filter { it.key !in seen }
    }

    /** Counts what the keys do, and whether the pointer has chosen since. */
    var keyed = 0
        private set
    var pointed = false
        private set

    /** The pointer is on this line. */
    fun point(line: Int) { if (line in lines.indices) { pointed = true; at = line } }
    private fun byKey() { keyed++; pointed = false }

    fun step(by: Int) { byKey(); at = if (at < 0 && by > 0) 0.coerceAtMost(lines.lastIndex) else stepIndex(at, lines.size, by) }
    fun page(by: Int) { byKey(); at = (at + by).coerceIn(0, lines.lastIndex.coerceAtLeast(0)).coerceAtMost(lines.lastIndex) }

    private fun ranked() = keyed(filterPalette(items, query, open))

    /** Two of the same name are still two lines, and a session that began since is another than the one that was called so before. */
    private fun keyed(of: List<PaletteItem>): List<PaletteLine> {
        val times = HashMap<String, Int>()
        return of.map { val key = if (it.since > 0) "${it.key} since ${it.since}" else it.key; val n = times.merge(key, 1, Int::plus)!!; PaletteLine(if (n == 1) key else "$key $n", it) }
    }
}
