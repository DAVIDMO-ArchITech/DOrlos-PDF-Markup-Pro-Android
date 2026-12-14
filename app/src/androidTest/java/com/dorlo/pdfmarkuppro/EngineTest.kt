package com.dorlo.pdfmarkuppro

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dorlo.pdfmarkuppro.pdf.*
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** The same checks as the Windows engine tests, run on the device against the same two sample letters. */
@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val fails = ArrayList<String>()
    private var pass = 0

    private fun check(name: String, ok: Boolean, detail: String = "") {
        if (ok) pass++ else fails.add("$name  $detail")
        Log.i("EngineTest", (if (ok) "PASS " else "FAIL ") + name + if (detail.isNotEmpty()) "  ($detail)" else "")
    }

    private fun asset(name: String) = InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { it.readBytes() }

    private fun nonWhite(b: Bitmap, x: Int, y: Int, w: Int, h: Int): Int {
        var n = 0
        for (yy in maxOf(0, y) until minOf(b.height, y + h)) for (xx in maxOf(0, x) until minOf(b.width, x + w)) {
            val p = b.getPixel(xx, yy)
            if (Color.red(p) < 240 || Color.green(p) < 240 || Color.blue(p) < 240) n++
        }
        return n
    }

    private fun px(b: Bitmap, x: Int, y: Int) = b.getPixel(x, y).let { Triple(Color.red(it), Color.green(it), Color.blue(it)) }

    private val systemFont: PdfFontSpec by lazy {
        val f = listOf("/system/fonts/Roboto-Regular.ttf", "/system/fonts/NotoSerif-Regular.ttf", "/system/fonts/DroidSans.ttf").map(::File).first { it.exists() }
        PdfFontSpec("file:" + f.name, data = { f.readBytes() })
    }

    @Test fun truetypeLetter() = runSample("letter-truetype.pdf")
    @Test fun type3Letter() = runSample("letter-type3.pdf")

    @Test fun blankDocumentAndRender() {
        val d = PdfDoc.createBlank()
        check("blank document has one page", d.pageCount == 1)
        val b = d.renderBitmap(0, 1.0)
        check("blank page renders white", nonWhite(b, 0, 0, b.width, b.height) == 0 && b.width == 612)
        d.close()
        finish()
    }

    private fun runSample(sample: String) {
        val type3 = "type3" in sample
        val helv = PdfFontSpec.HELVETICA
        val doc = PdfDoc.open(asset(sample))
        check("opens with 2 pages", doc.pageCount == 2)
        val g = doc.geom(0)
        check("page is Letter size", abs(g.width - 612) < 1 && abs(g.height - 792) < 1, "${g.width}x${g.height}")
        val r = doc.renderBitmap(0, 1.0)
        check("renders", nonWhite(r, 0, 0, r.width, r.height) > 1000)
        val text = doc.getText(0).text
        check("reads text", "Invoice 2026-0412" in text, text.take(60))
        val hits = doc.search("jane@example.com")
        check("finds text on both pages", hits.size == 2 && hits[0].rects.isNotEmpty(), "${hits.size} hits")
        val lines = doc.getTextLines(0)
        val cust = lines.firstOrNull { it.text.startsWith("Customer") }
        check("groups text into lines", cust != null, lines.take(4).joinToString(" | ") { it.text })
        if (cust == null) { finish(); return }
        check("knows the font", cust.font.isNotEmpty(), "${cust.font} ${cust.size}pt embedded=${cust.first.embedded}")

        val newText = cust.text.replace("Jane Example", "Jane Exampel")
        val how = doc.replaceText(0, listOf(cust), listOf(newText), PdfFontSpec("orig", useOriginal = true, fallback = systemFont), cust.size, cust.argb)
        check("edit text", "Jane Exampel" in doc.getText(0).text, how.toString())
        check(if (type3) "Type 3 page: covered instead of rewritten" else "TrueType page: kept the PDF's own font",
            how == (if (type3) TextEditResult.Covered else TextEditResult.KeptOriginalFont))
        val t1 = doc.getText(0).text
        check("nothing else on the page was lost", "Invoice 2026-0412" in t1 && "Monthly use" in t1 && "Total due" in t1)
        val total = doc.getTextLines(0).first { it.text.startsWith("Total") }
        doc.replaceText(0, listOf(total), listOf("Total due: \$2,480.00 by March 3, 2026"), helv, total.size, total.argb)
        check("edit with Helvetica", "\$2,480.00" in doc.getText(0).text && (type3 || "\$1,240.00" !in doc.getText(0).text))
        doc.addText(0, 72.0, 700.0, listOf("Paid in full — thank you!", "Second line"), systemFont, 14.0, 0xFF16A34A.toInt(), 18.0)
        val t2 = doc.getText(0).text
        check("add text with a system font (embedded)", "Paid in full" in t2 && "Second line" in t2, t2.takeLast(200).replace("\n", " / "))
        val added = doc.getTextLines(0).firstOrNull { it.text.startsWith("Paid") }
        check("added text sits where asked", added != null && abs(added.first.oy - 700) < 0.5 && abs(added.bounds.x - 72) < 3, "${added?.bounds}")

        doc.addRect(0, VRect(300.0, 300.0, 100.0, 50.0), -1)
        val email = doc.search("jane@example.com").first { it.page == 0 }
        val areas = mapOf(0 to email.rects.map { it.inflate(1.0) })
        var res = RedactResult()
        try { res = doc.redact(areas, 0xFF000000.toInt()); check("redaction rewrites the page", !type3) }
        catch (ux: UnsafeEditException) {
            check("Type 3 page: redaction refuses to rewrite and leaves the page untouched", type3 && ux.page == 0 && "jane@example.com" in doc.getText(0).text)
            doc.redactAsPicture(areas, 0xFF000000.toInt())
            check("redact as picture removes all text from that page", doc.getText(0).text.isBlank())
        }
        val t3 = doc.getText(0).text
        check("redaction removes the text", "jane@example.com" !in t3 && "example.com" !in t3, "removed ${res.textRemoved} chars")
        if (!type3) check("redaction keeps the rest of the line", "Phone 555-0100" in t3)
        val rr = doc.renderBitmap(0, 1.0)
        val bx = email.rects[0]
        check("redaction box is drawn", px(rr, (bx.x + bx.w / 2).toInt(), (bx.y + bx.h / 2).toInt()).first < 30)

        // markups
        val inv = doc.search("Invoice", matchCase = true).firstOrNull { it.page == 0 } ?: SearchHit(0, 0, 7, listOf(VRect(63.0, 47.0, 100.0, 18.0)), "")
        doc.addMarkup(0, Markup(MarkKind.Highlight, quads = inv.rects, color = 0xFFFFD400.toInt(), contents = "check number", author = "Tester"))
        doc.addMarkup(0, Markup(MarkKind.Rect, rect = VRect(80.0, 400.0, 120.0, 60.0), color = 0xFFE5484D.toInt(), width = 3.0))
        doc.addMarkup(0, Markup(MarkKind.Ellipse, rect = VRect(250.0, 400.0, 120.0, 60.0), color = 0xFF2563EB.toInt(), width = 2.0, fill = 0x402563EB))
        doc.addMarkup(0, Markup(MarkKind.Pen, strokes = listOf(listOf(Pt(400.0, 420.0), Pt(420.0, 440.0), Pt(450.0, 430.0))), color = 0xFF16A34A.toInt(), width = 3.0))
        doc.addMarkup(0, Markup(MarkKind.Arrow, strokes = listOf(listOf(Pt(80.0, 520.0), Pt(220.0, 560.0))), color = 0xFFE5484D.toInt(), width = 2.0))
        doc.addMarkup(0, Markup(MarkKind.Cloud, rect = VRect(300.0, 500.0, 150.0, 70.0), color = 0xFFE5484D.toInt(), width = 2.0))
        doc.addMarkup(0, Markup(MarkKind.Note, rect = VRect(500.0, 100.0, 20.0, 20.0), color = 0xFFFFD400.toInt(), contents = "A sticky note"))
        doc.addMarkup(0, Markup(MarkKind.Stamp, rect = VRect(380.0, 600.0, 180.0, 60.0), color = 0xFF16A34A.toInt(), text = "APPROVED", subText = "Tester · 2026-12-13"))
        doc.addMarkup(0, Markup(MarkKind.TextBox, rect = VRect(80.0, 620.0, 200.0, 50.0), color = 0xFF111111.toInt(), width = 1.0, text = "Text box line 1\nline 2", fontSize = 12.0, fontKey = "std:Helvetica"))
        doc.addMarkup(0, Markup(MarkKind.Underline, quads = doc.search("Phone", matchCase = true).firstOrNull { it.page == 0 }?.rects ?: listOf(VRect(72.0, 110.0, 60.0, 12.0)), color = 0xFF2563EB.toInt()))
        val annots = doc.getAnnots(0)
        check("10 markups added", annots.size == 10, annots.joinToString { it.type })
        check("markups remember what they are", annots.count { it.mine != null } == 10)
        val rm = doc.renderBitmap(0, 1.0)
        val hl = inv.rects[0]
        check("highlight is drawn", nonWhite(rm, hl.x.toInt(), hl.y.toInt(), hl.w.toInt(), hl.h.toInt()) > hl.w * hl.h * 0.5)
        val rp = px(rm, 80, 430)
        check("rectangle is drawn", rp.first > 150 && rp.second < 120, "$rp")
        check("stamp is drawn", nonWhite(rm, 390, 610, 160, 40) > 300)
        check("text box is drawn", nonWhite(rm, 82, 622, 100, 30) > 50)
        val rect = annots.first { it.mine?.kind == MarkKind.Rect }
        doc.moveAnnot(0, rect.index, 50.0, 20.0)
        val moved = doc.getAnnots(0).first { it.mine?.kind == MarkKind.Rect }
        check("move a markup", abs(moved.rect.x - rect.rect.x - 50) < 0.5 && abs(moved.rect.y - rect.rect.y - 20) < 0.5, "${rect.rect} → ${moved.rect}")

        val before = doc.getAnnots(0).size
        doc.deleteAnnots(0, listOf(0))
        check("delete a markup", doc.getAnnots(0).size == before - 1)
        doc.undo()
        check("undo brings it back", doc.getAnnots(0).size == before)
        doc.redo()
        check("redo deletes it again", doc.getAnnots(0).size == before - 1)
        doc.undo()

        val bytes = doc.saveToBytes()
        val re = PdfDoc.open(bytes)
        check("saved file reopens with markups", re.getAnnots(0).size == before)
        val rt = re.getText(0).text
        check("saved file keeps edits", if (type3) "jane@example.com" !in rt else "Jane Exampel" in rt && "Paid in full" in rt && "jane@example.com" !in rt)
        check("page 2 untouched", "jane@example.com" in re.getText(1).text)
        check("markups round-trip through the shared format", re.getAnnots(0).count { it.mine != null } == before)
        re.close()

        // pages
        doc.rotatePages(listOf(1), 1)
        check("turn page", doc.geom(1).rotation == 1 && abs(doc.geom(1).width - 792) < 1)
        val g1 = doc.geom(1)
        val p1 = g1.toPage(100.0, 50.0); val v1 = g1.toView(p1.x, p1.y)
        check("rotated page maps both ways", abs(v1.x - 100) < 0.01 && abs(v1.y - 50) < 0.01)
        try { doc.addText(1, 72.0, 72.0, listOf("Upright on a turned page"), systemFont, 18.0, 0xFF000000.toInt(), 20.0) }
        catch (e: UnsafeEditException) { Log.e("EngineTest", "VERIFY: $lastVerifyProblem"); throw e }
        val up = doc.getTextLines(1).firstOrNull { it.text.startsWith("Upright") }
        check("text on a turned page reads upright", up != null && abs(up.first.dirX - 1) < 0.01, "dir ${up?.first?.dirX},${up?.first?.dirY}")
        doc.insertBlankPage(2, 612.0, 792.0)
        check("insert blank page", doc.pageCount == 3)
        doc.movePages(listOf(2), 0)
        check("move page", doc.getText(0).text.isBlank() && doc.getObjects(0).isEmpty() && doc.getObjects(1).isNotEmpty())
        val ex = PdfDoc.open(doc.extractPages(listOf(1)))
        check("extract a page", ex.pageCount == 1 && ex.getObjects(0).size == doc.getObjects(1).size)
        ex.close()
        doc.deletePages(listOf(0))
        check("delete page", doc.pageCount == 2)
        val other = PdfDoc.open(bytes)
        doc.insertPagesFrom(other, 2)
        check("insert pages from another PDF", doc.pageCount == 4)
        other.close()

        // pictures
        val pic = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(20, 80, 255)) }
        doc.addImage(0, VRect(400.0, 680.0, 64.0, 64.0), ImageData(pic))
        val ip = px(doc.renderBitmap(0, 1.0), 432, 712)
        check("add picture", ip.third > 200 && ip.first < 60, "$ip")
        fun small(o: ObjInfo) = o.kind == ObjKind.Image && o.bounds.w < 200
        val imgObj = doc.getObjects(0).single(::small)
        doc.moveObjects(0, listOf(imgObj.index), -100.0, 0.0)
        val mv = doc.getObjects(0).single(::small)
        check("move picture", abs(mv.bounds.x - 300) < 1, "${mv.bounds}")
        doc.resizeObject(0, mv.index, mv.bounds, VRect(300.0, 680.0, 128.0, 32.0))
        val rs = doc.getObjects(0).single(::small)
        check("resize picture", abs(rs.bounds.w - 128) < 1 && abs(rs.bounds.h - 32) < 1, "${rs.bounds}")
        doc.redact(mapOf(0 to listOf(VRect(300.0, 680.0, 40.0, 32.0))), -1)
        val cp = px(doc.renderBitmap(0, 1.0), 320, 696)
        check("redaction clears picture pixels", cp.first > 240 && cp.second > 240 && cp.third > 240, "$cp")

        Annots.glyphResolver = { _, _ -> listOf(PathOp(PathVerb.Move, 0.0, 0.0), PathOp(PathVerb.Line, 100.0, 0.0), PathOp(PathVerb.Line, 100.0, 100.0), PathOp(PathVerb.Line, 0.0, 100.0), PathOp(PathVerb.Close)) to VRect(0.0, 0.0, 100.0, 100.0) }
        doc.addMarkup(0, Markup(MarkKind.Icon, rect = VRect(450.0, 120.0, 40.0, 40.0), color = 0xFF16A34A.toInt(), fontKey = "icon:test", text = "x"))
        val icp = px(doc.renderBitmap(0, 1.0), 470, 140)
        check("icon markup is drawn", icp.second > 120 && icp.first < 60, "$icp")
        check("icon markup is a stamp", doc.getAnnots(0).any { it.mine?.kind == MarkKind.Icon })
        Annots.glyphResolver = null

        doc.insertBlankPage(doc.pageCount, 612.0, 792.0)
        val ocrPage = doc.pageCount - 1
        doc.addInvisibleText(ocrPage, listOf("Scanned" to VRect(72.0, 100.0, 80.0, 14.0), "receipt" to VRect(160.0, 100.0, 70.0, 14.0)), helv)
        check("OCR text layer is searchable", "Scanned" in doc.getText(ocrPage).text && doc.search("receipt").any { it.page == ocrPage })
        val rocr = doc.renderBitmap(ocrPage, 1.0)
        check("OCR text layer is invisible", nonWhite(rocr, 0, 0, rocr.width, rocr.height) == 0)
        val ow = doc.search("receipt").first { it.page == ocrPage }.rects[0]
        check("OCR word sits over its box", abs(ow.x - 160) < 4 && abs(ow.w - 70) < 6, "$ow")
        doc.deletePages(listOf(ocrPage))
        val out = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "out-$sample")
        out.writeBytes(doc.saveToBytes())
        check("save to file", PdfDoc.open(out.readBytes()).pageCount == 4)
        doc.close()
        finish()
    }

    private fun finish() {
        Log.i("EngineTest", "$pass passed, ${fails.size} failed")
        assertTrue("Failed:\n" + fails.joinToString("\n"), fails.isEmpty())
    }
}
