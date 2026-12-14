package com.dorlo.pdfmarkuppro.ui

import com.dorlo.pdfmarkuppro.pdf.ObjKind
import com.dorlo.pdfmarkuppro.pdf.PdfDoc
import com.dorlo.pdfmarkuppro.pdf.TextLine
import com.dorlo.pdfmarkuppro.pdf.VRect
import com.dorlo.pdfmarkuppro.pdf.getObjects
import com.dorlo.pdfmarkuppro.pdf.getTextLines
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** A piece of reflowed content. */
sealed class FlowBlock {
    abstract val page: Int
    data class Heading(override val page: Int, val text: String, val level: Int) : FlowBlock()
    data class Para(override val page: Int, val text: String, val bold: Boolean, val italic: Boolean, val small: Boolean) : FlowBlock()
    data class Item(override val page: Int, val marker: String, val text: String) : FlowBlock()
    data class Picture(override val page: Int, val rect: VRect) : FlowBlock()
    /** Lines that sit side by side in two or more rows, with their columns lined up; empty cells are "". */
    data class Table(override val page: Int, val rows: List<List<String>>, val widths: List<Double>) : FlowBlock()
    data class PageMark(override val page: Int) : FlowBlock()
}

/**
 * Turns the PDF's positioned text into reading order: lines are grouped into paragraphs by spacing and indentation,
 * larger or bold short lines become headings, bullets and numbers become list items, and pictures are kept in place.
 * Running headers, footers and page numbers that repeat on most pages are left out.
 */
object Reflow {
    private val bullet = Regex("^\\s*([•◦▪▫●○■□‣⁃–—\\-*·]|\\(?\\d{1,3}[.)]|\\(?[a-zA-Z][.)]|[ivxIVX]{1,4}[.)])\\s+")

    fun build(doc: PdfDoc, onProgress: (Int) -> Unit = {}): List<FlowBlock> {
        val n = doc.pageCount
        val pages = ArrayList<List<TextLine>>()
        val pics = ArrayList<List<VRect>>()
        for (p in 0 until n) {
            val g = doc.geom(p)
            val objs = runCatching { doc.getObjects(p) }.getOrDefault(emptyList())
            var lines = runCatching { doc.getTextLines(p, ocrFallback = true) }.getOrDefault(emptyList())
            val figs = figures(objs.filter { it.kind == ObjKind.Path || it.kind == ObjKind.Shading }.map { it.bounds }, lines, g.width, g.height)
            // text inside a chart or diagram (axis labels, callouts) stays with the picture
            val inFig = lines.filter { l -> figs.any { f -> f.contains(l.bounds.cx, l.bounds.cy) } }.toSet()
            lines = lines.filter { it !in inFig }
            pages.add(lines)
            val imgs = objs.filter { it.kind == ObjKind.Image && it.bounds.w > 60 && it.bounds.h > 40 && it.bounds.w * it.bounds.h < g.width * g.height * 0.85 }.map { it.bounds }
            pics.add((imgs.filter { i -> figs.none { it.intersects(i) } } + figs))
            onProgress(p)
        }

        // the body size: the size most characters are set in
        val sizeChars = HashMap<Int, Int>()
        for (ls in pages) for (l in ls) { val k = (l.size * 2).roundToInt(); sizeChars[k] = (sizeChars[k] ?: 0) + l.text.length }
        val body = (sizeChars.maxByOrNull { it.value }?.key ?: 22) / 2.0

        // repeated headers / footers / page numbers
        val edgeCount = HashMap<String, Int>()
        fun edgeKey(l: TextLine) = l.text.replace(Regex("\\d+"), "#").trim().lowercase()
        for ((p, ls) in pages.withIndex()) {
            val h = doc.geom(p).height
            for (l in ls) if (l.bounds.y < h * 0.08 || l.bounds.bottom > h * 0.92) edgeKey(l).let { edgeCount[it] = (edgeCount[it] ?: 0) + 1 }
        }
        fun isFurniture(p: Int, l: TextLine): Boolean {
            val h = doc.geom(p).height
            if (l.bounds.y >= h * 0.08 && l.bounds.bottom <= h * 0.92) return false
            if (Regex("^(page\\s*)?\\d+(\\s*(of|/)\\s*\\d+)?$", RegexOption.IGNORE_CASE).matches(l.text.trim())) return true
            return n >= 3 && (edgeCount[edgeKey(l)] ?: 0) >= max(2, n / 2)
        }

        val out = ArrayList<FlowBlock>()
        for ((p, ls0) in pages.withIndex()) {
            out.add(FlowBlock.PageMark(p))
            val w = doc.geom(p).width
            val ls = order(ls0.filter { !isFurniture(p, it) }, w)
            val picsLeft = pics[p].sortedBy { it.y }.toMutableList()
            var para: StringBuilder? = null
            var paraLine: TextLine? = null
            var paraBold = false; var paraItalic = false; var paraSmall = false
            var item: Pair<String, StringBuilder>? = null
            fun flush() {
                para?.let { if (it.isNotBlank()) out.add(FlowBlock.Para(p, it.toString().trim(), paraBold, paraItalic, paraSmall)) }
                item?.let { out.add(FlowBlock.Item(p, it.first, it.second.toString().trim())) }
                para = null; item = null; paraLine = null
            }
            val wideRight = ls.filter { it.size <= body * 1.1 }.map { it.bounds.right }.sorted().let { r -> if (r.isEmpty()) w else r[(r.size * 0.9).toInt().coerceAtMost(r.size - 1)] }
            fun join(sb: StringBuilder, t: String) {
                if (sb.isEmpty()) { sb.append(t); return }
                // a line that stops well short of the right margin ends there (addresses, lists of names, verse)
                val prev = paraLine
                if (prev != null && prev.bounds.right < prev.bounds.x + (wideRight - prev.bounds.x) * 0.72) { sb.append('\n').append(t); return }
                if (sb.endsWith("-") && sb.length > 1 && sb[sb.length - 2].isLetter() && t.firstOrNull()?.isLowerCase() == true) { sb.setLength(sb.length - 1); sb.append(t) }
                else sb.append(' ').append(t)
            }
            // lines side by side on the same row (table cells): runs of such rows become one table
            val bands = ArrayList<MutableList<TextLine>>()
            for (l in ls) {
                val last = bands.lastOrNull()
                if (last != null && last.any { o -> overlapY(o, l) }) last.add(l) else bands.add(mutableListOf(l))
            }
            val seq = ArrayList<Any>()
            var bi = 0
            while (bi < bands.size) {
                var bj = bi
                while (bj < bands.size && bands[bj].size >= 2) bj++
                if (bj - bi >= 2) { seq.add(bands.subList(bi, bj).map { r -> r.sortedBy { it.bounds.x } }); bi = bj; continue }
                if (bj == bi) bj = bi + 1
                for (k in bi until bj) seq.addAll(bands[k].sortedBy { it.bounds.x })
                bi = bj
            }
            for (any in seq) {
                if (any is List<*>) {
                    @Suppress("UNCHECKED_CAST") val rows = any as List<List<TextLine>>
                    while (picsLeft.isNotEmpty() && picsLeft[0].y < rows[0][0].bounds.y) { flush(); out.add(FlowBlock.Picture(p, picsLeft.removeAt(0))) }
                    flush()
                    out.add(table(p, rows))
                    continue
                }
                val l = any as TextLine
                while (picsLeft.isNotEmpty() && picsLeft[0].y < l.bounds.y) { flush(); out.add(FlowBlock.Picture(p, picsLeft.removeAt(0))) }
                val t = l.text.trim()
                if (t.isEmpty()) continue
                val ratio = l.size / body
                val headingLike = (ratio >= 1.18 || (l.bold && ratio >= 0.98 && t.length < 90 && !t.endsWith('.') && !t.endsWith(','))) && t.length < 140
                if (headingLike) {
                    val prev = out.lastOrNull()
                    // a heading that wraps onto a second line
                    if (para == null && item == null && prev is FlowBlock.Heading && prev.page == p && paraLine != null && abs(paraLine!!.size - l.size) < 0.6 && l.bounds.y - paraLine!!.bounds.bottom < l.size) {
                        out[out.size - 1] = prev.copy(text = prev.text + " " + t); paraLine = l; continue
                    }
                    flush()
                    out.add(FlowBlock.Heading(p, t, when { ratio >= 1.7 -> 1; ratio >= 1.35 -> 2; else -> 3 }))
                    paraLine = l
                    continue
                }
                val m = bullet.find(t)
                if (m != null && t.length > m.value.length) {
                    flush()
                    item = m.groupValues[1] to StringBuilder(t.substring(m.value.length))
                    paraLine = l
                    continue
                }
                val last = paraLine
                val gap = if (last != null) l.bounds.y - last.bounds.bottom else Double.MAX_VALUE
                val sameStyle = last != null && abs(last.size - l.size) < max(0.8, l.size * 0.1)
                val indentNew = last != null && l.bounds.x - last.bounds.x > l.size * 1.2 && last.bounds.right < w * 0.75
                val shortPrev = last != null && last.bounds.right < (last.bounds.x + (w - last.bounds.x) * 0.6) && last.text.trimEnd().lastOrNull() in listOf('.', ':', '!', '?')
                val continues = last != null && sameStyle && gap < l.size * 0.9 && gap > -l.size && !indentNew && !shortPrev
                if (item != null && continues) { join(item!!.second, t); paraLine = l; continue }
                if (para != null && continues) { join(para!!, t); paraLine = l; continue }
                flush()
                para = StringBuilder(t); paraLine = l
                paraBold = l.bold; paraItalic = l.italic; paraSmall = ratio < 0.85
            }
            flush()
            for (r in picsLeft) out.add(FlowBlock.Picture(p, r))
        }
        return out
    }

    /**
     * Areas drawn with many shapes (charts, diagrams): groups of overlapping line art, plus the short text labels
     * right around them. Thin page-wide rules and simple boxes around text are not figures.
     */
    private fun figures(paths: List<VRect>, lines: List<TextLine>, pw: Double, ph: Double): List<VRect> {
        val shapes = paths.filter { !it.isEmpty || it.w > 4 || it.h > 4 }
            .filter { !(it.w > pw * 0.6 && it.h < 3) && !(it.h > ph * 0.6 && it.w < 3) && !(it.w > pw * 0.9 && it.h > ph * 0.9) }
        val groups = ArrayList<Pair<VRect, Int>>()
        for (r0 in shapes) {
            var r = VRect(r0.x, r0.y, maxOf(r0.w, 0.5), maxOf(r0.h, 0.5)); var count = 1
            var merged = true
            while (merged) {
                merged = false
                val it = groups.iterator()
                while (it.hasNext()) { val (g, c) = it.next(); if (g.inflate(6.0).intersects(r)) { r = r.union(g); count += c; it.remove(); merged = true } }
            }
            groups.add(r to count)
        }
        val out = ArrayList<VRect>()
        for ((g, c) in groups) {
            if (g.w < 60 || g.h < 40 || c < 3) continue
            // a box with ordinary paragraphs inside is a frame, not a figure
            val inside = lines.filter { g.contains(it.bounds.cx, it.bounds.cy) }
            if (inside.isNotEmpty() && inside.count { it.text.length > 40 } > inside.size / 2) continue
            var f = g
            for (l in lines) if (l.text.length <= 30 && f.inflate(28.0).contains(l.bounds.cx, l.bounds.cy)) f = f.union(l.bounds)
            out.add(f.inflate(2.0))
        }
        return out
    }

    /** Chart and diagram areas on a page, with their labels: Excel leaves these out. */
    fun figureAreas(doc: PdfDoc, p: Int): List<VRect> = runCatching {
        val g = doc.geom(p)
        val objs = doc.getObjects(p)
        val lines = doc.getTextLines(p, ocrFallback = true)
        figures(objs.filter { it.kind == ObjKind.Path || it.kind == ObjKind.Shading }.map { it.bounds }, lines, g.width, g.height)
    }.getOrDefault(emptyList())

    private fun overlapY(a: TextLine, b: TextLine): Boolean {
        val o = minOf(a.bounds.bottom, b.bounds.bottom) - maxOf(a.bounds.y, b.bounds.y)
        return o > 0.5 * minOf(a.bounds.h, b.bounds.h)
    }

    /** Columns are the x ranges the cells cover, merged where they overlap; a cell goes to the column it starts in. */
    private fun table(page: Int, rows: List<List<TextLine>>): FlowBlock.Table {
        val spans = rows.flatten().map { it.bounds.x to it.bounds.right }.sortedBy { it.first }
        val cols = ArrayList<Pair<Double, Double>>()
        for ((x0, x1) in spans) {
            val c = cols.lastOrNull()
            if (c != null && x0 < c.second) cols[cols.size - 1] = c.first to max(c.second, x1) else cols.add(x0 to x1)
        }
        val maxCells = rows.maxOf { it.size }
        if (cols.size < maxCells) {
            // a wide cell bridged two columns: fall back to cells in order
            return FlowBlock.Table(page, rows.map { r -> List(maxCells) { i -> r.getOrNull(i)?.text?.trim().orEmpty() } }, List(maxCells) { 1.0 })
        }
        val out = rows.map { r ->
            val cells = MutableList(cols.size) { "" }
            for (l in r) {
                val i = cols.indexOfLast { it.first <= l.bounds.cx }.coerceAtLeast(0)
                cells[i] = if (cells[i].isEmpty()) l.text.trim() else cells[i] + " " + l.text.trim()
            }
            cells
        }
        val widths = cols.mapIndexed { i, c -> ((cols.getOrNull(i + 1)?.first ?: c.second) - c.first).coerceAtLeast(1.0) }
        return FlowBlock.Table(page, out, widths)
    }

    /** Reading order: two-column pages are read left column first. */
    private fun order(ls: List<TextLine>, pageW: Double): List<TextLine> {
        if (ls.size < 8) return ls.sortedWith(compareBy({ it.bounds.y }, { it.bounds.x }))
        val mid = pageW / 2
        val left = ls.filter { it.bounds.right < mid + 4 }
        val right = ls.filter { it.bounds.x > mid - 4 }
        val spanning = ls.filter { it.bounds.x < mid - 4 && it.bounds.right > mid + 4 }
        // short cells side by side are a table, not columns of text
        fun prose(xs: List<TextLine>) = xs.map { it.text.length }.sorted().let { it.isNotEmpty() && it[it.size / 2] >= 20 }
        val twoCol = left.size >= 4 && right.size >= 4 && spanning.size < ls.size * 0.2 && prose(left) && prose(right)
        if (!twoCol) return ls.sortedWith(compareBy({ it.bounds.y }, { it.bounds.x }))
        // spanning lines (titles) above the columns come first, the rest in column order
        val colTop = (left + right).minOf { it.bounds.y }
        val above = spanning.filter { it.bounds.y < colTop }.sortedBy { it.bounds.y }
        val below = spanning.filter { it.bounds.y >= colTop }.sortedBy { it.bounds.y }
        return above + left.sortedBy { it.bounds.y } + right.sortedBy { it.bounds.y } + below
    }
}
