package com.silencelen.huginn.data

/** How [Shares.words] treats one code point, by its Unicode general category. */
internal enum class CodePointKind {
    /** A combining mark (Mn, Me, Mc): it draws on the base character before it. */
    MARK,

    /** Draws nothing, or is not text (Cc, Cf, Zl, Zp, Co, Cs, Cn): dropped. */
    DROPPED,

    /** Everything else, of any plane: a base, so the marks after it are counted afresh. */
    BASE,
}

/**
 * [codePoint]'s kind, for ANY plane. Common Kotlin's [Char.category] sees one
 * UTF-16 unit, so it cannot tell a supplementary mark (Musical Symbols,
 * Glagolitic Supplement, Adlam, …) from a letter; each platform's own Unicode
 * tables can. :core has two targets, android and jvm, and both compile ONE
 * actual from `src/jvmShared` (`Character.getType(codePoint)`).
 */
internal expect fun codePointKind(codePoint: Int): CodePointKind

/**
 * [text] in Unicode canonical decomposition (NFD): a precomposed letter is
 * written as its base and the marks it carries (U+01D8 is u, U+0308, U+0301),
 * so [Shares.words] counts every mark on a base. Both targets compile one
 * actual from `src/jvmShared` (`java.text.Normalizer`).
 */
internal expect fun nfd(text: String): String

/** [text] in Unicode canonical composition (NFC): how [Shares.words] hands its words back. */
internal expect fun nfc(text: String): String
