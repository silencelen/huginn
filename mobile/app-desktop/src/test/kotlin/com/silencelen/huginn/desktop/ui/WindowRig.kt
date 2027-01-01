package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.runInternalSkikoComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import com.silencelen.huginn.desktop.core.CoreBoot
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.look.AppLook
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import java.awt.event.KeyEvent as AwtKeyEvent

/** The clipboard, which belongs to another program: that one says when it answers, and remembers who asked. */
internal class SomebodysClipboard(@Volatile var holds: String? = null) : ClipboardManager {
    @Volatile var waits: () -> Unit = {}
    val askedBy = java.util.Collections.synchronizedList(mutableListOf<String>())
    override fun getText(): AnnotatedString? {
        askedBy += Thread.currentThread().name.substringBefore(" @")
        waits()
        return holds?.let(::AnnotatedString)
    }
    override fun setText(annotatedString: AnnotatedString) { holds = annotatedString.text }
}

/**
 * The app's window without the window: what is in it has all round it that the real one has ([WindowSurround]), and keys come the way they
 * come there, to whatever is in front.
 */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
internal class WindowRig(val test: SkikoComposeUiTest, val store: AppStore) {
    fun frames(n: Int = 40) = repeat(n) { test.mainClock.advanceTimeByFrame() }

    /** Waits for something another thread brings, for as long as that takes. */
    fun until(what: String, so: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!so()) { check(System.nanoTime() < end) { "never: $what" }; frames(2); Thread.sleep(2) }
    }

    fun down(key: Key, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) = send(key, KeyEventType.KeyDown, ctrl, shift, alt)
    fun up(key: Key, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) = send(key, KeyEventType.KeyUp, ctrl, shift, alt)
    private fun send(key: Key, type: KeyEventType, ctrl: Boolean, shift: Boolean, alt: Boolean) =
        test.scene.sendKeyEvent(KeyEvent(key, type, isCtrlPressed = ctrl, isShiftPressed = shift, isAltPressed = alt))

    /** One key, down and up, and then what comes of it. */
    fun press(key: Key, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false, times: Int = 1) = repeat(times) {
        test.runOnUiThread { down(key, ctrl, shift, alt); up(key, ctrl, shift, alt) }
        frames(6)
    }

    /** [words] and then [key], all of it before the window is drawn again. */
    fun atOnce(words: String, key: Key? = null) = test.runOnUiThread { words.forEach(::letter); if (key != null) { down(key); up(key) } }
    fun type(words: String) { atOnce(words); frames(3) }

    private fun letter(it: Char) {
        val key = Key(AwtKeyEvent.getExtendedKeyCodeForChar(it.code))
        down(key)
        test.scene.sendKeyEvent(KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = it.code, nativeEvent = AwtKeyEvent(nowhere, AwtKeyEvent.KEY_TYPED, 0, 0, AwtKeyEvent.VK_UNDEFINED, it)))
        up(key)
    }
    private val nowhere = java.awt.Canvas()
}

@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class, ExperimentalCoroutinesApi::class)
internal fun inWindow(size: Size = Size(900f, 700f), clipboard: SomebodysClipboard = SomebodysClipboard(), settings: String? = null, link: CoreBoot.Outcome = CoreBoot.Outcome.Direct("a test"), scale: Float = 1f, content: @Composable (AppStore) -> Unit, test: WindowRig.() -> Unit) {
    val dir = Files.createTempDirectory("huginn-window").toFile()
    if (settings != null) File(dir, "settings.json").writeText(settings)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
        val store = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), scope, link)
        // The look is the whole app's: without this it is as the test before has left it.
        AppLook.remember(store.settings)
        // As in the real window, what an effect starts runs after the drawing that has started it. In the middle of one, which is what the library does of
        // itself, a list that is scrolled finds its rows half made, and that is an error of Compose's own.
        val turns = StandardTestDispatcher()
        runInternalSkikoComposeUiTest((size.width * scale).roundToInt(), (size.height * scale).roundToInt(), Density(scale), coroutineDispatcher = turns) {
            mainClock.autoAdvance = false
            // ⚠ So does what asks for a turn of its own, before the next drawing. In the middle of Compose's round of tasks keys begin another one within it: that ends the app, or it stands still for ever.
            val next: (() -> Unit) -> Unit = { does -> turns.dispatch(EmptyCoroutineContext) { does() } }
            store.keyboard.ahead.turn = next; store.keyboard.drawn.soon = next
            // The window that is drawn between two drawings of the test is drawn at the test's own time.
            store.keyboard.drawn.time = { mainClock.currentTime * 1_000_000 }
            setContent { CompositionLocalProvider(LocalClipboardManager provides clipboard) { WindowSurround(store) { content(store) } } }
            WindowRig(this, store).apply { frames(); test() }
        }
    } finally {
        AppLook.remember(DesktopSettings(File(dir, "nobody's.json")))
        scope.cancel()
        dir.deleteRecursively()
    }
}
