package com.dorlo.pdfmarkuppro.ui

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.dorlo.pdfmarkuppro.pdf.*
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class TextSel(val page: Int, val a: Int, val b: Int) { val start get() = min(a, b); val end get() = max(a, b) }
data class SelAnnot(val page: Int, val info: AnnotInfo)
data class SelObj(val page: Int, val info: ObjInfo)
data class ArmedStamp(val text: String, val color: Int, val withName: Boolean, val withDate: Boolean)

sealed class Dialog {
    data class AddNote(val page: Int, val x: Double, val y: Double) : Dialog()
    data class AddTextBox(val page: Int, val x: Double, val y: Double, val fill: Boolean, val initial: String = "") : Dialog()
    data class AddPageText(val page: Int, val x: Double, val y: Double) : Dialog()
    data class EditLine(val page: Int, val line: TextLine) : Dialog()
    data class EditComment(val page: Int, val info: AnnotInfo) : Dialog()
    data class EditTextBox(val page: Int, val info: AnnotInfo) : Dialog()
    data object ChooseStamp : Dialog()
    data object ChooseIcon : Dialog()
    data class ChooseSignature(val initials: Boolean) : Dialog()
    data class ConfirmRedact(val count: Int) : Dialog()
    data class RedactAsPicture(val pages: Set<Int>) : Dialog()
    data object GoToPage : Dialog()
}

/** Everything the document screen does with a PDF: tools, selections, search, and the edits themselves. */
@Stable
class DocController(val doc: PdfDoc, val viewer: ViewerState, val prefs: Prefs, private val scope: CoroutineScope) : TouchHandler {
    var toolSet by mutableStateOf<ToolSet?>(null)
    var tool by mutableStateOf<Tool?>(null); private set
    var color by mutableIntStateOf(0xFFDC2F3C.toInt())
    var width by mutableFloatStateOf(2f)

    var textSel by mutableStateOf<TextSel?>(null)
    var selAnnot by mutableStateOf<SelAnnot?>(null)
    var selObj by mutableStateOf<SelObj?>(null)
    var dialog by mutableStateOf<Dialog?>(null)
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set
    var version by mutableIntStateOf(0); private set   // bumps after every change (for undo buttons, lists)

    var armedStamp by mutableStateOf<ArmedStamp?>(null)
    var armedIcon by mutableStateOf<String?>(null)
    var armedSignature by mutableStateOf<SavedSignature?>(null)

    val redactions = mutableStateMapOf<Int, List<VRect>>()

    // search
    var query by mutableStateOf("")
    var hits by mutableStateOf<List<SearchHit>>(emptyList()); private set
    var hitIndex by mutableIntStateOf(-1)

    // in-progress gesture
    var liveStroke by mutableStateOf<Pair<Int, List<Pt>>?>(null); private set
    var liveRect by mutableStateOf<Triple<Int, Pt, Pt>?>(null); private set
    var liveText by mutableStateOf<TextSel?>(null); private set
    var liveMove by mutableStateOf<Offset?>(null); private set      // drag offset in screen px for a selection being moved
    var liveResize by mutableStateOf<Rect?>(null); private set      // new screen rect while resizing
    private var dragKind = 0  // 1 stroke, 2 rect, 3 text, 4 move annot, 5 resize annot, 6 move obj, 7 resize obj, 8 sel start, 9 sel end, 10 eraser, 11 word extend after long press
    private var anchorWord: IntRange = IntRange.EMPTY
    private var dragStart = Offset.Zero
    private var dragCorner = -1
    private var erased = HashSet<Int>()
    private var erasePage = -1

    private val annotCache = HashMap<Int, List<AnnotInfo>>()
    private val listener: (DocChange) -> Unit = { c ->
        scope.launch(Dispatchers.Main) {
            if (c.pages == null) annotCache.clear() else c.pages.forEach { annotCache.remove(it) }
            version++
            if (query.isNotEmpty()) runSearch(query, keepIndex = true)
        }
    }
    init { doc.listeners.add(listener) }
    fun dispose() { doc.listeners.remove(listener) }

    fun annots(page: Int): List<AnnotInfo> = annotCache.getOrPut(page) { runCatching { doc.getAnnots(page) }.getOrDefault(emptyList()) }

    fun chooseTool(t: Tool?) {
        tool = t
        clearSelection()
        liveStroke = null; liveRect = null; liveText = null
        if (t != null) {
            color = prefs.toolColor(t.name, t.defColor.toInt())
            width = prefs.toolWidth(t.name, t.defWidth)
            when (t) {
                Tool.Stamp -> if (armedStamp == null) dialog = Dialog.ChooseStamp
                Tool.Icon -> if (armedIcon == null) dialog = Dialog.ChooseIcon
                Tool.Sign -> dialog = Dialog.ChooseSignature(false)
                Tool.Initials -> dialog = Dialog.ChooseSignature(true)
                else -> {}
            }
        }
    }

    fun setToolColor(c: Int) {
        color = c
        tool?.let { prefs.setTool(it.name, c, width) }
        val s = selAnnot ?: return
        val m = s.info.mine ?: return
        if (m.kind == MarkKind.Picture || m.kind == MarkKind.Signature && m.image != null) return
        run("Change colour") { doc.updateMarkup(s.page, s.info.index, m.copy(color = c)) ; reselect(s.page, s.info.index) }
    }

    fun setToolWidth(w: Float) {
        width = w
        tool?.let { prefs.setTool(it.name, color, w) }
    }

    fun clearSelection() { textSel = null; selAnnot = null; selObj = null }

    /** Runs an edit off the main thread; failures become a message. */
    fun run(what: String, block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { withContext(Dispatchers.Default) { block() } }
            catch (e: CancellationException) { throw e }
            catch (e: UnsafeEditException) { message = "$what: this page can't be changed that way without affecting other content, so nothing was changed." }
            catch (e: Throwable) { message = e.message ?: "$what didn't work." }
            finally { busy = false }
        }
    }

    private fun reselect(page: Int, index: Int) {
        val a = runCatching { doc.getAnnots(page) }.getOrDefault(emptyList()).firstOrNull { it.index == index }
        scope.launch(Dispatchers.Main) { annotCache.remove(page); selAnnot = a?.let { SelAnnot(page, it) } }
    }

    fun undo() = run("Undo") { doc.undo()?.let { message = "Undone: $it" }; withContext(Dispatchers.Main) { clearSelection() } }
    fun redo() = run("Redo") { doc.redo()?.let { message = "Redone: $it" }; withContext(Dispatchers.Main) { clearSelection() } }

    private val author get() = prefs.author.ifBlank { "" }

    // ── touch ──────────────────────────────────────────────────────────────

    private fun tol() = 22.0 / viewer.pxPerPoint   // finger tolerance in points

    private fun annotAt(page: Int, x: Double, y: Double): AnnotInfo? =
        annots(page).filter { it.isComment && it.rect.inflate(tol() / 2).contains(x, y) }.minByOrNull { it.rect.w * it.rect.h }

    private fun selAnnotRect(): Rect? { val s = selAnnot ?: return null; return viewer.toScreen(s.page, s.info.rect) }
    private fun selObjRect(): Rect? { val s = selObj ?: return null; return viewer.toScreen(s.page, s.info.bounds) }
    private fun resizable(m: Markup?) = m != null && m.kind !in setOf(MarkKind.Highlight, MarkKind.Underline, MarkKind.StrikeOut, MarkKind.Squiggly, MarkKind.Note)

    override fun onDown(p: Offset): Boolean {
        dragStart = p
        val handle = 28f * density
        // dragging a selection's handles or body
        selAnnotRect()?.let { r ->
            val c = r.nearCorner(p, handle)
            if (c >= 0 && resizable(selAnnot!!.info.mine)) { dragKind = 5; dragCorner = c; return true }
            if (r.inflate(handle / 3).contains(p)) { dragKind = 4; return true }
        }
        selObjRect()?.let { r ->
            val c = r.nearCorner(p, handle)
            if (c >= 0) { dragKind = 7; dragCorner = c; return true }
            if (r.inflate(handle / 3).contains(p)) { dragKind = 6; return true }
        }
        textSel?.let { s ->
            val rs = doc.rangeRects(s.page, s.start, s.end)
            if (rs.isNotEmpty()) {
                val a = viewer.toScreen(s.page, rs.first()); val b = viewer.toScreen(s.page, rs.last())
                if ((p - a.bottomLeft).getDistance() < handle) { dragKind = 8; return true }
                if ((p - b.bottomRight).getDistance() < handle) { dragKind = 9; return true }
            }
        }
        val t = tool ?: return false
        if (!t.drag) return false
        val hp = viewer.hit(p) ?: return false
        when (t) {
            Tool.Pen, Tool.Highlighter -> { dragKind = 1; liveStroke = hp.page to listOf(Pt(hp.x, hp.y)) }
            Tool.Highlight, Tool.Underline, Tool.StrikeOut, Tool.RedactText -> {
                val c = doc.charAt(hp.page, hp.x, hp.y, tol())
                if (c >= 0) {   // text markups snap to whole words, like a long-press selection
                    dragKind = 3; anchorWord = wordOr(hp.page, c); liveText = TextSel(hp.page, anchorWord.first, anchorWord.last)
                }
                else if (t == Tool.Highlight || t == Tool.RedactText) { dragKind = 2; liveRect = Triple(hp.page, Pt(hp.x, hp.y), Pt(hp.x, hp.y)) }
                else return false
            }
            Tool.Eraser -> { dragKind = 10; erased = HashSet(); erasePage = hp.page; eraseAt(hp) }
            else -> { dragKind = 2; liveRect = Triple(hp.page, Pt(hp.x, hp.y), Pt(hp.x, hp.y)) }
        }
        return true
    }

    private val density get() = android.content.res.Resources.getSystem().displayMetrics.density

    private fun eraseAt(hp: PagePoint) {
        if (hp.page != erasePage) return
        for (a in annots(hp.page)) {
            if (a.index in erased || !a.isComment) continue
            val m = a.mine
            val inkish = a.subtype == 15 || m?.kind in setOf(MarkKind.Pen, MarkKind.Highlighter, MarkKind.Line, MarkKind.Arrow, MarkKind.Cloud, MarkKind.Rect, MarkKind.Ellipse)
            if (!inkish) continue
            if (a.rect.inflate(tol() / 3).contains(hp.x, hp.y)) {
                val near = m == null || m.strokes.isEmpty() || m.strokes.any { s -> s.any { abs(it.x - hp.x) < tol() && abs(it.y - hp.y) < tol() } } ||
                    m.kind in setOf(MarkKind.Rect, MarkKind.Ellipse, MarkKind.Cloud)
                if (near) erased.add(a.index)
            }
        }
        version++
    }

    val erasing get() = if (dragKind == 10) erasePage to erased.toSet() else null

    override fun onDrag(p: Offset) {
        when (dragKind) {
            1 -> liveStroke?.let { (pg, pts) -> val q = viewer.toPage(pg, p); liveStroke = pg to (pts + q) }
            2 -> liveRect?.let { (pg, a, _) -> val q = viewer.toPage(pg, p); val (w, h) = viewer.pageSize(pg); liveRect = Triple(pg, a, Pt(q.x.coerceIn(0.0, w), q.y.coerceIn(0.0, h))) }
            3 -> liveText?.let { s ->
                val q = viewer.toPage(s.page, p)
                val c = doc.charAt(s.page, q.x, q.y, tol() * 2)
                if (c >= 0) { val w = wordOr(s.page, c); liveText = TextSel(s.page, minOf(anchorWord.first, w.first), maxOf(anchorWord.last, w.last)) }
            }
            4, 6 -> liveMove = p - dragStart
            5, 7 -> {
                val r = (if (dragKind == 5) selAnnotRect() else selObjRect()) ?: return
                val nr = when (dragCorner) {
                    0 -> Rect(min(p.x, r.right - 8), min(p.y, r.bottom - 8), r.right, r.bottom)
                    1 -> Rect(r.left, min(p.y, r.bottom - 8), max(p.x, r.left + 8), r.bottom)
                    2 -> Rect(min(p.x, r.right - 8), r.top, r.right, max(p.y, r.top + 8))
                    else -> Rect(r.left, r.top, max(p.x, r.left + 8), max(p.y, r.top + 8))
                }
                liveResize = nr
            }
            8, 9 -> textSel?.let { s ->
                val q = viewer.toPage(s.page, p)
                val c = doc.charAt(s.page, q.x, q.y, tol() * 2)
                if (c >= 0) textSel = if (dragKind == 8) TextSel(s.page, c, s.end) else TextSel(s.page, s.start, c)
            }
            10 -> viewer.hit(p)?.let { eraseAt(it) }
            11 -> textSel?.let { s ->
                val q = viewer.toPage(s.page, p)
                val c = doc.charAt(s.page, q.x, q.y, tol() * 2)
                if (c >= 0) { val w = wordOr(s.page, c); textSel = TextSel(s.page, minOf(anchorWord.first, w.first), maxOf(anchorWord.last, w.last)) }
            }
        }
    }

    override fun onDragCancel() {
        liveStroke = null; liveRect = null; liveText = null; liveMove = null; liveResize = null; dragKind = 0; erased.clear()
    }

    override fun onDragEnd() {
        val t = tool
        when (dragKind) {
            1 -> liveStroke?.let { (pg, pts) ->
                if (pts.size >= 1 && t != null) {
                    val m = Markup(if (t == Tool.Highlighter) MarkKind.Highlighter else MarkKind.Pen, strokes = listOf(simplify(pts)),
                        color = color, width = width.toDouble(), opacity = if (t == Tool.Highlighter) 0.4 else 1.0, author = author)
                    run("Draw") { doc.addMarkup(pg, m) }
                }
            }
            2 -> liveRect?.let { (pg, a, b) ->
                val r = VRect.fromPoints(a.x, a.y, b.x, b.y)
                val small = r.w < 4 && r.h < 4
                when (t) {
                    Tool.Rect, Tool.Ellipse, Tool.Cloud -> if (!small) run("Shape") {
                        doc.addMarkup(pg, Markup(when (t) { Tool.Rect -> MarkKind.Rect; Tool.Ellipse -> MarkKind.Ellipse; else -> MarkKind.Cloud }, rect = r, color = color, width = width.toDouble(), author = author))
                    }
                    Tool.Line, Tool.Arrow -> if (!small) run("Line") {
                        doc.addMarkup(pg, Markup(if (t == Tool.Line) MarkKind.Line else MarkKind.Arrow, strokes = listOf(listOf(a, b)), color = color, width = width.toDouble(), author = author))
                    }
                    Tool.Highlight -> if (!small) run("Highlight") { doc.addMarkup(pg, Markup(MarkKind.Highlight, quads = listOf(r), color = color, author = author)) }
                    Tool.WhiteOut -> if (!small) run("White-out") { doc.addRect(pg, r, doc.sampleBackground(pg, r)) }
                    Tool.RedactArea, Tool.RedactText -> if (!small) redactions[pg] = (redactions[pg] ?: emptyList()) + r
                    else -> {}
                }
            }
            3 -> liveText?.let { s0 ->
                val s = trimmed(s0) ?: return@let
                val rects = doc.rangeRects(s.page, s.start, s.end)
                if (rects.isNotEmpty()) when (t) {
                    Tool.RedactText -> redactions[s.page] = (redactions[s.page] ?: emptyList()) + rects.map { it.inflate(0.5) }
                    Tool.Highlight, Tool.Underline, Tool.StrikeOut -> {
                        val kind = when (t) { Tool.Highlight -> MarkKind.Highlight; Tool.Underline -> MarkKind.Underline; else -> MarkKind.StrikeOut }
                        val text = doc.rangeText(s.page, s.start, s.end)
                        run(Annots.kindName(kind)) { doc.addMarkup(s.page, Markup(kind, quads = rects, color = color, author = author, contents = "")) }
                        if (text.isNotBlank()) Unit
                    }
                    else -> {}
                }
            }
            4 -> { val d = liveMove; val s = selAnnot
                if (d != null && s != null && d.getDistance() > 2) {
                    val dx = d.x / viewer.pxPerPoint; val dy = d.y / viewer.pxPerPoint
                    run("Move") { doc.moveAnnot(s.page, s.info.index, dx, dy); reselect(s.page, s.info.index) }
                } }
            5 -> { val nr = liveResize; val s = selAnnot; val m = s?.info?.mine
                if (nr != null && s != null && m != null) {
                    val tl = viewer.toPage(s.page, nr.topLeft); val br = viewer.toPage(s.page, nr.bottomRight)
                    val nm = m.copy(); Annots.reshape(nm, s.info.rect, VRect.fromPoints(tl.x, tl.y, br.x, br.y))
                    run("Resize") { val i = doc.updateMarkup(s.page, s.info.index, nm, "Resize markup"); reselect(s.page, i) }
                } }
            6 -> { val d = liveMove; val s = selObj
                if (d != null && s != null && d.getDistance() > 2) {
                    val dx = d.x / viewer.pxPerPoint; val dy = d.y / viewer.pxPerPoint
                    run("Move") { doc.moveObjects(s.page, listOf(s.info.index), dx, dy); reselectObj(s.page, s.info.index) }
                } }
            7 -> { val nr = liveResize; val s = selObj
                if (nr != null && s != null) {
                    val tl = viewer.toPage(s.page, nr.topLeft); val br = viewer.toPage(s.page, nr.bottomRight)
                    run("Resize") { doc.resizeObject(s.page, s.info.index, s.info.bounds, VRect.fromPoints(tl.x, tl.y, br.x, br.y)); reselectObj(s.page, s.info.index) }
                } }
            10 -> { val pg = erasePage; val ids = erased.toList()
                if (ids.isNotEmpty()) run("Erase") { doc.deleteAnnots(pg, ids) } }
        }
        liveStroke = null; liveRect = null; liveText = null; liveMove = null; liveResize = null; dragKind = 0; erased = HashSet()
    }

    private fun reselectObj(page: Int, index: Int) {
        val o = runCatching { doc.getObjects(page) }.getOrDefault(emptyList()).getOrNull(index)
        scope.launch(Dispatchers.Main) { selObj = o?.let { SelObj(page, it) } }
    }

    private fun simplify(pts: List<Pt>): List<Pt> {
        if (pts.size < 3) return pts
        val out = arrayListOf(pts[0]); val min = 0.6
        for (p in pts.drop(1)) { val l = out.last(); if (abs(p.x - l.x) + abs(p.y - l.y) >= min) out.add(p) }
        if (out.last() != pts.last()) out.add(pts.last())
        return out
    }

    var chromeToggle: (() -> Unit)? = null

    override fun onTap(p: Offset) {
        val hp = viewer.hit(p)
        val t = tool
        if (hp == null) { clearSelection(); return }
        when (t) {
            null, Tool.Highlight, Tool.Underline, Tool.StrikeOut, Tool.Pen, Tool.Highlighter, Tool.Rect, Tool.Ellipse, Tool.Line, Tool.Arrow, Tool.Cloud, Tool.Eraser -> {
                if (textSel != null) { textSel = null; return }
                val a = annotAt(hp.page, hp.x, hp.y)
                if (a != null) {
                    if (selAnnot?.info?.index == a.index && selAnnot?.page == hp.page) {
                        if (a.mine?.kind == MarkKind.TextBox) dialog = Dialog.EditTextBox(hp.page, a) else dialog = Dialog.EditComment(hp.page, a)
                    } else selAnnot = SelAnnot(hp.page, a)
                    return
                }
                if (selAnnot != null) { selAnnot = null; return }
                if (t == null) chromeToggle?.invoke()
            }
            Tool.Note -> dialog = Dialog.AddNote(hp.page, hp.x, hp.y)
            Tool.TextBox -> dialog = Dialog.AddTextBox(hp.page, hp.x, hp.y, fill = false)
            Tool.FillText -> dialog = Dialog.AddTextBox(hp.page, hp.x, hp.y, fill = true)
            Tool.Date -> placeTextBox(hp.page, hp.x, hp.y, LocalDate.now().format(DateTimeFormatter.ofPattern("MM/dd/yyyy")), 11.0, true)
            Tool.Check, Tool.Cross, Tool.Dot -> {
                val name = when (t) { Tool.Check -> "check"; Tool.Cross -> "close"; else -> "dot" }
                val s = if (t == Tool.Dot) 8.0 else 18.0
                run(t.label) { doc.addMarkup(hp.page, Markup(MarkKind.Icon, rect = centred(hp.page, hp.x, hp.y, s, s), color = color, text = name, fontKey = "icon:material", author = author)) }
            }
            Tool.Icon -> armedIcon?.let { name ->
                val s = 28.0
                run("Icon") { doc.addMarkup(hp.page, Markup(MarkKind.Icon, rect = centred(hp.page, hp.x, hp.y, s, s), color = color, text = name, fontKey = "icon:material", author = author)) }
            } ?: run { dialog = Dialog.ChooseIcon }
            Tool.Stamp -> armedStamp?.let { st -> placeStamp(hp.page, hp.x, hp.y, st) } ?: run { dialog = Dialog.ChooseStamp }
            Tool.Sign, Tool.Initials -> armedSignature?.let { sig -> placeSignature(hp.page, hp.x, hp.y, sig) } ?: run { dialog = Dialog.ChooseSignature(t == Tool.Initials) }
            Tool.AddText -> dialog = Dialog.AddPageText(hp.page, hp.x, hp.y)
            Tool.EditText -> {
                val lines = runCatching { doc.getTextLines(hp.page) }.getOrDefault(emptyList())
                val line = lines.filter { it.bounds.inflate(tol() / 3).contains(hp.x, hp.y) }.minByOrNull { it.bounds.w * it.bounds.h }
                if (line != null) dialog = Dialog.EditLine(hp.page, line) else message = "Tap a line of text to change it."
            }
            Tool.Select, Tool.AddImage, Tool.WhiteOut -> {
                val objs = runCatching { doc.getObjects(hp.page) }.getOrDefault(emptyList())
                val o = objs.filter { !it.bounds.isEmpty && it.bounds.inflate(tol() / 3).contains(hp.x, hp.y) && !(it.kind == ObjKind.Text && it.invisible) }
                    .minByOrNull { it.bounds.w * it.bounds.h }
                selObj = o?.let { SelObj(hp.page, it) }
                if (o == null && t == Tool.Select) message = "Nothing to select there."
            }
            Tool.RedactText, Tool.RedactArea -> {
                // tapping a marked area takes it off again
                val list = redactions[hp.page] ?: return
                val keep = list.filter { !it.contains(hp.x, hp.y) }
                if (keep.size != list.size) { if (keep.isEmpty()) redactions.remove(hp.page) else redactions[hp.page] = keep }
            }
        }
    }

    /** The word around character [c], or just that character when it isn't part of a word. */
    /** [s] without spaces or line breaks at either end; null when nothing but spaces is left. */
    private fun trimmed(s: TextSel): TextSel? {
        val t = doc.getText(s.page).text
        var a = s.start; var b = s.end
        while (a <= b && a in t.indices && t[a].isWhitespace()) a++
        while (b >= a && b in t.indices && t[b].isWhitespace()) b--
        return if (a > b) null else TextSel(s.page, a, b)
    }

    private fun wordOr(page: Int, c: Int): IntRange = doc.wordAt(page, c).takeIf { !it.isEmpty() } ?: (c..c)

    override fun onLongPress(p: Offset): Boolean {
        val hp = viewer.hit(p) ?: return false
        if (tool != null && tool?.set != ToolSet.Comment) return false
        val c = doc.charAt(hp.page, hp.x, hp.y, tol() / 2)
        if (c < 0) return false
        val w = doc.wordAt(hp.page, c)
        if (w.isEmpty()) return false
        selAnnot = null
        textSel = TextSel(hp.page, w.first, w.last)
        anchorWord = w
        dragKind = 11
        return true
    }

    // ── placing things ─────────────────────────────────────────────────────

    fun placeTextBox(page: Int, x: Double, y: Double, text: String, size: Double, fill: Boolean, fontKey: String = "std:Helvetica") {
        if (text.isBlank()) return
        val lines = text.replace("\r", "").split('\n')
        val tf = Fonts.byKey(fontKey)?.typeface ?: android.graphics.Typeface.SANS_SERIF
        val paint = android.graphics.Paint().apply { typeface = tf; textSize = size.toFloat() }
        val w = lines.maxOf { paint.measureText(it).toDouble() } + 10
        val h = lines.size * size * 1.25 + 6
        val top = if (fill) y - size * 0.9 else y
        run("Text") { doc.addMarkup(page, Markup(MarkKind.TextBox, rect = VRect(x - 4, top - 3, w, h), color = color, width = 0.0, text = text, fontSize = size, fontKey = fontKey, author = author)) }
    }

    /** A w×h box centred on (x, y), moved as needed so it stays on the page. */
    private fun centred(page: Int, x: Double, y: Double, w: Double, h: Double): VRect {
        val g = doc.geom(page)
        val left = (x - w / 2).coerceIn(0.0, max(0.0, g.width - w))
        val top = (y - h / 2).coerceIn(0.0, max(0.0, g.height - h))
        return VRect(left, top, w, h)
    }

    fun placeStamp(page: Int, x: Double, y: Double, st: ArmedStamp) {
        val sub = listOfNotNull(if (st.withName) prefs.author.takeIf { it.isNotBlank() } else null,
            if (st.withDate) LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) else null).joinToString(" · ")
        val w = max(120.0, st.text.length * 15.0 + 40); val h = if (sub.isEmpty()) 40.0 else 52.0
        run("Stamp") { doc.addMarkup(page, Markup(MarkKind.Stamp, rect = centred(page, x, y, w, h), color = st.color, text = st.text, subText = sub, author = author)) }
    }

    fun placeSignature(page: Int, x: Double, y: Double, s: SavedSignature) {
        val w = if (s.initials) 70.0 else 150.0; val h = w / 3
        val r = centred(page, x, y, w, h)
        val m = if (s.strokes.isNotEmpty()) {
            val k = w / 300.0
            Markup(MarkKind.Signature, strokes = s.strokes.map { st -> st.chunked(2).filter { it.size == 2 }.map { Pt(r.x + it[0] * k, r.y + it[1] * k) } },
                color = s.color, width = max(1.2, 3.0 * k), author = author)
        } else Markup(MarkKind.Signature, rect = r, color = s.color, text = s.text, fontKey = s.fontKey, author = author)
        run(if (s.initials) "Initials" else "Signature") { doc.addMarkup(page, m) }
    }

    fun addNote(page: Int, x: Double, y: Double, text: String) =
        run("Note") { doc.addMarkup(page, Markup(MarkKind.Note, rect = VRect(x - 10, y - 10, 20.0, 20.0), color = color, contents = text, author = author)) }

    fun addPageText(page: Int, x: Double, y: Double, text: String, font: FontChoice, size: Double, argb: Int) = run("Add text") {
        doc.addText(page, x, y + size * 0.8, text.replace("\r", "").split('\n'), font.spec, size, argb, size * 1.25)
    }

    fun editLine(page: Int, line: TextLine, text: String, font: FontChoice?, size: Double, argb: Int) = run("Edit text") {
        val matched = Fonts.match(line.font, line.bold, line.italic)
        val spec = font?.spec ?: PdfFontSpec("orig", useOriginal = true, fallback = matched.spec)
        val how = doc.replaceText(page, listOf(line), text.replace("\r", "").split('\n'), spec, size, argb)
        message = when (how) {
            TextEditResult.KeptOriginalFont -> "Text changed in the PDF's own font."
            TextEditResult.Replaced -> "Text changed (written in ${font?.label ?: matched.label})."
            TextEditResult.Covered -> "This page's text can't be rewritten safely, so the old line was covered and the new text written over it."
        }
    }

    fun addImage(bmp: Bitmap, jpeg: ByteArray?) {
        val page = viewer.currentPage()
        val (pw, ph) = viewer.pageSize(page)
        var w = pw * 0.5; var h = w * bmp.height / max(1, bmp.width)
        if (h > ph * 0.5) { h = ph * 0.5; w = h * bmp.width / max(1, bmp.height) }
        val r = VRect((pw - w) / 2, (ph - h) / 2, w, h)
        run("Add image") {
            doc.addImage(page, r, ImageData(bmp, jpeg))
            val objs = doc.getObjects(page)
            val o = objs.lastOrNull { it.kind == ObjKind.Image }
            withContext(Dispatchers.Main) { tool = Tool.Select; selObj = o?.let { SelObj(page, it) } }
        }
    }

    fun deleteSelected() {
        selAnnot?.let { s -> run("Delete") { doc.deleteAnnots(s.page, listOf(s.info.index)) }; selAnnot = null; return }
        selObj?.let { s -> run("Delete") {
            val removed = doc.deleteObjects(s.page, listOf(s.info.index))
            if (!removed) message = "That item couldn't be taken out without disturbing the page, so it was covered with the page colour instead."
        }; selObj = null }
    }

    fun markupFromSelection(kind: MarkKind) {
        val s = textSel ?: return
        val rects = doc.rangeRects(s.page, s.start, s.end)
        val c = when (kind) { MarkKind.Highlight -> prefs.toolColor("Highlight", 0xFFFFD400.toInt()); MarkKind.Underline -> prefs.toolColor("Underline", 0xFF2563EB.toInt()); else -> prefs.toolColor("StrikeOut", 0xFFDC2F3C.toInt()) }
        run(Annots.kindName(kind)) { doc.addMarkup(s.page, Markup(kind, quads = rects, color = c, author = author)) }
        textSel = null
    }

    fun redactSelection() {
        val s = textSel ?: return
        redactions[s.page] = (redactions[s.page] ?: emptyList()) + doc.rangeRects(s.page, s.start, s.end).map { it.inflate(0.5) }
        textSel = null
        if (toolSet != ToolSet.Redact) { toolSet = ToolSet.Redact; chooseTool(Tool.RedactText) }
    }

    fun selectedText(): String = textSel?.let { doc.rangeText(it.page, it.start, it.end).replace('\n', ' ').replace("  ", " ").trim() } ?: ""

    fun applyRedactions() {
        val areas = redactions.toMap()
        if (areas.isEmpty()) return
        scope.launch {
            busy = true
            try {
                val res = withContext(Dispatchers.Default) { doc.redact(areas, 0xFF000000.toInt()) }
                redactions.clear()
                message = "Redacted: ${res.textRemoved} characters, ${res.imagesCleared} picture areas, ${res.shapesRemoved} shapes, ${res.markupsRemoved} markups removed for good."
            } catch (e: UnsafeEditException) {
                dialog = Dialog.RedactAsPicture(areas.keys)
            } catch (e: Throwable) { message = e.message ?: "Redaction didn't work." }
            finally { busy = false }
        }
    }

    fun redactAsPicture() {
        val areas = redactions.toMap()
        run("Redact") { doc.redactAsPicture(areas, 0xFF000000.toInt()); withContext(Dispatchers.Main) { redactions.clear() }; message = "Redacted. The marked pages are now pictures, so nothing under the boxes remains." }
    }

    // ── search ─────────────────────────────────────────────────────────────

    private var searchJob: Job? = null
    fun runSearch(q: String, keepIndex: Boolean = false) {
        query = q
        searchJob?.cancel()
        if (q.isBlank()) { hits = emptyList(); hitIndex = -1; return }
        searchJob = scope.launch {
            delay(200)
            val r = withContext(Dispatchers.Default) { runCatching { doc.search(q) }.getOrDefault(emptyList()) }
            hits = r
            if (!keepIndex || hitIndex >= r.size) { hitIndex = if (r.isEmpty()) -1 else firstHitFrom(viewer.currentPage()); showHit() }
        }
    }
    private fun firstHitFrom(page: Int) = hits.indexOfFirst { it.page >= page }.let { if (it < 0) 0 else it }
    fun nextHit(d: Int) { if (hits.isEmpty()) return; hitIndex = (hitIndex + d + hits.size) % hits.size; showHit() }
    fun showHit() { val h = hits.getOrNull(hitIndex) ?: return; h.rects.firstOrNull()?.let { viewer.reveal(h.page, it) } }

    // ── lists ──────────────────────────────────────────────────────────────

    suspend fun allComments(): List<Pair<Int, AnnotInfo>> = withContext(Dispatchers.Default) {
        (0 until doc.pageCount).flatMap { p -> runCatching { doc.getAnnots(p) }.getOrDefault(emptyList()).filter { it.isComment }.map { p to it } }
    }

    fun newSignatureId() = UUID.randomUUID().toString()
}
