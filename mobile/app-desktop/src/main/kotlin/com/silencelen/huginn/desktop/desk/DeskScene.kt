package com.silencelen.huginn.desktop.desk

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.awt.AlphaComposite
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.accessibility.Accessible
import javax.accessibility.AccessibleAction
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/**
 * Something of Compose's for a window of AWT's that can be seen through: it is drawn into a [picture] as large as that, in pixels, and is
 * pressed by a [hand] of whoever has the window. For the UI thread.
 *
 * @param on ⚠ this has to be one thread, and the one that also draws it: with two of them each can wait for the other for ever
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class DeskScene(private val wide: Int, private val tall: Int, scale: Float, on: CoroutineContext = WindowThread, content: @Composable () -> Unit) {
    private val bitmap = Bitmap().apply { allocPixels(ImageInfo(wide, tall, ColorType.BGRA_8888, ColorAlphaType.PREMUL)) }
    val picture = BufferedImage(wide, tall, BufferedImage.TYPE_INT_ARGB_PRE)
    private val scene = ImageComposeScene(wide, tall, Density(scale), LayoutDirection.Ltr, on) { content() }

    /** Draws it as it is [now]. False: that is as it was. */
    fun draws(now: Long, first: Boolean = false): Boolean {
        if (!first && !scene.hasInvalidations()) return false
        val image = scene.render(now)
        try { image.readPixels(bitmap) } finally { image.close() }
        val all = IntArray(wide * tall)
        ByteBuffer.wrap(bitmap.readPixels()!!).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(all)
        picture.raster.setDataElements(0, 0, wide, tall, all)
        return true
    }

    fun hand(what: PointerEventType, x: Int, y: Int, pressed: Boolean = false) = scene.sendPointerEvent(
        what, Offset(x.toFloat(), y.toFloat()), buttons = PointerButtons(isPrimaryPressed = pressed), button = PointerButton.Primary.takeIf { what == PointerEventType.Press || what == PointerEventType.Release },
    )

    fun close() { scene.close(); bitmap.close() }
}

/** Shows such a [picture] as large as it was drawn. [onShown] hears of each time that is on the screen. */
internal open class PicturePane(private val picture: BufferedImage, private val onShown: () -> Unit = {}) : JPanel(null) {
    init { isOpaque = false }

    override fun paintComponent(g: Graphics) {
        val on = g.create() as Graphics2D
        try {
            // In pixels: it is drawn as large as it is there.
            on.transform = on.transform.let { AffineTransform.getTranslateInstance(it.translateX.roundToInt().toDouble(), it.translateY.roundToInt().toDouble()) }
            on.composite = AlphaComposite.Src
            on.drawImage(picture, 0, 0, null)
        } finally { on.dispose() }
        onShown()
    }
}

/** Something in that picture, as it is read out: a button that can be pressed. */
internal class Told(private val words: String, private val press: () -> Unit) : JComponent(), Accessible {
    private inner class Button : AccessibleJComponent(), AccessibleAction {
        override fun getAccessibleName(): String = words
        override fun getAccessibleRole(): AccessibleRole = AccessibleRole.PUSH_BUTTON
        override fun getAccessibleAction(): AccessibleAction = this
        override fun getAccessibleActionCount(): Int = 1
        override fun getAccessibleActionDescription(n: Int): String? = AccessibleAction.CLICK.takeIf { n == 0 }
        override fun doAccessibleAction(n: Int): Boolean = (n == 0).also { if (it) SwingUtilities.invokeLater(press) }
    }
    private val said by lazy { Button() }
    override fun getAccessibleContext(): AccessibleContext = said
}
