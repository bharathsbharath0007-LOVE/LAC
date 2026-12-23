package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.FileProvider
import com.example.data.BharatConstants
import com.example.data.PostMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Local representation of an attached photo or video before uploading to Firestore `post_media`.
 */
data class LocalPendingMedia(
    val localId: String = UUID.randomUUID().toString(),
    val uri: Uri? = null,
    val existingMediaId: String? = null,
    val mediaType: String, // "IMAGE" or "VIDEO"
    val mimeType: String,
    val fileName: String,
    val previewDataUri: String,
    val existingDataUri: String = "",
    val sizeBytes: Int = 0,
    val durationMs: Long = 0L
)

object ProblemMediaUtils {

    private fun mediaCacheDir(context: Context): File {
        val dir = File(context.cacheDir, "problem_media")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun createCameraImageUri(context: Context): Uri {
        val file = File(mediaCacheDir(context), "cam_img_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun createCameraVideoUri(context: Context): Uri {
        val file = File(mediaCacheDir(context), "cam_vid_${System.currentTimeMillis()}.mp4")
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    private fun queryFileMetadata(context: Context, uri: Uri): Pair<String, Long> {
        var displayName = "attachment"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) displayName = cursor.getString(nameIdx).orEmpty().ifBlank { displayName }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return displayName to size
    }

    private fun resolveMimeType(context: Context, uri: Uri, fileName: String, fallbackIsVideo: Boolean): String {
        val resolverType = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase(Locale.ROOT)
        if (!resolverType.isNullOrBlank()) return resolverType
        val lower = fileName.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".3gp") -> "video/3gpp"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".mp4") -> "video/mp4"
            fallbackIsVideo -> "video/mp4"
            else -> "image/jpeg"
        }
    }

    private fun compressBitmapToDataUri(
        bitmap: Bitmap,
        maxEdgePx: Int,
        maxDataUriLen: Int,
        startQuality: Int = 82
    ): String {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val scale = minOf(maxEdgePx.toFloat() / w, maxEdgePx.toFloat() / h, 1f)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(bitmap, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true)
        } else {
            bitmap
        }
        try {
            var quality = startQuality
            while (quality >= 30) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                val uri = "data:image/jpeg;base64,$b64"
                if (uri.length <= maxDataUriLen || quality <= 34) {
                    return uri
                }
                quality -= 12
            }
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 30, out)
            return "data:image/jpeg;base64,${Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)}"
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /**
     * Validates MIME type & size and builds a lightweight preview thumbnail immediately after selection.
     */
    suspend fun inspectSelectedMedia(
        context: Context,
        uri: Uri,
        forcedVideo: Boolean = false
    ): Result<LocalPendingMedia> = withContext(Dispatchers.IO) {
        try {
            val (rawName, reportedSize) = queryFileMetadata(context, uri)
            val mime = resolveMimeType(context, uri, rawName, forcedVideo)
            if (!BharatConstants.isAllowedProblemMimeType(mime)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Unsupported file type ($mime). Please attach JPG, PNG, WEBP photos or MP4/3GP/WEBM videos.")
                )
            }
            val isVideo = BharatConstants.isVideoMimeType(mime)
            val maxRawBytes = if (isVideo) BharatConstants.MAX_RAW_VIDEO_BYTES else BharatConstants.MAX_RAW_IMAGE_BYTES
            if (reportedSize > maxRawBytes) {
                val limitMb = maxRawBytes / (1024 * 1024)
                return@withContext Result.failure(
                    IllegalArgumentException("File \"$rawName\" is too large (max ${limitMb} MB).")
                )
            }

            if (isVideo) {
                val retriever = MediaMetadataRetriever()
                var thumbUri = ""
                var durationMs = 0L
                try {
                    retriever.setDataSource(context, uri)
                    durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (frame != null) {
                        thumbUri = compressBitmapToDataUri(frame, maxEdgePx = 420, maxDataUriLen = 45_000, startQuality = 72)
                        frame.recycle()
                    }
                } catch (_: Exception) {
                    // Fallback to icon preview if device codec cannot extract frame
                } finally {
                    runCatching { retriever.release() }
                }

                val actualSize = if (reportedSize > 0L) reportedSize else {
                    runCatching {
                        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                    }.getOrDefault(0L)
                }

                if (actualSize > BharatConstants.MAX_UPLOAD_VIDEO_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Video is too large for upload (${formatSize(actualSize)}). Please record a short clip (up to 15s) or choose a video under 500 KB.")
                    )
                }

                Result.success(
                    LocalPendingMedia(
                        uri = uri,
                        mediaType = "VIDEO",
                        mimeType = if (mime == "video/quicktime") "video/mp4" else mime,
                        fileName = rawName.ifBlank { "problem_video.mp4" },
                        previewDataUri = thumbUri,
                        sizeBytes = actualSize.coerceAtLeast(0L).toInt(),
                        durationMs = durationMs
                    )
                )
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    return@withContext Result.failure(IllegalArgumentException("Could not read photo \"$rawName\"."))
                }
                val sample = calculateInSampleSize(bounds.outWidth, bounds.outHeight, 512)
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                    ?: return@withContext Result.failure(IllegalArgumentException("Could not decode photo \"$rawName\"."))
                val preview = try {
                    compressBitmapToDataUri(bmp, maxEdgePx = 480, maxDataUriLen = 60_000, startQuality = 75)
                } finally {
                    bmp.recycle()
                }
                Result.success(
                    LocalPendingMedia(
                        uri = uri,
                        mediaType = "IMAGE",
                        mimeType = "image/jpeg",
                        fileName = rawName.ifBlank { "problem_photo.jpg" },
                        previewDataUri = preview,
                        sizeBytes = reportedSize.coerceAtLeast(0L).toInt()
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException(e.message ?: "Unable to read selected file."))
        }
    }

    /**
     * Compresses an image or encodes a validated short video into a Firestore-safe `PostMedia` payload.
     */
    suspend fun prepareMediaForUpload(
        context: Context,
        pending: LocalPendingMedia,
        postId: String,
        ownerId: String,
        orderIndex: Int
    ): Result<PostMedia> = withContext(Dispatchers.IO) {
        try {
            // Already uploaded media retained during Edit
            if (pending.existingMediaId != null && pending.existingDataUri.isNotBlank()) {
                return@withContext Result.success(
                    PostMedia(
                        id = pending.existingMediaId,
                        postId = postId,
                        ownerId = ownerId,
                        mediaType = pending.mediaType,
                        mimeType = pending.mimeType,
                        fileName = pending.fileName,
                        sizeBytes = pending.sizeBytes,
                        orderIndex = orderIndex,
                        dataUri = pending.existingDataUri,
                        thumbnailDataUri = pending.previewDataUri,
                        durationMs = pending.durationMs
                    )
                )
            }

            val uri = pending.uri
                ?: return@withContext Result.failure(IllegalArgumentException("Missing file source for ${pending.fileName}."))

            if (pending.mediaType == "VIDEO") {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext Result.failure(IllegalArgumentException("Could not read video ${pending.fileName}."))
                if (bytes.isEmpty()) {
                    return@withContext Result.failure(IllegalArgumentException("Video file is empty."))
                }
                if (bytes.size > BharatConstants.MAX_UPLOAD_VIDEO_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Video exceeds the 500 KB cloud upload limit. Record a shorter clip using the in-app Camera.")
                    )
                }
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val dataUri = "data:${pending.mimeType};base64,$b64"
                if (dataUri.length > BharatConstants.MAX_FIRESTORE_MEDIA_DATA_URI_LENGTH) {
                    return@withContext Result.failure(IllegalArgumentException("Compressed video is too large to sync."))
                }
                Result.success(
                    PostMedia(
                        postId = postId,
                        ownerId = ownerId,
                        mediaType = "VIDEO",
                        mimeType = pending.mimeType,
                        fileName = pending.fileName.take(120),
                        sizeBytes = bytes.size,
                        orderIndex = orderIndex,
                        dataUri = dataUri,
                        thumbnailDataUri = pending.previewDataUri.take(65_000),
                        durationMs = pending.durationMs.coerceAtLeast(0L)
                    )
                )
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                val sample = calculateInSampleSize(bounds.outWidth.coerceAtLeast(1), bounds.outHeight.coerceAtLeast(1), 960)
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                    ?: return@withContext Result.failure(IllegalArgumentException("Could not compress photo ${pending.fileName}."))
                val dataUri = try {
                    compressBitmapToDataUri(
                        bitmap = bmp,
                        maxEdgePx = 960,
                        maxDataUriLen = 320_000,
                        startQuality = 82
                    )
                } finally {
                    bmp.recycle()
                }
                val decodedBytesApprox = ((dataUri.substringAfter("base64,").length * 3) / 4).coerceAtLeast(1)
                Result.success(
                    PostMedia(
                        postId = postId,
                        ownerId = ownerId,
                        mediaType = "IMAGE",
                        mimeType = "image/jpeg",
                        fileName = pending.fileName.take(120),
                        sizeBytes = decodedBytesApprox,
                        orderIndex = orderIndex,
                        dataUri = dataUri,
                        thumbnailDataUri = "",
                        durationMs = 0L
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.message ?: "Failed to compress media file.", e))
        }
    }

    /**
     * Decodes a synced `post_media` video `dataUri` into a local cached `.mp4` file for VideoView playback.
     */
    suspend fun decodeVideoDataUriToFile(context: Context, mediaId: String, dataUri: String): File? =
        withContext(Dispatchers.IO) {
            runCatching {
                val b64 = dataUri.substringAfter("base64,", "")
                if (b64.isBlank()) return@withContext null
                val ext = when {
                    "3gpp" in dataUri -> "3gp"
                    "webm" in dataUri -> "webm"
                    else -> "mp4"
                }
                val target = File(mediaCacheDir(context), "play_${mediaId.take(24)}.$ext")
                if (!target.exists() || target.length() == 0L) {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    target.writeBytes(bytes)
                }
                target
            }.getOrNull()
        }

    fun formatSize(bytes: Long): String = when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> "${"%.1f".format(bytes / (1024f * 1024f))} MB"
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var inSampleSize = 1
        val maxDim = maxOf(width, height)
        while (maxDim / inSampleSize > maxEdge * 2) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
