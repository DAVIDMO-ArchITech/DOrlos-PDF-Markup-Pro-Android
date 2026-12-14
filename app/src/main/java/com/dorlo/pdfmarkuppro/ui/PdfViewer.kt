package com.dorlo.pdfmarkuppro.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.dorlo.pdfmarkuppro.pdf.DocChange
import com.dorlo.pdfmarkuppro.pdf.PdfDoc
import com.dorlo.pdfmarkuppro.pdf.Pt
import com.dorlo.pdfmarkuppro.pdf.VRect
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Where a screen point falls: page and point on that page (view space, points). */
data class PagePoint(val page: Int, val x: Double, val y: Double)

/** What the screen does with touches, set by the document screen for the active tool. */
interface TouchHandler {
    /** A finger went down. Return true to take this one-finger gesture (drawing, dragging a handle). */
    fun onDown(p: Offset): Boolean = false
    fun onDrag(p: Offset) {}
    fun onDragEnd() {}
    fun onDragCancel() {}
    fun onTap(p: Offset) {}
    /** Return true to keep receiving the drag that follows (text selection). */
    fun onLongPress(p: Offset): Boolean = false
}

/**
 * Pages stacked vertically. Coordinates: "content" pixels at zoom 1 (pages fit the width); screen = content × zoom − scroll.
 */
@Stable
class ViewerState(val doc: PdfDoc, private val scope: CoroutineScope, private val gapPx: Float, private val padPx: Float) {
    var viewW by mutableIntStateOf(0); private set
    var viewH by mutableIntStateOf(0); private set
    var zoom by mutableFloatStateOf(1f); private set
    var scrollX by mutableFloatStateOf(0f); private set
    var scrollY by mutableFloatStateOf(0f); private set
    var frame by mutableIntStateOf(0); private set          // bumps when a render lands
    var layoutVersion by mutableIntStateOf(0); private set
    // room left for the bars; the insets arrive after the first layout, so a change lays the pages out again
    var topInset = 0f
        set(v) { if (field != v) { field = v; if (viewW > 0) { relayout(); requestRenders() } } }
    var bottomInset = 0f
        set(v) { if (field != v) { field = v; if (viewW > 0) { relayout(); requestRenders() } } }
    /** Height of the on-screen keyboard, when it covers the pages. */
    var keyboard = 0f

    private var sizes: List<Pair<Double, Double>> = emptyList()
    private var tops = DoubleArray(0)
    private var lefts = DoubleArray(0)
    var baseScale = 1.0; private set
    var contentH = 0.0; private set
    val pageCount get() = sizes.size

    private class PageBmp(val bmp: Bitmap, val gen: Int)
    private class Detail(val page: Int, val rect: Rect, val zoom: Float, val bmp: Bitmap, val gen: Int)
    private val gens = HashMap<Int, Int>()
    private var allGen = 0
    private fun genOf(p: Int) = allGen * 100000 + (gens[p] ?: 0)

    private val base = object : LruCache<Int, PageBmp>(72 * 1024 * 1024) {
        override fun sizeOf(key: Int, value: PageBmp) = value.bmp.byteCount
    }
    @Volatile private var details: List<Detail> = emptyList()
    private val renderer = Dispatchers.Default.limitedParallelism(1)
    private var detailJob: Job? = null
    private val pending = HashSet<Int>()
    private var fling: Job? = null

    private val listener: (DocChange) -> Unit = { c ->
        scope.launch(Dispatchers.Main) {
            if (c.pages == null) { allGen++; relayout() } else for (p in c.pages) gens[p] = (gens[p] ?: 0) + 1
            details = emptyList()
            frame++
            requestRenders()
        }
    }

    init { doc.listeners.add(listener) }

    fun dispose() {
        doc.listeners.remove(listener)
        detailJob?.cancel(); fling?.cancel()
    }

    fun setViewport(w: Int, h: Int) {
        if (w == viewW && h == viewH) return
        val centerPage = if (sizes.isNotEmpty() && viewW > 0) currentPage() else -1
        viewW = w; viewH = h
        relayout()
        if (centerPage > 0) scrollToPage(centerPage, animate = false)
        requestRenders()
    }

    private fun relayout() {
        if (viewW <= 0) return
        sizes = (0 until doc.pageCount).map { val g = doc.geom(it); g.width to g.height }
        val maxW = sizes.maxOfOrNull { it.first } ?: 612.0
        baseScale = (viewW - 2 * padPx) / maxW
        tops = DoubleArray(sizes.size); lefts = DoubleArray(sizes.size)
        var y = padPx.toDouble() + topInset
        for ((i, s) in sizes.withIndex()) {
            tops[i] = y; lefts[i] = (viewW - s.first * baseScale) / 2
            y += s.second * baseScale + gapPx
        }
        contentH = y - gapPx + padPx + bottomInset
        layoutVersion++
        clamp()
    }

    // ── mapping ──
    fun pageRectContent(i: Int): Rect = Rect(lefts[i].toFloat(), tops[i].toFloat(), (lefts[i] + sizes[i].first * baseScale).toFloat(), (tops[i] + sizes[i].second * baseScale).toFloat())
    fun pageRectScreen(i: Int): Rect { val r = pageRectContent(i); return Rect(r.left * zoom - scrollX, r.top * zoom - scrollY, r.right * zoom - scrollX, r.bottom * zoom - scrollY) }
    fun toScreen(page: Int, x: Double, y: Double) = Offset(((lefts[page] + x * baseScale) * zoom - scrollX).toFloat(), ((tops[page] + y * baseScale) * zoom - scrollY).toFloat())
    fun toScreen(page: Int, r: VRect): Rect { val a = toScreen(page, r.x, r.y); val b = toScreen(page, r.right, r.bottom); return Rect(a, b) }
    val pxPerPoint get() = baseScale * zoom
    /** A screen point in a given page's space (may fall outside the page). */
    fun toPage(page: Int, p: Offset) = Pt(((p.x + scrollX) / zoom - lefts[page]) / baseScale, ((p.y + scrollY) / zoom - tops[page]) / baseScale)
    fun pageSize(page: Int) = sizes[page]

    /** The page under a screen point, or the nearest page when between pages (if [nearest]). */
    fun hit(p: Offset, nearest: Boolean = false): PagePoint? {
        if (sizes.isEmpty()) return null
        val cx = (p.x + scrollX) / zoom; val cy = (p.y + scrollY) / zoom
        var best = -1; var bestD = Double.MAX_VALUE
        for (i in sizes.indices) {
            val top = tops[i]; val bottom = top + sizes[i].second * baseScale
            val d = if (cy < top) top - cy else if (cy > bottom) cy - bottom else 0.0
            if (d < bestD) { bestD = d; best = i }
            if (top > cy + 10000) break
        }
        if (best < 0 || (!nearest && bestD > 0)) return null
        val x = (cx - lefts[best]) / baseScale; val y = (cy - tops[best]) / baseScale
        if (!nearest && (x < 0 || x > sizes[best].first)) return null
        return PagePoint(best, x.coerceIn(0.0, sizes[best].first), y.coerceIn(0.0, sizes[best].second))
    }

    fun visiblePages(): IntRange {
        if (sizes.isEmpty() || viewH == 0) return IntRange.EMPTY
        val top = scrollY / zoom; val bottom = (scrollY + viewH) / zoom
        var first = -1; var last = -1
        for (i in sizes.indices) {
            val t = tops[i]; val b = t + sizes[i].second * baseScale
            if (b >= top && t <= bottom) { if (first < 0) first = i; last = i } else if (t > bottom) break
        }
        return if (first < 0) IntRange.EMPTY else first..last
    }

    fun currentPage(): Int {
        if (sizes.isEmpty()) return 0
        val mid = (scrollY + viewH * 0.4f) / zoom
        for (i in sizes.indices) if (tops[i] + sizes[i].second * baseScale + gapPx / 2 >= mid) return i
        return sizes.size - 1
    }

    // ── movement ──
    private fun clamp() {
        val cw = viewW * zoom
        scrollX = if (cw <= viewW) (cw - viewW) / 2 else scrollX.coerceIn(0f, cw - viewW)
        val ch = (contentH * zoom).toFloat()
        scrollY = if (ch <= viewH) (ch - viewH) / 2 else scrollY.coerceIn(0f, ch - viewH)
    }

    fun panBy(dx: Float, dy: Float) { scrollX -= dx; scrollY -= dy; clamp(); afterMove() }

    fun zoomBy(factor: Float, focus: Offset) {
        val nz = (zoom * factor).coerceIn(0.5f, 10f)
        val cx = (focus.x + scrollX) / zoom; val cy = (focus.y + scrollY) / zoom
        zoom = nz
        scrollX = cx * nz - focus.x; scrollY = cy * nz - focus.y
        clamp(); afterMove()
    }

    fun stopFling() { fling?.cancel(); fling = null }

    fun fling(vx: Float, vy: Float) {
        stopFling()
        fling = scope.launch {
            var last = Offset.Zero
            Animatable(Offset.Zero, Offset.VectorConverter).animateDecay(Offset(vx, vy), exponentialDecay(frictionMultiplier = 1.4f)) {
                panBy(value.x - last.x, value.y - last.y); last = value
            }
        }
    }

    fun animateZoomTo(target: Float, focus: Offset) {
        stopFling()
        fling = scope.launch {
            val a = Animatable(zoom)
            a.animateTo(target, tween(220)) { zoomBy(value / zoom, focus) }
        }
    }

    fun scrollToPage(page: Int, animate: Boolean = true, yPoint: Double = 0.0) {
        if (page !in sizes.indices) return
        val target = ((tops[page] + yPoint * baseScale) * zoom - padPx - topInset).toFloat()
        stopFling()
        if (!animate) { scrollY = target; clamp(); afterMove(); return }
        fling = scope.launch {
            val a = Animatable(scrollY)
            a.animateTo(target, tween(260)) { scrollY = value; clamp(); afterMove() }
        }
    }

    /** Scrolls so a page area is in view (search hits, comments). */
    fun reveal(page: Int, r: VRect) {
        if (page !in sizes.indices) return
        val s = toScreen(page, r)
        val top = topInset + 8f; val bottom = viewH - maxOf(bottomInset, keyboard) - 8f
        if (s.top >= top && s.bottom <= bottom && s.left >= 0 && s.right <= viewW) return
        stopFling()
        val dy = s.center.y - (top + (bottom - top) * 0.35f)
        val dx = if (s.left < 0 || s.right > viewW) s.center.x - viewW / 2f else 0f
        fling = scope.launch {
            val a = Animatable(0f); var last = 0f
            a.animateTo(1f, tween(260)) { panBy(-(dx * (value - last)), -(dy * (value - last))); last = value }
        }
    }

    private fun afterMove() {
        requestRenders()
    }

    // ── rendering ──
    fun requestRenders() {
        if (viewW == 0) return
        val vis = visiblePages()
        if (vis.isEmpty()) return
        val want = (max(0, vis.first - 1)..min(sizes.size - 1, vis.last + 1))
        for (p in want) {
            val have = base.get(p)
            if ((have == null || have.gen != genOf(p)) && pending.add(p)) {
                val gen = genOf(p)
                val scale = baseScale * 1.0
                scope.launch(renderer) {
                    val bmp = runCatching { synchronized(com.dorlo.pdfmarkuppro.pdf.Pdfium.lock) { if (p < doc.pageCount) doc.renderBitmap(p, scale) else null } }.getOrNull()
                    withContext(Dispatchers.Main) {
                        pending.remove(p)
                        if (bmp != null) { base.put(p, PageBmp(bmp, gen)); frame++ }
                        if (genOf(p) != gen) requestRenders()
                    }
                }
            }
        }
        // a sharp render of what is on screen, once the view settles
        detailJob?.cancel()
        if (zoom > 1.05f) detailJob = scope.launch {
            delay(140)
            val z = zoom; val sx = scrollX; val sy = scrollY
            val jobs = vis.mapNotNull { p ->
                val pr = pageRectScreen(p)
                val vis2 = Rect(max(pr.left, 0f), max(pr.top, 0f), min(pr.right, viewW.toFloat()), min(pr.bottom, viewH.toFloat()))
                if (vis2.width <= 1 || vis2.height <= 1) null else Triple(p, vis2, genOf(p))
            }
            val out = withContext(renderer) {
                jobs.mapNotNull { (p, r, gen) ->
                    ensureActive()
                    val pr = pageRectScreen(p)
                    val bmp = runCatching {
                        doc.renderBitmap(p, baseScale * z, (r.left - pr.left).roundToInt(), (r.top - pr.top).roundToInt(), r.width.roundToInt(), r.height.roundToInt())
                    }.getOrNull() ?: return@mapNotNull null
                    // keep the place in content coordinates, so it stays put while panning
                    Detail(p, Rect((r.left + sx) / z, (r.top + sy) / z, (r.left + sx + bmp.width) / z, (r.top + sy + bmp.height) / z), z, bmp, gen)
                }
            }
            details = out
            frame++
        } else if (details.isNotEmpty()) { details = emptyList(); frame++ }
    }

    fun drawPages(ds: DrawScope, pageColor: Color, shadow: Color) = with(ds) {
        for (p in visiblePages()) {
            val r = pageRectScreen(p)
            drawRect(shadow, Offset(r.left - 1, r.top - 1), Size(r.width + 2, r.height + 2))
            drawRect(pageColor, r.topLeft, r.size)
            base.get(p)?.let { pb ->
                drawImage(pb.bmp.asImageBitmap(), srcOffset = IntOffset.Zero, srcSize = IntSize(pb.bmp.width, pb.bmp.height),
                    dstOffset = IntOffset(r.left.roundToInt(), r.top.roundToInt()), dstSize = IntSize(r.width.roundToInt(), r.height.roundToInt()))
            }
        }
        for (d in details) {
            if (d.gen != genOf(d.page)) continue
            val l = d.rect.left * zoom - scrollX; val t = d.rect.top * zoom - scrollY
            drawImage(d.bmp.asImageBitmap(), srcOffset = IntOffset.Zero, srcSize = IntSize(d.bmp.width, d.bmp.height),
                dstOffset = IntOffset(l.roundToInt(), t.roundToInt()), dstSize = IntSize((d.rect.width * zoom).roundToInt(), (d.rect.height * zoom).roundToInt()))
        }
    }
}

@Composable
fun rememberViewerState(doc: PdfDoc): ViewerState {
    val scope = rememberCoroutineScope()
    val d = LocalDensity.current
    val st = remember(doc) { ViewerState(doc, scope, with(d) { 10f * density }, with(d) { 8f * density }) }
    DisposableEffect(st) { onDispose { st.dispose() } }
    return st
}

@Composable
fun PdfPages(
    state: ViewerState,
    handler: TouchHandler,
    pageColor: Color,
    shadow: Color,
    onTapEmpty: () -> Unit,
    modifier: Modifier = Modifier,
    overlay: DrawScope.() -> Unit = {},
) {
    val vc = LocalViewConfiguration.current
    val currentHandler by rememberUpdatedState(handler)
    val currentTapEmpty by rememberUpdatedState(onTapEmpty)
    var lastTap by remember { mutableLongStateOf(0L) }
    var lastTapPos by remember { mutableStateOf(Offset.Zero) }

    Canvas(
        modifier
            .fillMaxSize()
            .onSizeChanged { state.setViewport(it.width, it.height) }
            .pointerInput(state) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    state.stopFling()
                    val h = currentHandler
                    val vt = VelocityTracker()
                    vt.addPosition(down.uptimeMillis, down.position)
                    var mode = if (h.onDown(down.position)) 2 else 0   // 0 undecided, 1 pan, 2 handler drag, 3 transform, 4 long-press drag, 5 done
                    var moved = false
                    var longDone = false
                    val t0 = down.uptimeMillis
                    var lastUp = t0
                    var pos = down.position
                    while (true) {
                        val ev = if (mode == 0 && !moved && !longDone) {
                            val remaining = vc.longPressTimeoutMillis - (lastUp - t0)
                            if (remaining <= 0) null else withTimeoutOrNull(remaining) { awaitPointerEvent() }
                        } else awaitPointerEvent()
                        if (ev == null) {
                            // held still: long press
                            if (h.onLongPress(pos)) mode = 4 else longDone = true
                            continue
                        }
                        lastUp = ev.changes.firstOrNull()?.uptimeMillis ?: lastUp
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            if (mode == 2 || mode == 4) h.onDragCancel()
                            mode = 3
                            val z = ev.calculateZoom(); val pan = ev.calculatePan(); val c = ev.calculateCentroid()
                            if (z != 1f) state.zoomBy(z, c)
                            state.panBy(pan.x, pan.y)
                            ev.changes.forEach { it.consume() }
                            continue
                        }
                        if (pressed.isEmpty()) {
                            val up = ev.changes.firstOrNull()
                            when (mode) {
                                0 -> if (!moved && !longDone) {
                                    val now = up?.uptimeMillis ?: t0
                                    if (now - lastTap < 300 && (pos - lastTapPos).getDistance() < vc.touchSlop * 3) {
                                        lastTap = 0
                                        state.animateZoomTo(if (state.zoom > 1.3f) 1f else 2.5f, pos)
                                    } else {
                                        lastTap = now; lastTapPos = pos
                                        h.onTap(pos)
                                    }
                                }
                                1 -> {
                                    val v = vt.calculateVelocity()
                                    if (abs(v.x) + abs(v.y) > 300) state.fling(v.x, v.y)
                                }
                                2, 4 -> h.onDragEnd()
                            }
                            break
                        }
                        val ch = pressed[0]
                        vt.addPosition(ch.uptimeMillis, ch.position)
                        val delta = ch.position - ch.previousPosition
                        pos = ch.position
                        if (!moved && (pos - down.position).getDistance() > vc.touchSlop) moved = true
                        when (mode) {
                            0 -> if (moved) { mode = 1; state.panBy((pos - down.position).x, (pos - down.position).y) }
                            1 -> state.panBy(delta.x, delta.y)
                            2, 4 -> h.onDrag(pos)
                            3 -> {}
                        }
                        ch.consume()
                    }
                }
            }
    ) {
        state.frame; state.zoom; state.scrollX; state.scrollY; state.layoutVersion
        state.drawPages(this, pageColor, shadow)
        overlay()
    }
}

/** Handles drawn on the corners of a selection box. */
fun DrawScope.selectionBox(r: Rect, color: Color, handles: Boolean, handlePx: Float) {
    drawRect(color, r.topLeft, r.size, style = Stroke(width = 2f * density))
    if (handles) for (c in listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight)) {
        drawCircle(Color.White, handlePx, c)
        drawCircle(color, handlePx, c, style = Stroke(2f * density))
    }
}

fun Rect.nearCorner(p: Offset, tol: Float): Int {
    val cs = listOf(topLeft, topRight, bottomLeft, bottomRight)
    for ((i, c) in cs.withIndex()) if ((c - p).getDistance() <= tol) return i
    return -1
}

fun Pt.toOffset() = Offset(x.toFloat(), y.toFloat())
