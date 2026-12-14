package com.dorlo.pdfmarkuppro.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

enum class ObjKind { Unknown, Text, Path, Image, Shading, Group }

/** One drawing on a page (text run, line art, picture…), in view space. */
class ObjInfo(val index: Int, val kind: ObjKind, val bounds: VRect, val matrix: Affine) {
    var text = ""
    var font = ""          // base font name (subset tag removed)
    var size = 0.0         // font size as seen on the page
    var rawSize = 0.0
    var argb = 0xFF000000.toInt()
    var bold = false; var italic = false; var embedded = false; var invisible = false
    var ox = 0.0; var oy = 0.0         // baseline origin, view space
    var dirX = 1.0; var dirY = 0.0     // reading direction, view space
}

/** Text runs that sit on one baseline next to each other: what a person sees as one line. */
class TextLine(first: ObjInfo) {
    val objs = arrayListOf(first)
    var bounds = first.bounds
    var text = first.text
    val first get() = objs[0]
    val font get() = first.font
    val size get() = first.size
    val argb get() = first.argb
    val bold get() = first.bold
    val italic get() = first.italic
}

/** A font to write new text with. Exactly one of standard, data or useOriginal applies. */
class PdfFontSpec(
    val key: String,
    val standard: String? = null,            // one of the 14 standard PDF fonts (nothing embedded)
    val data: (() -> ByteArray)? = null,     // TrueType/OpenType bytes to embed
    val useOriginal: Boolean = false,        // reuse the font of the text being replaced
    val fakeBold: Boolean = false, val fakeItalic: Boolean = false,
    val fallback: PdfFontSpec? = null,       // used when useOriginal turns out not to have the letters
) {
    companion object { val HELVETICA = PdfFontSpec("std:Helvetica", standard = "Helvetica") }
}

class RedactResult { var textRemoved = 0; var imagesCleared = 0; var shapesRemoved = 0; var markupsRemoved = 0; var skipped = 0 }

enum class TextEditResult { KeptOriginalFont, Replaced, Covered }

private const val CANT_MOVE = "This item can't be moved or resized without changing other things on this page, so it was left as it is. You can cover it with white-out and add it again."

// ── reading objects ─────────────────────────────────────────────────────────

fun PdfDoc.getObjects(index: Int): List<ObjInfo> = synchronized(Pdfium.lock) {
    val g = geom(index)
    withPage(index) { page -> readObjects(page, g) }
}

private fun readObjects(page: Long, g: PageGeom): List<ObjInfo> {
    val list = ArrayList<ObjInfo>()
    val tp = Native.FPDFText_LoadPage(page)
    try {
        val o = DoubleArray(6)
        for (i in 0 until Native.FPDFPage_CountObjects(page)) {
            val obj = Native.FPDFPage_GetObject(page, i)
            val kind = ObjKind.entries.getOrElse(Native.FPDFPageObj_GetType(obj)) { ObjKind.Unknown }
            val bounds = if (Native.FPDFPageObj_GetBounds(obj, o) != 0) g.toViewRect(o[0], o[1], o[2], o[3]) else VRect.EMPTY
            val matrix = if (Native.FPDFPageObj_GetMatrix(obj, o) != 0) Affine.of(o) else Affine.IDENTITY
            val info = ObjInfo(i, kind, bounds, matrix)
            if (kind == ObjKind.Text) {
                if (tp != 0L) info.text = NativeX.textObjGetText(obj, tp).replace(' ', ' ')
                Native.FPDFTextObj_GetFontSize(obj, o)
                info.rawSize = o[0]
                val vscale = sqrt(matrix.c * matrix.c + matrix.d * matrix.d)
                info.size = info.rawSize * (if (vscale > 0) vscale else 1.0)
                if (Native.FPDFPageObj_GetFillColor(obj, o) != 0) info.argb = argb(o[3].toInt(), o[0].toInt(), o[1].toInt(), o[2].toInt())
                info.invisible = Native.FPDFTextObj_GetTextRenderMode(obj) == 3
                val font = Native.FPDFTextObj_GetFont(obj)
                if (font != 0L) {
                    info.font = stripSubset(NativeX.fontBaseName(font))
                    info.embedded = Native.FPDFFont_GetIsEmbedded(font) == 1
                    val flags = Native.FPDFFont_GetFlags(font)
                    val weight = Native.FPDFFont_GetWeight(font)
                    Native.FPDFFont_GetItalicAngle(font, o)
                    val lower = info.font.lowercase()
                    info.bold = weight >= 600 || "bold" in lower || "black" in lower || "heavy" in lower || (flags and 0x40000) != 0
                    info.italic = o[0] != 0.0 || (flags and 64) != 0 || "italic" in lower || "oblique" in lower
                }
                val v = g.toView(matrix.e, matrix.f); info.ox = v.x; info.oy = v.y
                val d = g.pageToView.applyVector(matrix.a, matrix.b)
                val dl = sqrt(d.x * d.x + d.y * d.y)
                if (dl > 0) { info.dirX = d.x / dl; info.dirY = d.y / dl }
            }
            list.add(info)
        }
    } finally { if (tp != 0L) Native.FPDFText_ClosePage(tp) }
    return list
}

/** "ABCDEF+Helvetica-Bold" → "Helvetica-Bold" */
fun stripSubset(name: String) = if (name.length > 7 && name[6] == '+' && name.take(6).all { it.isUpperCase() }) name.substring(7) else name

/** Groups the text on a page into lines. */
fun PdfDoc.getTextLines(index: Int, ocrFallback: Boolean = false): List<TextLine> {
    val all = getObjects(index).filter { it.kind == ObjKind.Text && it.text.isNotBlank() && !it.bounds.isEmpty }
    // a scanned page made searchable has only invisible (OCR) text; use it when asked and there's nothing else
    val objs = all.filter { !it.invisible }.ifEmpty { if (ocrFallback) all else emptyList() }
    val lines = ArrayList<TextLine>()
    val horiz = objs.filter { abs(it.dirY) < 0.02 && it.dirX > 0 }.sortedWith(compareBy({ it.oy.roundToInt() }, { it.bounds.x }))
    val open = ArrayList<TextLine>()
    for (o in horiz) {
        val target = open.firstOrNull { ln ->
            val last = ln.objs.last()
            val size = max(last.size, o.size)
            abs(last.oy - o.oy) <= 0.3 * size && (o.size / last.size) in 0.6..1.7 &&
                o.bounds.x - last.bounds.right <= 1.6 * size && o.bounds.x >= ln.bounds.x - 1
        }
        if (target == null) { val ln = TextLine(o); open.add(ln); lines.add(ln); continue }
        val prev = target.objs.last()
        if (o.bounds.x - prev.bounds.right > 0.2 * o.size && !target.text.endsWith(' ') && !o.text.startsWith(' ')) target.text += " "
        target.text += o.text
        target.objs.add(o)
        target.bounds = target.bounds.union(o.bounds)
    }
    val horizSet = horiz.toHashSet()
    for (o in objs) if (o !in horizSet) lines.add(TextLine(o))
    for (ln in lines) ln.text = ln.text.trimEnd()
    return lines.sortedWith(compareBy({ it.bounds.y }, { it.bounds.x }))
}

// ── fonts ───────────────────────────────────────────────────────────────────

internal fun PdfDoc.loadFont(spec: PdfFontSpec): Long {
    fontCache[spec.key]?.let { return it }
    var f = 0L
    if (spec.standard != null) f = Native.FPDFText_LoadStandardFont(doc, spec.standard)
    else if (spec.data != null) {
        val bytes = spec.data.invoke()
        f = NativeX.loadFont(doc, bytes, 2 /* TrueType */, 1)
        if (f == 0L) f = NativeX.loadFont(doc, bytes, 1 /* Type 1 / CFF */, 1)
    }
    if (f == 0L) throw IllegalStateException("That font could not be used in a PDF. Please pick another one.")
    fontCache[spec.key] = f
    return f
}

internal fun PdfDoc.makeText(font: Long, size: Double, text: String, rot: Affine, ox: Double, oy: Double, argbColor: Int, spec: PdfFontSpec): Long {
    val obj = Native.FPDFPageObj_CreateTextObj(doc, font, size.toFloat())
    if (obj == 0L) throw IllegalStateException("The text could not be created.")
    Native.FPDFText_SetText(obj, text)
    var m = rot
    if (spec.fakeItalic) m = Affine(1.0, 0.0, 0.21, 1.0, 0.0, 0.0).then(m)
    Native.FPDFPageObj_SetMatrix(obj, Affine(m.a, m.b, m.c, m.d, ox, oy).toFloats())
    val a = argbA(argbColor); val r = argbR(argbColor); val g = argbG(argbColor); val b = argbB(argbColor)
    Native.FPDFPageObj_SetFillColor(obj, r, g, b, a)
    if (spec.fakeBold) {
        Native.FPDFTextObj_SetTextRenderMode(obj, 2) // fill + stroke
        Native.FPDFPageObj_SetStrokeColor(obj, r, g, b, a)
        Native.FPDFPageObj_SetStrokeWidth(obj, (size * 0.035).toFloat())
    }
    return obj
}

// ── editing text ────────────────────────────────────────────────────────────

/**
 * Replaces the given lines with new text. Each new line goes on the baseline of the old line with the same number;
 * extra lines continue below with the same spacing.
 */
fun PdfDoc.replaceText(index: Int, lines: List<TextLine>, newLines: List<String>, font: PdfFontSpec, size: Double, argb: Int): TextEditResult =
    try { if (rewriteText(index, lines, newLines, font, size, argb)) TextEditResult.KeptOriginalFont else TextEditResult.Replaced }
    catch (_: UnsafeEditException) {
        // rewriting would have damaged other content on the page: cover the old text and write over it instead
        val cover = if (font.useOriginal) font.fallback ?: PdfFontSpec.HELVETICA else font
        coverAndWrite(index, lines, newLines, cover, size, argb)
        TextEditResult.Covered
    }

private fun normRot(m: Affine): Affine {
    val vs = sqrt(m.c * m.c + m.d * m.d)
    return if (vs > 0) Affine(m.a / vs, m.b / vs, m.c / vs, m.d / vs, 0.0, 0.0) else Affine.IDENTITY
}

private fun PdfDoc.rewriteText(index: Int, lines: List<TextLine>, newLines: List<String>, font0: PdfFontSpec, size: Double, argb: Int): Boolean =
    edit("Edit text", listOf(index)) {
        var font = font0
        val page = Native.FPDF_LoadPage(doc, index)
        val keep: List<SigItem>
        val result: Boolean
        try {
            val handles = lines.flatMap { it.objs }.map { Native.FPDFPage_GetObject(page, it.index) }
            keep = sig(page, handles.toHashSet())
            val first = lines[0].first
            val origins = lines.map { it.first.matrix.e to it.first.matrix.f }
            val rot = normRot(first.matrix)

            fun place(fontHandle: Long, spec: PdfFontSpec, r: Affine): List<Long> {
                val made = ArrayList<Long>()
                val up = Pt(r.c, r.d)
                var lead = size * 1.2
                if (origins.size > 1) {
                    val dx = origins[0].first - origins.last().first; val dy = origins[0].second - origins.last().second
                    lead = abs(dx * up.x + dy * up.y) / (origins.size - 1)
                    if (lead < size * 0.8) lead = size * 1.2
                }
                for ((i, ln) in newLines.withIndex()) {
                    if (ln.isEmpty()) continue
                    val (ox, oy) = if (i < origins.size) origins[i] else {
                        val k = i - origins.size + 1
                        (origins.last().first - up.x * lead * k) to (origins.last().second - up.y * lead * k)
                    }
                    val obj = makeText(fontHandle, size, ln, r, ox, oy, argb, spec)
                    Native.FPDFPage_InsertObject(page, obj)
                    made.add(obj)
                }
                return made
            }

            var original = font.useOriginal
            if (original) {
                val fh = Native.FPDFTextObj_GetFont(Native.FPDFPage_GetObject(page, first.index))
                val placed = if (fh == 0L) emptyList() else place(fh, font, rot)
                if (fh == 0L || !readsBack(page, placed, newLines)) {
                    for (h in placed) if (Native.FPDFPage_RemoveObject(page, h) != 0) Native.FPDFPageObj_Destroy(h)
                    original = false
                    font = font.fallback ?: PdfFontSpec.HELVETICA
                }
            }
            if (!original) {
                // a new font: keep the direction of the original text, but not its horizontal squeeze
                val r2 = if (abs(rot.b) < 0.01 && abs(rot.c) < 0.01) Affine(sign(rot.a), 0.0, 0.0, sign(rot.d), 0.0, 0.0) else rot
                place(loadFont(font), font, r2)
            }
            for (h in handles) if (Native.FPDFPage_RemoveObject(page, h) != 0) Native.FPDFPageObj_Destroy(h)
            Native.FPDFPage_GenerateContent(page)
            result = original
        } finally { Native.FPDF_ClosePage(page) }
        verify(index, keep, newLines)
        result
    }

/** The safe way to change text: paint over the old line in the page's own background colour, then write the new
 *  text on the same baselines. Nothing else on the page is rewritten. */
private fun PdfDoc.coverAndWrite(index: Int, lines: List<TextLine>, newLines: List<String>, font: PdfFontSpec, size: Double, argb: Int) =
    edit("Edit text", listOf(index)) {
        val g = geom(index)
        val boxes = lines.map { it.bounds.inflate(0.6) }
        val bg = boxes.map { sampleBackground(index, it) }
        val page = Native.FPDF_LoadPage(doc, index)
        try {
            for (i in boxes.indices) insertRect(page, g, boxes[i], bg[i])
            val f = loadFont(font)
            var rot = normRot(lines[0].first.matrix)
            if (abs(rot.b) < 0.01 && abs(rot.c) < 0.01) rot = Affine(sign(rot.a), 0.0, 0.0, sign(rot.d), 0.0, 0.0)
            val origins = lines.map { it.first.matrix.e to it.first.matrix.f }
            var lead = if (origins.size > 1) abs((origins[0].second - origins.last().second) * rot.d + (origins[0].first - origins.last().first) * rot.c) / (origins.size - 1) else size * 1.2
            if (lead < size * 0.8) lead = size * 1.2
            for ((i, ln) in newLines.withIndex()) {
                if (ln.isEmpty()) continue
                val (ox, oy) = if (i < origins.size) origins[i] else {
                    val k = i - origins.size + 1
                    (origins.last().first - rot.c * lead * k) to (origins.last().second - rot.d * lead * k)
                }
                Native.FPDFPage_InsertObject(page, makeText(f, size, ln, rot, ox, oy, argb, font))
            }
            Native.FPDFPage_GenerateContent(page)
        } finally { Native.FPDF_ClosePage(page) }
    }

/** The most common colour around the edge of an area (what the page looks like behind it). */
fun PdfDoc.sampleBackground(index: Int, area: VRect): Int {
    val g = geom(index)
    val scale = 2.0
    val outer = area.inflate(2.0)
    val x0 = max(0, (outer.x * scale).toInt()); val y0 = max(0, (outer.y * scale).toInt())
    val x1 = min((g.width * scale).toInt(), ceil(outer.right * scale).toInt()); val y1 = min((g.height * scale).toInt(), ceil(outer.bottom * scale).toInt())
    if (x1 - x0 < 2 || y1 - y0 < 2) return -1
    val bmp = renderBitmap(index, scale, x0, y0, x1 - x0, y1 - y0, annotations = false)
    val counts = HashMap<Int, Int>()
    fun add(x: Int, y: Int) { val c = bmp.getPixel(x, y) and 0x00F8F8F8 or 0xFF000000.toInt(); counts[c] = (counts[c] ?: 0) + 1 }
    for (x in 0 until bmp.width) { add(x, 0); add(x, bmp.height - 1) }
    for (y in 0 until bmp.height) { add(0, y); add(bmp.width - 1, y) }
    bmp.recycle()
    val best = counts.maxByOrNull { it.value }!!.key
    return if (best == 0xFFF8F8F8.toInt()) -1 else best or 0x00070707  // pure white stays pure white
}

// ── keeping the rest of the page safe ───────────────────────────────────────

internal data class SigItem(val kind: Int, val text: String, val l: Double, val b: Double, val r: Double, val t: Double)

/** A description of every object on the page except the ones being changed. */
internal fun sig(page: Long, exclude: Set<Long>): List<SigItem> {
    val items = ArrayList<SigItem>()
    val tp = Native.FPDFText_LoadPage(page)
    try {
        val o = DoubleArray(4)
        for (i in 0 until Native.FPDFPage_CountObjects(page)) {
            val obj = Native.FPDFPage_GetObject(page, i)
            if (obj in exclude) continue
            val kind = Native.FPDFPageObj_GetType(obj)
            Native.FPDFPageObj_GetBounds(obj, o)
            val text = if (kind == 1 && tp != 0L) NativeX.textObjGetText(obj, tp) else ""
            // spaces depend on the neighbours PDFium sees, so they are not part of the comparison
            items.add(SigItem(kind, text.filter { !it.isWhitespace() }, o[0], o[1], o[2], o[3]))
        }
    } finally { if (tp != 0L) Native.FPDFText_ClosePage(tp) }
    return items
}

/** What the last safety check found (for diagnostics). */
var lastVerifyProblem = ""; private set

/** Reloads the page from what was just written and checks that everything that should have stayed is still there
 *  (and the new text, if any). Throws so the edit is rolled back when it is not. */
internal fun PdfDoc.verify(index: Int, keep: List<SigItem>, newLines: List<String>? = null) {
    lastVerifyProblem = ""
    val page = Native.FPDF_LoadPage(doc, index)
    try {
        val now = sig(page, emptySet())
        val pool = now.groupBy { it.kind to it.text }.mapValues { it.value.toMutableList() }
        for (it in keep) {
            val cands = pool[it.kind to it.text]
            if (cands == null) { lastVerifyProblem = "missing $it"; throw UnsafeEditException(index) }
            val k = cands.indexOfFirst { c -> abs(c.l - it.l) < 1.5 && abs(c.b - it.b) < 1.5 && abs(c.r - it.r) < 1.5 && abs(c.t - it.t) < 1.5 }
            if (k < 0) { lastVerifyProblem = "moved $it"; throw UnsafeEditException(index) }
            cands.removeAt(k)
        }
        if (newLines != null) {
            val all = now.filter { it.kind == 1 }.joinToString("") { it.text }
            for (ln in newLines.filter { it.isNotBlank() })
                if (ln.filter { !it.isWhitespace() } !in all) { lastVerifyProblem = "new text not found: $ln"; throw UnsafeEditException(index) }
        }
    } finally { Native.FPDF_ClosePage(page) }
}

/** True when the new text objects read back as the text that was asked for (the font had the letters). */
private fun readsBack(page: Long, objs: List<Long>, lines: List<String>): Boolean {
    val want = lines.filter { it.isNotEmpty() }
    if (objs.size != want.size) return false
    val tp = Native.FPDFText_LoadPage(page)
    if (tp == 0L) return false
    try {
        val o = DoubleArray(4)
        for (i in objs.indices) {
            val got = NativeX.textObjGetText(objs[i], tp).replace(' ', ' ')
            if (got.replace(" ", "").trim() != want[i].replace(" ", "").trim()) return false
            if (Native.FPDFPageObj_GetBounds(objs[i], o) == 0 || (o[2] - o[0] < 0.1 && want[i].isNotBlank())) return false
        }
        return true
    } finally { Native.FPDFText_ClosePage(tp) }
}

/** Adds new text. (x, y) is the first baseline's start in view space. */
fun PdfDoc.addText(index: Int, x: Double, y: Double, lines: List<String>, font: PdfFontSpec, size: Double, argb: Int, lineHeight: Double) =
    edit("Add text", listOf(index)) {
        val g = geom(index)
        val page = Native.FPDF_LoadPage(doc, index)
        val keep: List<SigItem>
        try {
            keep = sig(page, emptySet())
            val f = loadFont(font)
            val r = g.rightDir; val u = g.upDir
            val rot = Affine(r.x, r.y, u.x, u.y, 0.0, 0.0)
            for ((i, ln) in lines.withIndex()) {
                if (ln.isEmpty()) continue
                val p = g.toPage(x, y + i * lineHeight)
                Native.FPDFPage_InsertObject(page, makeText(f, size, ln, rot, p.x, p.y, argb, font))
            }
            Native.FPDFPage_GenerateContent(page)
        } finally { Native.FPDF_ClosePage(page) }
        verify(index, keep, lines)
    }

/** Puts invisible text over words found by OCR so a scanned page can be searched, selected and copied. */
fun PdfDoc.addInvisibleText(index: Int, words: List<Pair<String, VRect>>, font: PdfFontSpec) = edit("Make page searchable", listOf(index)) {
    invisibleTextInto(index, words, font)
}

/** OCR text for several pages as one change (one undo step). */
fun PdfDoc.addInvisibleTextPages(pages: Map<Int, List<Pair<String, VRect>>>, font: PdfFontSpec) =
    edit("Make searchable", pages.keys) { for ((index, words) in pages) if (words.isNotEmpty()) invisibleTextInto(index, words, font) }

private fun PdfDoc.invisibleTextInto(index: Int, words: List<Pair<String, VRect>>, font: PdfFontSpec) {
    val g = geom(index)
    val page = Native.FPDF_LoadPage(doc, index)
    val keep: List<SigItem>
    try {
        keep = sig(page, emptySet())
        val f = loadFont(font)
        val r = g.rightDir; val u = g.upDir
        val rot = Affine(r.x, r.y, u.x, u.y, 0.0, 0.0)
        val o = DoubleArray(4)
        for ((text, box) in words) {
            if (text.isBlank() || box.w <= 0 || box.h <= 0) continue
            val size = box.h * 0.82
            val probe = makeText(f, size, text, rot, 0.0, 0.0, 0xFF000000.toInt(), font)
            Native.FPDFPageObj_GetBounds(probe, o)
            Native.FPDFPageObj_Destroy(probe)
            val w = g.toViewRect(o[0], o[1], o[2], o[3]).w
            val k = if (w > 0.01) box.w / w else 1.0
            val p = g.toPage(box.x, box.bottom - box.h * 0.2)
            // a trailing space, so copied and searched text has spaces between the words
            val obj = makeText(f, size, "$text ", Affine(r.x * k, r.y * k, u.x, u.y, 0.0, 0.0), p.x, p.y, 0xFF000000.toInt(), font)
            Native.FPDFTextObj_SetTextRenderMode(obj, 3) // invisible: searchable, not drawn
            Native.FPDFPage_InsertObject(page, obj)
        }
        Native.FPDFPage_GenerateContent(page)
    } finally { Native.FPDF_ClosePage(page) }
    verify(index, keep)
}

// ── shapes, pictures, moving ────────────────────────────────────────────────

/** A filled rectangle drawn into the page itself (white-out). It covers; it does not remove. */
fun PdfDoc.addRect(index: Int, rect: VRect, fillArgb: Int, label: String = "White-out") = edit(label, listOf(index)) {
    val g = geom(index)
    val page = Native.FPDF_LoadPage(doc, index)
    val keep: List<SigItem>
    try { keep = sig(page, emptySet()); insertRect(page, g, rect, fillArgb); Native.FPDFPage_GenerateContent(page) }
    finally { Native.FPDF_ClosePage(page) }
    verify(index, keep)
}

internal fun insertRect(page: Long, g: PageGeom, rect: VRect, argb: Int) {
    val p = g.toPageRect(rect)
    val obj = Native.FPDFPageObj_CreateNewRect(p[0].toFloat(), p[1].toFloat(), (p[2] - p[0]).toFloat(), (p[3] - p[1]).toFloat())
    Native.FPDFPageObj_SetFillColor(obj, argbR(argb), argbG(argb), argbB(argb), argbA(argb))
    Native.FPDFPath_SetDrawMode(obj, 1, 0)
    Native.FPDFPage_InsertObject(page, obj)
}

/** Adds a picture to the page, filling the view rect. */
fun PdfDoc.addImage(index: Int, rect: VRect, img: ImageData) = edit("Add picture", listOf(index)) {
    val g = geom(index)
    val page = Native.FPDF_LoadPage(doc, index)
    val keep: List<SigItem>
    try {
        keep = sig(page, emptySet())
        Native.FPDFPage_InsertObject(page, imageObject(page, g, rect, img))
        Native.FPDFPage_GenerateContent(page)
    } finally { Native.FPDF_ClosePage(page) }
    verify(index, keep)
}

fun PdfDoc.moveObjects(index: Int, objs: Collection<Int>, dx: Double, dy: Double) {
    try {
        edit(if (objs.size == 1) "Move" else "Move items", listOf(index)) {
            val g = geom(index)
            val d = g.viewToPage.applyVector(dx, dy)
            val page = Native.FPDF_LoadPage(doc, index)
            val keep: List<SigItem>
            try {
                val handles = objs.map { Native.FPDFPage_GetObject(page, it) }
                keep = sig(page, handles.toHashSet())
                for (h in handles) Native.FPDFPageObj_Transform(h, 1.0, 0.0, 0.0, 1.0, d.x, d.y)
                Native.FPDFPage_GenerateContent(page)
            } finally { Native.FPDF_ClosePage(page) }
            verify(index, keep)
        }
    } catch (_: UnsafeEditException) { throw IllegalStateException(CANT_MOVE) }
}

/** Stretches an object so its bounds go from one view rect to another. */
fun PdfDoc.resizeObject(index: Int, obj: Int, from: VRect, to: VRect) {
    if (from.w <= 0 || from.h <= 0) return
    try {
        edit("Resize", listOf(index)) {
            val g = geom(index)
            val sx = to.w / from.w; val sy = to.h / from.h
            val m = g.pageToView.then(Affine(sx, 0.0, 0.0, sy, to.x - from.x * sx, to.y - from.y * sy)).then(g.viewToPage)
            val page = Native.FPDF_LoadPage(doc, index)
            val keep: List<SigItem>
            try {
                val h = Native.FPDFPage_GetObject(page, obj)
                keep = sig(page, setOf(h))
                Native.FPDFPageObj_Transform(h, m.a, m.b, m.c, m.d, m.e, m.f)
                Native.FPDFPage_GenerateContent(page)
            } finally { Native.FPDF_ClosePage(page) }
            verify(index, keep)
        }
    } catch (_: UnsafeEditException) { throw IllegalStateException(CANT_MOVE) }
}

/** Deletes items. When removing them would disturb the rest of the page, they are covered with the page's background
 *  colour instead (returns false then). */
fun PdfDoc.deleteObjects(index: Int, objs: Collection<Int>): Boolean {
    try {
        edit(if (objs.size == 1) "Delete" else "Delete items", listOf(index)) {
            val page = Native.FPDF_LoadPage(doc, index)
            val keep: List<SigItem>
            try {
                val handles = objs.map { Native.FPDFPage_GetObject(page, it) }
                keep = sig(page, handles.toHashSet())
                for (h in handles) if (Native.FPDFPage_RemoveObject(page, h) != 0) Native.FPDFPageObj_Destroy(h)
                Native.FPDFPage_GenerateContent(page)
            } finally { Native.FPDF_ClosePage(page) }
            verify(index, keep)
        }
        return true
    } catch (_: UnsafeEditException) {
        val boxes = getObjects(index).filter { it.index in objs }.map { it.bounds.inflate(0.6) }
        edit(if (objs.size == 1) "Delete" else "Delete items", listOf(index)) {
            val g = geom(index)
            val colors = boxes.map { sampleBackground(index, it) }
            val page = Native.FPDF_LoadPage(doc, index)
            try { for (i in boxes.indices) insertRect(page, g, boxes[i], colors[i]); Native.FPDFPage_GenerateContent(page) }
            finally { Native.FPDF_ClosePage(page) }
        }
        return false
    }
}

// ── redaction ───────────────────────────────────────────────────────────────

/**
 * Removes everything under the areas for good: text characters, the covered parts of pictures, shapes and markups.
 * Then draws a box over each area. Throws [UnsafeEditException] (with nothing changed) when a page can't be rewritten
 * without losing other content; the app then offers [redactAsPicture] for those pages.
 */
fun PdfDoc.redact(areas: Map<Int, List<VRect>>, boxArgb: Int): RedactResult = edit("Redact", areas.keys.toList()) {
    val res = RedactResult()
    for ((index, rects) in areas) {
        if (rects.isEmpty()) continue
        val g = geom(index)
        val page = Native.FPDF_LoadPage(doc, index)
        val expect = try { redactPage(page, g, rects, boxArgb, res) } finally { Native.FPDF_ClosePage(page) }
        verify(index, expect)
        if (res.skipped > 0) throw UnsafeEditException(index)
    }
    res
}

/** For pages that can't be rewritten safely: the page becomes a picture with the areas blacked out in the picture
 *  itself, so nothing under them survives. Text on that page can no longer be selected afterwards. */
fun PdfDoc.redactAsPicture(areas: Map<Int, List<VRect>>, boxArgb: Int, dpi: Double = 200.0) = edit("Redact", areas.keys.toList()) {
    for ((index, rects) in areas) {
        val g = geom(index)
        val scale = dpi / 72
        val img = renderBitmap(index, scale, annotations = false, printing = true)
        val canvas = Canvas(img)
        val paint = Paint().apply { color = boxArgb or 0xFF000000.toInt() }
        for (r in rects) canvas.drawRect(floor(r.x * scale).toFloat(), floor(r.y * scale).toFloat(), ceil(r.right * scale).toFloat(), ceil(r.bottom * scale).toFloat(), paint)
        val page = Native.FPDF_LoadPage(doc, index)
        try {
            for (i in Native.FPDFPage_CountObjects(page) - 1 downTo 0) {
                val o = Native.FPDFPage_GetObject(page, i)
                if (Native.FPDFPage_RemoveObject(page, o) != 0) Native.FPDFPageObj_Destroy(o)
            }
            val o = DoubleArray(4)
            for (i in Native.FPDFPage_GetAnnotCount(page) - 1 downTo 0) {
                val an = Native.FPDFPage_GetAnnot(page, i)
                val hit = Native.FPDFAnnot_GetRect(an, o) != 0 && rects.any { it.intersects(g.toViewRect(o[0], o[3], o[2], o[1])) }
                Native.FPDFPage_CloseAnnot(an)
                if (hit) Native.FPDFPage_RemoveAnnot(page, i)
            }
            Native.FPDFPage_InsertObject(page, imageObject(page, g, VRect(0.0, 0.0, g.width, g.height), ImageData(img)))
            Native.FPDFPage_GenerateContent(page)
        } finally { Native.FPDF_ClosePage(page) }
        img.recycle()
    }
}

private fun PdfDoc.redactPage(page: Long, g: PageGeom, rects: List<VRect>, boxArgb: Int, res: RedactResult): List<SigItem> {
    fun hit(r: VRect) = rects.any { it.intersects(r) }
    fun covered(x: Double, y: Double) = rects.any { it.contains(x, y) }
    val o = DoubleArray(8)

    // 1. text, character by character
    val tp = Native.FPDFText_LoadPage(page)
    val byObj = LinkedHashMap<Long, MutableList<Pair<Int, Boolean>>>()
    for (i in 0 until Native.FPDFText_CountChars(tp)) {
        if (Native.FPDFText_IsGenerated(tp, i) == 1) continue
        val obj = Native.FPDFText_GetTextObject(tp, i)
        if (obj == 0L) continue
        var h = false
        if (Native.FPDFText_GetCharBox(tp, i, o) != 0) {   // left, right, bottom, top
            val vb = g.toViewRect(o[0], o[2], o[1], o[3])
            h = covered(vb.cx, vb.cy) || (vb.isEmpty && rects.any { it.intersects(vb.inflate(0.5)) })
        }
        byObj.getOrPut(obj) { ArrayList() }.add(i to h)
    }
    val nObj = Native.FPDFPage_CountObjects(page)
    val topLevel = (0 until nObj).map { Native.FPDFPage_GetObject(page, it) }.toHashSet()

    val remove = ArrayList<Long>(); val add = ArrayList<Long>()
    for ((obj, chars) in byObj) {
        if (chars.none { it.second }) continue
        if (obj !in topLevel) { res.skipped++; continue }
        res.textRemoved += chars.count { it.second }
        // keep the runs of characters that were not hit, each as its own text object at its own origin
        val font = Native.FPDFTextObj_GetFont(obj)
        Native.FPDFTextObj_GetFontSize(obj, o); val fs = o[0].toFloat()
        Native.FPDFPageObj_GetMatrix(obj, o); val fm = Affine.of(o)
        Native.FPDFPageObj_GetFillColor(obj, o); val cr = o[0].toInt(); val cg = o[1].toInt(); val cb = o[2].toInt(); val ca = o[3].toInt()
        val mode = Native.FPDFTextObj_GetTextRenderMode(obj)
        val run = StringBuilder(); var runStart = -1
        fun flush() {
            if (run.isNotBlank() && runStart >= 0) {
                val oo = DoubleArray(2)
                Native.FPDFText_GetCharOrigin(tp, runStart, oo)
                val nobj = Native.FPDFPageObj_CreateTextObj(doc, font, fs)
                Native.FPDFText_SetText(nobj, run.toString())
                Native.FPDFPageObj_SetMatrix(nobj, Affine(fm.a, fm.b, fm.c, fm.d, oo[0], oo[1]).toFloats())
                Native.FPDFPageObj_SetFillColor(nobj, cr, cg, cb, ca)
                Native.FPDFTextObj_SetTextRenderMode(nobj, mode)
                add.add(nobj)
            }
            run.clear(); runStart = -1
        }
        for ((ch, h) in chars) {
            if (h) { flush(); continue }
            val u = Native.FPDFText_GetUnicode(tp, ch)
            // each kept word goes back at its own position, so spacing set by the PDF (kerning, justification) is kept
            if (u == ' '.code || u == 0xA0) { flush(); continue }
            if (runStart < 0) runStart = ch
            run.append(if (u in 1..0xFFFF) u.toChar() else ' ')
        }
        flush()
        remove.add(obj)
    }
    Native.FPDFText_ClosePage(tp)

    // 2. pictures, shapes and shadings
    for (i in 0 until nObj) {
        val obj = Native.FPDFPage_GetObject(page, i)
        val type = Native.FPDFPageObj_GetType(obj)
        if (type == 1 || obj in remove) continue
        if (Native.FPDFPageObj_GetBounds(obj, o) == 0) continue
        val vb = g.toViewRect(o[0], o[1], o[2], o[3])
        if (!hit(vb)) continue
        val inside = rects.any { vb.inside(it) }
        if (type == 3) {
            if (inside) { remove.add(obj); res.imagesCleared++ }
            else if (clearImageParts(page, obj, g, rects)) res.imagesCleared++
        } else if (inside) { remove.add(obj); if (type == 2 || type == 4) res.shapesRemoved++ }
        else if (type == 5) res.skipped++
    }
    val changed = remove.toHashSet()
    for (i in 0 until nObj) {
        val ob = Native.FPDFPage_GetObject(page, i)
        if (Native.FPDFPageObj_GetType(ob) == 3 && ob !in changed && Native.FPDFPageObj_GetBounds(ob, o) != 0 &&
            rects.any { it.intersects(g.toViewRect(o[0], o[1], o[2], o[3])) }) changed.add(ob)
    }
    val keep = sig(page, changed)
    for (h in remove) if (Native.FPDFPage_RemoveObject(page, h) != 0) Native.FPDFPageObj_Destroy(h)
    for (h in add) Native.FPDFPage_InsertObject(page, h)

    // 3. markups over the area
    for (i in Native.FPDFPage_GetAnnotCount(page) - 1 downTo 0) {
        val an = Native.FPDFPage_GetAnnot(page, i)
        val h = Native.FPDFAnnot_GetRect(an, o) != 0 && hit(g.toViewRect(o[0], o[3], o[2], o[1]))
        val sub = Native.FPDFAnnot_GetSubtype(an)
        Native.FPDFPage_CloseAnnot(an)
        if (h && sub != 20 /* keep form fields' structure */) { Native.FPDFPage_RemoveAnnot(page, i); res.markupsRemoved++ }
    }

    // 4. the boxes
    for (r in rects) insertRect(page, g, r, boxArgb)
    Native.FPDFPage_GenerateContent(page)
    return keep
}

/** Paints over the covered pixels of a picture (the pixels are replaced, not hidden). */
private fun clearImageParts(page: Long, obj: Long, g: PageGeom, rects: List<VRect>): Boolean {
    val bmp = Native.FPDFImageObj_GetBitmap(obj)
    if (bmp == 0L) return false
    try {
        val w = Native.FPDFBitmap_GetWidth(bmp); val h = Native.FPDFBitmap_GetHeight(bmp); val stride = Native.FPDFBitmap_GetStride(bmp)
        val bpp = when (Native.FPDFBitmap_GetFormat(bmp)) { 1 -> 1; 2 -> 3; else -> 4 }
        val buf = NativeX.bitmapGetPixels(bmp)
        val o = DoubleArray(6)
        Native.FPDFPageObj_GetMatrix(obj, o)
        val inv = Affine.of(o).inverse()
        var any = false
        for (r in rects) {
            // the area's corners in the picture's own unit square
            val pts = listOf(Pt(r.x, r.y), Pt(r.right, r.y), Pt(r.x, r.bottom), Pt(r.right, r.bottom)).map { v -> val p = g.toPage(v.x, v.y); inv.apply(p.x, p.y) }
            val x0 = floor(pts.minOf { it.x } * w).toInt().coerceIn(0, w); val x1 = ceil(pts.maxOf { it.x } * w).toInt().coerceIn(0, w)
            val y0 = floor((1 - pts.maxOf { it.y }) * h).toInt().coerceIn(0, h); val y1 = ceil((1 - pts.minOf { it.y }) * h).toInt().coerceIn(0, h)
            for (y in y0 until y1) for (x in x0 until x1) {
                val i = y * stride + x * bpp
                for (k in 0 until min(bpp, 3)) buf[i + k] = 0
                if (bpp == 4) buf[i + 3] = 255.toByte()
                any = true
            }
        }
        if (!any) return false
        NativeX.bitmapSetPixels(bmp, buf)
        return Native.FPDFImageObj_SetBitmap(longArrayOf(page), obj, bmp) != 0
    } finally { Native.FPDFBitmap_Destroy(bmp) }
}
