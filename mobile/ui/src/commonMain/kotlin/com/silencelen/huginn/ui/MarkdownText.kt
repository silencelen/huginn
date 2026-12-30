package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.system.focusMark
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.silencelen.huginn.ui.system.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.withTimeoutOrNull
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import com.silencelen.huginn.ui.theme.LocalSyntaxColors
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import kotlin.math.ceil

/**
 * What Claude writes, rendered — on the phone and on the desktop, from here.
 *
 * The parser ([Markdown.parse]) and the tokenizer ([Syntax.highlight]) already
 * lived in `:core`; this is the drawing, which used to exist twice. The two
 * copies had diverged in exactly the way a duplicated renderer does: different
 * heading scales, different bullet metrics, a quote drawn as a rule on one and as
 * a `▏` glyph on the other, and a copy button on only one of them. The phone's
 * shape wins throughout — it is the version eight audit rounds have been over —
 * and the two differences that were REAL are parameters:
 *
 *  * **Code size** comes from `LocalMonoStyle`, which the theme sets per client
 *    (11sp phone, 13sp desktop). Reading distance is not a fork.
 *  * **[onCopy]** is nullable. A surface with nowhere to put text — a preview, a
 *    future read-only pane — passes null and gets no button, rather than a button
 *    that does nothing.
 *
 * @param onCopy given the code of the block whose copy button was pressed.
 */
@Composable
fun MarkdownText(
    text: String,
    onCopy: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** For a text one says yes to: code wraps in place of running off to the right, and a link that is none here says where it leads. */
    whole: Boolean = false,
) {
    // Links are painted in the theme's primary, which `:core` cannot know, so
    // the styles are a parameter and the parse is keyed on them as well as on
    // the source. A streaming answer re-parses on every delta otherwise, and
    // Claude writes thousands of them per turn.
    val scheme = MaterialTheme.colorScheme
    val linkStyles = remember(scheme) {
        TextLinkStyles(
            style = SpanStyle(color = scheme.primary, textDecoration = TextDecoration.Underline),
            hoveredStyle = SpanStyle(
                color = scheme.primary,
                textDecoration = TextDecoration.Underline,
                background = scheme.primary.copy(alpha = 0.10f),
            ),
        )
    }
    val blocks = remember(text, linkStyles, whole) { Markdown.parse(text, linkStyles, targets = whole) }
    // Paths the answer NAMED rather than embedded. Drawn after the prose, in the
    // order written — see ImageMentions for why the rules are so narrow.
    val mentions = remember(text) { ImageMentions.paths(text) }
    val viewer = remember { ImageViewerState() }
    val numbers = if (blocks.any { it is MdBlock.Bullet && it.ordinal != null }) numberColumn() else 0.dp

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            // Each of them is a place somebody can be at ([Reading]).
            Box(Modifier.landmark()) { when (b) {
                is MdBlock.Paragraph -> LinkableText(b.text, MaterialTheme.typography.bodyMedium)
                is MdBlock.Heading -> LinkableText(
                    b.text,
                    style = when (b.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.bodyLarge
                    },
                    fontWeight = FontWeight.Bold,
                )
                // Under another item it stands further in, to a depth where there is still room for words on a phone.
                is MdBlock.Bullet -> Row(Modifier.fillMaxWidth().padding(start = LIST_STEP * LocalDensity.current.fontScale.coerceIn(1f, 1.25f) * b.level.coerceAtMost(LIST_DEEPEST))) {
                    // A fixed marker column, wider for "10." than for "•", so the
                    // text of a list starts on one vertical line.
                    Text(
                        b.ordinal ?: "•",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        softWrap = false,
                        modifier = Modifier.width(if (b.ordinal != null) numbers else 14.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)),
                    )
                    LinkableText(b.text, MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
                // A left mark and nothing else. NOT an accent bar on a card — the
                // house rule bans those; this is punctuation inside a paragraph.
                is MdBlock.Quote -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.outline)
                    )
                    Spacer(Modifier.width(8.dp))
                    LinkableText(
                        b.text,
                        MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is MdBlock.Table -> TableGrid(b)
                is MdBlock.Image -> PathImage(b.src, b.alt, viewer)
                is MdBlock.Code ->
                    if (b.lang == ProjectRules.PROPOSAL_LANG) ProposalCard(b, onCopy) else CodeCard(b, onCopy, whole)
                MdBlock.Rule -> HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
            } }
        }
        mentions.forEach { PathImage(it, it, viewer) }
    }
    FullImageViewer(viewer)
}

/**
 * How wide the numbers of a list stand: as wide as the longest there is, two digits, in the size of text there is. From the first item on,
 * so that an answer that is still being written does not move when it comes to its tenth.
 */
@Composable
private fun numberColumn(): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val style = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    val wide = remember(measurer, style, density) { measurer.measure("00.", style, softWrap = false, maxLines = 1).size.width }
    return with(density) { wide.toDp() } + 4.dp
}

/**
 * A picture the answer pointed at, drawn small enough to sit inside a turn and
 * tappable for the full size.
 *
 * Every failure — no loader, no such route on an older daemon, a 403 from
 * outside the daemon's roots, a 404, bytes that will not decode — lands on the
 * same muted placeholder carrying what was written. Never a broken-image glyph,
 * and never a throw into composition: a missing thumbnail must cost the reader
 * nothing but the thumbnail.
 */
@Composable
private fun PathImage(src: String, alt: String, viewer: ImageViewerState) {
    val loader = LocalAttachmentImages.current
    val session = LocalImageSession.current
    var bitmap by remember(src) { mutableStateOf<ImageBitmap?>(null) }
    var settled by remember(src) { mutableStateOf(false) }
    LaunchedEffect(src, loader, session) {
        bitmap = loader?.loadPath(src, session)
        settled = true
    }
    val shown = bitmap
    when {
        shown != null -> Image(
            bitmap = shown,
            contentDescription = alt.ifBlank { src },
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .heightIn(max = THUMB_MAX)
                .widthIn(max = THUMB_MAX)
                .clip(RoundedCornerShape(10.dp))
                .focusMark().clickable { viewer.open(src, shown) },
        )
        // Settled and still nothing: say which file, quietly.
        settled -> Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(
                alt.ifBlank { src },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            )
        }
        // Still loading: draw nothing at all. A placeholder that is replaced by a
        // picture of a different height moves the text under the reader's eye,
        // and the transcript is auto-following while it happens.
        else -> Unit
    }
}

private val THUMB_MAX = 260.dp

/**
 * A table, drawn as a compact grid.
 *
 * ⚠ IT SCROLLS SIDEWAYS INSIDE ITSELF, and that is the whole shape of this
 * composable. A table is the one thing Claude writes that has no honest narrow
 * form: wrapping a row turns a grid into a paragraph, and letting it set its own
 * width would make the TRANSCRIPT scroll horizontally — every message on the
 * screen dragged sideways to read one table. The same answer the code card
 * reached, for the same reason.
 *
 * The header is bold with a rule under it and nothing else: the columns are the
 * grid, so ruling every row would be drawing the table twice.
 */
@Composable
private fun TableGrid(b: MdBlock.Table) {
    val cells = remember(b) {
        b.rows.map { row ->
            row.mapIndexed { c, cell ->
                // ⚠⚠ D-5. EVERY CELL IS ITS OWN `Text` INSIDE THE TRANSCRIPT'S SelectionContainer — which is what makes this a
                // grid, and which means the toolkit hands a selection across it back as every cell's characters run together
                // with nothing between them: `PlanetMoonsEarthThe MoonMarsPhobos, Deimos`. So the structure is drawn INTO the
                // text, invisibly: zero-width marks that change nothing on screen and let `QuickActionRules.tableRows` put the
                // pipes back in Copy and Quote.
                cell + AnnotatedString((if (c == row.lastIndex) TableMarks.ROW else TableMarks.CELL).toString())
            }
        }
    }
    val columns = cells.firstOrNull()?.size ?: 0
    val face = MaterialTheme.typography.bodySmall
    val measurer = rememberTextMeasurer(cacheSize = 0)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        // As wide as there is room before it scrolls, so that the grid is told how much of it is seen at once: past that there is no end to it.
        Layout(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 6.dp),
            content = {
                cells.forEachIndexed { r, row ->
                    val head = b.header && r == 0
                    row.forEach { cell ->
                        Text(
                            cell,
                            style = face,
                            fontWeight = if (head) FontWeight.Bold else null,
                            color = if (head) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = CELL_SIDE, vertical = 3.dp),
                        )
                    }
                }
                if (b.header) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            },
        ) { parts, limits ->
            // The text says itself how wide it is, in its own face and size ([tableWidths]). Its longest word is looked for only where it does not fit in one line anyway.
            val most = (TABLE_COL_MAX * fontScale).roundToPx()
            val want = IntArray(columns)
            val word = IntArray(columns)
            // Only what is longer than a line of [most] can ask for more, and no letter is wider than this.
            val letter = face.fontSize.toPx() * 1.3f
            fun longest(n: Int): Int {
                val cell = cells[n / columns][n % columns]
                if (longestWord(cell.text) * letter < most) return 0
                val bold = if (b.header && n < columns) face.copy(fontWeight = FontWeight.Bold) else face
                val drawn = measurer.measure(wordByWord(cell), bold, softWrap = false, layoutDirection = layoutDirection, density = Density(density, fontScale))
                return ceil(drawn.multiParagraph.maxIntrinsicWidth).toInt() + 2 * CELL_SIDE.roundToPx()
            }
            for (n in 0 until cells.size * columns) {
                val one = parts[n].maxIntrinsicWidth(Constraints.Infinity)
                if (one > want[n % columns]) want[n % columns] = one
                if (one > most) word[n % columns] = maxOf(word[n % columns], longest(n))
            }
            val wide = tableWidths(want, word, room = limits.minWidth, least = TABLE_COL_MIN.roundToPx(), most = most, last = (TABLE_COL_LAST * fontScale).roundToPx())
            val drawn = List(cells.size * columns) { parts[it].measure(Constraints.fixedWidth(wide[it % columns])) }
            val high = IntArray(cells.size) { r -> (0 until columns).maxOfOrNull { drawn[r * columns + it].height } ?: 0 }
            val rule = if (b.header) parts.last().measure(Constraints.fixedWidth(wide.sum())) else null
            layout(maxOf(wide.sum(), limits.minWidth), high.sum() + (rule?.height ?: 0)) {
                var y = 0
                for (r in cells.indices) {
                    var x = 0
                    for (c in 0 until columns) { drawn[r * columns + c].placeRelative(x, y); x += wide[c] }
                    y += high[r]
                    if (r == 0 && rule != null) { rule.placeRelative(0, y); y += rule.height }
                }
            }
        }
    }
}

private val TABLE_COL_MIN = 44.dp
private val CELL_SIDE = 5.dp

/** A cell with more in it than this wraps, unless there is free room beside the table. At the usual size of letters, like the next one. */
private val TABLE_COL_MAX = 210.dp

/** No word makes a column wider than this. */
private val TABLE_COL_LAST = 640.dp

/** Rough width of one character of `bodySmall`, plus a cell's own padding. */
private const val TABLE_CHAR_DP = 6.6f
private const val TABLE_CELL_PAD_DP = 12f

/**
 * About how wide a column is, from how many letters its longest cell has. Only a guess, which knows neither the face nor the size of the
 * letters: a table is drawn as wide as [tableWidths] says.
 */
fun tableColumnWidth(longestCellChars: Int): Dp =
    (longestCellChars * TABLE_CHAR_DP + TABLE_CELL_PAD_DP).dp.coerceIn(TABLE_COL_MIN, TABLE_COL_MAX)

/** One width per column, from the longest cell anywhere in that column. */
internal fun columnWidths(rows: List<List<androidx.compose.ui.text.AnnotatedString>>): List<Dp> {
    val columns = rows.firstOrNull()?.size ?: 0
    return List(columns) { c ->
        tableColumnWidth(rows.maxOfOrNull { it.getOrNull(c)?.text?.length ?: 0 } ?: 0)
    }
}

/**
 * Text that may carry link spans, plus the reveal of where a link goes.
 *
 * Compose routes a click on a [LinkAnnotation.Url] to `LocalUriHandler`, which
 * each shell replaces with an http(s)-only opener — so this composable only has
 * to answer the other question, "where does that go", WITHOUT costing anything
 * when the text has no links at all (which is most of them).
 *
 * ⚠ THE POINTER LOOP MUST NOT CONSUME. The link click handler lives inside
 * [Text] and sees the Main pass first; a `detectTapGestures` wrapped around it
 * eats the down event and the link stops opening. This observes on the Initial
 * pass and consumes nothing, which is why the long-press branch is written out
 * by hand instead of reusing the gesture detector.
 */
@Composable
internal fun LinkableText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    modifier: Modifier = Modifier,
) {
    val hasLinks = remember(text) { text.hasLinkAnnotations(0, text.length) }
    if (!hasLinks) {
        Text(text, style = style, color = color, fontWeight = fontWeight, modifier = modifier)
        return
    }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    var peeked by remember(text) { mutableStateOf<String?>(null) }

    fun urlAt(at: Offset): String? {
        val l = layout ?: return null
        if (at.x < 0f || at.y < 0f || at.x > l.size.width || at.y > l.size.height) return null
        val offset = l.getOffsetForPosition(at)
        return (text.getLinkAnnotations(offset, offset).firstOrNull()?.item as? LinkAnnotation.Url)?.url
    }

    val watch = Modifier.pointerInput(text) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.lastOrNull()
                val next = when (event.type) {
                    PointerEventType.Exit -> null
                    PointerEventType.Press -> {
                        // Held rather than tapped: the phone's answer to hover.
                        val at = change?.position
                        val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (e.type == PointerEventType.Release) break
                            }
                        }
                        if (released == null && at != null) urlAt(at) else peeked
                    }
                    // A mouse moving over the text; a finger dragging is a press,
                    // and a press that is not held is a click, not a question.
                    PointerEventType.Move, PointerEventType.Enter ->
                        if (change?.pressed == true) peeked else change?.position?.let(::urlAt)
                    else -> peeked
                }
                if (next != peeked) peeked = next
            }
        }
    }

    LocalLinkPeek.current.Wrap(peeked) {
        Text(
            text,
            style = style,
            color = color,
            fontWeight = fontWeight,
            onTextLayout = { layout = it },
            modifier = modifier.then(watch),
        )
    }
}

/**
 * How a shell reveals the URL under the pointer. The default puts it on a muted
 * line under the text — which is the right answer after a deliberate long press
 * on a phone, and the wrong one on a desktop, where the line would appear and
 * disappear under a moving mouse and shift the paragraph being read. The desktop
 * shell replaces this with a tooltip.
 */
fun interface LinkPeek {
    @Composable fun Wrap(url: String?, content: @Composable () -> Unit)
}

val LocalLinkPeek = staticCompositionLocalOf<LinkPeek> {
    LinkPeek { url, content ->
        Column {
            content()
            if (url != null) {
                Text(
                    url,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * A lead's `huginn-project` block, drawn as what it is.
 *
 * ⚠ THE BLOCK IS NOT PROSE AND WAS BEING READ AS PROSE. The fence carries the
 * project's tag after the language word — "```huginn-project 34f88e7484" — and
 * the parser only knew one-word fences, so the whole proposal landed in the
 * transcript as a paragraph of JSON. The owner read it as a call the lead had
 * made and that had failed. It is a card now: the summary, the roles, and the
 * one sentence the block cannot say for itself — where to approve it. The JSON
 * is a tap away for whoever wants the plan in full, and a block that does not
 * parse is shown in full, because that one IS the lead's mistake to see.
 */
@Composable
private fun ProposalCard(b: MdBlock.Code, onCopy: ((String) -> Unit)?) {
    val preview = remember(b.code) { ProjectRules.proposalPreview(b.code) }
    if (preview == null) {
        CodeCard(b, onCopy)
        return
    }
    var open by remember(b.code) { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)) {
            Text(
                "Project proposal",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            preview.summary?.let {
                Spacer(Modifier.height(2.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                ProjectRules.proposalWords(preview),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                ProjectRules.PROPOSAL_WHERE,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            TextButton(
                onClick = { open = !open },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp),
            ) {
                Text(if (open) "Hide the block" else "Show the block", style = MaterialTheme.typography.labelSmall)
            }
            if (open) CodeCard(b, onCopy)
        }
    }
}

@Composable
private fun CodeCard(b: MdBlock.Code, onCopy: ((String) -> Unit)?, wraps: Boolean = false) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    b.lang ?: "code",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                onCopy?.let { copy ->
                    IconButton(onClick = { copy(b.code) }, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy code",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            // Code does not wrap: a wrapped shell command is a shell command you
            // cannot read. It scrolls sideways instead.
            // In a plan it does: there the end of a line out of sight is one that somebody says yes to unseen.
            val aside = rememberScrollState()
            Box((if (wraps) Modifier else Modifier.horizontalScroll(aside)).padding(start = 10.dp, end = 10.dp, bottom = 8.dp)) {
                Text(
                    highlighted(b.code, b.lang),
                    style = LocalMonoStyle.current,
                    softWrap = wraps,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/**
 * Applies syntax colour to a code string. The tokenizer is a lexer, so a missed
 * keyword costs a colour and nothing else; text is always rendered whole.
 */
@Composable
fun highlighted(code: String, lang: String?): AnnotatedString {
    val c = LocalSyntaxColors.current
    return remember(code, lang, c) {
        val spans = Syntax.highlight(code, lang)
        if (spans.isEmpty()) return@remember AnnotatedString(code)
        buildAnnotatedString {
            append(code)
            spans.forEach { s ->
                val color = when (s.tok) {
                    Syntax.Tok.KEYWORD -> c.keyword
                    Syntax.Tok.STRING -> c.string
                    Syntax.Tok.NUMBER -> c.number
                    Syntax.Tok.COMMENT -> c.comment
                    Syntax.Tok.FUNCTION -> c.function
                    Syntax.Tok.META -> c.meta
                    Syntax.Tok.ADDED -> c.added
                    Syntax.Tok.REMOVED -> c.removed
                    Syntax.Tok.PLAIN, Syntax.Tok.PUNCT -> null
                } ?: return@forEach
                // Defensive: a stale span from a race would crash the render.
                if (s.start in 0..code.length && s.end in s.start..code.length) {
                    addStyle(SpanStyle(color = color), s.start, s.end)
                }
            }
        }
    }
}

/** How much further in a list stands under an item of another one: its words begin where that one's do. */
private val LIST_STEP = 18.dp
private const val LIST_DEEPEST = 5
