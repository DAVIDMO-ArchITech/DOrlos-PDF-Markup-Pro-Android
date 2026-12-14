package com.dorlo.pdfmarkuppro.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.TextFormat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorlo.pdfmarkuppro.pdf.PdfDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

private data class FlowColors(val bg: Color, val fg: Color, val dim: Color, val accent: Color)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlowScreen(doc: PdfDoc, prefs: Prefs, startPage: Int, onExit: (page: Int) -> Unit) {
    var blocks by remember { mutableStateOf<List<FlowBlock>?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showOutline by remember { mutableStateOf(false) }
    var showText by remember { mutableStateOf(false) }
    var collapsed by remember { mutableStateOf(setOf<Int>()) }
    val dark = isDark(prefs.theme)
    val theme = if (prefs.flowTheme == "auto") (if (dark) "dark" else "light") else prefs.flowTheme
    val col = when (theme) {
        "sepia" -> FlowColors(Color(0xFFF4ECD8), Color(0xFF433422), Color(0xFF7A6A55), Color(0xFF9A3412))
        "dark" -> FlowColors(Color(0xFF141416), Color(0xFFE4E4E7), Color(0xFF9CA3AF), Color(0xFFFF7A82))
        else -> FlowColors(Color(0xFFFFFFFF), Color(0xFF1F2328), Color(0xFF6B7280), Color(0xFFB21022))
    }
    val family = if (prefs.flowSerif) FontFamily.Serif else FontFamily.SansSerif

    LaunchedEffect(doc) {
        blocks = withContext(Dispatchers.Default) { Reflow.build(doc) { progress = it + 1 } }
        val i = blocks!!.indexOfFirst { it is FlowBlock.PageMark && it.page >= startPage }
        if (i > 0) list.scrollToItem(i)
    }
    fun currentPage() = blocks?.getOrNull(list.firstVisibleItemIndex)?.page ?: startPage
    BackHandler { onExit(currentPage()) }

    // which items are hidden by collapsed headings
    val hidden: Set<Int> = remember(blocks, collapsed) {
        val b = blocks ?: return@remember emptySet()
        val h = HashSet<Int>()
        for (ci in collapsed) {
            val head = b.getOrNull(ci) as? FlowBlock.Heading ?: continue
            var j = ci + 1
            while (j < b.size) { val x = b[j]; if (x is FlowBlock.Heading && x.level <= head.level) break; h.add(j); j++ }
        }
        h
    }

    Scaffold(
        containerColor = col.bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = col.bg, titleContentColor = col.fg, navigationIconContentColor = col.fg, actionIconContentColor = col.fg),
                navigationIcon = { IconButton(onClick = { onExit(currentPage()) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to pages") } },
                title = { Column { Text("Flow mode", fontSize = 18.sp); Text("Reflowed on this phone", fontSize = 11.sp, color = col.dim) } },
                actions = {
                    IconButton(onClick = { showOutline = true }, enabled = blocks?.any { it is FlowBlock.Heading } == true) { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, "Headings") }
                    IconButton(onClick = { showText = true }) { Icon(Icons.Filled.TextFormat, "Text settings") }
                },
            )
        },
    ) { pad ->
        val b = blocks
        if (b == null) {
            Column(Modifier.padding(pad).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator(progress = { progress / max(1f, doc.pageCount.toFloat()) })
                Spacer(Modifier.height(12.dp))
                Text("Preparing pages for reading… $progress / ${doc.pageCount}", color = col.dim)
            }
            return@Scaffold
        }
        if (b.none { it !is FlowBlock.PageMark }) {
            Box(Modifier.padding(pad).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("This PDF has no text to reflow. It may be a scan; pages are shown as pictures in the normal view.", color = col.dim)
            }
            return@Scaffold
        }
        val size = prefs.flowSize
        val lh = size * prefs.flowSpacing
        SelectionContainer {
            LazyColumn(state = list, modifier = Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp)) {
                itemsIndexed(b) { i, blk ->
                    if (i in hidden) return@itemsIndexed
                    when (blk) {
                        is FlowBlock.PageMark -> if (blk.page > 0) Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = col.dim.copy(alpha = 0.3f))
                            Text("  page ${blk.page + 1}  ", color = col.dim, fontSize = 11.sp)
                            HorizontalDivider(Modifier.weight(1f), color = col.dim.copy(alpha = 0.3f))
                        }
                        is FlowBlock.Heading -> Row(
                            Modifier.fillMaxWidth().clickable { collapsed = if (i in collapsed) collapsed - i else collapsed + i }.padding(top = (size * 0.9f).dp, bottom = (size * 0.35f).dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val hs = when (blk.level) { 1 -> size * 1.55f; 2 -> size * 1.3f; else -> size * 1.1f }
                            Text(blk.text, Modifier.weight(1f), color = col.fg, fontFamily = family, fontWeight = FontWeight.Bold, fontSize = hs.sp, lineHeight = (hs * 1.25f).sp)
                            Icon(if (i in collapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, if (i in collapsed) "Show section" else "Hide section", tint = col.dim)
                        }
                        is FlowBlock.Para -> Text(blk.text, Modifier.padding(bottom = (size * 0.8f).dp), color = col.fg, fontFamily = family,
                            fontSize = (if (blk.small) size * 0.85f else size).sp, lineHeight = (if (blk.small) lh * 0.85f else lh).sp,
                            fontWeight = if (blk.bold) FontWeight.SemiBold else FontWeight.Normal, fontStyle = if (blk.italic) FontStyle.Italic else FontStyle.Normal)
                        is FlowBlock.Item -> Row(Modifier.padding(bottom = (size * 0.4f).dp)) {
                            Text(if (blk.marker.any(Char::isLetterOrDigit)) blk.marker else "•", Modifier.width((size * 1.8f).dp), color = col.accent, fontFamily = family, fontSize = size.sp, lineHeight = lh.sp)
                            Text(blk.text, color = col.fg, fontFamily = family, fontSize = size.sp, lineHeight = lh.sp)
                        }
                        is FlowBlock.Picture -> FlowPicture(doc, blk)
                        is FlowBlock.Table -> Column(Modifier.fillMaxWidth().padding(bottom = (size * 0.8f).dp)) {
                            // on a phone, columns share the width by how much text they hold
                            val chars = blk.rows.first().indices.map { ci -> (blk.rows.maxOf { it.getOrNull(ci)?.length ?: 0 }.coerceIn(3, 30) + 2).toFloat() }
                            val total = chars.sum()
                            for ((ri, r) in blk.rows.withIndex()) {
                                if (ri > 0) HorizontalDivider(color = col.dim.copy(alpha = 0.2f))
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    for ((ci, c) in r.withIndex()) Text(c, Modifier.weight(chars[ci] / total).padding(end = 6.dp),
                                        color = col.fg, fontFamily = family, fontSize = (size * 0.9f).sp, lineHeight = (lh * 0.9f).sp,
                                        fontWeight = if (ri == 0) FontWeight.SemiBold else FontWeight.Normal)
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.navigationBarsPadding().height(40.dp)) }
            }
        }
    }

    if (showOutline) ModalBottomSheet(onDismissRequest = { showOutline = false }, containerColor = col.bg) {
        Text("Headings", color = col.fg, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        LazyColumn(Modifier.fillMaxHeight(0.75f).navigationBarsPadding()) {
            val heads = blocks.orEmpty().withIndex().filter { it.value is FlowBlock.Heading }
            itemsIndexed(heads) { _, (i, h) ->
                h as FlowBlock.Heading
                Text(h.text, color = col.fg, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = if (h.level == 1) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.fillMaxWidth().clickable {
                        showOutline = false
                        collapsed = collapsed - i
                        scope.launch { list.scrollToItem(i) }
                    }.padding(start = (24 + (h.level - 1) * 16).dp, end = 24.dp, top = 10.dp, bottom = 10.dp))
            }
        }
    }

    if (showText) ModalBottomSheet(onDismissRequest = { showText = false }) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Text", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("A", fontSize = 14.sp); Slider(prefs.flowSize, { prefs.setFlow(size = it.roundToInt().toFloat()) }, valueRange = 12f..32f, modifier = Modifier.weight(1f).padding(horizontal = 12.dp)); Text("A", fontSize = 26.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Line spacing", Modifier.width(110.dp)); Slider(prefs.flowSpacing, { prefs.setFlow(spacing = (it * 10).roundToInt() / 10f) }, valueRange = 1.2f..2.2f, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(prefs.flowSerif, { prefs.setFlow(serif = true) }, label = { Text("Serif", fontFamily = FontFamily.Serif) })
                FilterChip(!prefs.flowSerif, { prefs.setFlow(serif = false) }, label = { Text("Sans", fontFamily = FontFamily.SansSerif) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((key, label, c) in listOf(Triple("auto", "Auto", Color(0xFF9CA3AF)), Triple("light", "Light", Color.White), Triple("sepia", "Sepia", Color(0xFFF4ECD8)), Triple("dark", "Dark", Color(0xFF141416)))) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { prefs.setFlow(theme = key) }) {
                        Box(Modifier.size(40.dp).clip(CircleShape).background(c).then(if (prefs.flowTheme == key) Modifier.background(Color.Transparent) else Modifier),
                            contentAlignment = Alignment.Center) { if (prefs.flowTheme == key) Box(Modifier.size(12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)) }
                        Text(label, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun FlowPicture(doc: PdfDoc, blk: FlowBlock.Picture) {
    var img by remember(blk) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(blk) {
        img = withContext(Dispatchers.Default) {
            runCatching {
                val s = 2.0
                doc.renderBitmap(blk.page, s, (blk.rect.x * s).toInt(), (blk.rect.y * s).toInt(), (blk.rect.w * s).toInt(), (blk.rect.h * s).toInt()).asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).aspectRatio((blk.rect.w / blk.rect.h).toFloat().coerceIn(0.3f, 4f)).clip(RoundedCornerShape(6.dp))) {
        img?.let { Image(it, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
    }
}
