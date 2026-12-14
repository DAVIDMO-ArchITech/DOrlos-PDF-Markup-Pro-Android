package com.dorlo.pdfmarkuppro.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorlo.pdfmarkuppro.pdf.PdfDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrganizeScreen(c: DocController, onDone: () -> Unit) {
    val doc = c.doc
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(setOf<Int>()) }
    val thumbs = remember { mutableStateMapOf<Int, ImageBitmap>() }
    var gen by remember { mutableIntStateOf(0) }
    var count by remember { mutableIntStateOf(doc.pageCount) }
    var moveTo by remember { mutableStateOf(false) }
    val renderer = remember { Dispatchers.Default.limitedParallelism(1) }
    // grid cells are 140-280dp wide: render at the larger size so thumbnails stay sharp
    val thumbPx = with(androidx.compose.ui.platform.LocalDensity.current) { 280.dp.toPx() }.toDouble().coerceAtMost(720.0)

    LaunchedEffect(c.version) { thumbs.clear(); gen++; count = doc.pageCount; selected = selected.filter { it < count }.toSet() }
    BackHandler { onDone() }

    val extract = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pages = selected.sorted()
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Files.write(ctx.contentResolver, uri, doc.extractPages(pages)) } }
                .onSuccess { c.message = "Saved ${pages.size} page${if (pages.size == 1) "" else "s"} as a new PDF." }
                .onFailure { c.message = it.message ?: "Couldn't save the pages." }
        }
    }
    val insertFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val at = (selected.maxOrNull()?.plus(1)) ?: count
        c.run("Insert pages") {
            val other = PdfDoc.open(Files.read(ctx.contentResolver, uri))
            try { doc.insertPagesFrom(other, at) } finally { other.close() }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.Filled.Close, "Close") } },
                title = { Text(if (selected.isEmpty()) "Organize pages" else "${selected.size} selected") },
                actions = {
                    c.version
                    IconButton(onClick = { c.undo() }, enabled = doc.canUndo && !c.busy) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                    IconButton(onClick = { c.redo() }, enabled = doc.canRedo && !c.busy) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                    TextButton(onClick = { selected = if (selected.size == count) emptySet() else (0 until count).toSet() }) { Text(if (selected.size == count) "None" else "All") }
                },
            )
        },
        bottomBar = {
            BottomAppBar {
                val any = selected.isNotEmpty() && !c.busy
                val sel = selected.sorted()
                @Composable fun Act(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) =
                    Column(Modifier.weight(1f).clickable(enabled = enabled, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(icon, label, tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f))
                        Text(label, fontSize = 10.sp, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f))
                    }
                Act(Icons.AutoMirrored.Filled.RotateLeft, "Left", any) { c.run("Turn") { doc.rotatePages(sel, -1) } }
                Act(Icons.AutoMirrored.Filled.RotateRight, "Right", any) { c.run("Turn") { doc.rotatePages(sel, 1) } }
                Act(Icons.Filled.Delete, "Delete", any && selected.size < count) { c.run("Delete pages") { doc.deletePages(sel) }; selected = emptySet() }
                Act(Icons.Filled.ContentCopy, "Duplicate", any) { c.run("Duplicate") { doc.duplicatePages(sel, sel.last() + 1) } }
                Act(Icons.Filled.SwapVert, "Move", any) { moveTo = true }
                Act(Icons.Filled.FileOpen, "Extract", any) { extract.launch("Pages ${sel.first() + 1}-${sel.last() + 1}.pdf") }
                var addMenu by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f)) {
                    Act(Icons.Filled.AddBox, "Insert", !c.busy) { addMenu = true }
                    DropdownMenu(addMenu, { addMenu = false }) {
                        DropdownMenuItem(text = { Text("Blank page") }, onClick = {
                            addMenu = false
                            val at = (selected.maxOrNull()?.plus(1)) ?: count
                            val g = doc.geom(minOf(at, count - 1).coerceAtLeast(0))
                            c.run("Insert blank page") { doc.insertBlankPage(at, g.width, g.height) }
                        })
                        DropdownMenuItem(text = { Text("Pages from another PDF") }, onClick = { addMenu = false; insertFrom.launch(arrayOf("application/pdf")) })
                    }
                }
            }
        },
    ) { pad ->
        LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items((0 until count).toList(), key = { "$gen-$it" }) { p ->
                val sel = p in selected
                LaunchedEffect(gen, p) {
                    if (thumbs[p] == null) thumbs[p] = withContext(renderer) {
                        runCatching { val g = doc.geom(p); doc.renderBitmap(p, thumbPx / maxOf(g.width, g.height)).asImageBitmap() }.getOrNull()
                    } ?: return@LaunchedEffect
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { selected = if (sel) selected - p else selected + p }) {
                    Box(Modifier.aspectRatio(0.77f).fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Color.White)
                        .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)),
                        contentAlignment = Alignment.Center) {
                        thumbs[p]?.let { Image(it, "Page ${p + 1}", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp)) }
                        if (sel) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                        }
                    }
                    Text("${p + 1}", fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }

    if (moveTo) {
        val sel = selected.sorted()
        TextEntryDialog("Move ${sel.size} page${if (sel.size == 1) "" else "s"}", "Put before page (1–${count + 1})", "", false, { moveTo = false }) { s ->
            moveTo = false
            val dest = (s.trim().toIntOrNull() ?: return@TextEntryDialog).coerceIn(1, count + 1) - 1
            c.run("Move pages") { doc.movePages(sel, dest - sel.count { it < dest }) }
            selected = emptySet()
        }
    }
}
