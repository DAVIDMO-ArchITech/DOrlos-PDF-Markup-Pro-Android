package com.dorlo.pdfmarkuppro.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class HomeTab(val label: String) { Home("Home"), Files("Files"), Starred("Starred") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    prefs: Prefs,
    onOpenRecent: (RecentFile) -> Unit,
    onOpenPdf: () -> Unit,
    onOpenText: () -> Unit,
    onOpenAny: () -> Unit,
    onNewText: () -> Unit,
    onNewPdf: () -> Unit,
    onPdfFromPhotos: () -> Unit,
    onSettings: () -> Unit,
) {
    var tab by remember { mutableStateOf(HomeTab.Home) }
    var searching by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var fabMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            if (searching) TopAppBar(
                navigationIcon = { IconButton(onClick = { searching = false; filter = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close search") } },
                title = { TextField(filter, { filter = it }, placeholder = { Text("Search recent files") }, singleLine = true, colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent), modifier = Modifier.fillMaxWidth()) },
            ) else TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(BrandRed), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Draw, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(if (tab == HomeTab.Home) "PDF Markup Pro" else tab.label, fontWeight = FontWeight.SemiBold)
                    }
                },
                actions = {
                    IconButton(onClick = { searching = true }) { Icon(Icons.Filled.Search, "Search") }
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == HomeTab.Home, { tab = HomeTab.Home }, icon = { Icon(if (tab == HomeTab.Home) Icons.Filled.Home else Icons.Outlined.Home, null) }, label = { Text("Home") })
                NavigationBarItem(tab == HomeTab.Files, { tab = HomeTab.Files }, icon = { Icon(if (tab == HomeTab.Files) Icons.Filled.Folder else Icons.Outlined.Folder, null) }, label = { Text("Files") })
                NavigationBarItem(tab == HomeTab.Starred, { tab = HomeTab.Starred }, icon = { Icon(if (tab == HomeTab.Starred) Icons.Filled.Star else Icons.Outlined.StarOutline, null) }, label = { Text("Starred") })
            }
        },
        floatingActionButton = {
            Box {
                FloatingActionButton(onClick = { fabMenu = true }, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, shape = CircleShape) {
                    Icon(Icons.Filled.Add, "New or open")
                }
                DropdownMenu(fabMenu, { fabMenu = false }) {
                    DropdownMenuItem(text = { Text("Open a PDF") }, leadingIcon = { Icon(Icons.Filled.PictureAsPdf, null) }, onClick = { fabMenu = false; onOpenPdf() })
                    DropdownMenuItem(text = { Text("Open a text file") }, leadingIcon = { Icon(Icons.Filled.Description, null) }, onClick = { fabMenu = false; onOpenText() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("New blank PDF") }, leadingIcon = { Icon(Icons.Filled.NoteAdd, null) }, onClick = { fabMenu = false; onNewPdf() })
                    DropdownMenuItem(text = { Text("PDF from photos") }, leadingIcon = { Icon(Icons.Filled.PhotoLibrary, null) }, onClick = { fabMenu = false; onPdfFromPhotos() })
                    DropdownMenuItem(text = { Text("New text file") }, leadingIcon = { Icon(Icons.Filled.EditNote, null) }, onClick = { fabMenu = false; onNewText() })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                HomeTab.Home -> RecentList(prefs, prefs.recents.filter { filter.isBlank() || it.name.contains(filter, true) }, onOpenRecent,
                    empty = { EmptyState(Icons.AutoMirrored.Filled.InsertDriveFile, "No recent files", "PDFs and text files you open show up here.", "Open a file", onOpenAny) })
                HomeTab.Starred -> RecentList(prefs, prefs.recents.filter { it.starred && (filter.isBlank() || it.name.contains(filter, true)) }, onOpenRecent,
                    empty = { EmptyState(Icons.Outlined.StarOutline, "Nothing starred", "Star a file from its menu to keep it here.", null, {}) })
                HomeTab.Files -> FilesTab(onOpenPdf, onOpenText, onOpenAny)
            }
        }
    }
}

@Composable
private fun EmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String, action: String?, onAction: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (action != null) { Spacer(Modifier.height(16.dp)); Button(onClick = onAction) { Text(action) } }
    }
}

@Composable
private fun FilesTab(onOpenPdf: () -> Unit, onOpenText: () -> Unit, onOpenAny: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        Text("On this device", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        ListItem(headlineContent = { Text("Browse PDFs") }, supportingContent = { Text("Phone storage, Downloads, SD card") },
            leadingContent = { Icon(Icons.Filled.PictureAsPdf, null, tint = BrandRed) }, modifier = Modifier.clickable(onClick = onOpenPdf))
        ListItem(headlineContent = { Text("Browse text files") }, supportingContent = { Text(".txt, .md, README, .log, .csv and more") },
            leadingContent = { Icon(Icons.Filled.Description, null) }, modifier = Modifier.clickable(onClick = onOpenText))
        ListItem(headlineContent = { Text("Browse all files") }, supportingContent = { Text("Including cloud drives you have connected to the phone") },
            leadingContent = { Icon(Icons.Filled.FolderOpen, null) }, modifier = Modifier.clickable(onClick = onOpenAny))
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Everything stays on your phone. Files are opened through Android's file picker, so the app never needs access to all your storage.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
    }
}

@Composable
private fun RecentList(prefs: Prefs, files: List<RecentFile>, onOpen: (RecentFile) -> Unit, empty: @Composable () -> Unit) {
    if (files.isEmpty()) { empty(); return }
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
        item { Text("Recent", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp)) }
        items(files, key = { it.uri }) { f ->
            var menu by remember { mutableStateOf(false) }
            var thumb by remember(f.uri, f.opened) { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(f.uri, f.opened) { if (f.kind == "pdf") thumb = withContext(Dispatchers.IO) { Files.loadThumb(ctx, f.uri)?.asImageBitmap() } }
            ListItem(
                modifier = Modifier.clickable { onOpen(f) },
                leadingContent = {
                    Box(Modifier.size(width = 44.dp, height = 56.dp).clip(RoundedCornerShape(4.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)),
                        contentAlignment = Alignment.Center) {
                        val t = thumb
                        if (t != null) Image(t, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else if (f.kind == "pdf") Icon(Icons.Filled.PictureAsPdf, null, tint = BrandRed)
                        else Text(f.name.substringAfterLast('.', "TXT").take(4).uppercase(), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF475569))
                    }
                },
                headlineContent = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = {
                    val parts = listOfNotNull(
                        if (f.kind == "pdf") "PDF" else "Text",
                        if (f.pages > 0) "${f.pages} page${if (f.pages == 1) "" else "s"}" else null,
                        if (f.size > 0) Formatter.formatShortFileSize(ctx, f.size) else null,
                        (if (System.currentTimeMillis() - f.opened < DateUtils.MINUTE_IN_MILLIS) "Just now" else DateUtils.getRelativeTimeSpanString(f.opened, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()))
                    Text(parts.joinToString(" · "), maxLines = 1)
                },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (f.starred) Icon(Icons.Filled.Star, "Starred", tint = Color(0xFFF59E0B), modifier = Modifier.size(18.dp))
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text(if (f.starred) "Remove star" else "Star") }, leadingIcon = { Icon(if (f.starred) Icons.Outlined.StarOutline else Icons.Filled.Star, null) },
                                    onClick = { menu = false; prefs.updateRecent(f.uri) { it.copy(starred = !it.starred) } })
                                DropdownMenuItem(text = { Text("Remove from recent") }, leadingIcon = { Icon(Icons.Filled.Clear, null) },
                                    onClick = { menu = false; prefs.removeRecent(f.uri); Files.thumbFile(ctx, f.uri).delete() })
                            }
                        }
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(prefs: Prefs, version: String, onBack: () -> Unit, onLicenses: () -> Unit) {
    val uri = LocalUriHandler.current
    var editName by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }, title = { Text("Settings") })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            Text("Appearance", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
            for ((m, label) in listOf(ThemeMode.System to "Match phone setting", ThemeMode.Light to "Light", ThemeMode.Dark to "Dark"))
                ListItem(headlineContent = { Text(label) }, leadingContent = { RadioButton(prefs.theme == m, { prefs.changeTheme(m) }) }, modifier = Modifier.clickable { prefs.changeTheme(m) })
            ListItem(headlineContent = { Text("Keep the screen on while reading") }, trailingContent = { Switch(prefs.keepScreenOn, { prefs.changeKeepScreenOn(it) }) })
            HorizontalDivider()
            Text("Comments", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
            ListItem(headlineContent = { Text("Your name") }, supportingContent = { Text(prefs.author.ifBlank { "Not set: markups are added without a name" }) },
                leadingContent = { Icon(Icons.Filled.Person, null) }, modifier = Modifier.clickable { editName = true })
            HorizontalDivider()
            Text("Files", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
            ListItem(headlineContent = { Text("Open PDFs with this app") },
                supportingContent = { Text("Open any PDF from your Files app or a download and choose PDF Markup Pro, then \"Always\". Text files (.txt, .md, README) work the same way.") },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) })
            ListItem(headlineContent = { Text("Clear recent files") }, supportingContent = { Text("Starred files are kept") }, leadingContent = { Icon(Icons.Filled.History, null) },
                modifier = Modifier.clickable { confirmClear = true })
            HorizontalDivider()
            Text("About", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
            ListItem(headlineContent = { Text("PDF Markup Pro") }, supportingContent = { Text("Version $version · by D.Orlo's Apps · Works offline. Nothing you open is uploaded anywhere.") }, leadingContent = { Icon(Icons.Filled.Info, null) })
            ListItem(headlineContent = { Text("Privacy policy") }, leadingContent = { Icon(Icons.Filled.PrivacyTip, null) },
                modifier = Modifier.clickable { uri.openUri("https://github.com/DAVIDMO-ArchITech/DOrlos-PDF-Markup-Pro-Android/blob/main/PRIVACY.md") })
            ListItem(headlineContent = { Text("Source code and help") }, leadingContent = { Icon(Icons.Filled.Code, null) },
                modifier = Modifier.clickable { uri.openUri("https://github.com/DAVIDMO-ArchITech/DOrlos-PDF-Markup-Pro-Android") })
            ListItem(headlineContent = { Text("Third-party licenses") }, supportingContent = { Text("PDFium and the libraries it uses, AndroidX, Kotlin") }, leadingContent = { Icon(Icons.Filled.Gavel, null) },
                modifier = Modifier.clickable(onClick = onLicenses))
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
    if (editName) TextEntryDialog("Your name", "Shown on comments and stamps", prefs.author, false, { editName = false }) { prefs.changeAuthor(it.trim()); editName = false }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Clear recent files?") },
        text = { Text("This only clears the list; no files are deleted.") },
        confirmButton = { TextButton(onClick = { prefs.clearRecents(); confirmClear = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val text = remember { runCatching { ctx.assets.open("licenses.txt").bufferedReader().readText() }.getOrDefault("Licenses could not be loaded.") }
    Scaffold(topBar = { TopAppBar(navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }, title = { Text("Third-party licenses") }) }) { pad ->
        Text(text, Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), fontSize = 12.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
    }
}
