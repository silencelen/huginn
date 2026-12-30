package com.silencelen.huginn.ui

import android.app.UiModeManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import com.silencelen.huginn.data.SettingsStore
import com.silencelen.huginn.settings.ThemeChoice
import com.silencelen.huginn.ui.theme.DarkLook
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.LightLook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Light or dark, as chosen on this phone, for each of the app's windows. The widgets stay as the phone is: they are on its home screen.
 */
object PhoneLook {
    private val _choice = MutableStateFlow(ThemeChoice.SYSTEM)
    val choice: StateFlow<ThemeChoice> = _choice.asStateFlow()

    /** Before the first frame, which would be on the other ground. A store that cannot be read is no choice. */
    fun read(context: Context) {
        val kept = runBlocking { runCatching { SettingsStore(context.applicationContext).theme.first() }.getOrDefault(ThemeChoice.SYSTEM) }
        _choice.value = kept
        tellAndroid(context, kept)
    }

    suspend fun choose(context: Context, value: ThemeChoice) {
        _choice.value = value
        // On a full phone it cannot be kept: then it is as chosen until the app is started anew, and that is no reason to end it now.
        try { SettingsStore(context.applicationContext).setTheme(value) } catch (_: java.io.IOException) { return }
        tellAndroid(context, value)
    }

    /**
     * Android (12 and later) keeps it as well: what it shows before the app has drawn anything is of its making. It begins the window anew when that
     * changes something, as it does when the whole phone turns dark. Before 12 the first moment is as the phone is.
     */
    private fun tellAndroid(context: Context, value: ThemeChoice) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching {
            context.applicationContext.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                when (value) {
                    // For one app this is "as the phone is".
                    ThemeChoice.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    ThemeChoice.LIGHT -> UiModeManager.MODE_NIGHT_NO
                    ThemeChoice.DARK -> UiModeManager.MODE_NIGHT_YES
                },
            )
        }
    }
}

/** This app's theme in a window of [activity]'s: its colours, and the signs in the phone's own bars above and below it. */
@Composable
fun PhoneTheme(activity: ComponentActivity, overHome: Boolean = false, content: @Composable () -> Unit) {
    val choice by PhoneLook.choice.collectAsState()
    val dark = choice.dark(isSystemInDarkTheme())
    LaunchedEffect(dark) {
        // A window over the home screen has that behind it, and leaves its bars alone.
        if (overHome) return@LaunchedEffect
        activity.enableEdgeToEdge(
            SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
            SystemBarStyle.auto(BAR_LIGHT, BAR_DARK) { dark },
        )
        activity.window.setBackgroundDrawable(ColorDrawable((if (dark) DarkLook else LightLook).scheme.background.toArgb()))
    }
    HuginnTheme(darkTheme = dark, content = content)
}

// What Android itself lays behind the three buttons, where a phone has them (`enableEdgeToEdge`).
private val BAR_LIGHT = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val BAR_DARK = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
