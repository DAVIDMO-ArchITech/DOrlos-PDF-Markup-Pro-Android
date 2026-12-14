package com.dorlo.pdfmarkuppro.pdf

/** PDFium is not thread-safe: every call goes through [lock] (a re-entrant monitor). */
object Pdfium {
    val lock = Any()
    private var started = false

    fun ensureStarted() = synchronized(lock) {
        if (started) return@synchronized
        NativeX.toString() // loads the native libraries
        Native.FPDF_InitLibrary()
        started = true
    }

    const val RENDER_ANNOT = 0x01
    const val RENDER_LCD_TEXT = 0x02
    const val RENDER_GRAYSCALE = 0x08
    const val RENDER_PRINTING = 0x800

    fun errorText(code: Int) = when (code) {
        1 -> "The file could not be read."
        2 -> "The file could not be opened or was not found."
        3 -> "This is not a PDF, or the PDF is damaged."
        4 -> "This PDF needs a password."
        5 -> "This PDF uses a security handler that is not supported."
        6 -> "A page could not be read."
        else -> "The PDF could not be opened."
    }
}

class PdfPasswordException(message: String) : Exception(message)
class PdfOpenException(message: String) : Exception(message)

/** Thrown (and the change rolled back) when an edit would have changed other content on the page. */
class UnsafeEditException(val page: Int = -1) : Exception("This change would have altered other content on the page.")

/** Splits a packed ARGB int. */
internal fun argbA(c: Int) = (c ushr 24) and 255
internal fun argbR(c: Int) = (c ushr 16) and 255
internal fun argbG(c: Int) = (c ushr 8) and 255
internal fun argbB(c: Int) = c and 255
internal fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
