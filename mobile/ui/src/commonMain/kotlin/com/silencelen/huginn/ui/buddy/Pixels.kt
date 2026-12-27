package com.silencelen.huginn.ui.buddy

import androidx.compose.ui.graphics.ImageBitmap

/**
 * `0xAARRGGBB` [pixels], row by row, as a picture [wide] by [tall]: 0 is see-through.
 *
 * Each platform takes them all at once: the garden has most of a million, in hundreds of colours, and that is too much to
 * paint one patch of a colour after the other.
 */
internal expect fun bitmapOf(pixels: IntArray, wide: Int, tall: Int): ImageBitmap
