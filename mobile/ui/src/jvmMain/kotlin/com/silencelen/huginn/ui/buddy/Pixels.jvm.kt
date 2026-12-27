package com.silencelen.huginn.ui.buddy

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

internal actual fun bitmapOf(pixels: IntArray, wide: Int, tall: Int): ImageBitmap {
    // Blue first, and every colour by as much as it covers: so skia keeps them.
    val bytes = ByteArray(wide * tall * 4)
    for (i in 0 until minOf(pixels.size, wide * tall)) {
        val ink = pixels[i]
        val much = ink ushr 24
        if (much == 0) continue
        for (part in 0..2) {
            val c = ink ushr (part * 8) and 0xFF
            bytes[i * 4 + part] = (if (much == 0xFF) c else (c * much + 127) / 255).toByte()
        }
        bytes[i * 4 + 3] = much.toByte()
    }
    val bitmap = Bitmap()
    bitmap.allocPixels(ImageInfo(wide, tall, ColorType.BGRA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB))
    bitmap.installPixels(bytes)
    // Else it is copied each time it is drawn, for somebody could have written in it.
    bitmap.setImmutable()
    return bitmap.asComposeImageBitmap()
}
