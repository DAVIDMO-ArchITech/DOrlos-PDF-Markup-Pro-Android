package com.dorlo.pdfmarkuppro.pdf

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Bookmark(val title: String, val page: Int, val children: List<Bookmark>)

/** Which pages changed. Null pages = the document structure changed (pages added, removed or moved). */
class DocChange(val pages: Collection<Int>?, val label: String) {
    val structural get() = pages == null
}

/**
 * An open PDF. All PDFium access is serialized on [Pdfium.lock]. Handles never leave this class (and its extension
 * files): callers work with page numbers, view-space geometry and plain records, so undo (which reloads the whole
 * document from a snapshot) can never leave a stale handle behind.
 */
class PdfDoc private constructor(var password: String?) {
    internal var doc = 0L
    private var buffer = 0L
    private val geoms = ArrayList<PageGeom?>()
    private val undoStack = ArrayDeque<Pair<ByteArray, String>>()
    private val redoStack = ArrayDeque<Pair<ByteArray, String>>()
    private var undoBytes = 0L
    internal val fontCache = HashMap<String, Long>()
    internal val textCache = HashMap<Int, PageText>()

    var dirty = false; private set
    val listeners = ArrayList<(DocChange) -> Unit>()

    companion object {
        private const val MAX_UNDO_BYTES = 160L * 1024 * 1024
        private const val MAX_UNDO_STEPS = 100

        fun open(bytes: ByteArray, password: String? = null): PdfDoc {
            Pdfium.ensureStarted()
            return PdfDoc(password).also { it.load(bytes) }
        }

        fun createBlank(width: Double = 612.0, height: Double = 792.0): PdfDoc {
            Pdfium.ensureStarted()
            val bytes = synchronized(Pdfium.lock) {
                val nd = Native.FPDF_CreateNewDocument()
                val pg = Native.FPDFPage_New(nd, 0, width, height)
                Native.FPDF_ClosePage(pg)
                val b = saveHandle(nd)
                Native.FPDF_CloseDocument(nd)
                b
            }
            return open(bytes)
        }

        internal fun saveHandle(handle: Long): ByteArray =
            NativeX.saveDocument(handle, 2 /* FPDF_NO_INCREMENTAL */) ?: throw java.io.IOException("The PDF could not be written.")
    }

    private fun load(bytes: ByteArray) = synchronized(Pdfium.lock) {
        closeHandleOnly()
        val r = NativeX.loadDocument(bytes, password)
        if (r[0] == 0L) {
            val err = Native.FPDF_GetLastError()
            if (err == 4) throw PdfPasswordException(if (password == null) "This PDF needs a password." else "That password is not right.")
            throw PdfOpenException(Pdfium.errorText(err))
        }
        doc = r[0]; buffer = r[1]
        geoms.clear()
        repeat(Native.FPDF_GetPageCount(doc)) { geoms.add(null) }
        fontCache.clear()
        textCache.clear()
    }

    private fun closeHandleOnly() {
        if (doc != 0L) {
            for (f in fontCache.values) if (f != 0L) Native.FPDFFont_Close(f)
            fontCache.clear()
            Native.FPDF_CloseDocument(doc)
            doc = 0
        }
        if (buffer != 0L) { NativeX.freeBuffer(buffer); buffer = 0 }
    }

    fun close() = synchronized(Pdfium.lock) { closeHandleOnly() }

    val pageCount: Int get() = synchronized(Pdfium.lock) { geoms.size }
    val isEncrypted: Boolean get() = synchronized(Pdfium.lock) { Native.FPDF_GetSecurityHandlerRevision(doc) >= 0 }
    fun meta(tag: String): String = synchronized(Pdfium.lock) { NativeX.getMetaText(doc, tag) }

    // ── page access ─────────────────────────────────────────────────────────

    /** Runs code with a loaded page (inside the lock). The page is closed afterwards. */
    internal fun <T> withPage(index: Int, f: (Long) -> T): T = synchronized(Pdfium.lock) {
        val page = Native.FPDF_LoadPage(doc, index)
        if (page == 0L) throw PdfOpenException("Page ${index + 1} could not be read.")
        try { f(page) } finally { Native.FPDF_ClosePage(page) }
    }

    fun geom(index: Int): PageGeom = synchronized(Pdfium.lock) {
        geoms[index] ?: withPage(index, ::computeGeom).also { geoms[index] = it }
    }

    private fun computeGeom(page: Long): PageGeom {
        val w = Native.FPDF_GetPageWidthF(page).toDouble(); val h = Native.FPDF_GetPageHeightF(page).toDouble()
        val s = 64.0
        val sx = max(1, (w * s).roundToInt()); val sy = max(1, (h * s).roundToInt())
        val o = DoubleArray(2)
        Native.FPDF_DeviceToPage(page, 0, 0, sx, sy, 0, 0, 0, o); val x0 = o[0]; val y0 = o[1]
        Native.FPDF_DeviceToPage(page, 0, 0, sx, sy, 0, sx, 0, o); val x1 = o[0]; val y1 = o[1]
        Native.FPDF_DeviceToPage(page, 0, 0, sx, sy, 0, 0, sy, o); val x2 = o[0]; val y2 = o[1]
        val vw = sx / s; val vh = sy / s
        val toPage = Affine((x1 - x0) / vw, (y1 - y0) / vw, (x2 - x0) / vh, (y2 - y0) / vh, x0, y0)
        return PageGeom(w, h, Native.FPDFPage_GetRotation(page), toPage)
    }

    // ── rendering ───────────────────────────────────────────────────────────

    /**
     * Renders part of a page into [into] (ARGB_8888). scale = pixels per point; (regionX, regionY) is where the
     * bitmap's top-left sits in the whole scaled page.
     */
    fun render(index: Int, into: Bitmap, scale: Double, regionX: Int = 0, regionY: Int = 0, annotations: Boolean = true,
               printing: Boolean = false, background: Int = -1) {
        withPage(index) { page ->
            val w = Native.FPDF_GetPageWidthF(page); val h = Native.FPDF_GetPageHeightF(page)
            val fullW = max(1, (w * scale).roundToInt()); val fullH = max(1, (h * scale).roundToInt())
            val flags = (if (annotations) Pdfium.RENDER_ANNOT else 0) or (if (printing) Pdfium.RENDER_PRINTING else 0)
            NativeX.renderPage(page, into, -regionX, -regionY, fullW, fullH, 0, flags, background)
        }
    }

    /** A new bitmap of a page (or part of it). */
    fun renderBitmap(index: Int, scale: Double, regionX: Int = 0, regionY: Int = 0, regionW: Int = -1, regionH: Int = -1,
                     annotations: Boolean = true, printing: Boolean = false): Bitmap {
        val g = geom(index)
        val fullW = max(1, (g.width * scale).roundToInt()); val fullH = max(1, (g.height * scale).roundToInt())
        val rw = max(1, min(if (regionW < 0) fullW else regionW, fullW - regionX))
        val rh = max(1, min(if (regionH < 0) fullH else regionH, fullH - regionY))
        val bmp = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
        render(index, bmp, scale, regionX, regionY, annotations, printing)
        return bmp
    }

    // ── saving ──────────────────────────────────────────────────────────────

    fun saveToBytes(): ByteArray = synchronized(Pdfium.lock) { saveHandle(doc) }

    /** Call after the bytes were written to the file the user picked. */
    fun markSaved(label: String = "Saved") {
        dirty = false
        notifyChange(DocChange(emptyList(), label))
    }

    // ── undo / redo ─────────────────────────────────────────────────────────

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()
    val undoLabel get() = undoStack.lastOrNull()?.second
    val redoLabel get() = redoStack.lastOrNull()?.second

    private fun snapshot(label: String) {
        val bytes = saveToBytes()
        undoStack.addLast(bytes to label)
        undoBytes += bytes.size
        redoStack.clear()
        while ((undoBytes > MAX_UNDO_BYTES || undoStack.size > MAX_UNDO_STEPS) && undoStack.size > 1)
            undoBytes -= undoStack.removeFirst().first.size
    }

    /** Runs an edit: snapshot for undo, the change itself, then notify. On failure the document is put back. */
    internal fun <T> edit(label: String, pages: Collection<Int>?, change: () -> T): T {
        val result: T
        synchronized(Pdfium.lock) {
            snapshot(label)
            try { result = change() } catch (e: Throwable) {
                val (bytes, _) = undoStack.removeLast()
                undoBytes -= bytes.size
                load(bytes)
                throw e
            }
            if (pages == null) { geoms.clear(); repeat(Native.FPDF_GetPageCount(doc)) { geoms.add(null) } }
            else for (p in pages) if (p < geoms.size) geoms[p] = null
            textCache.clear()
            dirty = true
        }
        notifyChange(DocChange(pages, label))
        return result
    }

    private fun notifyChange(c: DocChange) { for (l in listeners.toList()) l(c) }

    fun undo(): String? {
        val label: String
        synchronized(Pdfium.lock) {
            val (bytes, l) = undoStack.removeLastOrNull() ?: return null
            undoBytes -= bytes.size
            redoStack.addLast(saveToBytes() to l)
            load(bytes)
            label = l
            dirty = true
        }
        notifyChange(DocChange(null, "Undo $label"))
        return label
    }

    fun redo(): String? {
        val label: String
        synchronized(Pdfium.lock) {
            val (bytes, l) = redoStack.removeLastOrNull() ?: return null
            val cur = saveToBytes()
            undoStack.addLast(cur to l)
            undoBytes += cur.size
            load(bytes)
            label = l
            dirty = true
        }
        notifyChange(DocChange(null, "Redo $label"))
        return label
    }

    // ── pages ───────────────────────────────────────────────────────────────

    fun rotatePages(pages: Collection<Int>, quarterTurns: Int) = edit(if (quarterTurns > 0) "Turn pages right" else "Turn pages left", null) {
        for (i in pages) {
            val page = Native.FPDF_LoadPage(doc, i)
            Native.FPDFPage_SetRotation(page, ((Native.FPDFPage_GetRotation(page) + quarterTurns) % 4 + 4) % 4)
            Native.FPDF_ClosePage(page)
        }
    }

    fun deletePages(pages: Collection<Int>) {
        require(pages.size < pageCount) { "A PDF needs at least one page." }
        edit(if (pages.size == 1) "Delete page" else "Delete pages", null) {
            for (i in pages.sortedDescending()) Native.FPDFPage_Delete(doc, i)
        }
    }

    fun insertBlankPage(index: Int, width: Double, height: Double) = edit("Insert blank page", null) {
        Native.FPDF_ClosePage(Native.FPDFPage_New(doc, index, width, height))
    }

    /** Inserts pages from another PDF (all pages when indices is null). */
    fun insertPagesFrom(other: PdfDoc, index: Int, indices: List<Int>? = null) = edit("Insert pages", null) {
        val idx = (indices ?: (0 until other.pageCount).toList()).toIntArray()
        if (Native.FPDF_ImportPagesByIndex(doc, other.doc, idx, index) == 0) throw PdfOpenException("The pages could not be copied.")
    }

    /** Copies pages within this document, placing the copies at destIndex. */
    fun duplicatePages(pages: List<Int>, destIndex: Int) {
        val copy = open(extractPages(pages))
        try { insertPagesFrom(copy, destIndex) } finally { copy.close() }
    }

    /** Moves the given pages so the first of them lands at destIndex (in the order given). */
    fun movePages(pages: List<Int>, destIndex: Int) = edit("Move pages", null) {
        if (Native.FPDF_MovePages(doc, pages.toIntArray(), destIndex) == 0) throw IllegalStateException("The pages could not be moved.")
    }

    /** A new PDF made of copies of some pages. */
    fun extractPages(pages: List<Int>): ByteArray = synchronized(Pdfium.lock) {
        val nd = Native.FPDF_CreateNewDocument()
        try {
            Native.FPDF_ImportPagesByIndex(nd, doc, pages.toIntArray(), 0)
            saveHandle(nd)
        } finally { Native.FPDF_CloseDocument(nd) }
    }

    /** Makes markups part of the page so they can no longer be moved or removed. */
    fun flatten(pages: Collection<Int>) = edit("Flatten markups", pages) {
        for (i in pages) {
            val page = Native.FPDF_LoadPage(doc, i)
            Native.FPDFPage_Flatten(page, 1 /* FLAT_PRINT */)
            Native.FPDF_ClosePage(page)
        }
    }

    // ── bookmarks ───────────────────────────────────────────────────────────

    fun bookmarks(): List<Bookmark> = synchronized(Pdfium.lock) { readBookmarks(0L, 0, HashSet()) }

    private fun readBookmarks(parent: Long, depth: Int, seen: HashSet<Long>): List<Bookmark> {
        if (depth > 32) return emptyList()
        val list = ArrayList<Bookmark>()
        var b = Native.FPDFBookmark_GetFirstChild(doc, parent)
        while (b != 0L && seen.add(b)) {
            val title = NativeX.bookmarkTitle(b)
            var dest = Native.FPDFBookmark_GetDest(doc, b)
            if (dest == 0L) { val act = Native.FPDFBookmark_GetAction(b); if (act != 0L) dest = Native.FPDFAction_GetDest(doc, act) }
            val page = if (dest == 0L) -1 else Native.FPDFDest_GetDestPageIndex(doc, dest)
            list.add(Bookmark(title, page, readBookmarks(b, depth + 1, seen)))
            b = Native.FPDFBookmark_GetNextSibling(doc, b)
        }
        return list
    }
}
