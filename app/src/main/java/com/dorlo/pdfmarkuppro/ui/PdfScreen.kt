package com.dorlo.pdfmarkuppro.ui

import android.content.ClipData
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dorlo.pdfmarkuppro.pdf.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

class PdfSession(val doc: PdfDoc, var uri: Uri?, var name: String, var writable: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfScreen(session: PdfSession, prefs: Prefs, startPage: Int, onClose: (lastPage: Int) -> Unit, onSaved: (Uri) -> Unit) {
    val doc = session.doc
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewer = rememberViewerState(doc)
    val c = remember(doc) { DocController(doc, viewer, prefs, scope) }
    DisposableEffect(c) { onDispose { c.dispose() } }
    val snack = remember { SnackbarHostState() }
    val clipboard = LocalClipboard.current
    val dark = isDark(prefs.theme)

    var chrome by remember { mutableStateOf(true) }
    var searching by remember { mutableStateOf(false) }
    var flow by remember { mutableStateOf(false) }
    var showSets by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<String?>(null) }   // "comments", "bookmarks"
    var askSave by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var showProps by remember { mutableStateOf(true) }
    c.chromeToggle = { chrome = !chrome }

    LaunchedEffect(viewer.layoutVersion > 0) { if (viewer.layoutVersion > 0 && startPage > 0) viewer.scrollToPage(startPage, animate = false) }
    LaunchedEffect(c.message) { c.message?.let { snack.showSnackbar(it, withDismissAction = true); c.message = null } }
    // a "Tap the page..." hint has done its job once something is placed
    LaunchedEffect(c.version) { snack.currentSnackbarData?.takeIf { it.visuals.message.startsWith("Tap the page") }?.dismiss() }

    var pillVisible by remember { mutableStateOf(true) }
    LaunchedEffect(viewer.scrollY, viewer.zoom) { pillVisible = true; delay(1600); pillVisible = false }

    // ── saving ──
    fun bytesThen(after: suspend (ByteArray) -> Unit) = scope.launch {
        try { val b = withContext(Dispatchers.Default) { doc.saveToBytes() }; after(b) } catch (e: Throwable) { c.message = e.message ?: "Saving didn't work." }
    }
    var closeAfterSave by remember { mutableStateOf(false) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri == null) { closeAfterSave = false; return@rememberLauncherForActivityResult }
        bytesThen { b ->
            withContext(Dispatchers.IO) { Files.write(ctx.contentResolver, uri, b) }
            Files.keepAccess(ctx, uri)
            session.uri = uri; session.name = Files.displayName(ctx.contentResolver, uri); session.writable = true
            doc.markSaved(); onSaved(uri)
            c.message = "Saved as ${session.name}"
            if (closeAfterSave) onClose(viewer.currentPage())
        }
    }
    fun save(close: Boolean = false) {
        closeAfterSave = close
        val uri = session.uri
        if (uri == null || !session.writable) { saveAs.launch(session.name.removeSuffix(".pdf").removeSuffix(".PDF") + (if (uri == null) "" else " (edited)") + ".pdf"); return }
        bytesThen { b ->
            try {
                withContext(Dispatchers.IO) { Files.write(ctx.contentResolver, uri, b) }
                doc.markSaved(); onSaved(uri)
                c.message = "Saved"
                if (close) onClose(viewer.currentPage())
            } catch (e: Exception) {
                // no write access after all, or the provider refused: save a copy instead
                session.writable = false
                c.message = "This file can't be changed in place. Choose where to save a copy."
                saveAs.launch(session.name.removeSuffix(".pdf") + " (edited).pdf")
            }
        }
    }
    fun share() = bytesThen { b ->
        val uri = withContext(Dispatchers.IO) { Files.shareUri(ctx, session.name.let { if (it.endsWith(".pdf", true)) it else "$it.pdf" }, b) }
        val i = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = ClipData.newRawUri(session.name, uri)
        ctx.startActivity(Intent.createChooser(i, "Share PDF"))
    }
    fun print() = bytesThen { b -> Printing.print(ctx, session.name, b) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) { c.chooseTool(null); return@rememberLauncherForActivityResult }
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = Files.read(ctx.contentResolver, uri)
                    val isJpeg = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    var sample = 1
                    while (opts.outWidth / sample > 3000 || opts.outHeight / sample > 3000) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    bmp to (if (isJpeg && sample == 1) bytes else null)
                }.getOrNull()
            }
            if (r?.first == null) c.message = "That picture couldn't be read." else c.addImage(r.first, r.second)
        }
    }

    // ── OCR and conversion ──
    var workTitle by remember { mutableStateOf<String?>(null) }
    var workDone by remember { mutableIntStateOf(0) }
    var workTotal by remember { mutableIntStateOf(0) }
    var workJob by remember { mutableStateOf<Job?>(null) }
    var askOcrFirst by remember { mutableStateOf<String?>(null) }   // "word" / "excel" waiting for OCR
    val baseName = session.name.removeSuffix(".pdf").removeSuffix(".PDF")

    fun convert(kind: String, uri: Uri) {
        workTitle = if (kind == "word") "Converting to Word" else "Converting to Excel"; workDone = 0; workTotal = doc.pageCount
        workJob = scope.launch {
            try {
                val (count, bytes) = withContext(Dispatchers.Default) {
                    val o = java.io.ByteArrayOutputStream()
                    val n = if (kind == "word") Convert.toDocx(doc, baseName, o) { workDone = it + 1 } else Convert.toXlsx(doc, baseName, o) { workDone = it + 1 }
                    n to o.toByteArray()
                }
                if (count == 0) {
                    withContext(Dispatchers.IO) { runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) } }
                    c.message = "There's no text in this PDF to convert."
                } else {
                    withContext(Dispatchers.IO) { Files.write(ctx.contentResolver, uri, bytes) }
                    c.message = "Saved as ${Files.displayName(ctx.contentResolver, uri)}"
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) { c.message = e.message ?: "Converting didn't work." }
            finally { workTitle = null; workJob = null }
        }
    }
    val toWord = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.wordprocessingml.document")) { it?.let { u -> convert("word", u) } }
    val toExcel = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { it?.let { u -> convert("excel", u) } }
    fun pickConvertTarget(kind: String) = if (kind == "word") toWord.launch("$baseName.docx") else toExcel.launch("$baseName.xlsx")

    fun ocr(pages: List<Int>, then: String? = null) {
        if (pages.isEmpty()) { c.message = "Every page already has text, so search and copy already work."; return }
        workTitle = "Recognizing text"; workDone = 0; workTotal = pages.size
        workJob = scope.launch {
            var ok = false
            try {
                val found = withContext(Dispatchers.Default) { Ocr.recognize(ctx, doc, pages) { workDone = it } }
                val words = found.values.sumOf { it.size }
                if (words == 0) c.message = "No text was found. OCR works on printed text in pictures of pages."
                else {
                    withContext(Dispatchers.Default) { doc.addInvisibleTextPages(found, PdfFontSpec.HELVETICA) }
                    c.message = "Found $words words. You can now search, select and copy them. Save to keep this."
                    ok = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) { c.message = "Stopped. Nothing was changed." }
            catch (e: Throwable) { c.message = e.message ?: "Text recognition didn't work." }
            finally { workTitle = null; workJob = null }
            if (ok && then != null) pickConvertTarget(then)
        }
    }
    fun startConvert(kind: String) {
        scope.launch {
            val scanned = withContext(Dispatchers.Default) { Ocr.pagesWithoutText(doc).size == doc.pageCount }
            if (scanned) askOcrFirst = kind else pickConvertTarget(kind)
        }
    }
    // a scanned PDF: offer OCR once, when it opens
    LaunchedEffect(doc) {
        if (session.uri == null) return@LaunchedEffect
        val pages = withContext(Dispatchers.Default) { if (Ocr.looksScanned(doc)) Ocr.pagesWithoutText(doc) else emptyList() }
        if (pages.isNotEmpty() && snack.showSnackbar("This PDF looks scanned. Recognize its text so you can search and copy it?", "Recognize", true, SnackbarDuration.Long) == SnackbarResult.ActionPerformed) ocr(pages)
    }

    BackHandler {
        when {
            c.dialog != null -> c.dialog = null
            searching -> { searching = false; c.runSearch("") }
            c.textSel != null || c.selAnnot != null || c.selObj != null -> c.clearSelection()
            c.toolSet != null -> { c.toolSet = null; c.chooseTool(null) }
            flow -> flow = false
            doc.dirty -> askSave = true
            else -> onClose(viewer.currentPage())
        }
    }

    if (flow) {
        FlowScreen(doc, prefs, viewer.currentPage(), onExit = { page -> flow = false; viewer.scrollToPage(page, animate = false) })
        return
    }
    if (c.toolSet == ToolSet.Organize) {
        OrganizeScreen(c, onDone = { c.toolSet = null })
        return
    }

    val pageColor = Color.White
    // leave room for the bars, so the first page starts below the top bar and the last can scroll above the tools
    val ins = WindowInsets.systemBars
    val dens = LocalDensity.current
    val topIn = ins.getTop(dens) + with(dens) { 56.dp.toPx() }
    val bottomIn = ins.getBottom(dens) + with(dens) { 72.dp.toPx() }
    val kbIn = WindowInsets.ime.getBottom(dens).toFloat()
    SideEffect { viewer.topInset = topIn; viewer.bottomInset = bottomIn; viewer.keyboard = kbIn }
    val selColor = MaterialTheme.colorScheme.tertiary
    val density = LocalDensity.current.density
    Box(Modifier.fillMaxSize().background(if (dark) Color(0xFF26262A) else Color(0xFFE4E4E7))) {
        PdfPages(viewer, c, pageColor, Color(0x33000000), onTapEmpty = { chrome = !chrome }) { drawOverlay(c, viewer, selColor, density) }

        // ── top bar ──
        AnimatedVisibility(chrome || c.toolSet != null || searching, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                Column(Modifier.statusBarsPadding()) {
                    if (searching) SearchBar(c, onClose = { searching = false; c.runSearch("") })
                    else if (c.toolSet != null) Row(Modifier.height(56.dp).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { c.toolSet = null; c.chooseTool(null) }) { Icon(Icons.Filled.Close, "Close tools") }
                        Text(c.toolSet!!.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        c.version
                        IconButton(onClick = { c.undo() }, enabled = doc.canUndo && !c.busy) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                        IconButton(onClick = { c.redo() }, enabled = doc.canRedo && !c.busy) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
                        TextButton(onClick = { c.toolSet = null; c.chooseTool(null) }) { Text("Done", fontWeight = FontWeight.SemiBold) }
                    } else Row(Modifier.height(56.dp).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (doc.dirty) askSave = true else onClose(viewer.currentPage()) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                        Column(Modifier.weight(1f)) {
                            Text(session.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            c.version
                            if (doc.dirty) Text("Not saved", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { flow = true }) { Icon(Icons.Filled.ChromeReaderMode, "Flow mode") }
                        IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Search") }
                        IconButton(onClick = { panel = "comments" }) { Icon(Icons.AutoMirrored.Filled.Comment, "Comments") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Save") }, leadingIcon = { Icon(Icons.Filled.Save, null) }, onClick = { menu = false; save() }, enabled = doc.dirty || session.uri == null)
                                DropdownMenuItem(text = { Text("Save a copy") }, leadingIcon = { Icon(Icons.Filled.SaveAs, null) }, onClick = { menu = false; saveAs.launch(session.name.removeSuffix(".pdf") + " copy.pdf") })
                                DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = { menu = false; share() })
                                DropdownMenuItem(text = { Text("Print") }, leadingIcon = { Icon(Icons.Filled.Print, null) }, onClick = { menu = false; print() })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Organize pages") }, leadingIcon = { Icon(Icons.Filled.GridView, null) }, onClick = { menu = false; c.toolSet = ToolSet.Organize })
                                DropdownMenuItem(text = { Text("Bookmarks") }, leadingIcon = { Icon(Icons.Filled.Bookmarks, null) }, onClick = { menu = false; panel = "bookmarks" })
                                DropdownMenuItem(text = { Text("Go to page") }, leadingIcon = { Icon(Icons.Filled.Pages, null) }, onClick = { menu = false; c.dialog = Dialog.GoToPage })
                                DropdownMenuItem(text = { Text("Flatten markups") }, leadingIcon = { Icon(Icons.Filled.Layers, null) }, onClick = { menu = false; c.run("Flatten") { doc.flatten((0 until doc.pageCount).toList()) }; c.message = "Markups are now part of the pages." })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Recognize text (OCR)") }, leadingIcon = { Icon(Icons.Filled.DocumentScanner, null) }, onClick = { menu = false; scope.launch { ocr(withContext(Dispatchers.Default) { Ocr.pagesWithoutText(doc) }) } })
                                DropdownMenuItem(text = { Text("Convert to Word") }, leadingIcon = { Icon(Icons.Filled.Description, null) }, onClick = { menu = false; startConvert("word") })
                                DropdownMenuItem(text = { Text("Convert to Excel") }, leadingIcon = { Icon(Icons.Filled.TableChart, null) }, onClick = { menu = false; startConvert("excel") })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("Undo") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, null) }, enabled = doc.canUndo, onClick = { menu = false; c.undo() })
                                DropdownMenuItem(text = { Text("Redo") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Redo, null) }, enabled = doc.canRedo, onClick = { menu = false; c.redo() })
                                DropdownMenuItem(text = { Text("Document properties") }, leadingIcon = { Icon(Icons.Filled.Info, null) }, onClick = { menu = false; panel = "props" })
                            }
                        }
                    }
                    if (c.busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                }
            }
        }

        // ── page pill ──
        AnimatedVisibility(pillVisible, Modifier.align(Alignment.TopStart).statusBarsPadding().padding(top = 64.dp, start = 12.dp), enter = fadeIn(), exit = fadeOut()) {
            Surface(shape = RoundedCornerShape(50), color = Color(0xCC2A2A2E), modifier = Modifier.clickable { c.dialog = Dialog.GoToPage }) {
                viewer.scrollY
                Text("${viewer.currentPage() + 1} / ${doc.pageCount}", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp))
            }
        }

        // ── popups for selections ──
        SelectionPopups(c, clipboard, onComment = { s -> c.dialog = Dialog.EditComment(s.page, s.info) })

        // ── bottom: tools or the edit button ──
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            SnackbarHost(snack, Modifier.padding(bottom = 8.dp))
            val set = c.toolSet
            if (set == null) {
                AnimatedVisibility(chrome && !searching, Modifier.align(Alignment.End), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                    FloatingActionButton(onClick = { showSets = true }, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                        shape = CircleShape, modifier = Modifier.navigationBarsPadding().padding(end = 20.dp, bottom = 20.dp)) {
                        Icon(Icons.Filled.Edit, "Edit")
                    }
                }
            } else {
                if (set == ToolSet.Redact && c.redactions.isNotEmpty()) {
                    val n = c.redactions.values.sumOf { it.size }
                    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("$n area${if (n == 1) "" else "s"} marked", Modifier.weight(1f))
                            TextButton(onClick = { c.redactions.clear() }) { Text("Clear") }
                            Button(onClick = { c.dialog = Dialog.ConfirmRedact(n) }) { Text("Apply") }
                        }
                    }
                }
                val t = c.tool
                AnimatedVisibility(t != null && (t.hasColor || t.hasWidth) && showProps) {
                    ToolProps(c)
                }
                ToolStrip(c, set, onPickImage = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, onToggleProps = { showProps = !showProps })
            }
        }
    }

    if (showSets) ModalBottomSheet(onDismissRequest = { showSets = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Tools", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        for (s in ToolSet.entries) ListItem(
            headlineContent = { Text(s.label) }, supportingContent = { Text(s.blurb) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) { Icon(s.icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) } },
            modifier = Modifier.clickable {
                showSets = false; chrome = true
                c.toolSet = s
                c.chooseTool(when (s) { ToolSet.Comment -> Tool.Highlight; ToolSet.Edit -> Tool.EditText; ToolSet.FillSign -> Tool.FillText; ToolSet.Redact -> Tool.RedactText; else -> null })
            })
        Spacer(Modifier.navigationBarsPadding().height(16.dp))
    }

    when (panel) {
        "comments" -> CommentsSheet(c, onDismiss = { panel = null })
        "bookmarks" -> BookmarksSheet(c, onDismiss = { panel = null })
        "props" -> PropertiesDialog(c, session, onDismiss = { panel = null })
    }

    DocDialogs(c)

    workTitle?.let { title ->
        AlertDialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    LinearProgressIndicator(progress = { if (workTotal > 0) workDone.toFloat() / workTotal else 0f }, modifier = Modifier.fillMaxWidth())
                    Text(if (title.startsWith("Recognizing")) "Page ${minOf(workDone + 1, workTotal)} of $workTotal. Done on this phone; nothing is uploaded."
                         else "Page ${minOf(workDone + 1, workTotal)} of $workTotal", style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {},
            dismissButton = { if (title.startsWith("Recognizing")) TextButton(onClick = { workJob?.cancel() }) { Text("Stop") } })
    }
    askOcrFirst?.let { kind ->
        AlertDialog(onDismissRequest = { askOcrFirst = null }, title = { Text("Recognize the text first?") },
            text = { Text("This PDF is made of pictures of pages, so there's no text to convert yet. Recognize the text first (on this phone), then convert it?") },
            confirmButton = { TextButton(onClick = { askOcrFirst = null; scope.launch { ocr(withContext(Dispatchers.Default) { Ocr.pagesWithoutText(doc) }, then = kind) } }) { Text("Recognize and convert") } },
            dismissButton = { TextButton(onClick = { askOcrFirst = null }) { Text("Cancel") } })
    }
    if (askSave) AlertDialog(onDismissRequest = { askSave = false }, title = { Text("Save changes?") },
        text = { Text("You changed ${session.name}. Save before closing?") },
        confirmButton = { TextButton(onClick = { askSave = false; save(close = true) }) { Text("Save") } },
        dismissButton = {
            Row {
                TextButton(onClick = { askSave = false; onClose(viewer.currentPage()) }) { Text("Don't save") }
                TextButton(onClick = { askSave = false }) { Text("Cancel") }
            }
        })
}

@Composable
private fun SearchBar(c: DocController, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(c.query) }
    val kb = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.height(56.dp).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close search") }
        BasicTextField(text, { text = it; c.runSearch(it) }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
            textStyle = TextStyle(fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { kb?.hide(); c.showHit() }),
            decorationBox = { inner -> Box { if (text.isEmpty()) Text("Find in document", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 17.sp); inner() } })
        if (c.query.isNotEmpty()) Text(if (c.hits.isEmpty()) "0" else "${c.hitIndex + 1}/${c.hits.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(onClick = { c.nextHit(-1) }, enabled = c.hits.isNotEmpty()) { Icon(Icons.Filled.KeyboardArrowUp, "Previous") }
        IconButton(onClick = { c.nextHit(1) }, enabled = c.hits.isNotEmpty()) { Icon(Icons.Filled.KeyboardArrowDown, "Next") }
    }
}

@Composable
private fun ToolStrip(c: DocController, set: ToolSet, onPickImage: () -> Unit, onToggleProps: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
        Row(Modifier.navigationBarsPadding().fillMaxWidth().height(64.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (t in Tool.of(set)) {
                val sel = c.tool == t
                Column(
                    Modifier.width(66.dp).fillMaxHeight().clip(RoundedCornerShape(10.dp))
                        .background(if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable {
                            if (sel && (t.hasColor || t.hasWidth)) onToggleProps()
                            else { c.chooseTool(t); if (t == Tool.AddImage) onPickImage() }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box {
                        Icon(t.icon, t.label, tint = if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (sel && t.hasColor) Box(Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(9.dp).clip(CircleShape).background(Color(c.color)).border(1.dp, Color.White, CircleShape))
                    }
                    Text(t.label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (sel) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ToolProps(c: DocController) {
    val t = c.tool ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (t.hasColor) ColorRow(c.color, { c.setToolColor(it) })
            if (t.hasWidth) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Thickness", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(76.dp))
                Slider(c.width, { c.setToolWidth((it * 2).roundToInt() / 2f) }, valueRange = if (t == Tool.Highlighter) 4f..30f else 0.5f..12f, modifier = Modifier.weight(1f))
                Text("${c.width} pt", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(48.dp))
            }
        }
    }
}

@Composable
private fun BoxScope.SelectionPopups(c: DocController, clipboard: androidx.compose.ui.platform.Clipboard, onComment: (SelAnnot) -> Unit) {
    val viewer = c.viewer
    viewer.frame; viewer.scrollY; viewer.scrollX; viewer.zoom
    val scope = rememberCoroutineScope()
    val anchor: Rect? = c.textSel?.let { s -> c.doc.rangeRects(s.page, s.start, s.end).map { viewer.toScreen(s.page, it) }.reduceOrNull { a, b -> Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) } }
        ?: c.selAnnot?.let { viewer.toScreen(it.page, it.info.rect) }
        ?: c.selObj?.let { viewer.toScreen(it.page, it.info.bounds) }
    if (anchor == null || c.liveMove != null || c.liveResize != null) return
    val d = LocalDensity.current
    val popupH = with(d) { 52.dp.toPx() }
    val y = if (anchor.top - popupH - 16 > with(d) { 90.dp.toPx() }) anchor.top - popupH - 16 else anchor.bottom + 24
    Surface(
        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp,
        modifier = Modifier.offset { IntOffset(max(8f, minOf(anchor.left, viewer.viewW - with(d) { 300.dp.toPx() })).roundToInt(), y.roundToInt()) },
    ) {
        val fg = MaterialTheme.colorScheme.inverseOnSurface
        Row(Modifier.height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun Act(label: String, onClick: () -> Unit) = TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = fg)) { Text(label) }
            when {
                c.textSel != null -> {
                    Act("Copy") { val t = c.selectedText(); scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("text", t))) }; c.textSel = null; c.message = "Copied" }
                    IconButton(onClick = { c.markupFromSelection(MarkKind.Highlight) }) { Icon(Icons.Filled.BorderColor, "Highlight", tint = Color(0xFFFFD400)) }
                    IconButton(onClick = { c.markupFromSelection(MarkKind.Underline) }) { Icon(Icons.Filled.FormatUnderlined, "Underline", tint = fg) }
                    IconButton(onClick = { c.markupFromSelection(MarkKind.StrikeOut) }) { Icon(Icons.Filled.StrikethroughS, "Strike-out", tint = fg) }
                    Act("Redact") { c.redactSelection() }
                }
                c.selAnnot != null -> {
                    val s = c.selAnnot!!
                    IconButton(onClick = { onComment(s) }) { Icon(Icons.AutoMirrored.Filled.Comment, "Comment", tint = fg) }
                    if (s.info.mine?.kind == MarkKind.TextBox) IconButton(onClick = { c.dialog = Dialog.EditTextBox(s.page, s.info) }) { Icon(Icons.Filled.Edit, "Edit text", tint = fg) }
                    val m = s.info.mine
                    if (m != null && m.kind !in setOf(MarkKind.Picture, MarkKind.Signature)) {
                        var colors by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { colors = true }) { Box(Modifier.size(22.dp).clip(CircleShape).background(Color(m.color)).border(2.dp, fg, CircleShape)) }
                            DropdownMenu(colors, { colors = false }) { ColorRow(m.color, { c.setToolColor(it); colors = false }, Modifier.padding(12.dp).width(280.dp)) }
                        }
                    }
                    IconButton(onClick = { c.deleteSelected() }) { Icon(Icons.Filled.Delete, "Delete", tint = fg) }
                }
                c.selObj != null -> {
                    Text("  ${when (c.selObj!!.info.kind) { ObjKind.Text -> "Text"; ObjKind.Image -> "Picture"; ObjKind.Path -> "Shape"; else -> "Item" }}", color = fg, style = MaterialTheme.typography.labelLarge)
                    Text("  drag to move  ", color = fg.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                    IconButton(onClick = { c.deleteSelected() }) { Icon(Icons.Filled.Delete, "Delete", tint = fg) }
                }
            }
        }
    }
}

private fun DrawScope.drawOverlay(c: DocController, v: ViewerState, sel: Color, density: Float) {
    val vis = v.visiblePages()
    // search hits
    for ((i, h) in c.hits.withIndex()) {
        if (h.page !in vis) continue
        for (r in h.rects) { val s = v.toScreen(h.page, r); drawRect(if (i == c.hitIndex) Color(0x99FF8A00) else Color(0x55FFD400), s.topLeft, s.size) }
    }
    // marked redactions
    for ((p, rs) in c.redactions) if (p in vis) for (r in rs) {
        val s = v.toScreen(p, r)
        drawRect(Color(0x33DC2F3C), s.topLeft, s.size)
        drawRect(Color(0xFFDC2F3C), s.topLeft, s.size, style = Stroke(2f * density))
    }
    // text selection
    c.textSel?.let { t ->
        val rs = c.doc.rangeRects(t.page, t.start, t.end).map { v.toScreen(t.page, it) }
        for (s in rs) drawRect(sel.copy(alpha = 0.3f), s.topLeft, s.size)
        if (rs.isNotEmpty()) {
            val r = 9f * density
            drawCircle(sel, r, Offset(rs.first().left, rs.first().bottom + r * 0.9f)); drawLine(sel, rs.first().topLeft, rs.first().bottomLeft, 2f * density)
            drawCircle(sel, r, Offset(rs.last().right, rs.last().bottom + r * 0.9f)); drawLine(sel, rs.last().topRight, rs.last().bottomRight, 2f * density)
        }
    }
    val tool = c.tool
    val col = Color(c.color)
    c.liveText?.let { t ->
        val rs = c.doc.rangeRects(t.page, t.start, t.end)
        for (r in rs) {
            val s = v.toScreen(t.page, r)
            when (tool) {
                Tool.Underline -> drawLine(col, s.bottomLeft, s.bottomRight, max(2f, s.height * 0.08f))
                Tool.StrikeOut -> drawLine(col, Offset(s.left, s.center.y), Offset(s.right, s.center.y), max(2f, s.height * 0.08f))
                Tool.RedactText -> { drawRect(Color(0x33DC2F3C), s.topLeft, s.size); drawRect(Color(0xFFDC2F3C), s.topLeft, s.size, style = Stroke(2f * density)) }
                else -> drawRect(col.copy(alpha = 0.4f), s.topLeft, s.size)
            }
        }
    }
    c.liveStroke?.let { (pg, pts) ->
        if (pts.isNotEmpty()) {
            val path = Path(); val f = v.toScreen(pg, pts[0].x, pts[0].y); path.moveTo(f.x, f.y)
            for (p in pts.drop(1)) { val o = v.toScreen(pg, p.x, p.y); path.lineTo(o.x, o.y) }
            val w = (c.width * v.pxPerPoint).toFloat()
            drawPath(path, if (tool == Tool.Highlighter) col.copy(alpha = 0.4f) else col, style = Stroke(max(1f, w), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    c.liveRect?.let { (pg, a, b) ->
        val s = v.toScreen(pg, VRect.fromPoints(a.x, a.y, b.x, b.y))
        val w = max(1f, (c.width * v.pxPerPoint).toFloat())
        when (tool) {
            Tool.Rect -> drawRect(col, s.topLeft, s.size, style = Stroke(w))
            Tool.Ellipse -> drawOval(col, s.topLeft, s.size, style = Stroke(w))
            Tool.Cloud -> drawRect(col, s.topLeft, s.size, style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
            Tool.Line, Tool.Arrow -> { val p1 = v.toScreen(pg, a.x, a.y); val p2 = v.toScreen(pg, b.x, b.y); drawLine(col, p1, p2, w, StrokeCap.Round) }
            Tool.WhiteOut -> { drawRect(Color.White, s.topLeft, s.size); drawRect(Color(0xFF9CA3AF), s.topLeft, s.size, style = Stroke(1f * density, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))) }
            Tool.RedactArea, Tool.RedactText -> { drawRect(Color(0x33DC2F3C), s.topLeft, s.size); drawRect(Color(0xFFDC2F3C), s.topLeft, s.size, style = Stroke(2f * density)) }
            else -> drawRect(col.copy(alpha = 0.4f), s.topLeft, s.size)
        }
    }
    c.erasing?.let { (pg, ids) -> c.annots(pg).filter { it.index in ids }.forEach { a -> val s = v.toScreen(pg, a.rect); drawRect(Color(0x88FFFFFF), s.topLeft, s.size); drawRect(Color(0xFF6B7280), s.topLeft, s.size, style = Stroke(1.5f * density)) } }
    // selections
    val handle = 7f * density
    c.selAnnot?.let { s ->
        var r = c.liveResize ?: v.toScreen(s.page, s.info.rect)
        c.liveMove?.let { r = r.translate(it) }
        val resizable = s.info.mine != null && s.info.mine!!.kind !in setOf(MarkKind.Highlight, MarkKind.Underline, MarkKind.StrikeOut, MarkKind.Squiggly, MarkKind.Note)
        selectionBox(r.inflate(3f * density), sel, resizable && c.liveMove == null, handle)
    }
    c.selObj?.let { s ->
        var r = c.liveResize ?: v.toScreen(s.page, s.info.bounds)
        c.liveMove?.let { r = r.translate(it) }
        selectionBox(r, Color(0xFF16A34A), c.liveMove == null, handle)
    }
}
