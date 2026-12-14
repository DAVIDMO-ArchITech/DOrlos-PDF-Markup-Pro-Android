package com.dorlo.pdfmarkuppro.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class RecentFile(
    val uri: String,
    val name: String,
    val kind: String,            // "pdf" or "text"
    val opened: Long,
    val starred: Boolean = false,
    val page: Int = 0,
    val pages: Int = 0,
    val size: Long = 0,
)

/** A saved signature or set of initials: drawn strokes (in a 300×100 box) or typed text. */
@Serializable
data class SavedSignature(
    val id: String,
    val initials: Boolean = false,
    val strokes: List<List<Float>> = emptyList(),  // x0,y0,x1,y1,… per stroke
    val text: String = "",
    val fontKey: String = "",
    val color: Int = 0xFF1E3A8A.toInt(),
)

/** App settings, kept in SharedPreferences and exposed as Compose state. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    var theme by mutableStateOf(runCatching { ThemeMode.valueOf(sp.getString("theme", "System")!!) }.getOrDefault(ThemeMode.System)); private set
    var author by mutableStateOf(sp.getString("author", "") ?: ""); private set
    var recents by mutableStateOf(load("recents", RecentFile.serializer()).sortedByDescending { it.opened }); private set
    var signatures by mutableStateOf(load("signatures", SavedSignature.serializer())); private set
    var keepScreenOn by mutableStateOf(sp.getBoolean("keepScreenOn", false)); private set

    // Flow mode
    var flowSize by mutableStateOf(sp.getFloat("flowSize", 18f)); private set
    var flowSpacing by mutableStateOf(sp.getFloat("flowSpacing", 1.5f)); private set
    var flowTheme by mutableStateOf(sp.getString("flowTheme", "auto") ?: "auto"); private set
    var flowSerif by mutableStateOf(sp.getBoolean("flowSerif", true)); private set

    // text mode
    var textWrap by mutableStateOf(sp.getBoolean("textWrap", true)); private set
    var textSize by mutableStateOf(sp.getFloat("textSize", 15f)); private set
    var textMono by mutableStateOf(sp.getBoolean("textMono", false)); private set

    // the last colour and width used per tool
    fun toolColor(tool: String, default: Int) = sp.getInt("color.$tool", default)
    fun toolWidth(tool: String, default: Float) = sp.getFloat("width.$tool", default)
    fun setTool(tool: String, color: Int, width: Float) = sp.edit().putInt("color.$tool", color).putFloat("width.$tool", width).apply()

    fun changeTheme(v: ThemeMode) { theme = v; sp.edit().putString("theme", v.name).apply() }
    fun changeAuthor(v: String) { author = v; sp.edit().putString("author", v).apply() }
    fun changeKeepScreenOn(v: Boolean) { keepScreenOn = v; sp.edit().putBoolean("keepScreenOn", v).apply() }
    fun setFlow(size: Float = flowSize, spacing: Float = flowSpacing, theme: String = flowTheme, serif: Boolean = flowSerif) {
        flowSize = size; flowSpacing = spacing; flowTheme = theme; flowSerif = serif
        sp.edit().putFloat("flowSize", size).putFloat("flowSpacing", spacing).putString("flowTheme", theme).putBoolean("flowSerif", serif).apply()
    }
    fun setText(wrap: Boolean = textWrap, size: Float = textSize, mono: Boolean = textMono) {
        textWrap = wrap; textSize = size; textMono = mono
        sp.edit().putBoolean("textWrap", wrap).putFloat("textSize", size).putBoolean("textMono", mono).apply()
    }

    fun touchRecent(f: RecentFile) {
        val old = recents.firstOrNull { it.uri == f.uri }
        val merged = f.copy(starred = old?.starred ?: f.starred, page = if (f.page == 0) old?.page ?: 0 else f.page)
        recents = (listOf(merged) + recents.filter { it.uri != f.uri }).take(60)
        save("recents", RecentFile.serializer(), recents)
    }
    fun updateRecent(uri: String, change: (RecentFile) -> RecentFile) {
        recents = recents.map { if (it.uri == uri) change(it) else it }
        save("recents", RecentFile.serializer(), recents)
    }
    fun removeRecent(uri: String) {
        recents = recents.filter { it.uri != uri }
        save("recents", RecentFile.serializer(), recents)
    }
    fun clearRecents() { recents = recents.filter { it.starred }; save("recents", RecentFile.serializer(), recents) }

    fun addSignature(s: SavedSignature) { signatures = signatures.filter { it.initials != s.initials || signatures.count { x -> x.initials == s.initials } < 4 } + s; save("signatures", SavedSignature.serializer(), signatures) }
    fun removeSignature(id: String) { signatures = signatures.filter { it.id != id }; save("signatures", SavedSignature.serializer(), signatures) }

    private fun <T> load(key: String, ser: kotlinx.serialization.KSerializer<T>): List<T> =
        runCatching { json.decodeFromString(ListSerializer(ser), sp.getString(key, "[]")!!) }.getOrDefault(emptyList())
    private fun <T> save(key: String, ser: kotlinx.serialization.KSerializer<T>, v: List<T>) =
        sp.edit().putString(key, json.encodeToString(ListSerializer(ser), v)).apply()
}
