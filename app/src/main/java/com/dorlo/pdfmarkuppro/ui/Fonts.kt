package com.dorlo.pdfmarkuppro.ui

import android.graphics.Typeface
import com.dorlo.pdfmarkuppro.pdf.Annots
import com.dorlo.pdfmarkuppro.pdf.PdfFontSpec
import java.io.File

/** A font the user can write with. Standard PDF fonts need nothing embedded; phone fonts are embedded whole (PDFium does not subset them). */
class FontChoice(val key: String, val label: String, val spec: PdfFontSpec, val typeface: Typeface, val group: String)

object Fonts {
    private val standard = listOf(
        Triple("Helvetica", "Helvetica", Typeface.SANS_SERIF), Triple("Helvetica-Bold", "Helvetica Bold", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)),
        Triple("Helvetica-Oblique", "Helvetica Italic", Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)),
        Triple("Helvetica-BoldOblique", "Helvetica Bold Italic", Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)),
        Triple("Times-Roman", "Times", Typeface.SERIF), Triple("Times-Bold", "Times Bold", Typeface.create(Typeface.SERIF, Typeface.BOLD)),
        Triple("Times-Italic", "Times Italic", Typeface.create(Typeface.SERIF, Typeface.ITALIC)),
        Triple("Times-BoldItalic", "Times Bold Italic", Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)),
        Triple("Courier", "Courier", Typeface.MONOSPACE), Triple("Courier-Bold", "Courier Bold", Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)),
        Triple("Courier-Oblique", "Courier Italic", Typeface.create(Typeface.MONOSPACE, Typeface.ITALIC)),
        Triple("Courier-BoldOblique", "Courier Bold Italic", Typeface.create(Typeface.MONOSPACE, Typeface.BOLD_ITALIC)),
    )

    // phone fonts worth offering, when the phone has them. The whole file is embedded in the PDF, so very large
    // (variable) fonts are skipped: newer phones ship a small static Roboto next to the 2 MB variable one.
    private const val MAX_EMBED = 1_000_000L
    private val phone = listOf(
        "RobotoStatic-Regular.ttf" to "Roboto", "Roboto-Regular.ttf" to "Roboto", "NotoSerif-Regular.ttf" to "Noto Serif", "NotoSerif-Bold.ttf" to "Noto Serif Bold",
        "NotoSerif-Italic.ttf" to "Noto Serif Italic", "DroidSansMono.ttf" to "Droid Sans Mono", "CutiveMono.ttf" to "Cutive Mono",
        "ComingSoon.ttf" to "Coming Soon", "DancingScript-Regular.ttf" to "Dancing Script", "DancingScript-Bold.ttf" to "Dancing Script Bold",
        "CarroisGothicSC-Regular.ttf" to "Carrois Gothic SC", "SourceSansPro-Regular.ttf" to "Source Sans Pro",
    )

    val all: List<FontChoice> by lazy {
        val list = ArrayList<FontChoice>()
        for ((name, label, tf) in standard) list.add(FontChoice("std:$name", label, PdfFontSpec("std:$name", standard = name), tf, "Standard PDF fonts"))
        for ((file, label) in phone) {
            val f = File("/system/fonts", file)
            if (!f.exists() || f.length() > MAX_EMBED || list.any { it.label == label }) continue
            val tf = runCatching { Typeface.createFromFile(f) }.getOrNull() ?: continue
            list.add(FontChoice("file:$file", label, PdfFontSpec("file:$file", data = { f.readBytes() }), tf, "Phone fonts (embedded)"))
        }
        list
    }

    fun byKey(key: String): FontChoice? = all.firstOrNull { it.key == key }
    val default get() = all.first()

    /** A handwriting-style font for typed signatures. */
    val signature: FontChoice get() = byKey("file:DancingScript-Regular.ttf") ?: byKey("std:Times-Italic")!!

    /** The closest font we have to a font name found in a PDF. */
    fun match(pdfFont: String, bold: Boolean, italic: Boolean): FontChoice {
        val n = pdfFont.lowercase()
        val mono = listOf("courier", "mono", "consol", "typewriter", "lucida console").any { it in n }
        val serif = !mono && listOf("times", "serif", "garamond", "georgia", "cambria", "minion", "palatino", "book", "roman", "century", "baskerville", "caslon", "bodoni").any { it in n } && "sans" !in n
        val b = bold || "bold" in n || "black" in n || "heavy" in n || "semibold" in n
        val i = italic || "italic" in n || "oblique" in n
        val name = when {
            mono -> "Courier" + when { b && i -> "-BoldOblique"; b -> "-Bold"; i -> "-Oblique"; else -> "" }
            serif -> "Times-" + when { b && i -> "BoldItalic"; b -> "Bold"; i -> "Italic"; else -> "Roman" }
            else -> "Helvetica" + when { b && i -> "-BoldOblique"; b -> "-Bold"; i -> "-Oblique"; else -> "" }
        }
        return byKey("std:$name")!!
    }

    fun install() {
        Annots.fontResolver = { key -> byKey(key)?.spec ?: if (key.startsWith("std:")) PdfFontSpec(key, standard = key.removePrefix("std:")) else null }
        Annots.glyphResolver = { _, name -> Icons2Pdf.outline(name) }
        Annots.textOutlineResolver = { key, text -> (byKey(key) ?: signature).let { Icons2Pdf.textOutline(text, it.typeface) } }
    }
}
