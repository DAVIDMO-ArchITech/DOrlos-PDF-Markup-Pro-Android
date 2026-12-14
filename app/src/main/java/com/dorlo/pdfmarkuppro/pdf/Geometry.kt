package com.dorlo.pdfmarkuppro.pdf

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 2-D affine transform (x' = a·x + c·y + e, y' = b·x + d·y + f). */
data class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun apply(x: Double, y: Double) = Pt(a * x + c * y + e, b * x + d * y + f)
    fun applyVector(x: Double, y: Double) = Pt(a * x + c * y, b * x + d * y)
    fun inverse(): Affine {
        val det = a * d - b * c
        if (abs(det) < 1e-12) return IDENTITY
        return Affine(d / det, -b / det, -c / det, a / det, (c * f - d * e) / det, (b * e - a * f) / det)
    }
    /** this, then o. */
    fun then(o: Affine) = Affine(
        a * o.a + b * o.c, a * o.b + b * o.d,
        c * o.a + d * o.c, c * o.b + d * o.d,
        e * o.a + f * o.c + o.e, e * o.b + f * o.d + o.f)
    fun toFloats() = floatArrayOf(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat(), e.toFloat(), f.toFloat())

    companion object {
        val IDENTITY = Affine(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        fun of(m: DoubleArray, o: Int = 0) = Affine(m[o], m[o + 1], m[o + 2], m[o + 3], m[o + 4], m[o + 5])
    }
}

data class Pt(val x: Double, val y: Double)

/** A rectangle in view space: points, origin at the page's top-left as displayed (rotation applied), y down. */
data class VRect(val x: Double, val y: Double, val w: Double, val h: Double) {
    val right get() = x + w
    val bottom get() = y + h
    val cx get() = x + w / 2
    val cy get() = y + h / 2
    val isEmpty get() = w <= 0 || h <= 0
    fun contains(px: Double, py: Double) = px >= x && px <= right && py >= y && py <= bottom
    fun intersects(o: VRect) = o.x < right && o.right > x && o.y < bottom && o.bottom > y
    fun inside(o: VRect) = x >= o.x - 0.01 && y >= o.y - 0.01 && right <= o.right + 0.01 && bottom <= o.bottom + 0.01
    fun union(o: VRect): VRect { val nx = min(x, o.x); val ny = min(y, o.y); return VRect(nx, ny, max(right, o.right) - nx, max(bottom, o.bottom) - ny) }
    fun inflate(d: Double) = VRect(x - d, y - d, w + 2 * d, h + 2 * d)
    fun offset(dx: Double, dy: Double) = VRect(x + dx, y + dy, w, h)

    companion object {
        val EMPTY = VRect(0.0, 0.0, 0.0, 0.0)
        fun fromPoints(x1: Double, y1: Double, x2: Double, y2: Double) = VRect(min(x1, x2), min(y1, y2), abs(x2 - x1), abs(y2 - y1))
    }
}

/** Display geometry of one page: size as shown and the mapping to PDF user space. */
class PageGeom(
    val width: Double, val height: Double,   // points, as displayed (rotation applied)
    val rotation: Int,                       // 0..3 quarter turns
    val viewToPage: Affine,
) {
    val pageToView = viewToPage.inverse()
    fun toPage(vx: Double, vy: Double) = viewToPage.apply(vx, vy)
    fun toView(px: Double, py: Double) = pageToView.apply(px, py)

    /** View rect → axis-aligned PDF rect (left, bottom, right, top). */
    fun toPageRect(r: VRect): DoubleArray {
        val a = toPage(r.x, r.y); val b = toPage(r.right, r.bottom)
        return doubleArrayOf(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }
    fun toViewRect(l: Double, b: Double, r: Double, t: Double): VRect {
        val p1 = toView(l, b); val p2 = toView(r, t)
        return VRect.fromPoints(p1.x, p1.y, p2.x, p2.y)
    }
    /** Unit vectors in PDF space for the view's +x (reading direction) and −y (up). */
    val rightDir: Pt get() { val v = viewToPage.applyVector(1.0, 0.0); val l = sqrt(v.x * v.x + v.y * v.y); return Pt(v.x / l, v.y / l) }
    val upDir: Pt get() { val v = viewToPage.applyVector(0.0, -1.0); val l = sqrt(v.x * v.x + v.y * v.y); return Pt(v.x / l, v.y / l) }
}
