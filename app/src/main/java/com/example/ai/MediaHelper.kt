package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max

data class MediaAttachment(
    val displayName: String,
    val mimeType: String,
    val isImage: Boolean,
    val bitmap: Bitmap? = null,
    val bytes: ByteArray? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediaAttachment) return false
        return displayName == other.displayName && mimeType == other.mimeType && isImage == other.isImage
    }

    override fun hashCode(): Int {
        var result = displayName.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + isImage.hashCode()
        return result
    }
}

object MediaHelper {
    private const val TAG = "MediaHelper"
    private const val MAX_IMAGE_DIM = 1440
    private const val MAX_DOC_BYTES = 18 * 1024 * 1024 // keep safely under 20MB inline limit

    suspend fun loadAttachment(context: Context, uri: Uri): Result<MediaAttachment> =
        withContext(Dispatchers.IO) {
            try {
                val resolver = context.contentResolver
                val mimeType = resolver.getType(uri) ?: "application/octet-stream"
                val displayName = queryDisplayName(context, uri) ?: "attachment"

                if (mimeType.startsWith("image/")) {
                    val bitmap = decodeScaledBitmap(context, uri)
                        ?: return@withContext Result.failure(IllegalStateException("फ़ोटो लोड नहीं हो सकी।"))
                    Result.success(
                        MediaAttachment(
                            displayName = displayName,
                            mimeType = mimeType,
                            isImage = true,
                            bitmap = bitmap
                        )
                    )
                } else {
                    val bytes = resolver.openInputStream(uri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_DOC_BYTES) {
                                return@withContext Result.failure(
                                    IllegalStateException("फ़ाइल 18MB से बड़ी है। कृपया छोटी फ़ाइल चुनें।")
                                )
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray()
                    } ?: return@withContext Result.failure(IllegalStateException("फ़ाइल पढ़ी नहीं जा सकी।"))

                    val normalizedMime = when {
                        mimeType == "application/pdf" -> "application/pdf"
                        mimeType.startsWith("text/") -> mimeType
                        displayName.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
                        displayName.endsWith(".txt", ignoreCase = true) -> "text/plain"
                        else -> mimeType
                    }

                    Result.success(
                        MediaAttachment(
                            displayName = displayName,
                            mimeType = normalizedMime,
                            isImage = false,
                            bytes = bytes
                        )
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load media attachment", e)
                Result.failure(e)
            }
        }

    fun scaleBitmap(bitmap: Bitmap): Bitmap {
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= MAX_IMAGE_DIM) return bitmap
        val scale = MAX_IMAGE_DIM.toFloat() / maxSide.toFloat()
        val matrix = Matrix().apply { postScale(scale, scale) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        val maxSide = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (maxSide / sampleSize > MAX_IMAGE_DIM * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: return null
        return scaleBitmap(raw)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        } catch (_: Exception) {
            null
        }
    }
}
