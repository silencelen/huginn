package com.silencelen.huginn.ui.buddy

import androidx.compose.ui.graphics.ImageBitmap

/** [image] so that it can be painted anywhere: what a screen has painted for itself may only be there. */
internal expect fun readable(image: ImageBitmap): ImageBitmap

/** [image] as a file. */
internal expect fun pngOf(image: ImageBitmap): ByteArray
