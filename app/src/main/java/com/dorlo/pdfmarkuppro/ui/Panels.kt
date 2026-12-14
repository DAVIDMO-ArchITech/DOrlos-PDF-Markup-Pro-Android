package com.dorlo.pdfmarkuppro.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dorlo.pdfmarkuppro.pdf.AnnotInfo
import com.dorlo.pdfmarkuppro.pdf.Bookmark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsSheet(c: DocController, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf<List<Pair<Int, AnnotInfo>>?>(null) }
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(c.version) { list = c.allComments() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxHeight(0.8f)) {
            Text("Comments", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp))
            OutlinedTextField(filter, { filter = it }, placeholder = { Text("Filter by words or author") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            val l = list
            if (l == null) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else {
                val shown = l.filter { (_, a) -> filter.isBlank() || listOf(a.contents, a.author, a.type).any { it.contains(filter, true) } }
                if (shown.isEmpty()) Text(if (l.isEmpty()) "No comments or markups yet." else "Nothing matches.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.navigationBarsPadding()) {
                    items(shown, key = { "${it.first}-${it.second.index}" }) { (p, a) ->
                        ListItem(
                            leadingContent = { Box(Modifier.size(14.dp).clip(CircleShape).background(Color(a.mine?.color ?: a.argb or 0xFF000000.toInt()))) },
                            overlineContent = { Text("Page ${p + 1} · ${a.type}") },
                            headlineContent = { Text(a.contents.ifBlank { a.mine?.text?.takeIf { it.isNotBlank() } ?: "(no comment)" }, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { val s = listOf(a.author, a.date).filter { it.isNotBlank() }.joinToString(" · "); if (s.isNotEmpty()) Text(s) },
                            modifier = Modifier.clickable { onDismiss(); c.viewer.reveal(p, a.rect); c.selAnnot = SelAnnot(p, a) },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksSheet(c: DocController, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf<List<Pair<Int, Bookmark>>?>(null) }
    LaunchedEffect(Unit) {
        list = withContext(Dispatchers.Default) {
            val out = ArrayList<Pair<Int, Bookmark>>()
            fun walk(bs: List<Bookmark>, d: Int) { for (b in bs) { out.add(d to b); walk(b.children, d + 1) } }
            walk(runCatching { c.doc.bookmarks() }.getOrDefault(emptyList()), 0)
            out
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxHeight(0.8f)) {
            Text("Bookmarks", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            val l = list
            if (l == null) Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else if (l.isEmpty()) Text("This PDF has no bookmarks.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else LazyColumn(Modifier.navigationBarsPadding()) {
                items(l) { (depth, b) ->
                    ListItem(headlineContent = { Text(b.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { if (b.page >= 0) Text("${b.page + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier.padding(start = (depth * 16).dp).clickable(enabled = b.page >= 0) { onDismiss(); c.viewer.scrollToPage(b.page) })
                }
            }
        }
    }
}

@Composable
fun PropertiesDialog(c: DocController, s: PdfSession, onDismiss: () -> Unit) {
    val doc = c.doc
    val rows = remember {
        listOf("File" to s.name, "Pages" to doc.pageCount.toString(),
            "Page size" to doc.geom(0).let { "%.0f × %.0f pt (%.1f × %.1f in)".format(it.width, it.height, it.width / 72, it.height / 72) },
            "Title" to doc.meta("Title"), "Author" to doc.meta("Author"), "Subject" to doc.meta("Subject"),
            "Made with" to doc.meta("Creator"), "PDF producer" to doc.meta("Producer"),
            "Protected" to if (doc.isEncrypted) "Yes" else "No").filter { it.second.isNotBlank() }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Document properties") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { for ((k, v) in rows) Row { Text(k, Modifier.width(110.dp), color = MaterialTheme.colorScheme.onSurfaceVariant); Text(v) } } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}
