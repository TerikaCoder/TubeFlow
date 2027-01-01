package com.tubeflow.app.data.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import com.google.android.material.color.utilities.QuantizerCelebi
import com.google.android.material.color.utilities.Score
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Handles user-picked images for the Appearance settings. Images are decoded and
 * processed locally on the device; only the resulting accent seed or a resized copy of
 * a background photo is stored in app-private storage.
 */
object AppearanceImageStore {
    private const val MAX_ACCENT_SAMPLE_DIMENSION = 128
    private const val MAX_BACKGROUND_DIMENSION = 1920

    fun extractSeedColor(context: Context, uri: Uri): Int {
        val bitmap = decodeSampled(context, uri, MAX_ACCENT_SAMPLE_DIMENSION)
            ?: throw IOException("Could not read the selected image.")
        try {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0) throw IOException("The selected image is empty.")
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val quantized = QuantizerCelebi.quantize(pixels, 128)
            val scored = Score.score(quantized, 4)
            val seed = scored.firstOrNull()
                ?: throw IOException("Could not find a usable color in the selected image.")
            return seed or 0xFF000000.toInt()
        } finally {
            bitmap.recycle()
        }
    }

    fun saveBackgroundImage(context: Context, uri: Uri): File {
        val bitmap = decodeBackground(context, uri)
            ?: throw IOException("Could not read the selected image.")
        val dir = File(context.applicationContext.filesDir, "appearance")
        if (!dir.exists() && !dir.mkdirs()) {
            bitmap.recycle()
            throw IOException("Could not prepare appearance storage.")
        }
        val output = File(dir, "background_${System.currentTimeMillis()}.jpg")
        try {
            FileOutputStream(output).use { stream ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream)) {
                    throw IOException("Could not save the selected image.")
                }
            }
        } catch (error: Throwable) {
            runCatching { output.delete() }
            throw error
        } finally {
            bitmap.recycle()
        }
        return output
    }

    private fun decodeSampled(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDimension * 2 ||
            bounds.outHeight / sampleSize > maxDimension * 2
        ) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private fun decodeBackground(context: Context, uri: Uri): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val width = info.size.width
                val height = info.size.height
                val maxSide = maxOf(width, height)
                if (maxSide > MAX_BACKGROUND_DIMENSION) {
                    val scale = MAX_BACKGROUND_DIMENSION.toFloat() / maxSide
                    decoder.setTargetSize(
                        (width * scale).toInt().coerceAtLeast(1),
                        (height * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        }
        return decodeLegacyBackground(context, uri)
    }

    private fun decodeLegacyBackground(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null
        var sampleSize = 1
        while (maxOf(width / sampleSize, height / sampleSize) > MAX_BACKGROUND_DIMENSION * 2) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null

        var orientation = android.media.ExifInterface.ORIENTATION_NORMAL
        runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                orientation = android.media.ExifInterface(stream).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL
                )
            }
        }

        val matrix = Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
        }
        if (matrix.isIdentity) return decoded
        val transformed = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (transformed !== decoded) decoded.recycle()
        return transformed
    }
}
