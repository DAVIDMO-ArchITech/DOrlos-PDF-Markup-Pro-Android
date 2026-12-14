package com.dorlo.pdfmarkuppro.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** A text file as read: its text with \n line breaks, plus how to write it back the same way. */
class TextFile(val text: String, val charset: Charset, val bom: ByteArray, val crlf: Boolean) {
    fun encode(t: String): ByteArray = bom + (if (crlf) t.replace("\n", "\r\n") else t).toByteArray(charset)

    companion object {
        fun decode(b: ByteArray): TextFile {
            val (cs, bom) = when {
                b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> Charsets.UTF_8 to b.copyOf(3)
                b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> Charsets.UTF_16LE to b.copyOf(2)
                b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> Charsets.UTF_16BE to b.copyOf(2)
                else -> {
                    val ok = runCatching { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)) }.isSuccess
                    (if (ok) Charsets.UTF_8 else Charset.forName("windows-1252")) to ByteArray(0)
                }
            }
            val raw = String(b, bom.size, b.size - bom.size, cs)
            val crlf = raw.contains("\r\n")
            return TextFile(raw.replace("\r\n", "\n").replace('\r', '\n'), cs, bom, crlf)
        }
        fun blank() = TextFile("", Charsets.UTF_8, ByteArray(0), false)
    }
}

class TextSession(var uri: Uri?, var name: String, val file: TextFile, var writable: Boolean)

private class FindHighlight(val query: String, val current: Int) : VisualTransformation {
    override fun filter(text: androidx.compose.ui.text.AnnotatedString): TransformedText {
        if (query.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val s = buildAnnotatedString {
            append(text)
            var i = text.text.indexOf(query, ignoreCase = true); var n = 0
            while (i >= 0) {
                addStyle(SpanStyle(background = if (n == current) Color(0x99FF8A00) else Color(0x66FFD400)), i, i + query.length)
                n++; i = text.text.indexOf(query, i + query.length, ignoreCase = true)
            }
        }
        return TransformedText(s, OffsetMapping.Identity)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextScreen(session: TextSession, prefs: Prefs, onClose: () -> Unit, onSaved: (Uri) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val readOnly = session.file.text.length > 3_000_000
    var value by remember { mutableStateOf(TextFieldValue(session.file.text)) }
    var saved by remember { mutableStateOf(session.file.text) }
    val undo = remember { ArrayDeque<TextFieldValue>() }
    val redo = remember { ArrayDeque<TextFieldValue>() }
    var lastPush by remember { mutableLongStateOf(0L) }
    var finding by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hit by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var askSave by remember { mutableStateOf(false) }
    var closeAfter by remember { mutableStateOf(false) }
    val dirty = value.text != saved

    fun change(v: TextFieldValue) {
        if (v.text != value.text) {
            val now = System.currentTimeMillis()
            if (now - lastPush > 700 || undo.isEmpty()) { undo.addLast(value); if (undo.size > 200) undo.removeFirst(); lastPush = now }
            redo.clear()
        }
        value = v
    }

    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) { closeAfter = false; return@rememberLauncherForActivityResult }
        val text = value.text
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { Files.write(ctx.contentResolver, uri, session.file.encode(text)) } }
                .onSuccess {
                    Files.keepAccess(ctx, uri)
                    session.uri = uri; session.name = Files.displayName(ctx.contentResolver, uri); session.writable = true
                    saved = text; onSaved(uri); snack.showSnackbar("Saved as ${session.name}")
                    if (closeAfter) onClose()
                }
                .onFailure { snack.showSnackbar(it.message ?: "Saving didn't work.") }
        }
    }
    fun save(close: Boolean = false) {
        closeAfter = close
        val uri = session.uri
        if (uri == null || !session.writable) { saveAs.launch(session.name); return }
        val text = value.text
        scope.launch {
            try {
                withContext(Dispatchers.IO) { Files.write(ctx.contentResolver, uri, session.file.encode(text)) }
                saved = text; onSaved(uri)
                if (close) onClose() else snack.showSnackbar("Saved")
            } catch (e: Exception) {
                // no write access after all, or the provider refused: save a copy instead
                session.writable = false
                saveAs.launch(session.name)
                snack.showSnackbar("This file can't be changed in place. Choose where to save a copy.")
            }
        }
    }

    fun matches(): List<Int> {
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<Int>(); var i = value.text.indexOf(query, ignoreCase = true)
        while (i >= 0 && out.size < 10000) { out.add(i); i = value.text.indexOf(query, i + query.length, ignoreCase = true) }
        return out
    }
    fun goHit(d: Int) {
        val m = matches(); if (m.isEmpty()) return
        hit = (hit + d + m.size) % m.size
        value = value.copy(selection = TextRange(m[hit], m[hit] + query.length))
    }

    BackHandler {
        when { finding -> { finding = false; query = "" }; dirty -> askSave = true; else -> onClose() }
    }

    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    val focus = remember { FocusRequester() }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Surface(shadowElevation = 3.dp) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.height(56.dp).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (dirty) askSave = true else onClose() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                        Column(Modifier.weight(1f)) {
                            Text(session.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            Text((if (dirty) "Not saved · " else "") + (if (readOnly) "Read only (very large file) · " else "") + "Text · ${session.file.charset.displayName()}",
                                style = MaterialTheme.typography.labelSmall, color = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { undo.removeLastOrNull()?.let { redo.addLast(value); value = it } }, enabled = undo.isNotEmpty() && !readOnly) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                        IconButton(onClick = { redo.removeLastOrNull()?.let { undo.addLast(value); value = it } }, enabled = redo.isNotEmpty() && !readOnly) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                        IconButton(onClick = { finding = !finding }) { Icon(Icons.Filled.Search, "Find") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Save") }, leadingIcon = { Icon(Icons.Filled.Save, null) }, enabled = (dirty || session.uri == null) && !readOnly, onClick = { menu = false; save() })
                                DropdownMenuItem(text = { Text("Save a copy") }, leadingIcon = { Icon(Icons.Filled.SaveAs, null) }, onClick = { menu = false; saveAs.launch(session.name) })
                                DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = {
                                    menu = false
                                    val u = Files.shareUri(ctx, session.name, session.file.encode(value.text))
                                    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    i.clipData = ClipData.newRawUri(session.name, u)
                                    ctx.startActivity(Intent.createChooser(i, "Share"))
                                })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Wrap long lines") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.WrapText, null) },
                                    trailingIcon = { Checkbox(prefs.textWrap, null) }, onClick = { prefs.setText(wrap = !prefs.textWrap) })
                                DropdownMenuItem(text = { Text("Monospace font") }, leadingIcon = { Icon(Icons.Filled.Code, null) },
                                    trailingIcon = { Checkbox(prefs.textMono, null) }, onClick = { prefs.setText(mono = !prefs.textMono) })
                                DropdownMenuItem(text = { Text("Larger text") }, leadingIcon = { Icon(Icons.Filled.TextIncrease, null) }, onClick = { prefs.setText(size = (prefs.textSize + 1).coerceAtMost(30f)) })
                                DropdownMenuItem(text = { Text("Smaller text") }, leadingIcon = { Icon(Icons.Filled.TextDecrease, null) }, onClick = { prefs.setText(size = (prefs.textSize - 1).coerceAtLeast(9f)) })
                            }
                        }
                    }
                    if (finding) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val fr = remember { FocusRequester() }
                        LaunchedEffect(Unit) { delay(50); fr.requestFocus() }
                        BasicTextField(query, { query = it; hit = 0; val m = matches(); if (m.isNotEmpty()) value = value.copy(selection = TextRange(m[0], m[0] + it.length)) },
                            Modifier.weight(1f).focusRequester(fr), singleLine = true, textStyle = TextStyle(fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { goHit(1) }),
                            decorationBox = { inner -> Box { if (query.isEmpty()) Text("Find in text", color = MaterialTheme.colorScheme.onSurfaceVariant); inner() } })
                        val n = matches().size
                        if (query.isNotEmpty()) Text(if (n == 0) "0" else "${hit + 1}/$n", style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { goHit(-1) }, enabled = n > 0) { Icon(Icons.Filled.KeyboardArrowUp, "Previous") }
                        IconButton(onClick = { goHit(1) }, enabled = n > 0) { Icon(Icons.Filled.KeyboardArrowDown, "Next") }
                    }
                }
            }
        },
        bottomBar = {
            // the PDF tools, shown but unavailable for text files
            Surface(shadowElevation = 6.dp) {
                Row(Modifier.navigationBarsPadding().imePadding().fillMaxWidth().height(48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val dim = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                    for (ic in listOf(Icons.AutoMirrored.Filled.Comment, Icons.Filled.EditNote, Icons.Filled.Draw, Icons.Filled.FormatStrikethrough, Icons.Filled.GridView, Icons.Filled.ChromeReaderMode))
                        Icon(ic, null, tint = dim, modifier = Modifier.padding(horizontal = 9.dp).size(20.dp))
                    Spacer(Modifier.weight(1f))
                    val lines = remember(value.text) { value.text.count { it == '\n' } + 1 }
                    Text("$lines lines · ${value.text.length} chars", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    ) { pad ->
        val style = TextStyle(fontSize = prefs.textSize.sp, lineHeight = (prefs.textSize * 1.45f).sp, color = MaterialTheme.colorScheme.onSurface,
            fontFamily = if (prefs.textMono) FontFamily.Monospace else FontFamily.Default)
        BoxWithConstraints(Modifier.padding(pad).fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            val minW = maxWidth
            val field = @Composable { mod: Modifier ->
                BasicTextField(value, { if (!readOnly) change(it) }, mod.focusRequester(focus).padding(16.dp), readOnly = readOnly, textStyle = style,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), visualTransformation = if (finding) FindHighlight(query, hit) else VisualTransformation.None,
                    decorationBox = { inner -> Box { if (value.text.isEmpty()) Text("Start typing", style = style.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)); inner() } })
            }
            if (prefs.textWrap) field(Modifier.fillMaxSize().verticalScroll(vScroll))
            // inside a horizontal scroll the text gets unlimited width, so long lines stay on one line
            else field(Modifier.fillMaxHeight().verticalScroll(vScroll).horizontalScroll(hScroll).defaultMinSize(minWidth = minW))
        }
    }

    if (askSave) AlertDialog(onDismissRequest = { askSave = false }, title = { Text("Save changes?") },
        text = { Text("You changed ${session.name}. Save before closing?") },
        confirmButton = { TextButton(onClick = { askSave = false; save(close = true) }) { Text("Save") } },
        dismissButton = { Row { TextButton(onClick = { askSave = false; onClose() }) { Text("Don't save") }; TextButton(onClick = { askSave = false }) { Text("Cancel") } } })
}
