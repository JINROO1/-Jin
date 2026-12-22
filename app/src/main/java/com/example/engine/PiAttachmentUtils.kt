package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * Utilidades sin permisos amplios para adjuntar imágenes (Android Photo Picker)
 * y archivos de texto/código (Storage Access Framework) al prompt del agente.
 */
object PiAttachmentUtils {

    private const val MAX_IMAGE_DIM = 1280
    private const val MAX_TEXT_BYTES = 24 * 1024

    suspend fun fromImageUri(context: Context, uri: Uri): PiAttachment? = withContext(Dispatchers.IO) {
        runCatching {
            val name = queryDisplayName(context, uri) ?: "imagen.jpg"
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > MAX_IMAGE_DIM * 2 || bounds.outHeight / sample > MAX_IMAGE_DIM * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@withContext null

            val maxSide = maxOf(decoded.width, decoded.height)
            val scaled = if (maxSide > MAX_IMAGE_DIM) {
                val ratio = MAX_IMAGE_DIM.toFloat() / maxSide.toFloat()
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * ratio).toInt().coerceAtLeast(1),
                    (decoded.height * ratio).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== decoded) decoded.recycle() }
            } else decoded

            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            scaled.recycle()
            val bytes = baos.toByteArray()
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)

            PiAttachment(
                id = UUID.randomUUID().toString().take(8),
                displayName = name,
                mimeType = "image/jpeg",
                isImage = true,
                base64Data = b64,
                byteSize = bytes.size
            )
        }.getOrNull()
    }

    suspend fun fromDocumentUri(context: Context, uri: Uri): PiAttachment? = withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri) ?: "text/plain"
            if (mime.startsWith("image/")) return@withContext fromImageUri(context, uri)
            val name = queryDisplayName(context, uri) ?: "archivo.txt"
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(MAX_TEXT_BYTES)
                var total = 0
                while (total < buf.size) {
                    val n = stream.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                String(buf, 0, total, Charsets.UTF_8)
            } ?: return@withContext null

            PiAttachment(
                id = UUID.randomUUID().toString().take(8),
                displayName = name,
                mimeType = mime,
                isImage = false,
                textContent = raw,
                byteSize = raw.toByteArray(Charsets.UTF_8).size
            )
        }.getOrNull()
    }

    fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
