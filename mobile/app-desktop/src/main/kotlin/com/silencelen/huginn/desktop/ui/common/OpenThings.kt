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
@OptIn(ExperimentalComposeRuntimeApi::class)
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
        var was = false
        try {
            while (true) {
                if (isOpen() != was) { was = !was; if (was) things.opens() else things.closes() }
                composed.receive()
                // Just after it, and not in the middle: what goes is closed only once all of it has been composed, in the same breath.
                delay(1)
            }
        } finally {
            if (was) things.closes()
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
internal fun takesKeyboard(scene: Any?): () -> Boolean {
    val layer = runCatching { scene!!.javaClass.getDeclaredField("focusedLayer").apply { isAccessible = true } }.getOrNull() ?: return { false }
    return { runCatching { layer.get(scene) != null }.getOrDefault(false) }
}
