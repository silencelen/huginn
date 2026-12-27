package com.silencelen.huginn.ui.buddy

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

internal actual fun bitmapOf(pixels: IntArray, wide: Int, tall: Int): ImageBitmap =
    Bitmap.createBitmap(pixels, wide, tall, Bitmap.Config.ARGB_8888).asImageBitmap()
