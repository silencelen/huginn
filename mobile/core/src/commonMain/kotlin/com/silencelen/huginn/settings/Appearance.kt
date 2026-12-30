package com.silencelen.huginn.settings

/**
 * Light or dark, as the person chose it. [SYSTEM] follows the machine the app runs on, and is what everybody
 * has who never chose.
 *
 * Kept as its [word]: a file from a newer version may name one that is not known here, and that reads as [SYSTEM].
 */
enum class ThemeChoice(val word: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    /** Whether to draw dark, on a machine that is [systemDark]. */
    fun dark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        fun of(word: String?): ThemeChoice = entries.firstOrNull { it.word.equals(word?.trim(), ignoreCase = true) } ?: SYSTEM
    }
}

/** The desktop app's text size, in percent of the size it was drawn for. */
object TextSize {
    const val LEAST: Int = 85
    const val USUAL: Int = 100
    const val MOST: Int = 150
    const val STEP: Int = 5

    /** What a kept or typed number means: inside the bounds, and on a step. */
    fun of(percent: Int): Int = (percent.coerceIn(LEAST, MOST) + STEP / 2) / STEP * STEP

    fun larger(percent: Int): Int = of(of(percent) + STEP)
    fun smaller(percent: Int): Int = of(of(percent) - STEP)

    /** By this the letters are multiplied. */
    fun scale(percent: Int): Float = of(percent) / 100f
}
