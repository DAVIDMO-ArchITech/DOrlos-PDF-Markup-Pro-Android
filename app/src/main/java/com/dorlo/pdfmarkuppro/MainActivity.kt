package com.dorlo.pdfmarkuppro

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.dorlo.pdfmarkuppro.pdf.*
import com.dorlo.pdfmarkuppro.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class Screen {
    data object Home : Screen()
    data object Settings : Screen()
    data object Licenses : Screen()
    data class Loading(val name: String) : Screen()
    class Pdf(val session: PdfSession, val startPage: Int) : Screen()
    class Text(val session: TextSession) : Screen()
}

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var error by mutableStateOf<String?>(null)
    private var password by mutableStateOf<Pair<ByteArray, () -> Unit>?>(null)
    private var passwordWrong by mutableStateOf(false)
    private var pendingBytes: ByteArray? = null
    private var pendingOpen by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        prefs = Prefs(applicationContext)
        Fonts.install()
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            AppTheme(prefs.theme) {
                val scope = rememberCoroutineScope()
                val openPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> open(u, "application/pdf", picked = true) } }
                val openText = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> open(u, null, picked = true) } }
                val openAny = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> open(u, null, picked = true) } }
                val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris -> if (uris.isNotEmpty()) pdfFromPhotos(uris) }

                val s = screen
                val keepOn = prefs.keepScreenOn && (s is Screen.Pdf || s is Screen.Text)
                LaunchedEffect(keepOn) { if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when (s) {
                        Screen.Home -> HomeScreen(prefs,
                            onOpenRecent = { f -> open(Uri.parse(f.uri), if (f.kind == "pdf") "application/pdf" else "text/plain", picked = false, startPage = f.page) },
                            onOpenPdf = { openPdf.launch(arrayOf("application/pdf")) },
                            onOpenText = { openText.launch(arrayOf("text/*")) },
                            onOpenAny = { openAny.launch(arrayOf("application/pdf", "text/*")) },
                            onNewText = { screen = Screen.Text(TextSession(null, "Untitled.txt", TextFile.blank(), false)) },
                            onNewPdf = { scope.launch {
                                val d = withContext(Dispatchers.Default) { PdfDoc.createBlank() }
                                screen = Screen.Pdf(PdfSession(d, null, "Untitled.pdf", false), 0)
                            } },
                            onPdfFromPhotos = { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            onSettings = { screen = Screen.Settings })
                        Screen.Settings -> { BackHandler { screen = Screen.Home }; SettingsScreen(prefs, BuildConfig.VERSION_NAME, { screen = Screen.Home }, { screen = Screen.Licenses }) }
                        Screen.Licenses -> { BackHandler { screen = Screen.Settings }; LicensesScreen { screen = Screen.Settings } }
                        is Screen.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(); Spacer(Modifier.height(12.dp)); Text("Opening ${s.name}…") }
                        }
                        is Screen.Pdf -> PdfScreen(s.session, prefs, s.startPage,
                            onClose = { page ->
                                s.session.uri?.let { u -> prefs.updateRecent(u.toString()) { it.copy(page = page) } }
                                s.session.doc.close()
                                screen = Screen.Home
                            },
                            onSaved = { u ->
                                prefs.touchRecent(RecentFile(u.toString(), s.session.name, "pdf", System.currentTimeMillis(), pages = s.session.doc.pageCount, size = Files.size(contentResolver, u)))
                                scope.launch(Dispatchers.Default) { Files.saveThumb(applicationContext, u.toString(), s.session.doc) }
                            })
                        is Screen.Text -> TextScreen(s.session, prefs, onClose = { screen = Screen.Home },
                            onSaved = { u -> prefs.touchRecent(RecentFile(u.toString(), s.session.name, "text", System.currentTimeMillis(), size = Files.size(contentResolver, u))) })
                    }

                    error?.let { msg ->
                        AlertDialog(onDismissRequest = { error = null }, title = { Text("Can't open the file") }, text = { Text(msg) },
                            confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } })
                    }
                    password?.let { (_, retry) ->
                        var pw by remember { mutableStateOf("") }
                        AlertDialog(onDismissRequest = { password = null; pendingBytes = null; if (screen is Screen.Loading) screen = Screen.Home },
                            title = { Text("Password needed") },
                            text = {
                                Column {
                                    Text(if (passwordWrong) "That password is not right. Try again." else "This PDF is protected. Enter its password to open it.")
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(pw, { pw = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text("Password") })
                                }
                            },
                            confirmButton = { TextButton(onClick = { enteredPassword = pw; password = null; retry() }) { Text("Open") } },
                            dismissButton = { TextButton(onClick = { password = null; pendingBytes = null; if (screen is Screen.Loading) screen = Screen.Home }) { Text("Cancel") } })
                    }
                    pendingOpen?.let { i ->
                        AlertDialog(onDismissRequest = { pendingOpen = null }, title = { Text("Unsaved changes") },
                            text = { Text("The document you have open has changes that are not saved. Open the new file anyway and lose them?") },
                            confirmButton = { TextButton(onClick = { pendingOpen = null; closeCurrent(); handleIntent(i, force = true) }) { Text("Open anyway") } },
                            dismissButton = { TextButton(onClick = { pendingOpen = null }) { Text("Keep editing") } })
                    }
                }
            }
        }
    }

    private var enteredPassword: String? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun currentDirty(): Boolean = when (val s = screen) { is Screen.Pdf -> s.session.doc.dirty; else -> false }
    private fun closeCurrent() { (screen as? Screen.Pdf)?.session?.doc?.close() }

    private fun handleIntent(i: Intent?, force: Boolean = false) {
        if (i == null) return
        val uri: Uri? = when (i.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> i.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri == null) {
            val shared = if (i.action == Intent.ACTION_SEND) i.getStringExtra(Intent.EXTRA_TEXT) else null
            if (shared != null) screen = Screen.Text(TextSession(null, (i.getStringExtra(Intent.EXTRA_SUBJECT) ?: "Shared text").take(40) + ".txt", TextFile(shared, Charsets.UTF_8, ByteArray(0), false), false))
            return
        }
        if (!force && currentDirty()) { pendingOpen = i; return }
        if (!force) closeCurrent()
        open(uri, i.type, picked = false, editIntent = i.action == Intent.ACTION_EDIT)
    }

    private fun open(uri: Uri, mime: String?, picked: Boolean, startPage: Int = 0, editIntent: Boolean = false) {
        val cr = contentResolver
        if (picked) Files.keepAccess(this, uri)
        enteredPassword = null; passwordWrong = false
        val name = runCatching { Files.displayName(cr, uri) }.getOrDefault("Document")
        screen = Screen.Loading(name)
        val act = this
        lifecycleScopeLaunch {
            try {
                val kind = withContext(Dispatchers.IO) { Files.kindOf(cr, uri, mime, name) }
                    ?: throw java.io.IOException("$name isn't a PDF or a text file this app can open.")
                val bytes = withContext(Dispatchers.IO) { Files.read(cr, uri) }
                val writable = Files.canWrite(act, uri) || editIntent
                if (kind == DocKind.Text) {
                    val tf = withContext(Dispatchers.Default) { TextFile.decode(bytes) }
                    prefs.touchRecent(RecentFile(uri.toString(), name, "text", System.currentTimeMillis(), size = bytes.size.toLong()))
                    screen = Screen.Text(TextSession(uri, name, tf, writable))
                } else openPdfBytes(uri, name, bytes, writable, startPage)
            } catch (e: SecurityException) {
                screen = Screen.Home
                error = "This app no longer has permission to open $name. Open it again from Files."
            } catch (e: Exception) {
                screen = Screen.Home
                error = e.message ?: "$name could not be opened."
            }
        }
    }

    private suspend fun openPdfBytes(uri: Uri?, name: String, bytes: ByteArray, writable: Boolean, startPage: Int) {
        try {
            val doc = withContext(Dispatchers.Default) { PdfDoc.open(bytes, enteredPassword) }
            if (uri != null) {
                prefs.touchRecent(RecentFile(uri.toString(), name, "pdf", System.currentTimeMillis(), pages = doc.pageCount, size = bytes.size.toLong()))
                withContext(Dispatchers.Default) { Files.saveThumb(applicationContext, uri.toString(), doc) }
            }
            screen = Screen.Pdf(PdfSession(doc, uri, name, writable), startPage)
        } catch (e: PdfPasswordException) {
            passwordWrong = enteredPassword != null
            password = bytes to { lifecycleScopeLaunch { openPdfBytes(uri, name, bytes, writable, startPage) } }
        }
    }

    private fun pdfFromPhotos(uris: List<Uri>) {
        screen = Screen.Loading("photos")
        lifecycleScopeLaunch {
            try {
                val doc = withContext(Dispatchers.Default) {
                    var d: PdfDoc? = null
                    for ((i, u) in uris.withIndex()) {
                        val b = Files.read(contentResolver, u)
                        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(b, 0, b.size, o)
                        var sample = 1
                        while (o.outWidth / sample > 2500 || o.outHeight / sample > 2500) sample *= 2
                        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: continue
                        val jpeg = if (sample == 1 && b.size > 2 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) b else null
                        // fit the photo on a Letter-width page with its own shape
                        val w = 612.0; val h = w * bmp.height / bmp.width
                        if (d == null) d = PdfDoc.createBlank(w, h) else d.insertBlankPage(d.pageCount, w, h)
                        d.addImage(d.pageCount - 1, VRect(0.0, 0.0, w, h), ImageData(bmp, jpeg))
                    }
                    d ?: throw java.io.IOException("None of the photos could be read.")
                }
                screen = Screen.Pdf(PdfSession(doc, null, "Photos.pdf", false), 0)
            } catch (e: Exception) { screen = Screen.Home; error = e.message ?: "The PDF could not be made." }
        }
    }

    private fun lifecycleScopeLaunch(block: suspend () -> Unit) = lifecycleScope.launch { block() }
}
