package com.silencelen.huginn.desktop.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.scene.ComposeScene
import androidx.compose.ui.scene.ComposeSceneLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * Whether something is open in the window that somebody has before them there: a dialog, a menu, a sheet, the palette. What would come by
 * itself waits for that.
 *
 * Whatever takes the keyboard in a place of its own is counted as the window makes that place for it ([countsWhatOpens]), so no dialog has
 * to say so. What is drawn in the window itself does, with [IsOpen].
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
 * Compose's own scene of this window, which dialogs and popups ask for their layer. ⚠ It is not open to others: should a later Compose have
 * it no more, nothing is counted here, and `OpenThingsTest` says so.
 */
@OptIn(InternalComposeUiApi::class)
@Suppress("UNCHECKED_CAST")
private val SCENE: ProvidableCompositionLocal<ComposeScene?>? =
    runCatching { Class.forName("androidx.compose.ui.scene.ComposeScene_skikoKt").getMethod("getLocalComposeScene").invoke(null) as ProvidableCompositionLocal<ComposeScene?> }.getOrNull()

/** To be provided over all of a window: from then on [things] knows of each dialog, menu and sheet in it. A tip takes no keyboard and is none. */
@OptIn(InternalComposeUiApi::class)
@Composable
fun countsWhatOpens(things: OpenThings): Array<ProvidedValue<*>> {
    val scene = SCENE?.current ?: return emptyArray()
    return arrayOf(SCENE provides remember(scene, things) { Counted(scene, things) })
}

@OptIn(InternalComposeUiApi::class)
private class Counted(private val scene: ComposeScene, private val things: OpenThings) : ComposeScene by scene {
    override fun createLayer(density: Density, layoutDirection: LayoutDirection, focusable: Boolean, compositionContext: CompositionContext): ComposeSceneLayer {
        val layer = scene.createLayer(density, layoutDirection, focusable, compositionContext)
        if (!focusable) return layer
        things.opens()
        return object : ComposeSceneLayer by layer {
            override fun close() { layer.close(); things.closes() }
        }
    }
}
