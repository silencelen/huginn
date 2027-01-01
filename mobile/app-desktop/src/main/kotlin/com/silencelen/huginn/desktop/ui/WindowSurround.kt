package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.KeyboardWish
import com.silencelen.huginn.desktop.TypedAhead
import com.silencelen.huginn.desktop.look.DesktopTheme
import com.silencelen.huginn.desktop.ui.common.DesktopLinkPeek
import com.silencelen.huginn.desktop.ui.common.DesktopRowTime
import com.silencelen.huginn.desktop.ui.common.SeesWhatOpens
import com.silencelen.huginn.desktop.ui.common.Tip
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.desktop.ui.common.rememberLinkUriHandler
import com.silencelen.huginn.ui.AgeClock
import com.silencelen.huginn.ui.LocalAgeClock
import com.silencelen.huginn.ui.LocalAttachmentImages
import com.silencelen.huginn.ui.LocalCauseTip
import com.silencelen.huginn.ui.LocalLinkPeek
import com.silencelen.huginn.ui.LocalRowTime
import com.silencelen.huginn.ui.LocalSentFiles
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.LocalWrapUpPhrase
import com.silencelen.huginn.ui.TranscriptMetrics
import com.silencelen.huginn.ui.buddy.LocalBirthPapers
import com.silencelen.huginn.ui.buddy.LocalBuddyRules
import com.silencelen.huginn.ui.buddy.LocalBuddyVoice
import com.silencelen.huginn.ui.buddy.LocalGardenSounds
import com.silencelen.huginn.ui.system.LocalKeyboardAtHand
import com.silencelen.huginn.ui.system.LocalTypesAhead
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.FocusEvent
import java.awt.event.InputMethodEvent
import java.awt.event.MouseEvent

/**
 * All that the app's window has around what it shows: the count of what is open, the theme, its menus, and what is said once for everything below.
 *
 * ⚠ THE WINDOW AND THE TESTS TAKE IT FROM HERE. A test with a window of its own making was green while every right-click ended the app: what
 * did that was around the content in Main.kt, and in no test. So nothing goes round the content there; it goes in here, where
 * RightClickTest has it as well. ⚠ And nothing of Compose's that is not made to be given is given here, not even wrapped.
 */
@Composable
fun WindowSurround(store: AppStore, content: @Composable () -> Unit) {
    // Above all that can open something.
    SeesWhatOpens(store.open)

    // The SAME theme the phone applies, told four things about this window:
    // which light is this app's (AppLook), how large its letters are, mono two
    // points larger (arm's length, not reading distance), and a root Surface —
    // which is load-bearing and silent when missing, because `LocalContentColor`
    // defaults to BLACK and only a Surface provides it. The phone's root is a
    // Scaffold and needs none.
    DesktopTheme {
        // One clock for all ages in the lists. A computer that slept has the keyboard's window looked at first.
        val ages = remember { AgeClock() }
        val window = LocalWindowInfo.current
        LaunchedEffect(ages) { ages.runs() }
        LaunchedEffect(ages, window) { snapshotFlow { window.isWindowFocused }.collect { if (it) ages.look() } }
        // The one thing the shared transcript rows cannot work out for
        // themselves: a bubble sized as 90% of a phone is a bubble; 90% of a
        // 1280pt window is a bar. Full width with a reading-measure cap, set
        // once here so every surface that renders transcript rows — chat now,
        // the session view in 3c — gets the same answer.
        CompositionLocalProvider(
            LocalAgeClock provides ages,
            LocalTranscriptMetrics provides TranscriptMetrics(
                userBubbleFraction = 1f,
                userBubbleMaxWidth = 640.dp,
                // Tighter than the phone's 9/8. The same rhythm that
                // reads as comfortable under a thumb reads as loose
                // under a mouse, where the eye travels further per
                // screen and the reader is scanning rather than
                // dwelling. The phone keeps its own numbers by default.
                rowSpacing = 6.dp,
                rowPadding = 4.dp,
            ),
            // Photo attachments render as real thumbnails; without this
            // (or against an old daemon) the rows fall back to the pill.
            LocalAttachmentImages provides store.attachmentImages,
            // What the network said, behind the sentence that says it to a person.
            LocalCauseTip provides { cause, modifier, said -> Tip(cause, modifier) { said() } },
            LocalBuddyVoice provides store.buddyVoice,
            LocalBirthPapers provides store.births,
            LocalBuddyRules provides store.buddyRules,
            LocalGardenSounds provides store.gardenSounds,
            LocalSentFiles provides store.sentFiles,
            // A link in an answer opens in the browser — http(s) ONLY, and
            // never this app's own `huginn://`, which is fingerprint-gated
            // precisely because it is reachable from outside. What cannot
            // be opened is copied instead of failing silently.
            LocalUriHandler provides rememberLinkUriHandler { url ->
                runCatching {
                    java.awt.Toolkit.getDefaultToolkit().systemClipboard
                        .setContents(java.awt.datatransfer.StringSelection(url), null)
                }
            },
            // Where a link goes, on hover, in a tooltip — a pointer can ask
            // a question of a thing without doing anything to it.
            LocalLinkPeek provides DesktopLinkPeek,
            // Hover a message, see when it was written. The phone leaves
            // this at its no-op default and reveals times on long-press.
            LocalRowTime provides DesktopRowTime,
            // The host's wrap-up wording, so a phrase the DAEMON typed
            // into the pane is drawn as a system row rather than as
            // something the reader wrote (D-28). Null against a daemon
            // that does not publish one, which is the old behaviour.
            LocalWrapUpPhrase provides store.status.collectAsState().value?.softEndPhrase,
            // A dialog's first field has the keyboard as it opens, and Enter is its main button.
            LocalKeyboardAtHand provides true,
            LocalTypesAhead provides store.keyboard.ahead,
            LocalKeyboardWish provides store.keyboard,
        ) {
            WithHuginnMenus {
                val keyboard = store.keyboard
                SideEffect { keyboard.ahead.front = { store.open.front() }; keyboard.ahead.field = { store.open.field() }; keyboard.ahead.send = { keyboard.drawn.holds(it) || store.open.send(it) }; keyboard.drawn.draws = { store.open.draws(it) } }
                LaunchedEffect(keyboard) { keyboard.drawn.watches() }
                DisposableEffect(keyboard) {
                    // ⚠ It hears of a click before the window does, or a dialog or a menu in that, which the box below knows nothing of.
                    val hears = AWTEventListener { when (it.id) {
                        InputMethodEvent.INPUT_METHOD_TEXT_CHANGED -> keyboard.drawn.writes()
                        MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED -> keyboard.drawn.clicks()
                        FocusEvent.FOCUS_LOST -> keyboard.drawn.settles()
                    } }
                    val kit = runCatching { Toolkit.getDefaultToolkit().apply { addAWTEventListener(hears, AWTEvent.INPUT_METHOD_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK or AWTEvent.FOCUS_EVENT_MASK) } }.getOrNull()
                    onDispose { kit?.removeAWTEventListener(hears) }
                }
                // Behind all else, and small: a click is for what is seen.
                if (keyboard.ahead.takesFocus.collectAsState().value) Anteroom(keyboard.ahead)
                if (keyboard.ahead.opening.collectAsState().value) LaunchedEffect(Unit) { while (true) withFrameNanos { keyboard.ahead.draws() } }
                Box(
                    Modifier.onFocusChanged { keyboard.hasKeyboard = it.hasFocus }.pointerInput(keyboard) {
                        // Whoever clicks means what is there from then on, and what they have pressed before that comes first.
                        awaitPointerEventScope { while (true) {
                            val does = awaitPointerEvent(PointerEventPass.Initial).type
                            if (does == PointerEventType.Press || does == PointerEventType.Release) keyboard.drawn.clicks()
                            if (does == PointerEventType.Press) keyboard.ahead.clicks()
                        } }
                    },
                    propagateMinConstraints = true,
                ) { content() }
            }
        }
    }
}

/** The window's, for a dialog that makes something to type into. */
internal val LocalKeyboardWish = staticCompositionLocalOf<KeyboardWish?> { null }

/**
 * Has the keyboard while something new is on its way and shows nothing. Keys do not get here. What an input method writes is no key and goes
 * to the field with the keyboard, and in the conversation before it was in the wrong place: é by a dead key, and all of Japanese.
 */
@Composable
private fun Anteroom(ahead: TypedAhead) {
    val here = remember { FocusRequester() }
    var said by remember { mutableStateOf(TextFieldValue()) }
    val given = remember { intArrayOf(0) }
    BasicTextField(said, { now ->
        said = now
        if (now.composition == null && now.text.length > given[0]) ahead.adds(now.text.substring(given[0]))
        if (now.composition == null) given[0] = now.text.length
    }, Modifier.wrapContentSize(Alignment.TopStart).size(1.dp).alpha(0f).focusRequester(here).semantics { contentDescription = "Opening. What you type goes into the new message." })
    LaunchedEffect(Unit) { runCatching { here.requestFocus() } }
}
