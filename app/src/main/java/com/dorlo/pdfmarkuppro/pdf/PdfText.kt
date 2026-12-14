package com.dorlo.pdfmarkuppro.pdf

import kotlin.math.max
import kotlin.math.min

class CharInfo(
    val c: Char,
    val box: VRect,          // view space, loose box (full line height)
    val ox: Double, val oy: Double, // origin, view space
    val size: Double,        // font size as seen
    val generated: Boolean,  // a space or line break PDFium inserted
    val obj: Int,            // index of the page object that drew it, -1 if inside a group
    val font: String,
    val argb: Int,
    val weight: Int,
    val italic: Boolean,
)

class PageText(val chars: List<CharInfo>, val text: String)   // one char of text per CharInfo, line breaks as '\n'

class SearchHit(val page: Int, val start: Int, val length: Int, val rects: List<VRect>, val context: String)

fun PdfDoc.getText(index: Int): PageText = synchronized(Pdfium.lock) {
    textCache[index]?.let { return it }
    val g = geom(index)
    val pt = withPage(index) { page -> readText(page, g) }
    textCache[index] = pt
    pt
}

private fun readText(page: Long, g: PageGeom): PageText {
    val tp = Native.FPDFText_LoadPage(page)
    if (tp == 0L) return PageText(emptyList(), "")
    try {
        val objIndex = HashMap<Long, Int>()
        val nObj = Native.FPDFPage_CountObjects(page)
        for (i in 0 until nObj) objIndex[Native.FPDFPage_GetObject(page, i)] = i
        val n = Native.FPDFText_CountChars(tp)
        val chars = ArrayList<CharInfo>(n)
        val sb = StringBuilder(n)
        val o = DoubleArray(4)
        val flags = IntArray(1)
        var lastFont = ""; var lastObj = -1L; var lastItalic = false
        for (i in 0 until n) {
            val u = Native.FPDFText_GetUnicode(tp, i)
            var c = if (u == 0 || u > 0xFFFF || u < 0) ' ' else u.toChar()
            if (c == '\r') c = '\n' else if (c == ' ') c = ' '
            val generated = Native.FPDFText_IsGenerated(tp, i) == 1
            // loose box: FS_RECTF {left, top, right, bottom}
            val box = if (Native.FPDFText_GetLooseCharBox(tp, i, o) != 0) g.toViewRect(o[0], o[3], o[2], o[1]) else VRect.EMPTY
            var ox = 0.0; var oy = 0.0
            if (Native.FPDFText_GetCharOrigin(tp, i, o) != 0) { val v = g.toView(o[0], o[1]); ox = v.x; oy = v.y }
            val size = Native.FPDFText_GetFontSize(tp, i)
            val obj = Native.FPDFText_GetTextObject(tp, i)
            if (obj != lastObj) {
                lastFont = NativeX.textGetFontInfo(tp, i, flags)
                lastItalic = (flags[0] and 64) != 0
                lastObj = obj
            }
            val weight = Native.FPDFText_GetFontWeight(tp, i)
            val color = if (Native.FPDFText_GetFillColor(tp, i, o) != 0) argb(o[3].toInt(), o[0].toInt(), o[1].toInt(), o[2].toInt()) else 0xFF000000.toInt()
            chars.add(CharInfo(c, box, ox, oy, size, generated, if (obj != 0L) objIndex[obj] ?: -1 else -1, lastFont, color, weight, lastItalic))
            sb.append(c)
        }
        return PageText(chars, sb.toString())
    } finally { Native.FPDFText_ClosePage(tp) }
}

/** The character under a point (view space), or −1. tolerance in points. */
fun PdfDoc.charAt(page: Int, x: Double, y: Double, tolerance: Double = 0.0): Int {
    val t = getText(page)
    var best = -1; var bestD = Double.MAX_VALUE
    for ((i, c) in t.chars.withIndex()) {
        if (c.box.isEmpty) continue
        if (c.box.contains(x, y)) return i
        if (tolerance <= 0) continue
        val dx = if (x < c.box.x) c.box.x - x else if (x > c.box.right) x - c.box.right else 0.0
        val dy = if (y < c.box.y) c.box.y - y else if (y > c.box.bottom) y - c.box.bottom else 0.0
        val d = dx * dx + dy * dy
        if (d < bestD && d <= tolerance * tolerance) { bestD = d; best = i }
    }
    return best
}

/** Rectangles covering chars start..end (inclusive), merged per line. */
fun PdfDoc.rangeRects(page: Int, start0: Int, end0: Int): List<VRect> {
    val t = getText(page)
    val list = ArrayList<VRect>()
    var start = min(start0, end0); var end = max(start0, end0)
    start = max(0, start); end = min(t.chars.size - 1, end)
    var cur: VRect? = null
    for (i in start..end) {
        val c = t.chars[i]
        if (c.box.isEmpty || c.c == '\n') continue
        val r = cur
        cur = if (r != null && sameLine(r, c.box)) r.union(c.box) else { if (r != null) list.add(r); c.box }
    }
    cur?.let { list.add(it) }
    return list
}

private fun sameLine(a: VRect, b: VRect): Boolean {
    val overlap = min(a.bottom, b.bottom) - max(a.y, b.y)
    return overlap > 0.5 * min(a.h, b.h) && b.x >= a.x - 2 && b.x - a.right < max(a.h, b.h) * 3
}

fun PdfDoc.rangeText(page: Int, start0: Int, end0: Int): String {
    val t = getText(page)
    val start = max(0, min(start0, end0)); val end = min(t.chars.size - 1, max(start0, end0))
    if (end < start) return ""
    return t.text.substring(start, end + 1)
}

/** Word boundaries around a char (letters, digits and a few joiners). */
fun PdfDoc.wordAt(page: Int, index: Int): IntRange {
    val t = getText(page).text
    if (index !in t.indices) return IntRange.EMPTY
    fun isWord(ch: Char) = ch.isLetterOrDigit() || ch == '\'' || ch == '-' || ch == '_' || ch == '@' || ch == '.'
    if (!isWord(t[index])) return index..index
    var s = index; var e = index
    while (s > 0 && isWord(t[s - 1])) s--
    while (e < t.length - 1 && isWord(t[e + 1])) e++
    while (e > s && (t[e] == '.' || t[e] == '-')) e--
    return s..e
}

/** Finds text on every page. Line breaks in the PDF count as spaces. */
fun PdfDoc.search(query: String, matchCase: Boolean = false, wholeWord: Boolean = false, regex: Boolean = false, maxHits: Int = 5000,
                  pages: IntRange = 0 until pageCount): List<SearchHit> {
    val hits = ArrayList<SearchHit>()
    if (query.isBlank()) return hits
    var pattern = if (regex) query else Regex.escape(query.trim()).replace(" ", "\\E\\s+\\Q")
    if (wholeWord) pattern = "(?<![\\p{L}\\p{N}])$pattern(?![\\p{L}\\p{N}])"
    val re = try { Regex(pattern, if (matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)) } catch (_: Exception) { return hits }
    for (p in pages) {
        if (hits.size >= maxHits) break
        val flat = getText(p).text.replace('\n', ' ')
        for (m in re.findAll(flat)) {
            val len = m.range.last - m.range.first + 1
            if (len <= 0) continue
            val s = max(0, m.range.first - 30); val e = min(flat.length, m.range.last + 31)
            val ctx = (if (s > 0) "…" else "") + flat.substring(s, e).trim() + (if (e < flat.length) "…" else "")
            hits.add(SearchHit(p, m.range.first, len, rangeRects(p, m.range.first, m.range.last), ctx))
            if (hits.size >= maxHits) break
        }
    }
    return hits
}

/** All the characters each font is used for on the given pages: decides whether an edit can keep the PDF's own font. */
fun PdfDoc.charsByFont(pages: Iterable<Int>): Map<String, Set<Char>> {
    val map = HashMap<String, HashSet<Char>>()
    for (p in pages) for (c in getText(p).chars) {
        if (c.generated || c.font.isEmpty()) continue
        map.getOrPut(c.font.lowercase()) { HashSet() }.add(c.c)
    }
    return map
}
