package com.silencelen.huginn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import androidx.compose.material.icons.automirrored.outlined.Input

/**
 * The live pane. Not a terminal emulator (there is no PTY here), but a real
 * character grid: the screen is parsed into cells and drawn at exact cell
 * metrics, and the phone reports the geometry it can actually display so the
 * server can resize the tmux window to match. That last part is the difference
 * between reading a laptop-shaped layout through a keyhole and reading a layout
 * drawn for this screen.
 */
@Composable
fun TerminalScreen(
    session: String,
    screen: Screen?,
    scrollback: List<String>,
    loadingScrollback: Boolean,
    onLoadScrollback: () -> Unit,
    draft: String,
    onDraft: (String) -> Unit,
    fontScale: Float,
    onFontScale: (Float) -> Unit,
    onGeometry: (Int, Int) -> Unit,
    onSendText: (String, Boolean) -> Unit,
    /** What became of a text sent from here that is not simply through, until [onDismissDraftNotice] or the next send. */
    draftNotice: String? = null,
    onDismissDraftNotice: () -> Unit = {},
    onSendKeys: (List<String>) -> Unit,
    onLive: (LiveInput.Op) -> Unit,
    /**
     * Live typing turned on or off.
     *
     * ⚠ HOISTED PURELY FOR THE PANE-SIZE LEASE (owner decision 52). `liveTyping`
     * below is per-visit view state and stays here, but the view model is the one
     * that builds the screen poll, and only a poll made in live mode may claim the
     * owner's tmux window. Defaulted so nothing else has to care.
     */
    onLiveMode: (Boolean) -> Unit = {},
    micGranted: Boolean,
    onRequestMic: () -> Unit,
    onForceResize: () -> Unit,
) {
    val density = LocalDensity.current
    val fg = MaterialTheme.colorScheme.onSurface
    val bg = MaterialTheme.colorScheme.background
    // Live mode: the soft keyboard types straight into the pane, keystroke by
    // keystroke, instead of composing in the bubble and sending. Per-visit rather
    // than persisted: it is a way of leaning in, not a configuration.
    var liveTyping by rememberSaveable(session) { mutableStateOf(false) }
    // ⚠⚠ ON_START, NOT COMPOSITION. Both directions, and the resume is the half
    // that was missing: backgrounding the app stops the screen poll, which drops
    // the live flag and the reported geometry on the view model, but the
    // composition survives — so a plain LaunchedEffect keyed on the session and
    // the flag never ran again, and the phone came back still saying every key
    // goes to the pane while holding no lease at all (`sizeLeased:false`
    // through four polls over thirty seconds). That is
    // exactly the state owner decision 52 exists to prevent: the surface sending
    // keys is no longer the surface holding the window. Lifecycle-gated, the
    // claim is re-made every time this screen comes back to the foreground, and
    // handed back the moment it leaves.
    LifecycleStartEffect(session, liveTyping) {
        onLiveMode(liveTyping)
        onStopOrDispose { onLiveMode(false) }
    }
    // Optimistic echo state for live typing; rules live in LocalEcho (pure).
    var echo by remember(session) { mutableStateOf(LocalEcho.Echo()) }
    var prevCursor by remember(session) { mutableStateOf<Pair<Int, Int>?>(null) }
    // Each authoritative frame consumes what its cursor movement explains.
    LaunchedEffect(screen?.hash) {
        val s2 = screen ?: return@LaunchedEffect
        val cur = s2.cursorX to s2.cursorY
        echo = LocalEcho.frame(echo, prevCursor, cur)
        prevCursor = cur
    }
    // The glyph blit for this platform. The GRID WALK — runs, backgrounds,
    // underlines, cursor, echo — lives in :ui and is the same code the desktop
    // client draws with; only the blit is per-platform, and it is passed in
    // rather than chosen by an expect/actual.
    // The face is the bundled Plex Mono (BRAND.md section 5), resolved from the
    // theme's mono style, so the grid's box and block glyphs match the laptop's.
    val face = com.silencelen.huginn.ui.rememberTerminalTypeface()
    val painter = remember(fontScale, density, face) {
        AndroidCellPainter(with(density) { fontScale.sp.toPx() }, face)
    }

    // The pinch gesture is keyed on Unit (it must not restart mid-gesture), so its
    // lambda captures the composition it was created in. Read the LIVE scale and
    // callback through these instead, or each zoom multiplies the fontScale frozen
    // at first composition and the terminal snaps back to the composed size.
    val liveFontScale = rememberUpdatedState(fontScale)
    val liveOnFontScale = rememberUpdatedState(onFontScale)

    Column(Modifier.fillMaxSize()) {
        if (screen?.resizeBlocked == true) {
            AttachedBanner(screen.attachedClients, onForceResize)
        }

        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(bg)
                // Pinch to zoom. Fewer columns at a bigger size is a real trade a
                // reader wants to make per situation, and because the geometry is
                // reported upstream the pane re-wraps instead of clipping.
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (zoom != 1f) {
                            liveOnFontScale.value((liveFontScale.value * zoom).coerceIn(5.5f, 22f))
                        }
                    }
                }
        ) {
            // ⚠⚠ A PROMPT MAY TAKE LAYOUT SPACE. IT MAY NOT CHANGE THE REPORTED
            // GEOMETRY. Those are two different things and conflating them cost two
            // releases. This box measures itself into TMUX ROWS and reports them —
            // a real resize of the owner's terminal, seen by every attached client.
            // As a plain sibling the prompt card resized it twice per question and
            // the pane re-wrapped while the reader was reading the question. As an
            // OVERLAY it stopped resizing anything and covered the terminal and the
            // controls instead.
            //
            // This tab now draws NEITHER: the card belongs to the conversation, so
            // nothing question-shaped takes height here and the viewport no longer
            // shrinks when one arrives. THE HOLD BELOW STAYS ANYWAY, on the reason
            // that outlived the card — this is the tab a reader answers on, and
            // reporting a new geometry re-wraps the live dialog under them while
            // they are reading it. It is only ever a pause: a pinch-zoom during a
            // question lands the moment the question is gone.
            val cols = with(density) { (maxWidth.toPx() / painter.cellWidth).toInt() }.coerceIn(20, 300)
            val rows = with(density) { (maxHeight.toPx() / painter.cellHeight).toInt() }.coerceIn(10, 200)
            val promptUp = screen?.prompt != null
            // Lifecycle-gated for the same reason as the live claim above:
            // `stopScreenPolling` clears the reported geometry, so a resume that
            // measured the same cols/rows would never re-report them and the
            // daemon would keep answering at "smallest".
            LifecycleStartEffect(cols, rows, promptUp) {
                if (!promptUp) onGeometry(cols, rows)
                onStopOrDispose { }
            }

            if (screen == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                }
            } else {
                val hScroll = rememberScrollState()
                val vScroll = rememberScrollState()
                val grid = remember(screen.lines, screen.width, fg, bg) {
                    TerminalGrid.parse(screen.lines, screen.width, fg, bg)
                }
                val historyGrid = remember(scrollback, screen.width, fg, bg) {
                    if (scrollback.isEmpty()) null
                    else TerminalGrid.parse(scrollback, screen.width, fg, bg)
                }
                // Loading history grows the content ABOVE the viewport, which would
                // otherwise leave the reader looking at old output; land them back
                // on the live screen and let them scroll up into the history.
                LaunchedEffect(scrollback.size) {
                    if (scrollback.isNotEmpty()) vScroll.scrollTo(vScroll.maxValue)
                }
                // ⚠ LIVE MODE PINS THE BOTTOM OF THE PANE. The soft keyboard and
                // the live banner take the composer's place, so this viewport
                // loses about four of its rows — and the pane did not re-scroll,
                // which left the `❯` prompt and the cursor (pane row 19 of 23)
                // behind the key row. The one mode whose whole promise is "every
                // key goes to the pane" was hiding the place the keys land.
                //
                // Keyed on maxValue rather than on the frame: geometry changes
                // (entering live mode, the IME opening, output growing the pane)
                // re-pin, and a reader who scrolls up to read output is left
                // alone, because scrolling does not move maxValue.
                LaunchedEffect(liveTyping, rows, vScroll.maxValue) {
                    if (liveTyping) vScroll.scrollTo(vScroll.maxValue)
                }
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(vScroll)
                        .horizontalScroll(hScroll)
                ) {
                    if (historyGrid == null) {
                        // A full-screen program (which Claude Code is) runs on the
                        // terminal's ALTERNATE screen, and that has no scrollback
                        // at all — verified: every Claude pane reports
                        // historySize 0, while a shell pane reports hundreds. So
                        // offering to load history here would be a button that
                        // silently does nothing; say where the history actually is.
                        if (screen.historySize > 0) {
                            LoadEarlierRow(loading = loadingScrollback, onClick = onLoadScrollback)
                        } else {
                            NoScrollbackNote(altScreen = screen.altScreen)
                        }
                    } else {
                        TerminalCanvas(
                            grid = historyGrid,
                            painter = painter,
                            cursor = null,
                            cursorColor = MaterialTheme.colorScheme.primary,
                        )
                        // Marks where history ends and the live pane begins, which
                        // is otherwise invisible: both are the same terminal text.
                        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                    }
                    TerminalCanvas(
                        grid = grid,
                        painter = painter,
                        cursor = screen.cursorX to screen.cursorY,
                        cursorColor = MaterialTheme.colorScheme.primary,
                        echo = if (liveTyping && echo.visible) echo.text else "",
                    )
                }
            }
        }

        // NO QUESTION CARD HERE. A detected prompt becomes buttons on the
        // CONVERSATION tab, where turning "press 1/2/3" into taps is the real win
        // over a terminal — but this screen IS the terminal, and the dialog is
        // already on it, drawn by Claude Code and steppable part by part in a way
        // a row of buttons cannot drive.
        //
        // Which is why people come to this tab in the first place: it is the one
        // place a question the buttons cannot answer CAN be answered, and the app
        // says so in as many words in Settings. The card then followed them here
        // and covered the pane they had come to use — a second copy of the
        // question, sitting on top of the real one. [PromptGate] is where that
        // rule lives, and SessionScreen is where it is applied; this composable
        // simply has no card to gate.
        KeyRow(onSendKeys, liveTyping, onToggleLive = { liveTyping = !liveTyping })

        LiveKeyboardField(
            active = liveTyping,
            // Through the ordered queue, not the fire-and-forget path: per-keystroke
            // coroutines can reorder characters in flight, and a queue that merges a
            // burst into one request is also what makes typing feel immediate.
            // Each keystroke ALSO feeds the local echo, which is what makes it
            // feel instant: render now, reconcile when the pane confirms.
            onText = {
                echo = LocalEcho.typed(echo, it)
                onLive(LiveInput.Op.Text(it))
            },
            onKeys = { keys ->
                echo = if (keys.all { k -> k == "BSpace" }) {
                    keys.fold(echo) { acc, _ -> LocalEcho.backspace(acc) }
                } else LocalEcho.otherKey(echo)
                onLive(LiveInput.Op.Key(keys))
            },
        )

        if (liveTyping) {
            // A slim strip in place of the composer: says what is happening, and is
            // the tap target that brings the keyboard back if it was dismissed.
            Surface(color = MaterialTheme.colorScheme.primaryContainer) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { liveTyping = false }
                        .imeAndSystemNavPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Keyboard,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Typing straight into $session — every key goes to the pane",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Done",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        } else {
            // THE SHARED COMPOSER (ui/system/Composer.kt). Send is the filled circle
            // and still means "type it and press Enter" — or, with nothing typed,
            // just Enter, so it is always enabled here.
            com.silencelen.huginn.ui.system.Composer(
                value = draft,
                onValueChange = onDraft,
                onSend = {
                    if (draft.isNotEmpty()) onSendText(draft, true) else onSendKeys(listOf("Enter"))
                },
                placeholder = "Type into $session",
                canSend = true,
                sendLabel = "Send and press Enter",
                maxLines = 5,
                notice = draftNotice?.let { com.silencelen.huginn.ui.system.ComposerNotice(it, onDismissDraftNotice) },
                rowModifier = Modifier.imeAndSystemNavPadding(),
                leading = {
                    DictationMicButton(
                        micGranted = micGranted,
                        onRequestMic = onRequestMic,
                        onText = { heard -> onDraft(appendDictation(draft, heard)) },
                    )
                },
                trailing = {
                    // Send-without-newline: Claude Code's composer takes multi-line
                    // input, so putting text in the box is a distinct action from
                    // submitting it. A plain icon now, not the "↦" glyph.
                    IconButton(
                        onClick = { if (draft.isNotEmpty()) onSendText(draft, false) },
                        enabled = draft.isNotEmpty(),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Input,
                            contentDescription = "Type into the pane",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun LoadEarlierRow(loading: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        AssistChip(
            onClick = { if (!loading) onClick() },
            label = { Text(if (loading) "Loading…" else "Load earlier output") },
        )
    }
}

@Composable
private fun NoScrollbackNote(altScreen: Boolean) {
    Text(
        if (altScreen) "This pane keeps no scrollback: a full-screen program only has the " +
            "screen you see. The Conversation tab has the whole session."
        else "Nothing scrolled off this pane yet.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun AttachedBanner(clients: Int, onForce: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Another client is attached, so the pane is still its size. Resizing would shrink their window.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Fit anyway",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onForce)
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

// The question card is the SHARED one (:ui PromptCards.kt) — one implementation
// for both shells, carrying the fused prompt's descriptions, the "N of M" sibling
// counter, the PromptChoices reconciliation and the degraded-ask surface. The
// phone-private copy that used to live here silently won overload resolution at
// the SessionScreen call site and dropped every one of those; it was deleted so
// the divergence would be a compile error rather than a silent wrong pick.

/** The keys a phone keyboard cannot send, plus the live-typing toggle. */
@Composable
private fun KeyRow(
    onSendKeys: (List<String>) -> Unit,
    liveTyping: Boolean = false,
    onToggleLive: (() -> Unit)? = null,
) {
    val hScroll = rememberScrollState()
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        // ⚠ THE KEY PAD RUNS PAST THE RIGHT EDGE (P-27/D-17) — `PgUp` was sliced
        // in half on both shells, and nothing said the row drags. See [EdgeFade].
        EdgeFadeRow(
            state = hScroll,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            onToggleLive?.let { toggle ->
                // First, because it changes what the whole keyboard means.
                AssistChip(
                    onClick = toggle,
                    label = {
                        Icon(
                            Icons.Filled.Keyboard,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = if (liveTyping) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Live",
                            style = LocalMonoStyle.current,
                            color = if (liveTyping) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
            }
            KeyChip("Esc") { onSendKeys(listOf("Escape")) }
            KeyChip("Shift+Tab") { onSendKeys(listOf("BTab")) }
            KeyChip("Tab") { onSendKeys(listOf("Tab")) }
            IconKeyChip(Icons.Filled.ArrowUpward, "Up") { onSendKeys(listOf("Up")) }
            IconKeyChip(Icons.Filled.ArrowDownward, "Down") { onSendKeys(listOf("Down")) }
            IconKeyChip(Icons.Filled.KeyboardArrowLeft, "Left") { onSendKeys(listOf("Left")) }
            IconKeyChip(Icons.Filled.KeyboardArrowRight, "Right") { onSendKeys(listOf("Right")) }
            KeyChip("^C") { onSendKeys(listOf("C-c")) }
            KeyChip("^D") { onSendKeys(listOf("C-d")) }
            KeyChip("^L") { onSendKeys(listOf("C-l")) }
            KeyChip("^R") { onSendKeys(listOf("C-r")) }
            KeyChip("PgUp") { onSendKeys(listOf("PPage")) }
            KeyChip("PgDn") { onSendKeys(listOf("NPage")) }
        }
    }
}

@Composable
private fun KeyChip(label: String, onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text(label, fontFamily = LocalMonoStyle.current.fontFamily, fontSize = 12.sp) },
    )
}

@Composable
private fun IconKeyChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit,
) {
    AssistChip(
        onClick = onClick,
        label = { Icon(icon, contentDescription = desc, modifier = Modifier.size(16.dp)) },
    )
}
