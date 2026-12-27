package dev.bakizero.app

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A screenshot or PDF the user shared, made ready to send. */
object SharedFile {
    private const val MAX_BYTES = 10 * 1024 * 1024
    private const val MAX_SIDE = 4000

    /** What to call the file when asking to send it. [name] is null if the other app does not say. */
    class About(val name: String?, val pdf: Boolean)

    suspend fun about(context: Context, uri: Uri): About = withContext(Dispatchers.IO) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return@withContext About(null, pdf = false)
        val files = context.contentResolver
        // The name comes from another app, which can fail in its own way. The question is still asked without it.
        val name = runCatching {
            files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        About(name?.trim()?.ifEmpty { null }, pdf = runCatching { files.getType(uri) }.getOrNull() == "application/pdf")
    }

    suspend fun load(context: Context, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        // Another app must not be able to point BakiZero at its own private files.
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw ServerException("This file can't be opened. Share it from your gallery or files app.")
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readAtMost(MAX_BYTES) }
        } catch (_: SecurityException) { null } catch (_: IOException) { null }
            ?: throw ServerException("This file can't be opened. Try sharing it again.")
        if (bytes.size > MAX_BYTES) throw ServerException("That file is too big. Share one month at a time.")
        if (bytes.decodeToString(0, minOf(4, bytes.size)) == "%PDF") bytes else picture(bytes)
    }

    /** Saving the picture again drops hidden details such as where it was taken, and handles formats like WebP. */
    private fun picture(bytes: ByteArray): ByteArray {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        var shrink = 1
        while (maxOf(size.outWidth, size.outHeight) / shrink > MAX_SIDE) shrink *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = shrink })
            ?: throw ServerException("Share a screenshot or a PDF statement.")
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it); bitmap.recycle() }.toByteArray()
    }

    private fun InputStream.readAtMost(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() <= limit) { val read = read(buffer); if (read < 0) break; out.write(buffer, 0, read) }
        return out.toByteArray()
    }
}
