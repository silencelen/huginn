package com.silencelen.huginn.desktop.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocal
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ExperimentalComposeRuntimeApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RecomposeScope
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.tooling.CompositionObserver
import androidx.compose.runtime.tooling.observe
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration

/**
 * Whether something is open in the window that somebody has before them there: a dialog, a menu, a sheet, the palette. What would come by
 * itself waits for that.
 *
 * Whatever takes the keyboard in a place of its own is seen by [SeesWhatOpens], so no dialog has to say so. What is drawn in the window
 * itself does, with [IsOpen].
 */
@Stable
class OpenThings {
    private var many by mutableIntStateOf(0)
    val any: Boolean get() = many > 0

    /** A dialog, menu or sheet is before everything else, with the keyboard: a key that it does not take is for nobody behind it. */
    var inFront by mutableStateOf(false)
        internal set

    /** That dialog, menu or sheet itself, as it is this very moment, or null. */
    internal var front: () -> Any? = { null }

    /** The text field that has the keyboard, in the window or in what is in front of it, as it is this very moment, or null. */
    internal var field: () -> Any? = { null }

    /** Told each time it has been looked what is in front. */
    internal var looked: () -> Unit = {}

    /** Gives a key to whatever has the keyboard, as the window does. */
    internal var send: (KeyEvent) -> Boolean = { false }

    /** Draws the window for the time it is given, there and then, where nobody sees it: what is on the screen is drawn as ever. */
    internal var draws: (Long) -> Boolean = { false }

    internal fun opens() { many++ }
    internal fun closes() { many-- }
}

/** Something that is no dialog is open, for as long as this is there. */
@Composable
fun IsOpen(things: OpenThings) = DisposableEffect(things) {
    things.opens()
    onDispose { things.closes() }
}

/**
 * From then on [things] knows of the dialogs, menus and sheets of this window. A tip takes no keyboard and is none.
 *
 * It looks each time something in the window has been composed, for a dialog cannot come or go without that. So it asks for no frame, and
 * where nothing happens it does nothing. ⚠ It belongs above all else in the window: it hears of what is composed within that from then on.
 */
@OptIn(ExperimentalComposeRuntimeApi::class, InternalComposeUiApi::class)
@Composable
fun SeesWhatOpens(things: OpenThings) {
    val scene = SCENE?.current
    val window = currentComposer.composition
    val composed = remember { Channel<Unit>(Channel.CONFLATED) }
    DisposableEffect(window) {
        val heard = window.observe(object : CompositionObserver {
            override fun onBeginComposition(composition: Composition, invalidationMap: Map<RecomposeScope, Set<Any>?>) = Unit
            override fun onEndComposition(composition: Composition) { composed.trySend(Unit) }
        })
        onDispose { heard?.dispose() }
    }
    LaunchedEffect(things, scene) {
        val isOpen = takesKeyboard(scene)
        things.front = inFront(scene)
        things.field = textField(scene)
        things.send = { e -> (scene as? ComposeScene)?.sendKeyEvent(e) == true }
        val nowhere = Canvas(ImageBitmap(1, 1))
        val draws = { at: Long -> (scene as? ComposeScene)?.render(nowhere, at) != null }
        things.draws = draws
        var was = false
        try {
            while (true) {
                if (isOpen() != was) { was = !was; things.inFront = was; if (was) things.opens() else things.closes() }
                things.looked()
                composed.receive()
                // Just after it, and not in the middle: what goes is closed only once all of it has been composed, in the same breath.
                delay(1)
            }
        } finally {
            if (was) { things.inFront = false; things.closes() }
            // One that has been closed cannot be drawn.
            if (things.draws === draws) things.draws = { false }
        }
    }
}

/**
 * Compose's own scene of a window. ⚠ It is not open to others, and it is only looked at here: nothing may be put in its place, not even
 * something that passes all on to it. Compose casts it to a class of its own, as for a menu at the pointer, and ends the app if it cannot.
 */
private val SCENE: CompositionLocal<*>? =
    runCatching { Class.forName("androidx.compose.ui.scene.ComposeScene_skikoKt").getMethod("getLocalComposeScene").invoke(null) as CompositionLocal<*> }.getOrNull()

/** Whether a dialog, menu or sheet of [scene] has the keyboard. Should a later Compose keep that elsewhere, none ever has, and `OpenThingsTest` says so. */
internal fun takesKeyboard(scene: Any?): () -> Boolean = inFront(scene).let { front -> { front() != null } }

private fun inFront(scene: Any?): () -> Any? {
    val layer = runCatching { scene!!.javaClass.getDeclaredField("focusedLayer").apply { isAccessible = true } }.getOrNull() ?: return { null }
    return { runCatching { layer.get(scene) }.getOrNull() }
}

/**
 * The place of [scene] that has the keyboard, where that can be typed into. ⚠ Compose tells nobody which field it is: there is no way to ask for
 * it, and what it hands to an input method is known to that alone. Should a later Compose keep it elsewhere, there is none, and
 * `LettersFirstTest` says so.
 */
private fun textField(scene: Any?): () -> Any? = runCatching {
    fun Class<*>.way(name: String, vararg of: Class<*>) = getDeclaredMethod(name, *of).apply { isAccessible = true }
    val owner = scene!!.javaClass.way("getFocusedOwner")
    val focus = owner.returnType.way("getFocusOwner")
    val root = Class.forName("androidx.compose.ui.focus.FocusOwnerImpl").way("getRootFocusNode\$ui")
    val active = Class.forName("androidx.compose.ui.focus.FocusTraversalKt").way("findActiveFocusNode", root.returnType)
    val place = Class.forName("androidx.compose.ui.node.DelegatableNodeKt").way("requireLayoutNode", Class.forName("androidx.compose.ui.node.DelegatableNode"))
    val says = place.returnType.way("getCollapsedSemantics\$ui")
    val now: () -> Any? = {
        active.invoke(null, root.invoke(focus.invoke(owner.invoke(scene))))?.let { place.invoke(null, it) }
            ?.takeIf { (says.invoke(it) as? SemanticsConfiguration)?.contains(SemanticsActions.SetText) == true }
    }
    { runCatching(now).getOrNull() }
}.getOrDefault { null }
