package com.dorlo.pdfmarkuppro.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorlo.pdfmarkuppro.pdf.*
import kotlin.math.roundToInt

@Composable
fun ColorRow(selected: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        for (c in MarkupColors) {
            val sel = (c or 0xFF000000.toInt()) == (selected or 0xFF000000.toInt())
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(Color(c))
                    .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { onPick(c) },
                contentAlignment = Alignment.Center,
            ) { if (sel) Icon(Icons.Filled.Check, null, tint = if (c == 0xFFFFFFFF.toInt() || c == 0xFFFFD400.toInt()) Color.Black else Color.White, modifier = Modifier.size(16.dp)) }
        }
    }
}

@Composable
fun FontPicker(selected: FontChoice?, onPick: (FontChoice?) -> Unit, allowOriginal: String? = null) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(selected?.label ?: allowOriginal ?: "Font", style = TextStyle(fontFamily = selected?.let { FontFamily(it.typeface) } ?: FontFamily.Default), modifier = Modifier.weight(1f))
            Text("▾")
        }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 420.dp)) {
            if (allowOriginal != null) DropdownMenuItem(text = { Text(allowOriginal) }, onClick = { onPick(null); open = false })
            var group = ""
            for (f in Fonts.all) {
                if (f.group != group) { group = f.group; Text(group, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 12.dp, top = 8.dp)) }
                DropdownMenuItem(text = { Text(f.label, fontFamily = FontFamily(f.typeface)) }, onClick = { onPick(f); open = false })
            }
        }
    }
}

@Composable
private fun SizeField(size: Double, onSize: (Double) -> Unit) {
    var txt by remember { mutableStateOf(if (size % 1.0 == 0.0) size.roundToInt().toString() else "%.1f".format(size)) }
    OutlinedTextField(txt, { txt = it; it.toDoubleOrNull()?.takeIf { v -> v in 2.0..200.0 }?.let(onSize) }, label = { Text("Size") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.width(96.dp))
}

@Composable
fun DocDialogs(c: DocController) {
    val d = c.dialog ?: return
    val close = { c.dialog = null }
    when (d) {
        is Dialog.AddNote -> TextEntryDialog("Sticky note", "Comment", "", true, close) { c.addNote(d.page, d.x, d.y, it); close() }
        is Dialog.AddTextBox -> {
            var size by remember { mutableDoubleStateOf(if (d.fill) 11.0 else 12.0) }
            var font by remember { mutableStateOf(Fonts.default) }
            var text by remember { mutableStateOf(d.initial) }
            AlertDialog(onDismissRequest = close, title = { Text(if (d.fill) "Fill in text" else "Text comment") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 90.dp), placeholder = { Text("Type here") })
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) { FontPicker(font, { if (it != null) font = it }) }
                            SizeField(size) { size = it }
                        }
                        ColorRow(c.color, { c.setToolColor(it) })
                    }
                },
                confirmButton = { TextButton(onClick = { c.placeTextBox(d.page, d.x, d.y, text, size, d.fill, font.key); close() }, enabled = text.isNotBlank()) { Text("Add") } },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        }
        is Dialog.AddPageText -> {
            var size by remember { mutableDoubleStateOf(12.0) }
            var font by remember { mutableStateOf(Fonts.default) }
            var text by remember { mutableStateOf("") }
            AlertDialog(onDismissRequest = close, title = { Text("Add text to the page") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 90.dp), placeholder = { Text("Type here") },
                            textStyle = TextStyle(fontFamily = FontFamily(font.typeface)))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) { FontPicker(font, { if (it != null) font = it }) }
                            SizeField(size) { size = it }
                        }
                        ColorRow(c.color, { c.setToolColor(it) })
                        Text("The text becomes part of the page, like the rest of the document.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = { TextButton(onClick = { c.addPageText(d.page, d.x, d.y, text, font, size, c.color); close() }, enabled = text.isNotBlank()) { Text("Add") } },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        }
        is Dialog.EditLine -> {
            val line = d.line
            var text by remember { mutableStateOf(line.text) }
            var font by remember { mutableStateOf<FontChoice?>(null) }
            var size by remember { mutableDoubleStateOf(Math.round(line.size * 10) / 10.0) }
            var argb by remember { mutableIntStateOf(line.argb) }
            val matched = remember(line) { Fonts.match(line.font, line.bold, line.italic) }
            AlertDialog(onDismissRequest = close, title = { Text("Edit text") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), textStyle = TextStyle(fontFamily = FontFamily((font ?: matched).typeface)))
                        Text("Font in the PDF: ${line.font.ifBlank { "unknown" }}${if (line.first.embedded) " (embedded)" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1f)) { FontPicker(font, { font = it }, allowOriginal = "Keep the PDF's font (or closest: ${matched.label})") }
                            SizeField(size) { size = it }
                        }
                        ColorRow(argb, { argb = it })
                        Text("Add lines with Enter; extra lines continue below with the same spacing.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = { TextButton(onClick = { c.editLine(d.page, line, text, font, size, argb); close() }) { Text("Change") } },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        }
        is Dialog.EditComment -> {
            var text by remember { mutableStateOf(d.info.contents) }
            AlertDialog(onDismissRequest = close,
                title = { Text(d.info.type) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (d.info.author.isNotBlank() || d.info.date.isNotBlank())
                            Text(listOf(d.info.author, d.info.date).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 100.dp), placeholder = { Text("Add a comment") })
                    }
                },
                confirmButton = { TextButton(onClick = { c.run("Comment") { c.doc.setAnnotContents(d.page, d.info.index, text) }; close() }) { Text("Save") } },
                dismissButton = {
                    Row {
                        TextButton(onClick = { c.run("Delete") { c.doc.deleteAnnots(d.page, listOf(d.info.index)) }; c.selAnnot = null; close() }) { Text("Delete") }
                        TextButton(onClick = close) { Text("Cancel") }
                    }
                })
        }
        is Dialog.EditTextBox -> {
            val m = d.info.mine!!
            var text by remember { mutableStateOf(m.text) }
            var size by remember { mutableDoubleStateOf(m.fontSize) }
            AlertDialog(onDismissRequest = close, title = { Text("Edit text") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 90.dp))
                        SizeField(size) { size = it }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val lines = text.replace("\r", "").split('\n')
                        val tf = Fonts.byKey(m.fontKey)?.typeface ?: android.graphics.Typeface.SANS_SERIF
                        val paint = android.graphics.Paint().apply { typeface = tf; textSize = size.toFloat() }
                        val w = lines.maxOf { paint.measureText(it).toDouble() } + 10
                        val nm = m.copy(text = text, fontSize = size, rect = VRect(m.rect.x, m.rect.y, w, lines.size * size * 1.25 + 6))
                        c.run("Edit text") { c.doc.updateMarkup(d.page, d.info.index, nm, "Edit text") }
                        c.selAnnot = null; close()
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        }
        Dialog.ChooseStamp -> StampDialog(c, close)
        Dialog.ChooseIcon -> IconDialog(c, close)
        is Dialog.ChooseSignature -> SignatureDialog(c, d.initials, close)
        is Dialog.ConfirmRedact -> AlertDialog(onDismissRequest = close, title = { Text("Apply redactions?") },
            text = { Text("${d.count} marked area${if (d.count == 1) "" else "s"} will be blacked out. The text, picture parts and markups under them are removed from the file for good. This can be undone until you close the document.") },
            confirmButton = { TextButton(onClick = { close(); c.applyRedactions() }) { Text("Redact") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        is Dialog.RedactAsPicture -> AlertDialog(onDismissRequest = close, title = { Text("Redact as a picture?") },
            text = { Text("Page ${d.pages.sorted().joinToString { (it + 1).toString() }} can't be rewritten without risking other content, so nothing was changed yet.\n\nThe safe way is to turn ${if (d.pages.size == 1) "that page" else "those pages"} into a picture with the areas blacked out. Nothing under the boxes survives, but text on ${if (d.pages.size == 1) "that page" else "those pages"} can no longer be selected or searched.") },
            confirmButton = { TextButton(onClick = { close(); c.redactAsPicture() }) { Text("Redact as picture") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        Dialog.GoToPage -> {
            var txt by remember { mutableStateOf("") }
            val n = c.doc.pageCount
            AlertDialog(onDismissRequest = close, title = { Text("Go to page") },
                text = { OutlinedTextField(txt, { txt = it.filter(Char::isDigit) }, label = { Text("Page (1–$n)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
                confirmButton = { TextButton(onClick = { txt.toIntOrNull()?.let { c.viewer.scrollToPage((it - 1).coerceIn(0, n - 1)) }; close() }) { Text("Go") } },
                dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        }
    }
}

@Composable
fun TextEntryDialog(title: String, label: String, initial: String, multiLine: Boolean, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = !multiLine, modifier = Modifier.fillMaxWidth().let { if (multiLine) it.heightIn(min = 100.dp) else it }) },
        confirmButton = { TextButton(onClick = { onOk(text) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun StampDialog(c: DocController, close: () -> Unit) {
    var withName by remember { mutableStateOf(true) }
    var withDate by remember { mutableStateOf(true) }
    var custom by remember { mutableStateOf("") }
    var customColor by remember { mutableIntStateOf(0xFF2563EB.toInt()) }
    fun pick(text: String, color: Int) { c.armedStamp = ArmedStamp(text, color, withName, withDate); close(); c.message = "Tap the page to place the stamp." }
    AlertDialog(onDismissRequest = close, title = { Text("Stamps") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyVerticalGrid(GridCells.Fixed(2), Modifier.heightIn(max = 300.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(StandardStamps) { (t, col) ->
                        Box(Modifier.clip(RoundedCornerShape(8.dp)).border(2.dp, Color(col), RoundedCornerShape(8.dp)).clickable { pick(t, col) }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text(t, color = Color(col), fontWeight = FontWeight.Bold, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(withName, { withName = it }); Text("Add my name") ; Spacer(Modifier.width(8.dp)); Checkbox(withDate, { withDate = it }); Text("Add date") }
                if (withName && c.prefs.author.isBlank()) Text("Set your name in Settings to show it on stamps.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(custom, { custom = it.uppercase() }, label = { Text("Custom stamp") }, singleLine = true, modifier = Modifier.weight(1f))
                    FilledTonalButton(onClick = { pick(custom.trim(), customColor) }, enabled = custom.isNotBlank()) { Text("Use") }
                }
                ColorRow(customColor, { customColor = it })
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } })
}

@Composable
private fun IconDialog(c: DocController, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("Icons") },
        text = {
            Column {
                ColorRow(c.color, { c.setToolColor(it) })
                Spacer(Modifier.height(8.dp))
                LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.heightIn(max = 380.dp)) {
                    for ((group, list) in Icons2Pdf.groups) {
                        item(span = { GridItemSpan(maxLineSpan) }) { Text(group, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) }
                        items(list) { (name, v) ->
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).clickable { c.armedIcon = name; close(); c.message = "Tap the page to place the icon." }, contentAlignment = Alignment.Center) {
                                Icon(v, name, tint = Color(c.color), modifier = Modifier.size(28.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Close") } })
}

@Composable
private fun SignatureDialog(c: DocController, initials: Boolean, close: () -> Unit) {
    val prefs = c.prefs
    var creating by remember { mutableStateOf(prefs.signatures.none { it.initials == initials }) }
    val what = if (initials) "initials" else "signature"
    if (!creating) {
        AlertDialog(onDismissRequest = close, title = { Text(if (initials) "Initials" else "Signature") },
            text = {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(prefs.signatures.filter { it.initials == initials }, key = { it.id }) { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                .clickable { c.armedSignature = s; close(); c.message = "Tap the page where the $what goes." }) { SignaturePreview(s) }
                            IconButton(onClick = { prefs.removeSignature(s.id); if (prefs.signatures.none { it.initials == initials }) creating = true }) { Icon(Icons.Filled.Delete, "Remove") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { creating = true }) { Text("Create new") } },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
        return
    }
    var tab by remember { mutableIntStateOf(0) }
    var strokes by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var typed by remember { mutableStateOf("") }
    var ink by remember { mutableIntStateOf(0xFF1E3A8A.toInt()) }
    var padW by remember { mutableFloatStateOf(1f) }
    AlertDialog(onDismissRequest = close, title = { Text("Create $what") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryTabRow(tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("Draw") })
                    Tab(tab == 1, { tab = 1 }, text = { Text("Type") })
                }
                if (tab == 0) {
                    Box(Modifier.fillMaxWidth().aspectRatio(3f).clip(RoundedCornerShape(8.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
                        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                            padW = size.width.toFloat()
                            // raw pointer events, so a stroke starts exactly where the finger lands (no touch-slop gap)
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                down.consume()
                                strokes = strokes + listOf(listOf(down.position))
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    ch.consume()
                                    strokes = strokes.dropLast(1) + listOf(strokes.last() + ch.position)
                                }
                            }
                        }) {
                            padW = size.width
                            drawLine(Color(0xFFCBD5E1), Offset(16f, size.height * 0.78f), Offset(size.width - 16f, size.height * 0.78f), 2f)
                            for (s in strokes) if (s.size > 1) {
                                val p = Path().apply { moveTo(s[0].x, s[0].y); s.drop(1).forEach { lineTo(it.x, it.y) } }
                                drawPath(p, Color(ink), style = Stroke(width = size.width / 100f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }
                        if (strokes.isEmpty()) Text("Sign here with your finger", color = Color(0xFF94A3B8), modifier = Modifier.align(Alignment.Center))
                    }
                    TextButton(onClick = { strokes = emptyList() }) { Text("Clear") }
                } else {
                    OutlinedTextField(typed, { typed = it }, label = { Text(if (initials) "Your initials" else "Your name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Box(Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(8.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                        Text(typed.ifBlank { if (initials) "AB" else "Your Name" }, fontFamily = FontFamily(Fonts.signature.typeface), fontSize = 34.sp, color = Color(ink))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (col in listOf(0xFF1E3A8A, 0xFF111111, 0xFFDC2F3C).map { it.toInt() })
                        Box(Modifier.size(30.dp).clip(CircleShape).background(Color(col)).border(if (ink == col) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape).clickable { ink = col })
                }
                Text("Saved on this phone only, for reuse.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = if (tab == 0) strokes.any { it.size > 1 } else typed.isNotBlank(), onClick = {
                val s = if (tab == 0) {
                    // normalise into a 300×100 box
                    val k = 300f / padW
                    SavedSignature(c.newSignatureId(), initials, strokes = strokes.filter { it.size > 1 }.map { st -> st.flatMap { listOf(it.x * k, it.y * k) } }, color = ink)
                } else SavedSignature(c.newSignatureId(), initials, text = typed.trim(), fontKey = Fonts.signature.key, color = ink)
                prefs.addSignature(s)
                c.armedSignature = s
                close()
                c.message = "Tap the page where the $what goes."
            }) { Text("Save and use") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } })
}

@Composable
fun SignaturePreview(s: SavedSignature) {
    if (s.strokes.isNotEmpty()) Canvas(Modifier.fillMaxSize().padding(4.dp)) {
        val k = minOf(size.width / 300f, size.height / 100f)
        val ox = (size.width - 300f * k) / 2
        for (st in s.strokes) {
            val pts = st.chunked(2).filter { it.size == 2 }
            if (pts.size < 2) continue
            val p = Path().apply { moveTo(ox + pts[0][0] * k, pts[0][1] * k); pts.drop(1).forEach { lineTo(ox + it[0] * k, it[1] * k) } }
            drawPath(p, Color(s.color), style = Stroke(width = 3f * k, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(s.text, fontFamily = FontFamily((Fonts.byKey(s.fontKey) ?: Fonts.signature).typeface), fontSize = 28.sp, color = Color(s.color))
    }
}
