package com.silencelen.huginn.ui.buddy

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun readable(image: ImageBitmap): ImageBitmap = image

internal actual fun pngOf(image: ImageBitmap): ByteArray =
    checkNotNull(Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)) { "no picture came of it" }.bytes
