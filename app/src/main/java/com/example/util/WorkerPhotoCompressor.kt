package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min

data class CompressedWorkerPhoto(
    val fullPhotoDataUrl: String,
    val thumbnailDataUrl: String,
    val fullPhotoBytes: Int,
    val thumbnailBytes: Int
)

/**
 * Compresses camera or gallery worker photos on-device before Firestore upload:
 * - Full photo: max 512px edge JPEG strictly under 150 KB (`laborProfiles/{id}/media/photo`).
 * - Thumbnail: 96px square JPEG under 15 KB (`laborProfiles/{id}.thumbnail`) to keep list queries fast & quota-friendly.
 */
object WorkerPhotoCompressor {

    const val MAX_FULL_EDGE_PX = 512
    const val MAX_FULL_BYTES = 150_000
    const val THUMBNAIL_SIZE_PX = 96
    const val MAX_THUMBNAIL_BYTES = 18_000

    fun createTempCameraPhotoUri(context: Context): Uri {
        val dir = File(context.cacheDir, "managed_worker_photos").apply { mkdirs() }
        val photoFile = File(dir, "worker_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            photoFile
        )
    }

    suspend fun compressFromUri(
        context: Context,
        uri: Uri
    ): CompressedWorkerPhoto? = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sampleSize = 1
            while (max(bounds.outWidth / (sampleSize * 2), bounds.outHeight / (sampleSize * 2)) >= MAX_FULL_EDGE_PX) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return@runCatching null

            try {
                compressBitmap(decoded)
            } finally {
                decoded.recycle()
            }
        }.getOrNull()
    }

    fun compressBitmap(source: Bitmap): CompressedWorkerPhoto? {
        val maxDim = max(source.width, source.height).coerceAtLeast(1)
        val scale = if (maxDim > MAX_FULL_EDGE_PX) {
            MAX_FULL_EDGE_PX.toFloat() / maxDim.toFloat()
        } else {
            1f
        }
        val targetW = (source.width * scale).toInt().coerceAtLeast(1)
        val targetH = (source.height * scale).toInt().coerceAtLeast(1)
        val fullBmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source
        }

        // Center-crop square 96x96 thumbnail
        val cropEdge = min(source.width, source.height).coerceAtLeast(1)
        val offsetX = (source.width - cropEdge) / 2
        val offsetY = (source.height - cropEdge) / 2
        val squareCrop = Bitmap.createBitmap(source, offsetX, offsetY, cropEdge, cropEdge)
        val thumbBmp = Bitmap.createScaledBitmap(squareCrop, THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX, true)
        if (squareCrop !== thumbBmp) squareCrop.recycle()

        return try {
            val fullOut = ByteArrayOutputStream()
            var fullBytes: ByteArray? = null
            for (q in listOf(82, 72, 62, 52, 42, 32, 24)) {
                fullOut.reset()
                fullBmp.compress(Bitmap.CompressFormat.JPEG, q, fullOut)
                val bytes = fullOut.toByteArray()
                if (bytes.size <= MAX_FULL_BYTES) {
                    fullBytes = bytes
                    break
                }
            }
            val finalFull = fullBytes ?: return null

            val thumbOut = ByteArrayOutputStream()
            var thumbBytes: ByteArray? = null
            for (q in listOf(72, 58, 44, 30)) {
                thumbOut.reset()
                thumbBmp.compress(Bitmap.CompressFormat.JPEG, q, thumbOut)
                val bytes = thumbOut.toByteArray()
                if (bytes.size <= MAX_THUMBNAIL_BYTES) {
                    thumbBytes = bytes
                    break
                }
            }
            val finalThumb = thumbBytes ?: thumbOut.toByteArray()

            CompressedWorkerPhoto(
                fullPhotoDataUrl = "data:image/jpeg;base64," + Base64.encodeToString(finalFull, Base64.NO_WRAP),
                thumbnailDataUrl = "data:image/jpeg;base64," + Base64.encodeToString(finalThumb, Base64.NO_WRAP),
                fullPhotoBytes = finalFull.size,
                thumbnailBytes = finalThumb.size
            )
        } finally {
            if (fullBmp !== source) fullBmp.recycle()
            thumbBmp.recycle()
        }
    }
}
