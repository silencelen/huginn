package com.silencelen.huginn.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/** All colours that belong together: Material's scheme, the brand's own roles and the colours of code. */
@Immutable
data class HuginnLook(
    val name: String,
    val dark: Boolean,
    val scheme: ColorScheme,
    val colors: HuginnColors,
    val syntax: SyntaxColors,
)

/** Dark, on both clients. */
val DarkLook = HuginnLook("dark", dark = true, HuginnDarkColorScheme, DarkHuginnColors, DarkSyntax)

/** The phone's light one: a cool white. */
val LightLook = HuginnLook("light", dark = false, HuginnLightColorScheme, LightHuginnColors, LightSyntax)

/**
 * The computer's light one: a soft paper white, the family of the sheet in the garden (BirthPaper.kt). Accent,
 * heather and rose are the light scheme's own; the greys are warm.
 *
 * Every text colour here is >= 4.5:1 on every tier up to `surfaceContainerHigh` and on a selected row
 * (LooksContrastTest).
 */
val HuginnPaperColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF1F5A3A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E6CC),
    onPrimaryContainer = Color(0xFF0A3320),
    secondary = Color(0xFF5B3E8A),
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Color(0xFF7A2C4C),
    background = Color(0xFFFAF6EA),
    onBackground = Color(0xFF26231B),
    surface = Color(0xFFFAF6EA),
    onSurface = Color(0xFF26231B),
    surfaceVariant = Color(0xFFF2ECDB),
    onSurfaceVariant = Color(0xFF5C5646),
    surfaceContainerLowest = Color(0xFFFFFDF6),
    surfaceContainerLow = Color(0xFFF2ECDB),
    surfaceContainer = Color(0xFFECE5D1),
    surfaceContainerHigh = Color(0xFFE6DDC6),
    surfaceContainerHighest = Color(0xFFDED4BA),
    outline = Color(0xFF7D745E),
    outlineVariant = Color(0xFFD3C8AC),
    error = Color(0xFF850D11),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF8DAD2),
    onErrorContainer = Color(0xFF5E1814),
)

/**
 * On paper needs-you is amber, as it is gold on the dark ground: darkened until it can be read it says nothing any
 * more. Working and it are >= 12 L* apart; waiting is the only grey one, and the smaller dot. So are it and failed, which is a red as dark as
 * working: as amber as this may not be lighter on paper, the red gives way. Alone, failed is told by its shape as well ([StateSign]).
 */
val PaperHuginnColors = LightHuginnColors.copy(
    stateIdle = Color(0xFF686150),
    stateWorking = Color(0xFF184B2F),
    stateAttention = Color(0xFF994800),
    stateError = Color(0xFF850D11),
    outlineHairline = Color(0xFFE4DBC4),
)

val PaperSyntax = LightSyntax.copy(
    number = Color(0xFF865324),
    comment = Color(0xFF686150),
    added = Color(0xFF17713A),
    removed = Color(0xFFA92828),
)

val PaperLook = HuginnLook("paper", dark = false, HuginnPaperColorScheme, PaperHuginnColors, PaperSyntax)

/** How faint a sign may be that is there all the time and wants no attention. Fainter than this it is under 3:1 on paper (LooksContrastTest). */
object Faint {
    /** A scroll bar at rest, of `onSurfaceVariant`; and under the pointer. */
    const val THUMB: Float = 0.7f
    const val THUMB_HELD: Float = 0.95f

    /** A message's mark on the conversation's ruler, of `primary`. */
    const val TICK: Float = 0.7f

    /** Words for what has been asked for and is not true yet. They are read, so 4.5:1. */
    const val ASKED: Float = 0.85f

    /** A row of a menu that cannot be done now. It says so by being faint, and is still read. */
    const val NOT_NOW: Float = 0.55f

    /** The edge round a block of the session's map in which something has failed, of `error`. */
    const val FAILED: Float = 0.75f
}

/** The strip that lies over the foot of a card: nearer to the topmost tier than the card is, and what needs somebody can still be read on it. */
internal fun stripGround(scheme: ColorScheme): Color = scheme.surfaceContainerHighest.copy(alpha = 0.4f).compositeOver(scheme.surfaceContainerHigh)

/** The colours of [look] for [content], and nothing else: sizes and faces stay as they are around it. */
@Composable
internal fun WithLook(look: HuginnLook, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSyntaxColors provides look.syntax, LocalHuginnColors provides look.colors) {
        MaterialTheme(colorScheme = look.scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes, content = content)
    }
}

/** Dark whatever is around it: the terminal, which has its own ground, and the garden, which has its own sky. */
@Composable
fun DarkGround(content: @Composable () -> Unit) = WithLook(DarkLook) {
    CompositionLocalProvider(LocalContentColor provides DarkLook.scheme.onBackground, content = content)
}
