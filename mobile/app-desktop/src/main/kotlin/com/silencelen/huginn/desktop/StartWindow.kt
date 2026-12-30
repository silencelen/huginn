package com.silencelen.huginn.desktop

import androidx.compose.ui.graphics.toArgb
import com.silencelen.huginn.desktop.look.AppLook
import com.silencelen.huginn.desktop.notify.SingleInstance
import com.silencelen.huginn.ui.theme.HuginnLook
import java.awt.FlowLayout
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.swing.JButton
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.configureSwingGlobalsForCompose
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import javax.swing.plaf.basic.BasicProgressBarUI
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * The window there is before the app's own one: "Starting Huginn…", and what it is waiting for.
 *
 * ⚠ A COLD FIRST START TAKES SECONDS BEFORE COMPOSE DRAWS ANYTHING, and with nothing on screen people start it again. So this is plain
 * Swing, which is there in a fraction of that, on threads of its own: nothing it does holds the start up, and where no window can be had
 * the app starts as it always did.
 *
 * It is light or dark as the app's own window will be ([AppLook]), which comes in its place without a flash.
 */
internal object StartWindow {
    const val STARTING: String = "Starting Huginn…"

    @Volatile private var frame: JFrame? = null
    @Volatile private var sheet: StartSheet? = null
    @Volatile private var over = false
    @Volatile private var words = " "

    /** Shows it, and takes it away when the calling thread, the app's main one, ends without a window: it would keep a dead app alive. */
    fun show() {
        val starter = Thread.currentThread()
        thread(isDaemon = true, name = "huginn-start-window") {
            runCatching {
                if (GraphicsEnvironment.isHeadless()) return@thread
                // Before the first Swing call: the scale of the screen is read once, and Compose's own call comes too late for it.
                @OptIn(ExperimentalComposeUiApi::class)
                configureSwingGlobalsForCompose()
                SwingUtilities.invokeLater { runCatching { build() } }
            }
            starter.join()
            close()
        }
    }

    /** What the start waits for, in a sentence for the person. */
    fun say(text: String) {
        words = text
        SwingUtilities.invokeLater { sheet?.let { it.line.text = lines(text); frame?.apply { pack(); fit() } } }
    }

    /** [AppLook] has changed: the computer has answered, which it had not when this came up. */
    fun dress() {
        if (over) return
        // Asked for when its turn has come: it may be being built at this moment.
        SwingUtilities.invokeLater { sheet?.let { it.dress(AppLook.look); frame?.background = it.background } }
    }

    /** Somebody started the app again while it starts. False where there is no such window. */
    fun toFront(): Boolean {
        val f = frame ?: return false
        SwingUtilities.invokeLater {
            f.state = JFrame.NORMAL
            // Asked for by the person, who has just started the app: now it may have the keyboard.
            f.focusableWindowState = true
            f.toFront()
            f.requestFocus()
        }
        return true
    }

    /** The app's own window is there. */
    fun close() {
        over = true
        if (frame == null) return
        SwingUtilities.invokeLater { frame?.dispose(); frame = null; sheet = null }
    }

    /** A label breaks its line only as HTML, at a width it is given. */
    internal fun lines(text: String): String = if (text.isBlank()) " " else "<html><div style='width:290px'>$text</div></html>"

    private fun JFrame.fit() = setSize(maxOf(width, 440), maxOf(height, 150))

    private fun build() {
        if (over) return
        val panel = StartSheet(STARTING, lines(words)).also { it.dress(AppLook.look) }
        sheet = panel
        frame = JFrame("Huginn").apply {
            contentPane = panel
            background = panel.background
            iconImage = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB) // none, in place of Java's coffee cup
            // Closing it is a person's "never mind": there is no app yet to go on without a window.
            defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
            addWindowListener(object : java.awt.event.WindowAdapter() {
                override fun windowClosing(e: java.awt.event.WindowEvent) = exitProcess(0)
            })
            pack()
            fit()
            isResizable = false
            setLocationRelativeTo(null)
            quietly()
            isVisible = true
        }
    }
}

/** A colour of the app's own, for a window that is not Compose's. */
private fun androidx.compose.ui.graphics.Color.plain() = Color(toArgb())

/** What the start window shows: a title, a line that changes, and that something is going on. */
internal class StartSheet(title: String, text: String) : JPanel() {
    private val title = label(title, 18f)
    val line = label(text, 13f)
    private val bar = JProgressBar().apply {
        setUI(BasicProgressBarUI()) // the look a system brings paints a white trough here
        isIndeterminate = true
        isBorderPainted = false
        alignmentX = 0f
        preferredSize = Dimension(384, 4)
        maximumSize = Dimension(Int.MAX_VALUE, 4)
    }

    init {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        border = BorderFactory.createEmptyBorder(26, 28, 26, 28)
        add(this.title)
        add(Box.createVerticalStrut(8))
        add(line)
        add(Box.createVerticalStrut(16))
        add(bar)
    }

    fun dress(look: HuginnLook) {
        background = look.scheme.background.plain()
        title.foreground = look.scheme.onSurface.plain()
        line.foreground = look.scheme.onSurfaceVariant.plain()
        bar.background = look.scheme.surfaceContainerHighest.plain()
        bar.foreground = look.scheme.primary.plain()
    }
}

private fun label(text: String, size: Float) = JLabel(text).apply {
    font = Font(Font.SANS_SERIF, Font.PLAIN, 12).deriveFont(size)
    alignmentX = 0f
}

/** It comes up without the keyboard: whoever types somewhere else goes on typing there. A click on its buttons still works. */
private fun JFrame.quietly() {
    isAutoRequestFocus = false
    focusableWindowState = false
}

/** Another copy of the app has the place and does not answer: said to the person, who decides whether to open it all the same. */
internal class StillRunning private constructor() : SingleInstance.Hung {
    private val chosen = CompletableFuture<Boolean>()
    @Volatile private var frame: JFrame? = null

    override fun openAnyway(waitMs: Long): Boolean? = try {
        chosen.get(waitMs, TimeUnit.MILLISECONDS)
    } catch (_: TimeoutException) {
        null
    }

    override fun over() = SwingUtilities.invokeLater { frame?.dispose(); frame = null }

    private fun build() {
        val look = AppLook.look.scheme
        val panel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = look.background.plain()
            border = BorderFactory.createEmptyBorder(26, 28, 22, 28)
        }
        fun wide(text: String) = "<html><div style='width:320px'>$text</div></html>"
        panel.add(label(wide(TITLE), 16f).apply { foreground = look.onSurface.plain() })
        panel.add(Box.createVerticalStrut(8))
        panel.add(label(wide(TEXT), 13f).apply { foreground = look.onSurfaceVariant.plain() })
        panel.add(Box.createVerticalStrut(16))
        panel.add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            background = panel.background
            alignmentX = 0f
            add(JButton(OPEN).apply { addActionListener { chosen.complete(true) } })
            add(Box.createHorizontalStrut(8))
            add(JButton(CLOSE).apply { addActionListener { chosen.complete(false) } })
        })
        frame = JFrame("Huginn").apply {
            contentPane = panel
            iconImage = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
            defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
            addWindowListener(object : java.awt.event.WindowAdapter() {
                override fun windowClosing(e: java.awt.event.WindowEvent) { chosen.complete(false) }
            })
            pack()
            isResizable = false
            setLocationRelativeTo(null)
            isAutoRequestFocus = false
            isVisible = true
        }
    }

    companion object {
        const val TITLE: String = "Huginn is already running but does not answer"
        const val TEXT: String = "It may be busy, and this window goes away when it answers. You can also open Huginn a second time."
        const val OPEN: String = "Open it anyway"
        const val CLOSE: String = "Close"

        /** Null where no window can be shown: then nobody is asked, and the wait has its end. */
        fun ask(): StillRunning? {
            if (GraphicsEnvironment.isHeadless()) return null
            return runCatching {
                @OptIn(ExperimentalComposeUiApi::class)
                configureSwingGlobalsForCompose()
                StillRunning().also { s -> SwingUtilities.invokeAndWait { s.build() } }
            }.getOrNull()
        }
    }
}
