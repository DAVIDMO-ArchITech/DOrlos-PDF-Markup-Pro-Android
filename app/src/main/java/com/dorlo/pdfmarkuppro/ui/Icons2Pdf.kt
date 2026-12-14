package com.dorlo.pdfmarkuppro.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.PathIterator
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import com.dorlo.pdfmarkuppro.pdf.PathOp
import com.dorlo.pdfmarkuppro.pdf.PathVerb
import com.dorlo.pdfmarkuppro.pdf.VRect

/** Icons that can be put on a page. They are drawn as vector outlines, so nothing needs embedding. */
object Icons2Pdf {
    val groups: List<Pair<String, List<Pair<String, ImageVector>>>> by lazy {
        listOf(
            "Marks" to listOf(
                "check" to Icons.Filled.Check, "check-circle" to Icons.Filled.CheckCircle, "check-box" to Icons.Filled.CheckBox,
                "done-all" to Icons.Filled.DoneAll, "close" to Icons.Filled.Close, "cancel" to Icons.Filled.Cancel,
                "dot" to Icons.Filled.Circle, "radio" to Icons.Filled.RadioButtonChecked, "add" to Icons.Filled.Add,
                "remove" to Icons.Filled.Remove, "star" to Icons.Filled.Star, "star-outline" to Icons.Outlined.StarOutline,
                "heart" to Icons.Filled.Favorite, "flag" to Icons.Filled.Flag, "bookmark" to Icons.Filled.Bookmark,
                "push-pin" to Icons.Filled.PushPin, "label" to Icons.AutoMirrored.Filled.Label, "verified" to Icons.Filled.Verified,
            ),
            "Status" to listOf(
                "warning" to Icons.Filled.Warning, "error" to Icons.Filled.Error, "info" to Icons.Filled.Info,
                "help" to Icons.AutoMirrored.Filled.Help, "priority" to Icons.Filled.PriorityHigh, "block" to Icons.Filled.Block,
                "lock" to Icons.Filled.Lock, "lock-open" to Icons.Filled.LockOpen, "thumb-up" to Icons.Filled.ThumbUp,
                "thumb-down" to Icons.Filled.ThumbDown, "new" to Icons.Filled.FiberNew, "schedule" to Icons.Filled.Schedule,
                "visibility" to Icons.Filled.Visibility, "visibility-off" to Icons.Filled.VisibilityOff, "bolt" to Icons.Filled.Bolt,
                "lightbulb" to Icons.Filled.Lightbulb, "build" to Icons.Filled.Build, "gavel" to Icons.Filled.Gavel,
            ),
            "Arrows" to listOf(
                "arrow-forward" to Icons.AutoMirrored.Filled.ArrowForward, "arrow-back" to Icons.AutoMirrored.Filled.ArrowBack,
                "arrow-up" to Icons.Filled.ArrowUpward, "arrow-down" to Icons.Filled.ArrowDownward, "north-east" to Icons.Filled.NorthEast,
                "south-east" to Icons.Filled.SouthEast, "south-west" to Icons.Filled.SouthWest, "north-west" to Icons.Filled.NorthWest,
                "undo" to Icons.AutoMirrored.Filled.Undo, "redo" to Icons.AutoMirrored.Filled.Redo, "refresh" to Icons.Filled.Refresh,
                "swap" to Icons.Filled.SwapHoriz, "double-arrow" to Icons.Filled.DoubleArrow, "trending-up" to Icons.AutoMirrored.Filled.TrendingUp,
                "trending-down" to Icons.AutoMirrored.Filled.TrendingDown, "east" to Icons.Filled.East, "chevron" to Icons.Filled.ChevronRight,
                "expand" to Icons.Filled.ExpandMore,
            ),
            "Office" to listOf(
                "person" to Icons.Filled.Person, "group" to Icons.Filled.Group, "phone" to Icons.Filled.Phone, "email" to Icons.Filled.Email,
                "home" to Icons.Filled.Home, "place" to Icons.Filled.Place, "event" to Icons.Filled.Event, "attach" to Icons.Filled.AttachFile,
                "description" to Icons.Filled.Description, "folder" to Icons.Filled.Folder, "edit" to Icons.Filled.Edit,
                "delete" to Icons.Filled.Delete, "print" to Icons.Filled.Print, "search" to Icons.Filled.Search,
                "money" to Icons.Filled.AttachMoney, "receipt" to Icons.Filled.Receipt, "cart" to Icons.Filled.ShoppingCart,
                "work" to Icons.Filled.Work, "school" to Icons.Filled.School, "settings" to Icons.Filled.Settings,
                "calculate" to Icons.Filled.Calculate, "chat" to Icons.AutoMirrored.Filled.Chat, "question" to Icons.Filled.QuestionMark,
                "pets" to Icons.Filled.Pets, "car" to Icons.Filled.DirectionsCar, "home-repair" to Icons.Filled.HomeRepairService,
            ),
        )
    }

    private val byName by lazy { groups.flatMap { it.second }.toMap() }

    fun vector(name: String) = byName[name]

    /** The outline of an icon in its 24×24 box (y down), as path operations. */
    fun outline(name: String): Pair<List<PathOp>, VRect>? {
        val v = byName[name] ?: return null
        val ops = ArrayList<PathOp>()
        fun walk(g: VectorGroup) {
            for (child in g) when (child) {
                is VectorGroup -> walk(child)
                is VectorPath -> addPath(PathParser().addPathNodes(child.pathData).toPath(), ops)
            }
        }
        walk(v.root)
        return if (ops.isEmpty()) null else ops to VRect(0.0, 0.0, v.viewportWidth.toDouble(), v.viewportHeight.toDouble())
    }

    /** The outline of [text] set in [typeface] (baseline at y = 0, y down), with its ink box. */
    fun textOutline(text: String, typeface: android.graphics.Typeface): Pair<List<PathOp>, VRect>? {
        if (text.isBlank()) return null
        val paint = android.graphics.Paint().apply { this.typeface = typeface; textSize = 100f }
        val ap = android.graphics.Path()
        paint.getTextPath(text, 0, text.length, 0f, 0f, ap)
        val b = android.graphics.RectF(); ap.computeBounds(b, true)
        if (b.isEmpty) return null
        val ops = ArrayList<PathOp>()
        addPath(ap.asComposePath(), ops)
        return if (ops.isEmpty()) null else ops to VRect(b.left.toDouble(), b.top.toDouble(), b.width().toDouble(), b.height().toDouble())
    }

    private fun addPath(p: Path, ops: MutableList<PathOp>) {
        val pts = FloatArray(8)
        val it = p.iterator(PathIterator.ConicEvaluation.AsQuadratics, 0.25f)
        while (it.hasNext()) {
            val seg = it.next(pts)
            fun d(i: Int) = pts[i].toDouble()
            when (seg) {
                PathSegment.Type.Move -> ops.add(PathOp(PathVerb.Move, d(0), d(1)))
                PathSegment.Type.Line -> ops.add(PathOp(PathVerb.Line, d(2), d(3)))
                PathSegment.Type.Quadratic -> {
                    // raise to a cubic
                    val x0 = d(0); val y0 = d(1); val qx = d(2); val qy = d(3); val x2 = d(4); val y2 = d(5)
                    ops.add(PathOp(PathVerb.Cubic, x0 + 2.0 / 3 * (qx - x0), y0 + 2.0 / 3 * (qy - y0), x2 + 2.0 / 3 * (qx - x2), y2 + 2.0 / 3 * (qy - y2), x2, y2))
                }
                PathSegment.Type.Cubic -> ops.add(PathOp(PathVerb.Cubic, d(2), d(3), d(4), d(5), d(6), d(7)))
                PathSegment.Type.Close -> ops.add(PathOp(PathVerb.Close))
                else -> {}
            }
        }
    }
}
