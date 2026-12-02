package com.silencelen.huginn.data

import java.text.Normalizer

/**
 * By `Character.getType(codePoint)`, which knows every plane. One source for
 * both targets (android and jvm, see `core/build.gradle.kts`).
 */
internal actual fun codePointKind(codePoint: Int): CodePointKind = when (Character.getType(codePoint)) {
    Character.NON_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt(),
    Character.COMBINING_SPACING_MARK.toInt(),
    -> CodePointKind.MARK

    Character.CONTROL.toInt(),
    Character.FORMAT.toInt(),
    Character.LINE_SEPARATOR.toInt(),
    Character.PARAGRAPH_SEPARATOR.toInt(),
    Character.PRIVATE_USE.toInt(),
    Character.SURROGATE.toInt(),
    Character.UNASSIGNED.toInt(),
    -> CodePointKind.DROPPED

    else -> CodePointKind.BASE
}

internal actual fun nfd(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)

internal actual fun nfc(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFC)
