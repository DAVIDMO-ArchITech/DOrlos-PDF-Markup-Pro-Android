package com.dorlo.pdfmarkuppro.pdf

import android.graphics.Bitmap
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class MarkKind { Highlight, Underline, StrikeOut, Squiggly, Pen, Highlighter, Rect, Ellipse, Line, Arrow, Cloud, Note, Stamp, Signature, TextBox, Picture, Icon }

/** One step of a vector outline (used for icons). */
enum class PathVerb { Move, Line, Cubic, Close }
data class PathOp(val verb: PathVerb, val x1: Double = 0.0, val y1: Double = 0.0, val x2: Double = 0.0, val y2: Double = 0.0, val x3: Double = 0.0, val y3: Double = 0.0)

/** A markup as the app sees it, in view space. Stored inside the annotation (in PDF space) so it can be edited again. */
data class Markup(
    var kind: MarkKind,
    var strokes: List<List<Pt>> = emptyList(),  // pen, highlighter, line, arrow, drawn signature
    var rect: VRect = VRect.EMPTY,               // shapes, cloud, note, stamp, text box, picture
    var quads: List<VRect> = emptyList(),        // text highlight / underline / strike-out / squiggly
    var color: Int = 0xFFDC2F3C.toInt(),
    var fill: Int = 0,                           // 0 = none
    var width: Double = 2.0,
    var opacity: Double = 1.0,
    var contents: String = "",                   // the comment
    var author: String = "",
    var text: String = "",                       // stamp / text box / typed signature / icon glyph
    var subText: String = "",                    // second stamp line (date, name)
    var fontKey: String = "",
    var fontSize: Double = 14.0,
    var image: ImageData? = null,                // picture stamp / picture signature (not stored back)
)

class AnnotInfo(
    val index: Int,
    val subtype: Int,
    var type: String,
    val rect: VRect,
    val contents: String, val author: String, val date: String,
    val argb: Int,
    var mine: Markup?,                           // set when the app made it, so it can be rebuilt exactly
) {
    val isComment get() = subtype != 2 && subtype != 16 && subtype != 20
}

/** A picture to place: decoded bitmap plus, when it came from a JPEG file, the original bytes (embedded as-is). */
class ImageData(val bitmap: Bitmap?, val jpeg: ByteArray? = null) {
    val width get() = bitmap?.width ?: 0
    val height get() = bitmap?.height ?: 0
}

object Annots {
    /** Turns a font key stored in a markup back into a font (set by the app). */
    var fontResolver: ((String) -> PdfFontSpec?)? = null
    /** Turns (icon font key, character) into a vector outline in em units, y down, plus its box (set by the app). */
    var glyphResolver: ((String, String) -> Pair<List<PathOp>, VRect>?)? = null
    /** Turns (font key, text) into the text's outline, y down, plus its ink box (set by the app).
     *  Typed signatures are drawn as these shapes, so no font file has to be embedded. */
    var textOutlineResolver: ((String, String) -> Pair<List<PathOp>, VRect>?)? = null

    internal const val MARK_KEY = "DOrloMarkup"
    internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    fun typeName(subtype: Int) = when (subtype) {
        1 -> "Note"; 2 -> "Link"; 3 -> "Text box"; 4 -> "Line"; 5 -> "Rectangle"; 6 -> "Ellipse"; 7 -> "Polygon"; 8 -> "Polyline"
        9 -> "Highlight"; 10 -> "Underline"; 11 -> "Squiggly"; 12 -> "Strike-out"; 13 -> "Stamp"; 14 -> "Caret"; 15 -> "Drawing"
        16 -> "Pop-up"; 17 -> "Attachment"; 20 -> "Form field"; 25 -> "Watermark"; 28 -> "Redaction"
        else -> "Markup"
    }

    fun kindName(k: MarkKind) = when (k) {
        MarkKind.StrikeOut -> "Strike-out"; MarkKind.Pen -> "Drawing"; MarkKind.Rect -> "Rectangle"; MarkKind.TextBox -> "Text box"
        else -> k.name
    }

    fun translate(m: Markup, dx: Double, dy: Double) {
        m.strokes = m.strokes.map { s -> s.map { Pt(it.x + dx, it.y + dy) } }
        m.rect = m.rect.offset(dx, dy)
        m.quads = m.quads.map { it.offset(dx, dy) }
    }

    /** Maps a markup from one bounding box to another (resizing). */
    fun reshape(m: Markup, from: VRect, to: VRect) {
        val sx = if (from.w > 0) to.w / from.w else 1.0; val sy = if (from.h > 0) to.h / from.h else 1.0
        fun p(q: Pt) = Pt(to.x + (q.x - from.x) * sx, to.y + (q.y - from.y) * sy)
        fun r(v: VRect): VRect { val a = p(Pt(v.x, v.y)); val b = p(Pt(v.right, v.bottom)); return VRect.fromPoints(a.x, a.y, b.x, b.y) }
        m.strokes = m.strokes.map { s -> s.map(::p) }
        m.rect = r(m.rect)
        m.quads = m.quads.map(::r)
    }

    /** The box a markup covers, in view space. */
    fun bounds(m: Markup): VRect {
        var b: VRect? = null
        for (s in m.strokes) for (p in s) { val v = VRect(p.x, p.y, 0.0, 0.0); b = b?.union(v) ?: v }
        for (q in m.quads) b = b?.union(q) ?: q
        if (m.kind in setOf(MarkKind.Rect, MarkKind.Ellipse, MarkKind.Cloud, MarkKind.Note, MarkKind.Stamp, MarkKind.TextBox, MarkKind.Picture, MarkKind.Icon)
            || (m.kind == MarkKind.Signature && m.strokes.isEmpty())) b = b?.union(m.rect) ?: m.rect
        val inflate = if (m.kind in setOf(MarkKind.Pen, MarkKind.Highlighter, MarkKind.Line, MarkKind.Arrow, MarkKind.Signature)) m.width / 2 + 0.5 else 0.0
        return (b ?: m.rect).inflate(inflate)
    }

    fun arrowStrokes(m: Markup): List<List<Pt>> {
        if (m.strokes.isEmpty() || m.strokes[0].size < 2) return m.strokes
        val a = m.strokes[0].first(); val b = m.strokes[0].last()
        val ang = atan2(b.y - a.y, b.x - a.x); val len = max(9.0, m.width * 4.5); val spread = 0.47
        val h1 = Pt(b.x - len * cos(ang - spread), b.y - len * sin(ang - spread))
        val h2 = Pt(b.x - len * cos(ang + spread), b.y - len * sin(ang + spread))
        return listOf(listOf(a, b), listOf(h1, b, h2))
    }

    /** A scalloped outline around a rectangle (revision cloud). */
    fun cloudStroke(r: VRect, bump: Double): List<Pt> {
        val pts = ArrayList<Pt>()
        val corners = listOf(Pt(r.x, r.y), Pt(r.right, r.y), Pt(r.right, r.bottom), Pt(r.x, r.bottom), Pt(r.x, r.y))
        val cx = r.cx; val cy = r.cy
        for (e in 0 until 4) {
            val a = corners[e]; val b = corners[e + 1]
            val len = sqrt((b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y))
            val n = max(1, (len / (bump * 2)).roundToInt())
            for (i in 0 until n) {
                val s = Pt(a.x + (b.x - a.x) * i / n, a.y + (b.y - a.y) * i / n)
                val t = Pt(a.x + (b.x - a.x) * (i + 1) / n, a.y + (b.y - a.y) * (i + 1) / n)
                val mid = Pt((s.x + t.x) / 2, (s.y + t.y) / 2)
                val rad = sqrt((t.x - s.x) * (t.x - s.x) + (t.y - s.y) * (t.y - s.y)) / 2
                val baseAng = atan2(s.y - mid.y, s.x - mid.x)
                val nx = -(t.y - s.y); val ny = t.x - s.x
                val outward = nx * (mid.x - cx) + ny * (mid.y - cy) > 0
                for (k in 0..10) {
                    val ang = baseAng + (if (outward) 1 else -1) * PI * k / 10
                    pts.add(Pt(mid.x + rad * cos(ang), mid.y + rad * sin(ang)))
                }
            }
        }
        return pts
    }

    internal fun prettyDate(pdfDate: String): String {
        val s = pdfDate.removePrefix("D:")
        return try {
            if (s.length >= 12) LocalDateTime.parse(s.substring(0, 12), DateTimeFormatter.ofPattern("yyyyMMddHHmm")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            else if (s.length >= 8) java.time.LocalDate.parse(s.substring(0, 8), DateTimeFormatter.ofPattern("yyyyMMdd")).toString()
            else pdfDate
        } catch (_: Exception) { pdfDate }
    }

    internal fun pdfNow(): String {
        val now = ZonedDateTime.now()
        val off = now.offset.totalSeconds / 60
        val sign = if (off >= 0) "+" else "-"
        return "D:" + now.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) + sign + "%02d'%02d'".format(abs(off) / 60, abs(off) % 60)
    }
}

// ── storage format (PDF space, so it survives page turns; same JSON as the Windows app) ─────────────

@Serializable
internal class StoredMarkup(
    val k: String = "",
    val s: List<DoubleArray>? = null,
    val r: DoubleArray? = null,
    val q: List<DoubleArray>? = null,
    val c: Long = 0,
    val f: Long = 0,
    val w: Double = 0.0,
    val o: Double = 1.0,
    val t: String? = null,
    val st: String? = null,
    val fk: String? = null,
    val fs: Double = 0.0,
    val img: Boolean = false,
)

private fun round2(v: Double) = Math.round(v * 100) / 100.0

internal fun toStored(m: Markup, g: PageGeom): StoredMarkup {
    fun r(v: VRect) = g.toPageRect(v).map(::round2).toDoubleArray()
    return StoredMarkup(
        k = m.kind.name,
        s = m.strokes.takeIf { it.isNotEmpty() }?.map { st -> st.flatMap { p -> val q = g.toPage(p.x, p.y); listOf(round2(q.x), round2(q.y)) }.toDoubleArray() },
        r = if (m.rect.isEmpty && m.rect.x == 0.0) null else r(m.rect),
        q = m.quads.takeIf { it.isNotEmpty() }?.map(::r),
        c = m.color.toLong() and 0xFFFFFFFFL, f = m.fill.toLong() and 0xFFFFFFFFL, w = m.width, o = m.opacity,
        t = m.text.ifEmpty { null }, st = m.subText.ifEmpty { null }, fk = m.fontKey.ifEmpty { null }, fs = m.fontSize, img = m.image != null,
    )
}

internal fun fromStored(s: StoredMarkup, g: PageGeom): Markup {
    fun r(a: DoubleArray) = g.toViewRect(a[0], a[1], a[2], a[3])
    val m = Markup(MarkKind.valueOf(s.k), color = s.c.toInt(), fill = s.f.toInt(), width = s.w, opacity = s.o,
        text = s.t ?: "", subText = s.st ?: "", fontKey = s.fk ?: "", fontSize = s.fs)
    s.s?.let { list -> m.strokes = list.map { a -> (0 until a.size / 2).map { i -> val v = g.toView(a[2 * i], a[2 * i + 1]); Pt(v.x, v.y) } } }
    s.r?.let { m.rect = r(it) }
    s.q?.let { list -> m.quads = list.map(::r) }
    if (s.img) m.image = ImageData(null) // marker: the picture lives in the appearance only
    return m
}

// ── reading ─────────────────────────────────────────────────────────────────

fun PdfDoc.getAnnots(index: Int): List<AnnotInfo> = synchronized(Pdfium.lock) {
    val g = geom(index)
    withPage(index) { page ->
        (0 until Native.FPDFPage_GetAnnotCount(page)).map { i ->
            val an = Native.FPDFPage_GetAnnot(page, i)
            try { readAnnot(an, i, g) } finally { Native.FPDFPage_CloseAnnot(an) }
        }
    }
}

internal fun readAnnot(an: Long, i: Int, g: PageGeom): AnnotInfo {
    val subtype = Native.FPDFAnnot_GetSubtype(an)
    val o = DoubleArray(8)
    val rect = if (Native.FPDFAnnot_GetRect(an, o) != 0) g.toViewRect(o[0], o[3], o[2], o[1]) else VRect.EMPTY
    val contents = NativeX.annotGetString(an, "Contents")
    val author = NativeX.annotGetString(an, "T")
    val date = Annots.prettyDate(NativeX.annotGetString(an, "M").ifEmpty { NativeX.annotGetString(an, "CreationDate") })
    val color = if (Native.FPDFAnnot_GetColor(an, 0, o) != 0) argb(o[3].toInt(), o[0].toInt(), o[1].toInt(), o[2].toInt()) else 0
    val info = AnnotInfo(i, subtype, Annots.typeName(subtype), rect, contents, author, date, color, null)
    val js = NativeX.annotGetString(an, Annots.MARK_KEY)
    if (js.isNotEmpty()) {
        try {
            val m = fromStored(Annots.json.decodeFromString(StoredMarkup.serializer(), js), g)
            m.contents = contents; m.author = author
            info.mine = m; info.type = Annots.kindName(m.kind)
        } catch (_: Exception) { info.mine = null }
    }
    return info
}

private fun setStr(an: Long, key: String, value: String) = Native.FPDFAnnot_SetStringValue(an, key, value)

// ── adding and changing ─────────────────────────────────────────────────────

fun PdfDoc.addMarkup(index: Int, m: Markup): Int = edit("Add " + Annots.kindName(m.kind).lowercase(), listOf(index)) {
    val g = geom(index)
    val page = Native.FPDF_LoadPage(doc, index)
    try { createAnnot(page, g, m) } finally { Native.FPDF_ClosePage(page) }
}

/** Replaces one of the app's own markups with an edited version. */
fun PdfDoc.updateMarkup(index: Int, annotIndex: Int, m: Markup, label: String = "Change markup"): Int = edit(label, listOf(index)) {
    val g = geom(index)
    val page = Native.FPDF_LoadPage(doc, index)
    try { Native.FPDFPage_RemoveAnnot(page, annotIndex); createAnnot(page, g, m) } finally { Native.FPDF_ClosePage(page) }
}

fun PdfDoc.deleteAnnots(index: Int, annotIndices: Collection<Int>) = edit(if (annotIndices.size == 1) "Delete markup" else "Delete markups", listOf(index)) {
    val page = Native.FPDF_LoadPage(doc, index)
    try { for (i in annotIndices.sortedDescending()) Native.FPDFPage_RemoveAnnot(page, i) } finally { Native.FPDF_ClosePage(page) }
}

fun PdfDoc.setAnnotContents(index: Int, annotIndex: Int, text: String) = edit("Edit comment", listOf(index)) {
    val page = Native.FPDF_LoadPage(doc, index)
    try {
        val an = Native.FPDFPage_GetAnnot(page, annotIndex)
        setStr(an, "Contents", text); setStr(an, "M", Annots.pdfNow())
        Native.FPDFPage_CloseAnnot(an)
    } finally { Native.FPDF_ClosePage(page) }
}

/** Moves any markup, including ones made by other apps. */
fun PdfDoc.moveAnnot(index: Int, annotIndex: Int, dx: Double, dy: Double) = edit("Move markup", listOf(index)) {
    val g = geom(index)
    val d = g.viewToPage.applyVector(dx, dy)
    val page = Native.FPDF_LoadPage(doc, index)
    try {
        val an = Native.FPDFPage_GetAnnot(page, annotIndex)
        val info = readAnnot(an, annotIndex, g)
        val mine = info.mine
        if (mine != null && mine.image == null) {
            Native.FPDFPage_CloseAnnot(an)
            Annots.translate(mine, dx, dy)
            Native.FPDFPage_RemoveAnnot(page, annotIndex)
            createAnnot(page, g, mine, keepDates = true)
            return@edit
        }
        val o = DoubleArray(8)
        Native.FPDFAnnot_GetRect(an, o)  // left, top, right, bottom
        Native.FPDFAnnot_SetRect(an, floatArrayOf((o[0] + d.x).toFloat(), (o[1] + d.y).toFloat(), (o[2] + d.x).toFloat(), (o[3] + d.y).toFloat()))
        val nq = Native.FPDFAnnot_CountAttachmentPoints(an)
        for (q in 0 until nq) {
            Native.FPDFAnnot_GetAttachmentPoints(an, q, o)
            val f = FloatArray(8) { k -> (o[k] + if (k % 2 == 0) d.x else d.y).toFloat() }
            Native.FPDFAnnot_SetAttachmentPoints(an, q, f)
        }
        val ni = Native.FPDFAnnot_GetInkListCount(an)
        if (ni > 0) {
            val strokes = (0 until ni).map { s ->
                val pts = NativeX.annotGetInkPath(an, s)
                for (k in pts.indices) pts[k] = (pts[k] + if (k % 2 == 0) d.x else d.y).toFloat()
                pts
            }
            Native.FPDFAnnot_RemoveInkList(an)
            for (pts in strokes) NativeX.annotAddInkStroke(an, pts)
        }
        if (mine != null) {
            // a picture lives only in the appearance: keep it, and keep the stored geometry in step
            Annots.translate(mine, dx, dy)
            setStr(an, Annots.MARK_KEY, Annots.json.encodeToString(StoredMarkup.serializer(), toStored(mine, g)))
        }
        setStr(an, "M", Annots.pdfNow())
        Native.FPDFPage_CloseAnnot(an)
    } finally { Native.FPDF_ClosePage(page) }
}

internal fun PdfDoc.createAnnot(page: Long, g: PageGeom, m: Markup, keepDates: Boolean = false): Int {
    val subtype = when (m.kind) {
        MarkKind.Highlight -> 9; MarkKind.Underline -> 10; MarkKind.Squiggly -> 11; MarkKind.StrikeOut -> 12
        MarkKind.Rect -> 5; MarkKind.Ellipse -> 6; MarkKind.Note -> 1
        MarkKind.Stamp, MarkKind.TextBox, MarkKind.Picture, MarkKind.Icon -> 13
        MarkKind.Signature -> if (m.strokes.isNotEmpty()) 15 else 13
        else -> 15 // pen, highlighter, line, arrow, cloud: drawings
    }
    val an = Native.FPDFPage_CreateAnnot(page, subtype)
    if (an == 0L) throw IllegalStateException("The markup could not be added.")
    try {
        val alpha = (m.opacity * 255).roundToInt().coerceIn(0, 255)
        val c = m.color
        Native.FPDFAnnot_SetColor(an, 0, argbR(c), argbG(c), argbB(c), alpha)
        Native.FPDFAnnot_SetFlags(an, 4 /* print */)
        setStr(an, "T", m.author)
        setStr(an, "Contents", m.contents)
        setStr(an, "Subj", Annots.kindName(m.kind))
        setStr(an, "NM", UUID.randomUUID().toString())
        if (!keepDates) setStr(an, "CreationDate", Annots.pdfNow())
        setStr(an, "M", Annots.pdfNow())

        fun pageRect(r: VRect): FloatArray { val p = g.toPageRect(r); return floatArrayOf(p[0].toFloat(), p[3].toFloat(), p[2].toFloat(), p[1].toFloat()) } // left, top, right, bottom

        when (m.kind) {
            MarkKind.Highlight, MarkKind.Underline, MarkKind.StrikeOut, MarkKind.Squiggly -> {
                var all: VRect? = null
                for (q in m.quads) {
                    // corners: upper-left, upper-right, lower-left, lower-right (as seen)
                    val ul = g.toPage(q.x, q.y); val ur = g.toPage(q.right, q.y); val ll = g.toPage(q.x, q.bottom); val lr = g.toPage(q.right, q.bottom)
                    Native.FPDFAnnot_AppendAttachmentPoints(an, floatArrayOf(ul.x.toFloat(), ul.y.toFloat(), ur.x.toFloat(), ur.y.toFloat(), ll.x.toFloat(), ll.y.toFloat(), lr.x.toFloat(), lr.y.toFloat()))
                    all = all?.union(q) ?: q
                }
                all?.let { Native.FPDFAnnot_SetRect(an, pageRect(it.inflate(1.0))) }
            }
            MarkKind.Rect, MarkKind.Ellipse -> {
                Native.FPDFAnnot_SetRect(an, pageRect(m.rect.inflate(m.width / 2)))
                Native.FPDFAnnot_SetBorder(an, 0f, 0f, m.width.toFloat())
                if (argbA(m.fill) > 0) Native.FPDFAnnot_SetColor(an, 1, argbR(m.fill), argbG(m.fill), argbB(m.fill), alpha)
            }
            MarkKind.Note -> Native.FPDFAnnot_SetRect(an, pageRect(VRect(m.rect.x, m.rect.y, 20.0, 20.0)))
            MarkKind.Pen, MarkKind.Highlighter, MarkKind.Line, MarkKind.Arrow, MarkKind.Cloud, MarkKind.Signature -> if (subtype == 15) {
                val strokes = when (m.kind) {
                    MarkKind.Arrow -> Annots.arrowStrokes(m)
                    MarkKind.Cloud -> listOf(Annots.cloudStroke(m.rect, max(6.0, m.width * 3.5)))
                    else -> m.strokes
                }
                var all: VRect? = null
                for (s in strokes.filter { it.isNotEmpty() }) {
                    var pts = s.flatMap { p -> val q = g.toPage(p.x, p.y); listOf(q.x.toFloat(), q.y.toFloat()) }.toFloatArray()
                    if (pts.size == 2) pts = floatArrayOf(pts[0], pts[1], pts[0] + 0.01f, pts[1])
                    NativeX.annotAddInkStroke(an, pts)
                    for (p in s) { val v = VRect(p.x, p.y, 0.0, 0.0); all = all?.union(v) ?: v }
                }
                all?.let { Native.FPDFAnnot_SetRect(an, pageRect(it.inflate(m.width / 2 + 1))) }
                Native.FPDFAnnot_SetBorder(an, 0f, 0f, m.width.toFloat())
            } else {
                Native.FPDFAnnot_SetRect(an, pageRect(m.rect))
                for (obj in appearanceObjects(page, g, m)) Native.FPDFAnnot_AppendObject(an, obj)
            }
            MarkKind.Stamp, MarkKind.TextBox, MarkKind.Picture, MarkKind.Icon -> {
                Native.FPDFAnnot_SetRect(an, pageRect(m.rect))
                for (obj in appearanceObjects(page, g, m)) Native.FPDFAnnot_AppendObject(an, obj)
            }
        }
        setStr(an, Annots.MARK_KEY, Annots.json.encodeToString(StoredMarkup.serializer(), toStored(m, g)))
        touchRender(page) // let PDFium draw the standard appearance now, so it is saved with the file
        return Native.FPDFPage_GetAnnotIndex(page, an)
    } finally { Native.FPDFPage_CloseAnnot(an) }
}

private fun touchRender(page: Long) {
    val bmp = Native.FPDFBitmap_Create(1, 1, 1)
    Native.FPDF_RenderPageBitmap(bmp, page, 0, 0, 1, 1, 0, Pdfium.RENDER_ANNOT)
    Native.FPDFBitmap_Destroy(bmp)
}

/** The drawing of a stamp, text box, typed signature, icon or picture, as page objects in PDF space. */
private fun PdfDoc.appearanceObjects(page: Long, g: PageGeom, m: Markup): List<Long> {
    val objs = ArrayList<Long>()
    val c = m.color; val a = (m.opacity * 255).roundToInt().coerceIn(0, 255)
    val r = m.rect
    val right = g.rightDir; val up = g.upDir
    val rot = Affine(right.x, right.y, up.x, up.y, 0.0, 0.0)

    fun p(x: Double, y: Double): Pair<Float, Float> { val q = g.toPage(x, y); return q.x.toFloat() to q.y.toFloat() }

    fun rectPath(vr: VRect, radius: Double, stroke: Int, fill: Int, width: Double): Long {
        val rr = min(radius, min(vr.w, vr.h) / 2); val k = 0.5523 * rr
        val s = p(vr.x + rr, vr.y)
        val path = Native.FPDFPageObj_CreateNewPath(s.first, s.second)
        fun l(x: Double, y: Double) { val q = p(x, y); Native.FPDFPath_LineTo(path, q.first, q.second) }
        fun cb(x1: Double, y1: Double, x2: Double, y2: Double, x3: Double, y3: Double) {
            val p1 = p(x1, y1); val p2 = p(x2, y2); val p3 = p(x3, y3)
            Native.FPDFPath_BezierTo(path, p1.first, p1.second, p2.first, p2.second, p3.first, p3.second)
        }
        l(vr.right - rr, vr.y); cb(vr.right - rr + k, vr.y, vr.right, vr.y + rr - k, vr.right, vr.y + rr)
        l(vr.right, vr.bottom - rr); cb(vr.right, vr.bottom - rr + k, vr.right - rr + k, vr.bottom, vr.right - rr, vr.bottom)
        l(vr.x + rr, vr.bottom); cb(vr.x + rr - k, vr.bottom, vr.x, vr.bottom - rr + k, vr.x, vr.bottom - rr)
        l(vr.x, vr.y + rr); cb(vr.x, vr.y + rr - k, vr.x + rr - k, vr.y, vr.x + rr, vr.y)
        Native.FPDFPath_Close(path)
        val hasFill = argbA(fill) > 0; val hasStroke = width > 0 && argbA(stroke) > 0
        if (hasFill) Native.FPDFPageObj_SetFillColor(path, argbR(fill), argbG(fill), argbB(fill), argbA(fill) * a / 255)
        if (hasStroke) { Native.FPDFPageObj_SetStrokeColor(path, argbR(stroke), argbG(stroke), argbB(stroke), a); Native.FPDFPageObj_SetStrokeWidth(path, width.toFloat()) }
        Native.FPDFPath_SetDrawMode(path, if (hasFill) 1 else 0, if (hasStroke) 1 else 0)
        return path
    }

    fun text(t: String, size: Double, font: PdfFontSpec, vx: Double, vy: Double): Long {
        val f = loadFont(font)
        val q = g.toPage(vx, vy)
        return makeText(f, size, t, rot, q.x, q.y, (a shl 24) or (c and 0xFFFFFF), font)
    }

    // measures a line by making it and asking for its box
    fun width(t: String, size: Double, font: PdfFontSpec): Double {
        val obj = text(t, size, font, 0.0, 0.0)
        val o = DoubleArray(4)
        Native.FPDFPageObj_GetBounds(obj, o)
        Native.FPDFPageObj_Destroy(obj)
        return g.toViewRect(o[0], o[1], o[2], o[3]).w
    }

    fun fontFor(key: String, fallback: String) = (if (key.isNotEmpty()) Annots.fontResolver?.invoke(key) else null)
        ?: Annots.fontResolver?.invoke(fallback) ?: PdfFontSpec(fallback.removePrefix("std:").let { "std:$it" }, standard = fallback.removePrefix("std:"))

    /** A filled path object: [ops] (y down, inside [box]) scaled to fit and centred in [into]. */
    fun fillOutline(ops: List<PathOp>, box: VRect, into: VRect, argb: Int, alpha: Int): Long? {
        val k = min(into.w / box.w, into.h / box.h)
        val ox = into.x + (into.w - box.w * k) / 2 - box.x * k; val oy = into.y + (into.h - box.h * k) / 2 - box.y * k
        fun gp(x: Double, y: Double) = p(ox + x * k, oy + y * k)
        var path = 0L
        for (op in ops) {
            val p1 = gp(op.x1, op.y1)
            if (path == 0L) path = Native.FPDFPageObj_CreateNewPath(p1.first, p1.second)
            when (op.verb) {
                PathVerb.Move -> Native.FPDFPath_MoveTo(path, p1.first, p1.second)
                PathVerb.Line -> Native.FPDFPath_LineTo(path, p1.first, p1.second)
                PathVerb.Cubic -> { val p2 = gp(op.x2, op.y2); val p3 = gp(op.x3, op.y3); Native.FPDFPath_BezierTo(path, p1.first, p1.second, p2.first, p2.second, p3.first, p3.second) }
                PathVerb.Close -> Native.FPDFPath_Close(path)
            }
        }
        if (path == 0L) return null
        Native.FPDFPageObj_SetFillColor(path, argbR(argb), argbG(argb), argbB(argb), alpha)
        Native.FPDFPath_SetDrawMode(path, 2 /* non-zero winding */, 0)
        return path
    }

    when (m.kind) {
        MarkKind.Stamp -> {
            val font = fontFor(m.fontKey, "std:Helvetica-Bold")
            val pad = max(3.0, r.h * 0.08)
            val side = max(8.0, r.h * 0.2)   // room between the words and the frame's sides
            objs.add(rectPath(r.inflate(-1.5), min(8.0, r.h * 0.18), c, m.fill, max(1.5, r.h * 0.05)))
            val two = m.subText.isNotEmpty()
            var size = if (two) r.h * 0.5 else r.h * 0.62
            var w = width(m.text, size, font)
            if (w > r.w - 2 * side) size *= (r.w - 2 * side) / w
            w = width(m.text, size, font)
            val baseY = if (two) r.y + pad + size * 0.85 else r.y + (r.h + size * 0.7) / 2
            objs.add(text(m.text, size, font, r.x + (r.w - w) / 2, baseY))
            if (two) {
                val sf = fontFor("", "std:Helvetica")
                var ss = min(r.h * 0.22, size * 0.5)
                var sw = width(m.subText, ss, sf)
                if (sw > r.w - 2 * side) { ss *= (r.w - 2 * side) / sw; sw = width(m.subText, ss, sf) }
                objs.add(text(m.subText, ss, sf, r.x + (r.w - sw) / 2, r.bottom - pad - ss * 0.2))
            }
        }
        MarkKind.TextBox -> {
            val font = fontFor(m.fontKey, "std:Helvetica")
            if (argbA(m.fill) > 0 || m.width > 0) objs.add(rectPath(r, 0.0, c, m.fill, m.width))
            var y = r.y + 3 + m.fontSize * 0.9
            for (line in m.text.replace("\r", "").split('\n')) {
                if (line.isNotEmpty()) objs.add(text(line, m.fontSize, font, r.x + 4, y))
                y += m.fontSize * 1.25
            }
        }
        MarkKind.Signature -> if (m.image?.bitmap == null) {
            val outline = Annots.textOutlineResolver?.invoke(m.fontKey, m.text)?.takeIf { !it.second.isEmpty }
            if (outline != null) {
                // fit the ink box inside the signature box, keeping its shape
                val box = outline.second
                val inner = VRect(r.x + r.w * 0.04, r.y + r.h * 0.1, r.w * 0.92, r.h * 0.8)
                fillOutline(outline.first, box, inner, c, a)?.let { objs.add(it) }
            } else {
                val font = fontFor(m.fontKey, "std:Times-Italic")
                var size = r.h * 0.7
                var w = width(m.text, size, font)
                if (w > r.w) size *= r.w / w
                w = width(m.text, size, font)
                objs.add(text(m.text, size, font, r.x + (r.w - w) / 2, r.y + r.h * 0.72))
            }
        } else objs.add(imageObject(page, g, r, m.image!!))
        MarkKind.Icon -> {
            val glyph = Annots.glyphResolver?.invoke(m.fontKey, m.text)
            if (glyph != null && !glyph.second.isEmpty) fillOutline(glyph.first, glyph.second, r, c, a)?.let { objs.add(it) }
        }
        MarkKind.Picture -> m.image?.takeIf { it.bitmap != null || it.jpeg != null }?.let { objs.add(imageObject(page, g, r, it)) }
        else -> {}
    }
    return objs
}

/** An image object filling a view rect. */
internal fun PdfDoc.imageObject(page: Long, g: PageGeom, rect: VRect, img: ImageData): Long {
    val obj = Native.FPDFPageObj_NewImageObj(doc)
    var ok = false
    if (img.jpeg != null) ok = NativeX.loadJpegInline(longArrayOf(page), obj, img.jpeg) != 0
    if (!ok && img.bitmap != null) {
        val src = if (img.bitmap.config == Bitmap.Config.ARGB_8888) img.bitmap else img.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val bmp = NativeX.bitmapFromAndroid(src)
        if (bmp != 0L) {
            ok = Native.FPDFImageObj_SetBitmap(longArrayOf(page), obj, bmp) != 0
            Native.FPDFBitmap_Destroy(bmp)
        }
    }
    if (!ok) { Native.FPDFPageObj_Destroy(obj); throw IllegalStateException("The picture could not be added.") }
    val o = g.toPage(rect.x, rect.bottom)
    val xa = g.viewToPage.applyVector(rect.w, 0.0)
    val ya = g.viewToPage.applyVector(0.0, -rect.h)
    Native.FPDFImageObj_SetMatrix(obj, xa.x, xa.y, ya.x, ya.y, o.x, o.y)
    return obj
}
