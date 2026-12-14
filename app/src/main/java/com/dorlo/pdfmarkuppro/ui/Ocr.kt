package com.dorlo.pdfmarkuppro.ui

import android.content.Context
import android.graphics.Bitmap
import com.dorlo.pdfmarkuppro.pdf.ObjKind
import com.dorlo.pdfmarkuppro.pdf.PdfDoc
import com.dorlo.pdfmarkuppro.pdf.getObjects
import com.dorlo.pdfmarkuppro.pdf.VRect
import com.dorlo.pdfmarkuppro.pdf.getText
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Text recognition for scanned pages, done on the phone with Tesseract. Nothing is sent anywhere.
 * The English model ships in assets/tessdata; it is copied to app storage once, because Tesseract reads files.
 */
object Ocr {
    private const val LANG = "eng"

    /** Pages with (almost) no text of their own: these are the ones worth recognising. */
    fun pagesWithoutText(doc: PdfDoc): List<Int> = (0 until doc.pageCount).filter { p ->
        runCatching { doc.getText(p).text.count { it.isLetterOrDigit() } < 12 }.getOrDefault(false)
    }

    /** Every page lacks text and the first pages are mostly a picture: a scan, not an empty or vector-only file. */
    fun looksScanned(doc: PdfDoc): Boolean {
        val n = doc.pageCount
        if (n == 0 || pagesWithoutText(doc).size != n) return false
        return (0 until min(n, 3)).any { p ->
            val g = doc.geom(p)
            runCatching { doc.getObjects(p) }.getOrDefault(emptyList()).any { it.kind == ObjKind.Image && it.bounds.w * it.bounds.h > g.width * g.height * 0.4 }
        }
    }

    private fun dataDir(ctx: Context): File {
        val root = File(ctx.noBackupFilesDir, "ocr")
        val dir = File(root, "tessdata").apply { mkdirs() }
        val f = File(dir, "$LANG.traineddata")
        val size = runCatching { ctx.assets.openFd("tessdata/$LANG.traineddata").use { it.length } }.getOrNull()
        if (!f.exists() || (size != null && f.length() != size)) {
            val tmp = File(dir, "$LANG.tmp")
            ctx.assets.open("tessdata/$LANG.traineddata").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.renameTo(f)
        }
        return root
    }

    /**
     * Recognises the words on [pages]. Returns, per page, each word with its box in page (view) points.
     * [onPage] is told how many pages are done. Cancelling the coroutine stops between pages.
     */
    suspend fun recognize(ctx: Context, doc: PdfDoc, pages: List<Int>, onPage: (Int) -> Unit): Map<Int, List<Pair<String, VRect>>> {
        val api = TessBaseAPI()
        val out = LinkedHashMap<Int, List<Pair<String, VRect>>>()
        try {
            if (!api.init(dataDir(ctx).absolutePath, LANG)) error("The text recognition engine didn't start.")
            for ((done, p) in pages.withIndex()) {
                currentCoroutineContext().ensureActive()
                val g = doc.geom(p)
                // about 300 dpi, but never a huge bitmap (about 12 megapixels at most)
                var scale = 300.0 / 72.0
                val maxPx = 12_000_000.0
                if (g.width * g.height * scale * scale > maxPx) scale = sqrt(maxPx / (g.width * g.height))
                val bmp = doc.renderBitmap(p, scale, annotations = false, printing = true)
                val words = ArrayList<Pair<String, VRect>>()
                try {
                    whiteBehind(bmp)
                    words += read(api, bmp, TessBaseAPI.PageSegMode.PSM_AUTO, scale, 35f)
                    // the layout pass skips a lone character in a table column (a "6" under Qty);
                    // reading each row with wide gaps again as a single line finds it
                    for (row in rows(words)) {
                        currentCoroutineContext().ensureActive()
                        val h = row.maxOf { it.second.h }
                        val gappy = row.zipWithNext().any { (a, b) -> b.second.x - a.second.right > 2.5 * h }
                        if (!gappy) continue
                        val top = max(0, ((row.minOf { it.second.y } - 0.4 * h) * scale).toInt())
                        val bottom = min(bmp.height, ((row.maxOf { it.second.bottom } + 0.4 * h) * scale).toInt())
                        if (bottom - top < 8) continue
                        val strip = Bitmap.createBitmap(bmp, 0, top, bmp.width, bottom - top)
                        try {
                            for (w in read(api, strip, TessBaseAPI.PageSegMode.PSM_SINGLE_LINE, scale, 60f, top / scale))
                                if (words.none { it.second.intersects(w.second) }) words += w
                        } finally { strip.recycle() }
                    }
                } finally { bmp.recycle() }
                out[p] = words.filter { it.first.isNotEmpty() }
                onPage(done + 1)
            }
        } finally { api.recycle() }
        return out
    }

    /** Words grouped into rows by their vertical centres, each row left to right. */
    private fun rows(words: List<Pair<String, VRect>>): List<List<Pair<String, VRect>>> {
        val out = ArrayList<MutableList<Pair<String, VRect>>>()
        for (w in words.sortedBy { it.second.cy }) {
            val last = out.lastOrNull()
            if (last != null && kotlin.math.abs(last.last().second.cy - w.second.cy) < 0.5 * min(last.last().second.h, w.second.h)) last += w
            else out += mutableListOf(w)
        }
        return out.map { r -> r.sortedBy { it.second.x } }
    }

    private class Line { val words = ArrayList<Pair<String, android.graphics.Rect>>(); val bottoms = ArrayList<Int>(); val asc = ArrayList<Int>(); val caps = ArrayList<Int>() }

    /**
     * Words with boxes in points. Every word on a line gets the same height and baseline, worked out from its letters
     * (the baseline under letters without descenders, the height of capitals and tall letters), so the font size
     * the PDF text gets follows the printed size: headings come out larger than body text.
     */
    private fun read(api: TessBaseAPI, bmp: Bitmap, mode: Int, scale: Double, minConf: Float, dy: Double = 0.0): List<Pair<String, VRect>> {
        val words = ArrayList<Pair<String, VRect>>()
        api.setPageSegMode(mode)
        api.setImage(bmp)
        api.getUTF8Text()
        val it = api.resultIterator ?: return words
        val lines = ArrayList<Line>()
        val sym = TessBaseAPI.PageIteratorLevel.RIL_SYMBOL
        val word = TessBaseAPI.PageIteratorLevel.RIL_WORD
        try {
            it.begin()
            var line: Line? = null
            var take = false
            do {
                if (line == null || it.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) { line = Line(); lines += line }
                if (it.isAtBeginningOf(word)) {
                    val w = clean(it.getUTF8Text(word)?.trim().orEmpty())
                    val r = it.getBoundingRect(word)
                    take = w.isNotEmpty() && it.confidence(word) >= minConf && r.width() > 0 && r.height() > 0
                    if (take) line.words += w to r
                }
                if (!take) continue
                val c = it.getUTF8Text(sym)?.singleOrNull() ?: continue
                val r = it.getBoundingRect(sym)
                if (r.height() <= 0) continue
                if (c.isLetterOrDigit() && c !in "gjpqyQJ") line.bottoms += r.bottom
                // not t or digits: some typefaces set them short
                if (c in "bdfhkl") line.asc += r.top else if (c.isUpperCase()) line.caps += r.top
            } while (it.next(sym))
        } finally { it.delete() }
        for (ln in lines) {
            if (ln.words.isEmpty()) continue
            val base = ln.bottoms.sorted().let { b -> if (b.isEmpty()) null else b[b.size / 2] }
            fun mid(xs: List<Int>) = xs.sorted().let { t -> if (t.isEmpty()) null else t[t.size / 2] }
            // the ascender height; capitals are a little shorter (about 0.92 of it)
            val tall = base?.let { b -> mid(ln.asc)?.let { b - it.toDouble() } ?: mid(ln.caps)?.let { (b - it) / 0.92 } }
            for ((w, r) in ln.words) {
                val box = if (base != null && tall != null && tall > 2) {
                    // ascenders stand about 0.75 of the font size; the PDF text puts its baseline 0.2 of the box up
                    val size = tall / 0.75
                    val h = size / 0.82
                    VRect(r.left / scale, dy + (base + 0.2 * h - h) / scale, r.width() / scale, h / scale)
                } else VRect(r.left / scale, dy + r.top / scale, r.width() / scale, r.height() / scale)
                words += w to box
            }
        }
        return words
    }

    /** Transparent areas render as black for Tesseract; put the page on white. */
    private fun whiteBehind(bmp: Bitmap) {
        val w = bmp.width; val row = IntArray(w)
        for (y in 0 until bmp.height) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var changed = false
            for (x in 0 until w) {
                val c = row[x]; val a = c ushr 24
                if (a == 255) continue
                val k = a / 255f
                fun ch(v: Int) = min(255, max(0, (v * k + 255 * (1 - k)).toInt()))
                row[x] = (0xFF shl 24) or (ch((c shr 16) and 255) shl 16) or (ch((c shr 8) and 255) shl 8) or ch(c and 255)
                changed = true
            }
            if (changed) bmp.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    /** Typographic ligatures and stray control characters that the standard PDF fonts can't write. */
    private fun clean(s: String) = s.replace("ﬁ", "fi").replace("ﬂ", "fl").replace("ﬀ", "ff").replace("ﬃ", "ffi").replace("ﬄ", "ffl")
        .filter { it >= ' ' && !it.isSurrogate() }
}
