package com.silencelen.huginn.ui.buddy

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream

/** What the graphics card has painted stays there: only a copy of it can be painted elsewhere. */
internal actual fun readable(image: ImageBitmap): ImageBitmap =
    image.asAndroidBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false).asImageBitmap() else image }

internal actual fun pngOf(image: ImageBitmap): ByteArray =
    ByteArrayOutputStream().also { check(image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) { "no picture came of it" } }.toByteArray()
