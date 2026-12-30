package com.silencelen.huginn.desktop.look

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.diag.AppLog
import com.silencelen.huginn.settings.TextSize
import com.silencelen.huginn.ui.system.DesktopRowMetrics
import com.silencelen.huginn.ui.theme.DarkLook
import com.silencelen.huginn.ui.theme.HuginnLook
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import com.silencelen.huginn.ui.theme.PaperLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * How this app looks at the moment, for all of its windows: the main one, the share bar, and the buddy's on the desktop. Light is paper here.
 *
 * Dark until [follow] has been called, as a test's window is.
 */
object AppLook {
    private val _dark = MutableStateFlow(true)
    val dark: StateFlow<Boolean> = _dark.asStateFlow()

    private val _textScale = MutableStateFlow(1f)
    val textScale: StateFlow<Float> = _textScale.asStateFlow()

    private val _system = MutableStateFlow<Boolean?>(null)

    /** What the computer said when it was last asked. Null: it did not. [dark] is as it was then. */
    val system: StateFlow<Boolean?> = _system.asStateFlow()

    val look: HuginnLook get() = if (_dark.value) DarkLook else PaperLook

    @Volatile private var watch: LookWatch? = null

    /** Whose settings the look is of. A computer that has not answered is asked again for some seconds, and by then somebody else may have it. */
    @Volatile private var whose: DesktopSettings? = null

    /** As [settings] say, and as the computer was the last time. Asks nobody, for what is on the screen before the computer can have answered. */
    fun remember(settings: DesktopSettings) { _dark.value = settings.theme.value.dark(settings.systemDarkNow()) }

    /**
     * From now on as [settings] say, and as the computer is. Comes back when the computer has answered, or after [waitMs]: until it does, it is taken to be
     * what it was the last time.
     */
    internal fun follow(settings: DesktopSettings, scope: CoroutineScope, source: LookSource = lookSourceHere(), waitMs: Long = WAIT_MS) {
        // What it said when it last answered, be it days ago: until it answers it is taken to be that.
        var last = settings.systemDarkNow()
        var asked = false
        whose = settings
        fun now() { if (whose === settings) _dark.value = settings.theme.value.dark(last) }
        val it = LookWatch(source) { said ->
            if (!asked || said != _system.value) AppLog.info("look", "this computer is ${when (said) { true -> "dark"; false -> "light"; null -> "not saying what it is" }}")
            asked = true
            _system.value = said
            // ⚠ NO ANSWER KEEPS THE LAST ONE. After sleep, or while its portal is updated, a computer lets a question go by, and is what it was.
            if (said != null) {
                last = said
                settings.setSystemDark(said)
            }
            now()
        }
        watch = it
        it.start()
        it.await(waitMs)
        now()
        _textScale.value = TextSize.scale(settings.textSize.value)
        scope.launch { settings.theme.collect { now() } }
        scope.launch { settings.textSize.collect { p -> _textScale.value = TextSize.scale(p) } }
        // XFCE, Cinnamon and MATE tell every window their theme's name, and Windows its high contrast.
        for (name in listOf("gnome.Net/ThemeName", "win.highContrast.on", "win.frame.backgroundColor")) runCatching { toolkit?.addPropertyChangeListener(name) { again() } }
    }

    /** Asks the computer once more: somebody has come back to the window, and may have been in its settings. */
    fun again() { watch?.again() }

    /** So long the first window waits to know. A computer takes some hundredths of a second for it. */
    private const val WAIT_MS = 600L
}

/** This app's theme, as [AppLook] is at the moment. */
@Composable
fun DesktopTheme(rootSurface: Boolean = true, textScale: Float = AppLook.textScale.collectAsState().value, content: @Composable () -> Unit) {
    val dark by AppLook.dark.collectAsState()
    HuginnTheme(darkTheme = dark, light = PaperLook, textScale = textScale, rowMetrics = DesktopRowMetrics, monoStyle = MonoStyleDesktop, rootSurface = rootSurface, content = content)
}
