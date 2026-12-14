package com.dorlo.pdfmarkuppro.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.dorlo.pdfmarkuppro.pdf.PdfDoc
import java.io.File
import java.security.MessageDigest

enum class DocKind { Pdf, Text }

object Files {
    private val textExt = setOf("txt", "text", "md", "markdown", "mdown", "mkd", "readme", "log", "csv", "tsv", "json", "xml", "yml", "yaml",
        "ini", "cfg", "conf", "properties", "toml", "gitignore", "html", "htm", "css", "js", "kt", "java", "py", "sh", "bat", "ps1", "c", "h", "cpp", "cs", "sql", "srt", "nfo")

    fun displayName(cr: ContentResolver, uri: Uri): String {
        if (uri.scheme == "content") runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "Document"
    }

    fun size(cr: ContentResolver, uri: Uri): Long = runCatching {
        cr.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L } ?: 0L
    }.getOrDefault(0L)

    /** PDF or text, from the MIME type the sender gave, else from the name, else from the first bytes. */
    fun kindOf(cr: ContentResolver, uri: Uri, mime: String?, name: String): DocKind? {
        val m = mime ?: runCatching { cr.getType(uri) }.getOrNull()
        if (m != null) {
            if (m == "application/pdf" || m == "application/x-pdf") return DocKind.Pdf
            if (m.startsWith("text/")) return DocKind.Text
        }
        val lower = name.lowercase()
        val ext = lower.substringAfterLast('.', "")
        if (ext == "pdf") return DocKind.Pdf
        if (ext in textExt || lower == "readme" || lower == "license" || lower == "changelog" || lower == "makefile") return DocKind.Text
        val head = runCatching { cr.openInputStream(uri)?.use { s -> ByteArray(1024).let { b -> b.copyOf(s.read(b).coerceAtLeast(0)) } } }.getOrNull() ?: return null
        if (head.size >= 5 && String(head, 0, 5, Charsets.ISO_8859_1) == "%PDF-") return DocKind.Pdf
        if (head.isNotEmpty() && head.count { it == 0.toByte() } == 0) return DocKind.Text
        return null
    }

    fun read(cr: ContentResolver, uri: Uri): ByteArray =
        cr.openInputStream(uri)?.use { it.readBytes() } ?: throw java.io.IOException("The file could not be read.")

    /** Writes back to the same file. Fails with SecurityException when the app was only allowed to read it. */
    fun write(cr: ContentResolver, uri: Uri, bytes: ByteArray) {
        val out = runCatching { cr.openOutputStream(uri, "wt") }.getOrNull() ?: cr.openOutputStream(uri, "w")
            ?: throw java.io.IOException("The file could not be written.")
        out.use { it.write(bytes) }
    }

    fun canWrite(context: Context, uri: Uri): Boolean {
        if (uri.scheme == "file") return File(uri.path ?: return false).canWrite()
        if (uri.authority == context.packageName + ".files") return true
        if (context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
        if (!android.provider.DocumentsContract.isDocumentUri(context, uri)) return true
        val flags = runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }.getOrNull() ?: return true
        return flags and android.provider.DocumentsContract.Document.FLAG_SUPPORTS_WRITE != 0
    }

    fun keepAccess(context: Context, uri: Uri) {
        if (uri.scheme != "content") return
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .onFailure { runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }

    private fun hash(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    fun thumbFile(context: Context, uri: String) = File(File(context.filesDir, "thumbs").apply { mkdirs() }, hash(uri) + ".png")

    fun saveThumb(context: Context, uri: String, doc: PdfDoc) = runCatching {
        val g = doc.geom(0)
        val bmp = doc.renderBitmap(0, 180.0 / maxOf(g.width, g.height))
        thumbFile(context, uri).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        bmp.recycle()
    }

    fun loadThumb(context: Context, uri: String): Bitmap? = thumbFile(context, uri).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    /** A copy in the app's cache that other apps can be given, for sharing. */
    fun shareUri(context: Context, name: String, bytes: ByteArray): Uri {
        val dir = File(context.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        f.writeBytes(bytes)
        return FileProvider.getUriForFile(context, context.packageName + ".files", f)
    }
}
