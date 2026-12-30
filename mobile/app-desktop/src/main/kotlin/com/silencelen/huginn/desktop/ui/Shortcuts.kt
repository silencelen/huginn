package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.ui.ChatRules
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.App
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.TerminalLaunch
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.AppRules
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.settings.SettingsCatalog
import com.silencelen.huginn.settings.SettingsCategory
import com.silencelen.huginn.settings.SettingsItem
import com.silencelen.huginn.ui.theme.stateWord
import com.silencelen.huginn.settings.matches
import com.silencelen.huginn.settings.Surface

/**
 * The keyboard model, as data.
 *
 * Kept apart from the window that dispatches it because a `when` block inside an
 * `onKeyEvent` lambda cannot be tested, and a keyboard model that nobody can
 * assert on is one that quietly loses a binding in a refactor. [match] is a pure
 * function of the modifiers and the key; Main.kt only maps its answer to an
 * action.
 */
enum class Shortcut {
    PALETTE,
    VIEW_CHATS,
    VIEW_SESSIONS,
    VIEW_STATUS,
    VIEW_SETTINGS,

    /**
     * The pages, full width. P for pages: the digits are taken and a fourth one
     * would suggest a rail position this does not have.
     */
    VIEW_SCRATCHPADS,

    /**
     * The clusters. Ctrl+Shift+J — J because it is free, the digits are spoken
     * for, and P is already the pages. On Shift rather than bare Ctrl+J because
     * Ctrl+J is a line feed on every terminal this app has a pane of.
     *
     * ⚠ THE CHORD DOES NOTHING ON A DAEMON WITHOUT PROJECTS, and that is the
     * rail's rule applied to the keyboard: `railViews` decides both, so a key
     * that navigated to a pane the rail refuses to offer would be the one way in
     * to a screen that can only 404.
     */
    VIEW_PROJECTS,

    /**
     * The apps. Ctrl+Shift+K — K because it was the one free letter on the Shift
     * row, and because it sits beside the palette's own Ctrl+K, which is where
     * somebody hunting for a list of things reaches first.
     *
     * ⚠ THE CHORD DID NOT MOVE WITH THE RENAME. It is muscle memory by now, and
     * the letter never stood for the word — a new chord would cost every reader
     * the one door they already know for the sake of a mnemonic nobody used.
     *
     * ⚠ IT EXISTS BECAUSE THE RAIL ITEM CAN BE MISSING. This page was
     * palette-only, so when the feature probe had not answered there was exactly
     * one way in and no second thing to try. The chord obeys `railViews` like
     * [VIEW_PROJECTS] does — it navigates nowhere on a daemon without apps — but
     * on a daemon that HAS them it is a door that does not depend on the probe
     * having finished before the reader looked.
     */
    VIEW_APPS,

    /** Palette-only — no key: the garden, where there is one. */
    VIEW_GARDEN,

    /**
     * The page beside the conversation. Ctrl+Shift+P, next to the view it toggles
     * a panel of — the same pairing every editor uses for "the sidebar of the
     * thing Ctrl+P opens".
     */
    TOGGLE_PAD_PANEL,
    NEW_ASK,
    NEW_ACT,
    /** Palette-only — no key: a chat on whichever machine serves local AI. */
    NEW_LOCAL,

    // No chord of their own: the palette's words for what the rail and the list's "+ New" do.
    NEW_SESSION,
    VIEW_ROUNDS,
    VIEW_DEVICES,
    LIST_PREV,
    LIST_NEXT,
    BACK,
    CHEATSHEET,
    HIDE_TO_TRAY,

    /**
     * The splitter, from the keyboard. A seam that can only be dragged is a seam
     * that cannot be adjusted by someone whose hands are on the keys — which, in an
     * app whose whole detail pane is a text composer, is most of the time. Bound to
     * the bracket keys because that is where every editor puts "resize the sidebar"
     * and muscle memory is worth more than a mnemonic.
     */
    SPLIT_NARROWER,
    SPLIT_WIDER,
    SPLIT_RESET,

    /** The letters of the whole window, as in every browser: Ctrl +, Ctrl - and Ctrl 0. */
    TEXT_LARGER,
    TEXT_SMALLER,
    TEXT_USUAL,

    /**
     * The list pane, gone and back. Ctrl+B because that is where every editor with
     * a sidebar puts it and it was free here — the same muscle-memory argument as
     * the brackets above, which is worth more than a mnemonic.
     *
     * ⚠ IT IS ALSO TMUX'S PREFIX, which matters in exactly one place: the Screen
     * tab's live keyboard. That is not a conflict this table resolves and must not
     * try to — see the note under [match].
     */
    TOGGLE_LIST,
}

/**
 * @param key an uppercase, platform-independent name — "K", "N", "1", "COMMA",
 *   "ESCAPE", "F1", "UP", "DOWN". The caller translates Compose's `Key` to this
 *   so the table is readable and this file needs no Compose import.
 * @param typing true when focus is in a text field. Almost everything is
 *   suppressed there — a shortcut that steals a keystroke mid-sentence is worse
 *   than a missing shortcut — but list navigation deliberately survives, because
 *   moving between chats without leaving the composer is the whole point of
 *   putting it on Alt rather than the bare arrows.
 *
 * ⚠ THIS TABLE IS NOT CONSULTED AT ALL WHILE THE SCREEN TAB'S LIVE KEYBOARD HAS
 * FOCUS, and nothing here should try to be. That pane installs its own
 * `onPreviewKeyEvent`, which on a desktop runs BEFORE the window's `onKeyEvent`,
 * and [TermKeys] turns every Ctrl+letter into a control name for tmux — so
 * Ctrl+K, Ctrl+N and now Ctrl+B all reach the pane rather than the app while Live
 * is on. That is the established rule (`HistoryRecall`'s `suppressed` says the
 * same thing about the bare arrows) and it is the right one for Ctrl+B in
 * particular: `C-b` is tmux's own prefix, and an app that ate it would make the
 * live pane unable to do the one thing a tmux user reaches for first.
 */
fun match(
    ctrl: Boolean,
    shift: Boolean,
    alt: Boolean,
    key: String,
    typing: Boolean = false,
): Shortcut? {
    textSizeKey(ctrl, shift, alt, key)?.let { return it }
    // ⚠ CTRL AND ALT TOGETHER ARE AltGr on Windows, and what it types belongs to whoever types: ñ is AltGr+N on a US-international
    // keyboard and opened a new chat, ³ is AltGr+3 on a German one and went to Status.
    if (alt && ctrl) return null
    if (alt) {
        return when (key) {
            "UP" -> Shortcut.LIST_PREV
            "DOWN" -> Shortcut.LIST_NEXT
            else -> null
        }
    }
    if (!ctrl) {
        // Escape leaves a field before it leaves a view, so the shell only sees
        // it when nothing is being typed into.
        if (typing) return null
        return when (key) {
            "ESCAPE" -> Shortcut.BACK
            "F1" -> Shortcut.CHEATSHEET
            else -> null
        }
    }
    if (shift) {
        return when (key) {
            "H" -> Shortcut.HIDE_TO_TRAY
            "N" -> Shortcut.NEW_ACT
            "P" -> Shortcut.TOGGLE_PAD_PANEL
            "J" -> Shortcut.VIEW_PROJECTS
            "K" -> Shortcut.VIEW_APPS
            else -> null
        }
    }
    // ⚠ CTRL+DIGIT IS NOT SAFE MID-SENTENCE, and it is the one Ctrl chord that is
    // not. On X11/AWT a Ctrl+letter chord produces a CONTROL code that no text
    // field will insert, but Ctrl+digit produces the printable digit — so the view
    // switch and a stray "1" in whatever field had focus happened together, and
    // the page editor's autosave then committed the corruption without anybody
    // pressing anything. The character half is swallowed by the window (see
    // [isChordDebris]); this half is the shortcut declining to fire mid-sentence
    // at all, because switching views out from under a half-typed message is not
    // what Ctrl+1 was reached for while typing.
    if (typing && key.length == 1 && key[0] in '0'..'9') return null
    return when (key) {
        "K" -> Shortcut.PALETTE
        "N" -> Shortcut.NEW_ASK
        "1" -> Shortcut.VIEW_CHATS
        "2" -> Shortcut.VIEW_SESSIONS
        "3" -> Shortcut.VIEW_STATUS
        "P" -> Shortcut.VIEW_SCRATCHPADS
        "COMMA" -> Shortcut.VIEW_SETTINGS
        "SLASH" -> Shortcut.CHEATSHEET
        // Deliberately NOT suppressed while typing, like the list arrows above:
        // resizing the pane you are reading is the one layout change you want
        // without leaving the composer, and no editor puts a bracket on Ctrl.
        "LBRACKET" -> Shortcut.SPLIT_NARROWER
        "RBRACKET" -> Shortcut.SPLIT_WIDER
        "BACKSLASH" -> Shortcut.SPLIT_RESET
        // Not suppressed while typing either, and for the same reason the brackets
        // are not: this is the seam. Hiding the list to read a wide transcript is a
        // layout change you want without leaving the composer, and a Ctrl+letter
        // chord cannot leave a character behind (see [isChordDebris]).
        "B" -> Shortcut.TOGGLE_LIST
        else -> null
    }
}

/**
 * Ctrl +, Ctrl - and Ctrl 0, in a text field too: they change how it looks and nothing that is in it (what such a chord types is taken
 * away, see [isChordDebris]). Where + is typed with Shift it is Ctrl Shift = as well.
 */
private fun textSizeKey(ctrl: Boolean, shift: Boolean, alt: Boolean, key: String): Shortcut? = if (!ctrl || alt) null else when (key) {
    "PLUS" -> Shortcut.TEXT_LARGER
    "MINUS" -> Shortcut.TEXT_SMALLER.takeIf { !shift }
    "0" -> Shortcut.TEXT_USUAL
    else -> null
}

/**
 * Whether a character the platform has just produced is the DEBRIS of a Ctrl
 * chord rather than something a person typed.
 *
 * ⚠ THE DIGIT THAT ENDED UP IN THE PAGE. A chord arrives as two events: the key
 * press, which [match] answers, and — on X11/AWT — a separate KEY_TYPED carrying
 * a character. For Ctrl+letter that character is a control code (Ctrl+C is 3) and
 * every text field ignores it, which is why nobody had seen this. For Ctrl+digit,
 * Ctrl+comma and friends it is the PRINTABLE character, and consuming the key
 * press does nothing to stop it: the second event goes straight to the focused
 * field. Ctrl+1 therefore switched to Chats AND typed "1" into whatever was
 * focused, and in the page editor the autosave committed it a moment later.
 *
 * Held while a Ctrl chord is down, no printable character belongs to anybody —
 * which is true of every platform's behaviour and is why this is safe to swallow
 * wholesale rather than key by key.
 *
 * @param alt excluded deliberately: Ctrl+Alt IS AltGr on Windows and Linux, and
 *   the characters it makes are the ones people on those layouts type with.
 * @param codePoint the character the event carried. AWT reports 0xFFFF
 *   (CHAR_UNDEFINED) for a key with no character, which is not text and is left
 *   alone — the same trap [TermKeys] documents.
 */
fun isChordDebris(ctrl: Boolean, alt: Boolean, codePoint: Int): Boolean {
    if (!ctrl || alt) return false
    if (codePoint < 0x20 || codePoint == 0x7F) return false
    if (codePoint == 0xFFFF) return false
    return true
}

/**
 * Compose's `Key` → the plain name [match] speaks. Only the keys the table can
 * use are named; everything else is null and falls through to the app, which is
 * why an unbound key never becomes a swallowed keystroke.
 */
fun keyName(key: androidx.compose.ui.input.key.Key): String? = when (key) {
    androidx.compose.ui.input.key.Key.B -> "B"
    androidx.compose.ui.input.key.Key.K -> "K"
    androidx.compose.ui.input.key.Key.N -> "N"
    androidx.compose.ui.input.key.Key.H -> "H"
    androidx.compose.ui.input.key.Key.J -> "J"
    androidx.compose.ui.input.key.Key.P -> "P"
    androidx.compose.ui.input.key.Key.One -> "1"
    androidx.compose.ui.input.key.Key.Two -> "2"
    androidx.compose.ui.input.key.Key.Three -> "3"
    androidx.compose.ui.input.key.Key.Comma -> "COMMA"
    androidx.compose.ui.input.key.Key.Slash -> "SLASH"
    androidx.compose.ui.input.key.Key.LeftBracket -> "LBRACKET"
    androidx.compose.ui.input.key.Key.RightBracket -> "RBRACKET"
    androidx.compose.ui.input.key.Key.Backslash -> "BACKSLASH"
    androidx.compose.ui.input.key.Key.Escape -> "ESCAPE"
    androidx.compose.ui.input.key.Key.F1 -> "F1"
    androidx.compose.ui.input.key.Key.DirectionUp -> "UP"
    androidx.compose.ui.input.key.Key.DirectionDown -> "DOWN"
    // The key with = has the + above it on an American keyboard; a German one has a key for +.
    androidx.compose.ui.input.key.Key.Plus, androidx.compose.ui.input.key.Key.Equals, androidx.compose.ui.input.key.Key.NumPadAdd -> "PLUS"
    androidx.compose.ui.input.key.Key.Minus, androidx.compose.ui.input.key.Key.NumPadSubtract -> "MINUS"
    androidx.compose.ui.input.key.Key.Zero, androidx.compose.ui.input.key.Key.NumPad0 -> "0"
    else -> null
}

/**
 * The same for a press of which the character is known. +, - and 0 go by what they type, whatever their key is called: a Swiss + is Shift and the
 * key of the 1, a Czech one is that key alone, a French - is on the 6, and the key of a French 0 has no name under X11. All others are where they
 * are, and so are these where nothing is typed: on an American keyboard the + is above the =.
 */
fun keyName(key: androidx.compose.ui.input.key.Key, codePoint: Int): String? = when (codePoint) {
    '+'.code -> "PLUS"
    '-'.code -> "MINUS"
    '0'.code -> "0"
    else -> keyName(key)
}

/**
 * The cheat sheet, for a machine that may or may not have a system tray.
 *
 * ⚠ Ctrl+Shift+H DOES NOTHING WITHOUT A TRAY. `Main.kt` guards it with
 * `isTraySupported` and is right to — there is nothing to hide into — but F1
 * advertised "Hide to the tray" unconditionally, so the one list whose whole job
 * is to say what this window answers to promised a chord that is inert here. The
 * row stays in place rather than disappearing: a reader who has seen it
 * elsewhere, or who read it in the docs, is owed the reason and not a gap.
 */
fun shortcutHelp(traySupported: Boolean): List<Pair<String, String>> = SHORTCUT_HELP.map { row ->
    if (row.first == "Ctrl Shift H" && !traySupported) {
        row.first to "Nothing — closing quits (no system tray here)"
    } else {
        row
    }
}

/** One row of the cheat sheet, and the single source for what the app claims. */
val SHORTCUT_HELP: List<Pair<String, String>> = listOf(
    "Enter" to "Send the message you are typing",
    "Shift Enter" to "New line instead of sending",
    // Said here because the composer's placeholder is one ellipsised line and
    // cannot carry it, and because Tab moving the focus ring is the change a
    // reader is most likely to go looking for a note about.
    "Tab / Shift Tab" to "Move to the next / previous control (Send, clip, chips)",
    "Ctrl Tab" to "Type a real tab character into the message",
    "Ctrl K" to "Find anything, and do it: \"rename orchard\"",
    "Ctrl 1 / 2 / 3" to "Chats / Sessions / Status",
    "Ctrl ," to "Settings",
    "Ctrl N" to "New Ask chat",
    "Ctrl Shift N" to "New Act chat",
    "Ctrl P" to "Pages",
    "Ctrl Shift J" to "Projects (if your server has them)",
    "Ctrl Shift K" to "Apps (if your server has them)",
    "Ctrl Shift P" to "Show the open page beside this conversation",
    "Alt ↑ / ↓" to "Previous / next in the list (works while typing)",
    "Ctrl B" to "Hide or show the list (or click the notch at its edge)",
    "Ctrl [ / ]" to "Narrower / wider list",
    "Ctrl \\" to "The list as wide as usual (or double-click its edge)",
    "Ctrl + / -" to "Larger / smaller text",
    "Ctrl 0" to "Text at its usual size",
    "Esc" to "Back to the list",
    "Ctrl Shift H" to "Hide to the tray",
    "F1" to "This list",
)

/** What the pointer can do that no key can. Shown beside the keyboard model. */
val POINTER_HELP: List<Pair<String, String>> = listOf(
    "Right-click, or ⋮" to "Everything you can do with it, in one menu",
    "Ctrl click" to "Add a row to the selection",
    "Shift click" to "Select everything between",
    "Hover a dot" to "What the state is, and how long it has been that way",
    "Click the notch" to "Hide the list, and bring it back",
    "Double-click edge" to "The list as wide as usual",
)

// ------------------------------------------------------------------- palette

/** What the palette can offer: something to open, or something to do. */
sealed interface PaletteItem {
    val label: String
    val detail: String

    /** Which one it is, however its words change. */
    val key: String

    /** What people also call it. */
    val words: List<String> get() = emptyList()

    /** When the session began that this is about: another one of the same name is another line. 0 where that is not known, or it is none. */
    val since: Long get() = 0

    /**
     * A verb of a row's right-click menu, on what the row is about: "Rename… · orchard". Made from that menu's own list ([paletteActs]), so
     * it asks what the menu asks, and is not there where the menu does not have it.
     *
     * @param subject the [key] of the line that opens it
     * @param own the words for this verb, and for no other
     * @param what the kind of thing it is done to: "session", "chat"
     * @param ends whether it ends, archives or deletes something
     * @param asks whether it asks before it does anything
     * @param why it cannot be done now; [detail] says so, too
     */
    class Act(
        val subject: String,
        val verb: String,
        val name: String,
        override val detail: String,
        val own: List<String>,
        val what: String,
        val ends: Boolean,
        val asks: Boolean,
        val why: String?,
        override val since: Long = 0,
        val run: () -> Unit,
    ) : PaletteItem {
        override val label = "$verb · $name"
        override val key = "$subject/$verb"
        internal val verbWords = verb.split(' ').map { w -> w.lowercase().filter(Char::isLetterOrDigit) }.filter { it.isNotEmpty() }
        internal val nameWords = words(name)
    }

    /** A round: the report of its last run, or the page of the rounds. */
    data class OpenRound(val id: String, override val label: String, override val detail: String) : PaletteItem {
        override val key get() = "round:$id"
    }

    data class OpenChat(val id: String, override val label: String, override val detail: String) : PaletteItem {
        override val key get() = "chat:$id"
        override val words get() = CHAT_WORDS
    }
    data class OpenSession(val name: String, override val label: String, override val detail: String, override val since: Long = 0) : PaletteItem {
        override val key get() = "session:$name"
        // The name in tmux is as good as the title: it is what its row shows.
        override val words = words(name) + SESSION_WORDS
    }
    /** One that has ended and is kept: it opens to be read. */
    data class OpenArchive(val id: String, override val label: String, override val detail: String, val name: String) : PaletteItem {
        override val key get() = "archive:$id"
        override val words = words(name) + ARCHIVE_LINE_WORDS
    }
    data class OpenScratchpad(val id: String, override val label: String, override val detail: String) : PaletteItem {
        override val key get() = "page:$id"
        override val words get() = PAGE_WORDS
    }

    /** One cluster, by name. Opens its dashboard. */
    data class OpenProject(val id: String, override val label: String, override val detail: String) : PaletteItem {
        override val key get() = "project:$id"
        override val words get() = PROJECT_WORDS
    }

    /**
     * One app, by name.
     *
     * ⚠ CARRIES THE URL, not just an id: opening an app is handing an address to
     * the host's browser, and a palette row that had to go back to the list to
     * find it would be reading a row that may have been edited since.
     */
    data class OpenApp(
        val id: String,
        val url: String,
        override val label: String,
        override val detail: String,
    ) : PaletteItem {
        override val key get() = "app:$id"
    }

    /** @param words what people also call it, one word each */
    data class Verb(val shortcut: Shortcut, override val label: String, override val detail: String, override val words: List<String> = emptyList()) : PaletteItem {
        override val key get() = "verb:$shortcut"
    }

    /**
     * A terminal on the session that is open: "Open <session> in terminal", the
     * row menu's verb for the reader who is already in the session and does not
     * want to go and find its row. Carries the tmux NAME, which is what the CLI
     * attaches to; the label says the title, which is what the reader knows.
     */
    data class OpenTerminal(val name: String, override val label: String, override val detail: String) : PaletteItem {
        override val key get() = "terminal:$name"
        override val words get() = TERMINAL_WORDS
    }

    /**
     * One Settings drawer, by name.
     *
     * The redesign's own argument, applied to the palette: ten categories is
     * exactly the count where "open Settings and look" stops being an answer.
     * Somebody who wants the ladder should be able to type "ladder" rather than
     * knowing it lives under *Usage & headroom*.
     */
    data class OpenSettings(
        val categoryId: String,
        override val label: String,
        override val detail: String,
        /** Of the rows in that drawer: whoever types "ladder" does not know that it is under Usage. */
        override val words: List<String> = emptyList(),
    ) : PaletteItem {
        override val key get() = "settings:$categoryId"
    }

    /** One row in Settings, by its own name. It is brought into sight and marked, as one that was searched for there. */
    data class OpenSetting(
        val itemId: String,
        val categoryId: String,
        override val label: String,
        override val detail: String,
        override val words: List<String> = emptyList(),
    ) : PaletteItem {
        override val key get() = "setting:$itemId"
    }
}

private val CHAT_WORDS = listOf("open", "chat")
private val SESSION_WORDS = listOf("open", "session")
private val ARCHIVE_LINE_WORDS = listOf("open", "session", "archived", "ended")
private val PAGE_WORDS = listOf("open", "page")
private val PROJECT_WORDS = listOf("open", "project")
private val TERMINAL_WORDS = listOf("shell", "powershell", "console")

/** The keys of a command, as they stand beside it in the palette, or null where it has none. */
fun keysOf(shortcut: Shortcut): String? = when (shortcut) {
    Shortcut.VIEW_CHATS -> "Ctrl 1"
    Shortcut.VIEW_SESSIONS -> "Ctrl 2"
    Shortcut.VIEW_STATUS -> "Ctrl 3"
    Shortcut.VIEW_SETTINGS -> "Ctrl ,"
    Shortcut.VIEW_SCRATCHPADS -> "Ctrl P"
    Shortcut.VIEW_PROJECTS -> "Ctrl Shift J"
    Shortcut.VIEW_APPS -> "Ctrl Shift K"
    Shortcut.TOGGLE_PAD_PANEL -> "Ctrl Shift P"
    Shortcut.TOGGLE_LIST -> "Ctrl B"
    Shortcut.NEW_ASK -> "Ctrl N"
    Shortcut.NEW_ACT -> "Ctrl Shift N"
    Shortcut.CHEATSHEET -> "F1"
    else -> null
}

/**
 * The verbs the palette always offers, plus those that exist only on a host
 * that has the feature behind them.
 *
 * ⚠ THE SAME PROBE THAT HIDES THE RAIL ITEM HIDES THESE. A palette row is a door
 * exactly as a rail icon is, and the one that is easier to forget is this one —
 * the Ctrl+K box is where somebody who cannot find a feature looks for it, which
 * is precisely the reader a row onto a 404 would strand.
 */
internal fun verbsFor(hasProjects: Boolean, hasApps: Boolean, hasGarden: Boolean = false): List<PaletteItem> =
    VERBS +
        listOfNotNull(
            if (hasProjects) {
                PaletteItem.Verb(Shortcut.VIEW_PROJECTS, "Projects", "sessions that work together, and who is at work", listOf("cluster", "team", "members"))
            } else {
                null
            },
            if (hasApps) {
                PaletteItem.Verb(Shortcut.VIEW_APPS, "Apps", "what Huginn makes and hosts itself", listOf("web", "links"))
            } else {
                null
            },
            if (hasGarden) PaletteItem.Verb(Shortcut.VIEW_GARDEN, "Garden", "the buddy's family, and what it has made", listOf("buddy", "family")) else null,
        )

private val VERBS = listOf(
    PaletteItem.Verb(Shortcut.NEW_ASK, "New Ask chat", "reads files and the web, changes nothing", listOf("start", "create", "add", "question")),
    PaletteItem.Verb(Shortcut.NEW_ACT, "New Act chat", "also changes files and runs commands", listOf("start", "create", "add")),
    PaletteItem.Verb(Shortcut.NEW_SESSION, "New session", "Claude Code at work on your server", listOf("start", "create", "add", "tmux")),
    PaletteItem.Verb(Shortcut.NEW_LOCAL, "New local chat", "a model on one of your computers answers, not Claude", listOf("start", "create", "ai", "ollama")),
    PaletteItem.Verb(Shortcut.VIEW_CHATS, "Chats", "conversations without a terminal", listOf("conversations", "list")),
    PaletteItem.Verb(Shortcut.VIEW_SESSIONS, "Sessions", "Claude Code at work on your server, and what is archived", listOf("tmux", "archived", "list")),
    PaletteItem.Verb(Shortcut.VIEW_ROUNDS, "Rounds", "work at set times, and its reports", listOf("schedule", "cron", "nightly", "weekly", "reports")),
    PaletteItem.Verb(Shortcut.VIEW_DEVICES, "Devices", "your computers and phones", listOf("computers", "machines", "phones", "enrol", "laptop")),
    PaletteItem.Verb(Shortcut.VIEW_SCRATCHPADS, "Pages", "your pages of notes, and what a message can carry", listOf("notes", "scratchpad", "notebook", "snippets")),
    PaletteItem.Verb(Shortcut.TOGGLE_PAD_PANEL, "Page beside this conversation", "show the open page there, or hide it", listOf("notes", "panel", "side")),
    PaletteItem.Verb(Shortcut.TOGGLE_LIST, "Hide or show the list", "the one on the left", listOf("sidebar", "hide", "show", "toggle", "panel")),
    PaletteItem.Verb(Shortcut.VIEW_STATUS, "Status", "your server, your plan and what is used", listOf("usage", "limit", "plan", "cpu", "memory", "disk", "server")),
    PaletteItem.Verb(Shortcut.VIEW_SETTINGS, "Settings", "server, accounts, diagnostics", listOf("preferences", "options", "configuration")),
    PaletteItem.Verb(Shortcut.CHEATSHEET, "Keyboard and pointer", "every shortcut", listOf("shortcuts", "keys", "help", "cheatsheet", "hotkeys")),
)

fun paletteItems(
    chats: List<Chat>,
    sessions: List<Session>,
    pads: List<Scratchpad> = emptyList(),
    /**
     * The Settings drawers this host actually has — [SettingsCatalog.visibleCategories]
     * for the live probe, never the raw ten. A palette row that opens a drawer
     * the list does not show is the same lie as a search hit onto a hidden row.
     */
    settings: List<SettingsCategory> = emptyList(),
    /** Which of their rows are drawn now ([SettingsCatalog.itemsOf]). They are found by what is typed, and not listed before. */
    settingRows: Map<String, List<SettingsItem>> = emptyMap(),
    /**
     * The clusters, or EMPTY on a host without projects — the rail's rule again.
     * Defaulted so the one call site that does not have them yet still compiles,
     * never so a caller can forget them.
     */
    projects: List<ProjectRow> = emptyList(),
    apps: List<App> = emptyList(),
    /**
     * What this host actually offers — [railViews], the SAME list the rail is
     * drawn from. A palette that decided for itself would be a second probe with
     * its own opinion, and the two would disagree on exactly the daemon where it
     * matters.
     */
    offered: List<View> = emptyList(),
    /**
     * The session the window is showing, when there is one the CLI can open, with
     * the launcher's label for what a terminal on it is called. Null draws no row:
     * a palette verb onto no session is a verb that does nothing.
     */
    terminal: TerminalTarget? = null,
    rounds: List<com.silencelen.huginn.data.Round> = emptyList(),
    /** The sessions that have ended and are kept. */
    archives: List<com.silencelen.huginn.data.ArchivedSession> = emptyList(),
    /** What can be done to all of these ([paletteActs]). They are found by their verb, and not listed before something is typed. */
    acts: List<PaletteItem.Act> = emptyList(),
): List<PaletteItem> =
    verbsFor(View.PROJECTS in offered, View.APPS in offered, View.GARDEN in offered) +
        // With the verbs, because it is one: it acts on what is open rather than
        // naming something to go to.
        listOfNotNull(
            terminal?.let {
                PaletteItem.OpenTerminal(
                    it.name,
                    TerminalLaunch.paletteLabel(it.title ?: it.name, it.label),
                    listOfNotNull("session", it.name.takeIf { n -> n != (it.title ?: n) }, "open it in a terminal")
                        .joinToString(" · "),
                )
            },
        ) +
        // Right after the verbs, which is where "Settings" itself already is: the
        // reader who typed a settings word wants the drawer, not a chat that
        // mentions it.
        settings.map {
            PaletteItem.OpenSettings(
                it.id, "Settings · ${it.title}", it.blurb,
                it.items.filter { row -> row.surface.matches(Surface.DESKTOP) }.flatMap { row -> words(row.title) + row.keywords.flatMap(::words) }.filter { w -> w.length > 2 }.distinct(),
            )
        } +
        settings.flatMap { c ->
            settingRows[c.id].orEmpty().map { row ->
                PaletteItem.OpenSetting(row.id, c.id, row.title, "Settings · ${c.title}", (words(row.title) + row.keywords.flatMap(::words)).filter { it.length > 2 }.distinct())
            }
        } +
        // The clusters next, for the same reason pages come before chats: there
        // are a handful and they are looked up by name. Ordered as the tree
        // orders them, so the palette and the rail agree about which project is
        // the one you are most likely to want.
        ProjectRules.orderedProjects(projects).map {
            PaletteItem.OpenProject(
                it.id,
                ProjectRules.label(it),
                listOfNotNull("project", ProjectRules.statusWords(it.status), ProjectRules.rollupWords(it))
                    .joinToString(" · "),
            )
        } +
        // ⚠ ONLY THE ROWS THE APPS PANE WOULD LET YOU PRESS. A palette hit goes
        // straight to the browser, so it gets the pane's guard
        // ([AppRules.openable]: the host as a browser reads it, on this host, the
        // LAN, the tailnet or the mesh) and not merely the http(s) check every
        // link gets; otherwise the palette is a way round the rule that the
        // registry is not a list of links to anywhere.
        apps.filter(AppRules::openable).map {
            PaletteItem.OpenApp(
                it.id,
                it.url,
                AppRules.label(it),
                listOfNotNull("app", AppRules.kindWords(it.kind), it.url).joinToString(" · "),
            )
        } +
        // Pages before the conversations: there are a handful of them and hundreds
        // of chats, and a page is looked up BY NAME, which is the one thing the
        // palette is better at than the rail.
        pads.map {
            PaletteItem.OpenScratchpad(
                it.id,
                it.label(),
                listOfNotNull("page", if (it.size <= 0) "empty" else "${it.size} characters")
                    .joinToString(" · "),
            )
        } +
        sessions.map {
            PaletteItem.OpenSession(
                it.name,
                it.title ?: it.name,
                listOfNotNull("session", it.name.takeIf { n -> n != (it.title ?: n) }, it.state?.let(::stateWord))
                    .joinToString(" · "),
                it.createdAt,
            )
        } +
        archives.map {
            val label = com.silencelen.huginn.ui.ArchiveRules.label(it)
            PaletteItem.OpenArchive(it.id, label, listOfNotNull("archived session", it.tmuxName?.takeIf { n -> n.isNotBlank() && n != label }).joinToString(" · "), it.tmuxName.orEmpty())
        } +
        chats.map {
            PaletteItem.OpenChat(
                it.id,
                ChatRules.listLabel(it),
                listOfNotNull("chat", it.mode, it.lastSnippet?.take(60)).joinToString(" · "),
            )
        } +
        rounds.map { PaletteItem.OpenRound(it.id, it.title, if (it.enabled) "round" else "round · paused") } +
        acts

/**
 * The session a palette terminal row would open: its tmux [name], the [title]
 * the reader knows it by, and the launcher's [label] ("Open in terminal", or
 * "Open in PowerShell" where that is what opens). Built by the window from the
 * open session and `rememberTerminalVerb`; null when no session is open.
 */
class TerminalTarget(val name: String, val title: String?, val label: String)

/** Wraps at both ends: the list is a ring, because stopping dead at the bottom
 *  of a two-item list is a worse answer than coming back to the top. */
fun stepIndex(current: Int, size: Int, delta: Int): Int {
    if (size <= 0) return -1
    if (current < 0) return if (delta > 0) 0 else size - 1
    return ((current + delta) % size + size) % size
}

/** A page with no name is not possible, but a decoded one with a blank is. */
private fun Scratchpad.label(): String = name.ifBlank { "Untitled page" }
