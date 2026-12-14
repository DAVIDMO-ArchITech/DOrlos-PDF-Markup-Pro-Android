package com.dorlo.pdfmarkuppro.ui

import android.graphics.Bitmap
import com.dorlo.pdfmarkuppro.pdf.PdfDoc
import com.dorlo.pdfmarkuppro.pdf.VRect
import com.dorlo.pdfmarkuppro.pdf.getText
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Converts a PDF into an editable Word document (.docx) or a spreadsheet (.xlsx), written directly as Office Open XML.
 * Both work from the PDF's text, so a scanned PDF needs OCR first.
 */
object Convert {

    // ── Word ────────────────────────────────────────────────────────────────

    /**
     * Headings, paragraphs, lists and pictures in reading order (the same analysis as Flow mode), one Word page
     * break per PDF page. Pictures and charts are copied in as images.
     */
    fun toDocx(doc: PdfDoc, title: String, out: OutputStream, onProgress: (Int) -> Unit = {}): Int {
        val blocks = Reflow.build(doc, onProgress)
        val body = StringBuilder()
        val media = ArrayList<ByteArray>()
        var firstPage = true
        var paragraphs = 0
        for (b in blocks) when (b) {
            is FlowBlock.PageMark -> { if (!firstPage) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>"); firstPage = false }
            is FlowBlock.Heading -> { body.append(para(b.text, style = "Heading${b.level}")); paragraphs++ }
            is FlowBlock.Para -> { body.append(para(b.text, bold = b.bold, italic = b.italic, small = b.small)); paragraphs++ }
            is FlowBlock.Item -> { body.append(para(b.marker + "\t" + b.text, style = "ListParagraph")); paragraphs++ }
            is FlowBlock.Table -> { body.append(table(b)); paragraphs += b.rows.size }
            is FlowBlock.Picture -> {
                val png = picture(doc, b.page, b.rect) ?: continue
                media.add(png)
                val n = media.size
                // fit inside the 6.5 inch text width, keeping the PDF's size when it's smaller
                var wPt = b.rect.w; var hPt = b.rect.h
                if (wPt > 468.0) { hPt *= 468.0 / wPt; wPt = 468.0 }
                body.append(image(n, emu(wPt), emu(hPt)))
            }
        }
        if (paragraphs == 0 && media.isEmpty()) return 0
        val zip = ZipOutputStream(out)
        fun put(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
        put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/></Types>""")
        put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>""")
        put("docProps/core.xml", core(title))
        val rels = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rIdStyles" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        for (i in 1..media.size) rels.append("<Relationship Id=\"rIdImg$i\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image$i.png\"/>")
        rels.append("</Relationships>")
        put("word/_rels/document.xml.rels", rels.toString())
        put("word/styles.xml", STYLES)
        put("word/document.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><w:body>$body<w:sectPr><w:pgSz w:w="12240" w:h="15840"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="720" w:footer="720" w:gutter="0"/></w:sectPr></w:body></w:document>""")
        for ((i, png) in media.withIndex()) { zip.putNextEntry(ZipEntry("word/media/image${i + 1}.png")); zip.write(png); zip.closeEntry() }
        zip.finish()
        return paragraphs
    }

    /** A bordered Word table; column widths follow the PDF's, across the 6.5 inch text width. */
    private fun table(t: FlowBlock.Table): String {
        val total = t.widths.sum()
        val tw = t.widths.map { max(400, (it / total * 9360).roundToInt()) }
        val line = "w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"A0A0A0\""
        val sb = StringBuilder("<w:tbl><w:tblPr><w:tblW w:w=\"${tw.sum()}\" w:type=\"dxa\"/><w:tblBorders>")
        for (e in listOf("top", "left", "bottom", "right", "insideH", "insideV")) sb.append("<w:$e $line/>")
        sb.append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:left w:w=\"80\" w:type=\"dxa\"/><w:right w:w=\"80\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>")
        for (w in tw) sb.append("<w:gridCol w:w=\"$w\"/>")
        sb.append("</w:tblGrid>")
        for ((ri, r) in t.rows.withIndex()) {
            sb.append("<w:tr>")
            for ((ci, c) in r.withIndex()) {
                val num = c.isNotEmpty() && NUMBER.matches(c.trim())
                val p = para(c, bold = ri == 0)
                    .replaceFirst("<w:p>", "<w:p><w:pPr><w:spacing w:before=\"40\" w:after=\"40\"/>${if (num) "<w:jc w:val=\"right\"/>" else ""}</w:pPr>")
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"${tw[ci]}\" w:type=\"dxa\"/></w:tcPr>$p</w:tc>")
            }
            sb.append("</w:tr>")
        }
        // Word wants a paragraph between a table and whatever follows
        return sb.append("</w:tbl><w:p/>").toString()
    }

    private val NUMBER = Regex("^[-(]?[$€£¥]?\\s?\\d[\\d,]*(\\.\\d+)?\\s?%?\\)?$")

    private fun emu(pt: Double) = (pt * 12700).roundToLong()

    private fun para(text: String, style: String? = null, bold: Boolean = false, italic: Boolean = false, small: Boolean = false): String {
        val sb = StringBuilder("<w:p>")
        if (style != null) sb.append("<w:pPr><w:pStyle w:val=\"$style\"/></w:pPr>")
        val rPr = buildString {
            if (bold) append("<w:b/>"); if (italic) append("<w:i/>"); if (small) append("<w:sz w:val=\"18\"/>")
        }.let { if (it.isEmpty()) "" else "<w:rPr>$it</w:rPr>" }
        // line breaks inside a paragraph (addresses, verse) and tabs (list markers) become Word breaks and tabs
        for ((i, line) in text.split('\n').withIndex()) {
            if (i > 0) sb.append("<w:r>$rPr<w:br/></w:r>")
            for ((j, part) in line.split('\t').withIndex()) {
                if (j > 0) sb.append("<w:r>$rPr<w:tab/></w:r>")
                if (part.isNotEmpty()) sb.append("<w:r>$rPr<w:t xml:space=\"preserve\">${esc(part)}</w:t></w:r>")
            }
        }
        return sb.append("</w:p>").toString()
    }

    private fun image(n: Int, cx: Long, cy: Long) = """<w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="$cx" cy="$cy"/><wp:docPr id="$n" name="Picture $n"/><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr><pic:cNvPr id="$n" name="image$n.png"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="rIdImg$n"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"""

    /** The page area as a PNG at about 200 dpi (smaller for very large pictures). */
    private fun picture(doc: PdfDoc, page: Int, r: VRect): ByteArray? = runCatching {
        var scale = 200.0 / 72.0
        if (r.w * r.h * scale * scale > 6_000_000) scale = kotlin.math.sqrt(6_000_000 / (r.w * r.h))
        val bmp = doc.renderBitmap(page, scale, (r.x * scale).roundToInt(), (r.y * scale).roundToInt(),
            max(1, (r.w * scale).roundToInt()), max(1, (r.h * scale).roundToInt()), annotations = true)
        val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        bmp.recycle()
        bytes
    }.getOrNull()

    private val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:eastAsia="Calibri" w:cs="Calibri"/><w:sz w:val="22"/><w:szCs w:val="22"/><w:lang w:val="en-US"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="160" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:qFormat/></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="360" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:sz w:val="36"/><w:szCs w:val="36"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="80"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:sz w:val="30"/><w:szCs w:val="30"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:next w:val="Normal"/><w:qFormat/><w:pPr><w:keepNext/><w:spacing w:before="200" w:after="60"/><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:b/><w:sz w:val="25"/><w:szCs w:val="25"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:basedOn w:val="Normal"/><w:qFormat/><w:pPr><w:spacing w:after="60"/><w:ind w:left="720" w:hanging="360"/></w:pPr></w:style></w:styles>"""

    // ── Excel ───────────────────────────────────────────────────────────────

    private class Word(val text: String, val box: VRect)
    private class Cell(var text: String, var box: VRect)

    /**
     * One sheet per page that has text. Words are grouped into rows by line and into columns where they line up
     * from row to row, so tables come out as cells. Numbers, amounts and percentages become real numbers.
     */
    fun toXlsx(doc: PdfDoc, title: String, out: OutputStream, onProgress: (Int) -> Unit = {}): Int {
        val sheets = ArrayList<Pair<String, List<List<String>>>>()
        for (p in 0 until doc.pageCount) {
            val rows = pageTable(doc, p)
            if (rows.isNotEmpty()) sheets.add("Page ${p + 1}" to rows)
            onProgress(p)
        }
        if (sheets.isEmpty()) return 0
        val zip = ZipOutputStream(out)
        fun put(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
        put("[Content_Types].xml", buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>""")
            for (i in 1..sheets.size) append("<Override PartName=\"/xl/worksheets/sheet$i.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
            append("</Types>")
        })
        put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/></Relationships>""")
        put("docProps/core.xml", core(title))
        put("xl/workbook.xml", buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""")
            for ((i, s) in sheets.withIndex()) append("<sheet name=\"${esc(s.first)}\" sheetId=\"${i + 1}\" r:id=\"rId${i + 1}\"/>")
            append("</sheets></workbook>")
        })
        put("xl/_rels/workbook.xml.rels", buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
            for (i in 1..sheets.size) append("<Relationship Id=\"rId$i\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet$i.xml\"/>")
            append("<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>")
        })
        put("xl/styles.xml", XL_STYLES)
        for ((i, s) in sheets.withIndex()) put("xl/worksheets/sheet${i + 1}.xml", sheetXml(s.second))
        zip.finish()
        return sheets.size
    }

    /** The words on a page, from the PDF's own text (OCR text included). */
    private fun words(doc: PdfDoc, page: Int): List<Word> {
        val t = doc.getText(page)
        val out = ArrayList<Word>()
        val sb = StringBuilder(); var box: VRect? = null; var lastRight = 0.0; var lastSize = 0.0
        fun flush() { box?.let { if (sb.isNotBlank()) out.add(Word(sb.toString(), it)) }; sb.setLength(0); box = null }
        for (ch in t.chars) {
            if (ch.c.isWhitespace() || ch.box.isEmpty) { flush(); continue }
            val b = box
            // characters drawn apart without a space between them (justified text, table cells) are separate words
            if (b != null && (ch.box.x - lastRight > max(lastSize, ch.size) * 0.15 || abs(ch.box.cy - b.cy) > b.h * 0.6)) flush()
            sb.append(ch.c)
            box = box?.union(ch.box) ?: ch.box
            lastRight = ch.box.right; lastSize = ch.size
        }
        flush()
        return out
    }

    private val PAGE_NO = Regex("^(\\d{1,4}|-\\d{1,4}-)$")

    private fun pageTable(doc: PdfDoc, page: Int): List<List<String>> {
        val figs = Reflow.figureAreas(doc, page)
        val ph = doc.geom(page).height
        val all = words(doc, page).filter { w -> figs.none { it.contains(w.box.cx, w.box.cy) } }
        // a page number alone at the foot of the page isn't part of the content
        val ws = all.filter { w ->
            !(w.box.y > ph * 0.9 && PAGE_NO.matches(w.text) && all.none { o -> o !== w && abs(o.box.cy - w.box.cy) < w.box.h })
        }.sortedWith(compareBy({ it.box.cy }, { it.box.x }))
        if (ws.isEmpty()) return emptyList()
        // rows: words whose middles sit within the line's height
        val rows = ArrayList<MutableList<Word>>()
        for (w in ws) {
            val row = rows.lastOrNull()
            if (row != null) {
                val top = row.minOf { it.box.y }; val bottom = row.maxOf { it.box.bottom }
                if (w.box.cy in top..bottom || abs(w.box.cy - row.map { it.box.cy }.average()) < w.box.h * 0.45) { row.add(w); continue }
            }
            rows.add(mutableListOf(w))
        }
        // cells: words in a row joined unless the gap is wider than about two spaces
        val cellRows = rows.map { r ->
            val sorted = r.sortedBy { it.box.x }
            val cells = ArrayList<Cell>()
            for (w in sorted) {
                val last = cells.lastOrNull()
                val gap = if (last == null) Double.MAX_VALUE else w.box.x - last.box.right
                if (last != null && gap < max(w.box.h, last.box.h) * 0.75) { last.text += " " + w.text; last.box = last.box.union(w.box) }
                else cells.add(Cell(w.text, w.box))
            }
            cells
        }
        // columns from the rows that have several cells; one-cell rows (titles, prose) go to the nearest column
        val cols = ArrayList<DoubleArray>()   // [left, right]
        for (cells in cellRows.filter { it.size >= 2 }) for (c in cells) {
            val hit = cols.firstOrNull { c.box.x < it[1] && c.box.right > it[0] }
            if (hit != null) { hit[0] = min(hit[0], c.box.x); hit[1] = max(hit[1], c.box.right) } else cols.add(doubleArrayOf(c.box.x, c.box.right))
        }
        cols.sortBy { it[0] }
        var i = 0
        while (i < cols.size - 1) { if (cols[i + 1][0] < cols[i][1]) { cols[i][1] = max(cols[i][1], cols[i + 1][1]); cols.removeAt(i + 1) } else i++ }
        if (cols.isEmpty()) cols.add(doubleArrayOf(0.0, Double.MAX_VALUE))
        fun colOf(c: Cell): Int {
            val over = cols.indexOfFirst { c.box.x < it[1] && c.box.right > it[0] }
            if (over >= 0) return over
            return cols.indices.minByOrNull { abs(cols[it][0] - c.box.x) } ?: 0
        }
        val table = ArrayList<List<String>>()
        var prevBottom = Double.NaN
        for ((ri, cells) in cellRows.withIndex()) {
            val top = rows[ri].minOf { it.box.y }
            val h = rows[ri].maxOf { it.box.h }
            // a blank row where the PDF leaves a clear gap (between paragraphs or tables)
            if (!prevBottom.isNaN() && top - prevBottom > h * 1.2 && table.isNotEmpty() && table.last().any { it.isNotEmpty() }) table.add(emptyList())
            val line = MutableList(cols.size) { "" }
            for (c in cells) { val k = colOf(c); line[k] = if (line[k].isEmpty()) c.text else line[k] + " " + c.text }
            table.add(line.dropLastWhile { it.isEmpty() })
            prevBottom = rows[ri].maxOf { it.box.bottom }
        }
        return table
    }

    /** Style index for a number written as [s], or null when it isn't a number. */
    private val numRe = Regex("^\\(?([-+−]?)([$€£¥]?)\\s?([0-9]{1,3}(,[0-9]{3})+|[0-9]+)(\\.[0-9]+)?(%?)\\)?$")

    private fun number(s: String): Pair<Double, Int>? {
        val t = s.trim()
        val m = numRe.matchEntire(t) ?: return null
        if (t.startsWith("(") != t.endsWith(")")) return null
        val neg = m.groupValues[1].let { it == "-" || it == "−" } || t.startsWith("(")
        val cur = m.groupValues[2]; val dec = m.groupValues[5]; val pct = m.groupValues[6].isNotEmpty()
        var v = (m.groupValues[3].replace(",", "") + dec).toDoubleOrNull() ?: return null
        // leading zeros (zip codes, account numbers) stay text
        if (m.groupValues[3].length > 1 && m.groupValues[3].startsWith("0") && dec.isEmpty()) return null
        if (neg) v = -v
        val style = when {
            pct -> { v /= 100; if (dec.isEmpty()) 5 else 7 }
            cur.isNotEmpty() -> if (dec.isEmpty()) 3 else 4
            m.groupValues[4].isNotEmpty() -> if (dec.isEmpty()) 2 else 6
            else -> 0
        }
        if (cur.isNotEmpty() && cur != "$") return v to (if (dec.isEmpty()) 2 else 6)
        return v to style
    }

    private fun colName(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val r = (n - 1) % 26; sb.insert(0, 'A' + r); n = (n - 1) / 26 }; return sb.toString() }

    private fun sheetXml(rows: List<List<String>>): String {
        val ncol = rows.maxOfOrNull { it.size } ?: 1
        val widths = DoubleArray(ncol) { 8.0 }
        for (r in rows) for ((i, v) in r.withIndex()) widths[i] = max(widths[i], min(60.0, v.length * 1.1 + 2))
        val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols>""")
        for (i in 0 until ncol) sb.append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"${"%.1f".format(java.util.Locale.US, widths[i])}\" customWidth=\"1\"/>")
        sb.append("</cols><sheetData>")
        for ((ri, r) in rows.withIndex()) {
            sb.append("<row r=\"${ri + 1}\">")
            for ((ci, v) in r.withIndex()) {
                if (v.isEmpty()) continue
                val ref = colName(ci) + (ri + 1)
                val n = number(v)
                if (n != null) sb.append("<c r=\"$ref\"${if (n.second != 0) " s=\"${n.second}\"" else ""}><v>${n.first.toBigDecimal().stripTrailingZeros().toPlainString()}</v></c>")
                else sb.append("<c r=\"$ref\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(v)}</t></is></c>")
            }
            sb.append("</row>")
        }
        return sb.append("</sheetData></worksheet>").toString()
    }

    // 0 general, 1 unused, 2 #,##0, 3 $#,##0, 4 $#,##0.00, 5 0%, 6 #,##0.00, 7 0.0%
    private val XL_STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="2"><numFmt numFmtId="164" formatCode="&quot;$&quot;#,##0"/><numFmt numFmtId="165" formatCode="&quot;$&quot;#,##0.00"/></numFmts><fonts count="2"><font><sz val="11"/><name val="Calibri"/><family val="2"/></font><font><b/><sz val="11"/><name val="Calibri"/><family val="2"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="8"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/><xf numFmtId="3" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="165" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="9" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="4" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/><xf numFmtId="10" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""

    // ── shared ──────────────────────────────────────────────────────────────

    private fun core(title: String) = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:title>${esc(title)}</dc:title><dc:creator>PDF Markup Pro</dc:creator><dcterms:created xsi:type="dcterms:W3CDTF">${Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)}</dcterms:created></cp:coreProperties>"""

    /** XML text: escaped, without characters XML can't hold. */
    private fun esc(s: String): String {
        val sb = StringBuilder(s.length + 16)
        for (ch in s) when {
            ch == '&' -> sb.append("&amp;"); ch == '<' -> sb.append("&lt;"); ch == '>' -> sb.append("&gt;"); ch == '"' -> sb.append("&quot;")
            ch == '\t' || ch == '\n' || ch == '\r' -> sb.append(ch)
            ch < ' ' || ch == '￾' || ch == '￿' -> {}
            else -> sb.append(ch)
        }
        return sb.toString()
    }
}
