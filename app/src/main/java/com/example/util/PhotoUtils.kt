package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Compresses a user-selected Photo Picker image into a compact 160x160 square JPEG data URI
 * so the profile photo persists permanently in Firestore across app reinstalls and devices.
 */
suspend fun encodeProfilePhotoToDataUri(
    context: Context,
    uri: Uri,
    maxDataUriLength: Int = 36_000
): String? = withContext(Dispatchers.IO) {
    runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sampleSize = 1
        val targetMinEdge = 192
        while (min(bounds.outWidth / (sampleSize * 2), bounds.outHeight / (sampleSize * 2)) >= targetMinEdge) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return@runCatching null

        val cropSize = min(decoded.width, decoded.height)
        val offsetX = (decoded.width - cropSize) / 2
        val offsetY = (decoded.height - cropSize) / 2
        val square = Bitmap.createBitmap(decoded, offsetX, offsetY, cropSize, cropSize)
        if (square !== decoded) decoded.recycle()

        val scaled = if (cropSize > 160) {
            Bitmap.createScaledBitmap(square, 160, 160, true).also {
                if (it !== square) square.recycle()
            }
        } else {
            square
        }

        try {
            val out = ByteArrayOutputStream()
            for (quality in listOf(74, 62, 50, 38, 28)) {
                out.reset()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val dataUri = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                if (dataUri.length <= maxDataUriLength) {
                    return@runCatching dataUri
                }
            }
            null
        } finally {
            scaled.recycle()
        }
    }.getOrNull()
}

/**
 * Decodes a stored base64 data:image URI into raw image bytes for Coil rendering.
 */
fun decodePhotoDataUri(photoUri: String): ByteArray? {
    if (!photoUri.startsWith("data:image/")) return null
    val commaIdx = photoUri.indexOf(',')
    if (commaIdx <= 0 || commaIdx >= photoUri.lastIndex) return null
    return runCatching {
        Base64.decode(photoUri.substring(commaIdx + 1), Base64.DEFAULT)
    }.getOrNull()
}
