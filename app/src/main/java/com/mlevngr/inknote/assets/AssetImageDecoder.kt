package com.mlevngr.inknote.assets

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import java.io.File

/**
 * Decodes note images at roughly the size they are shown.
 *
 * ImageDecoder applies EXIF orientation, so portrait phone photos are not shown sideways the
 * way BitmapFactory leaves them, and it handles HEIF consistently. Bitmaps are software-backed
 * because thumbnails are drawn onto software canvases.
 */
object AssetImageDecoder {
    fun decode(file: File, targetWidth: Int, targetHeight: Int = Int.MAX_VALUE): Bitmap? =
        runCatching { decodeWithImageDecoder(file, targetWidth, targetHeight) }
            .getOrNull()
            ?: decodeWithBitmapFactory(file, targetWidth, targetHeight)

    private fun decodeWithImageDecoder(file: File, targetWidth: Int, targetHeight: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(
                sampleSize(info.size.width, info.size.height, targetWidth, targetHeight)
            )
        }

    private fun decodeWithBitmapFactory(file: File, targetWidth: Int, targetHeight: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetWidth, targetHeight)
        })
    }

    /** Largest power of two that keeps the image at least twice the target size. */
    internal fun sampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
        if (width <= 0 || height <= 0 || targetWidth <= 0) return 1
        val maxWidth = targetWidth.toLong() * 2
        val maxHeight = if (targetHeight == Int.MAX_VALUE) Long.MAX_VALUE else targetHeight.toLong() * 2
        var sample = 1
        while (width / sample > maxWidth || height / sample > maxHeight) sample *= 2
        return sample
    }
}
