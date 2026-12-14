package com.dorlo.pdfmarkuppro.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector

enum class ToolSet(val label: String, val icon: ImageVector, val blurb: String) {
    Comment("Comment", Icons.AutoMirrored.Filled.Comment, "Highlight, draw, notes, shapes, stamps"),
    Edit("Edit text & images", Icons.Filled.EditNote, "Change text, add text and pictures, white-out"),
    FillSign("Fill & Sign", Icons.Filled.Draw, "Type into forms, tick boxes, sign"),
    Redact("Redact", Icons.Filled.FormatStrikethrough, "Remove text and pictures for good"),
    Organize("Organize pages", Icons.Filled.GridView, "Turn, move, delete, insert, extract"),
}

enum class Tool(val label: String, val icon: ImageVector, val set: ToolSet, val drag: Boolean, val hasColor: Boolean, val hasWidth: Boolean,
                val defColor: Long = 0xFFDC2F3C, val defWidth: Float = 2f) {
    Highlight("Highlight", Icons.Filled.BorderColor, ToolSet.Comment, true, true, false, 0xFFFFD400),
    Underline("Underline", Icons.Filled.FormatUnderlined, ToolSet.Comment, true, true, false, 0xFF2563EB),
    StrikeOut("Strike-out", Icons.Filled.StrikethroughS, ToolSet.Comment, true, true, false, 0xFFDC2F3C),
    Note("Note", Icons.AutoMirrored.Filled.StickyNote2, ToolSet.Comment, false, true, false, 0xFFFFD400),
    TextBox("Text box", Icons.Filled.TextFields, ToolSet.Comment, false, true, false, 0xFF111111),
    Pen("Draw", Icons.Filled.Gesture, ToolSet.Comment, true, true, true, 0xFFDC2F3C, 2f),
    Highlighter("Marker", Icons.Filled.Brush, ToolSet.Comment, true, true, true, 0xFFFFD400, 12f),
    Eraser("Eraser", Icons.Outlined.CleaningServices, ToolSet.Comment, true, false, false),
    Rect("Rectangle", Icons.Outlined.CropSquare, ToolSet.Comment, true, true, true, 0xFFDC2F3C, 2f),
    Ellipse("Oval", Icons.Outlined.Circle, ToolSet.Comment, true, true, true, 0xFFDC2F3C, 2f),
    Line("Line", Icons.Filled.HorizontalRule, ToolSet.Comment, true, true, true, 0xFFDC2F3C, 2f),
    Arrow("Arrow", Icons.AutoMirrored.Filled.ArrowForward, ToolSet.Comment, true, true, true, 0xFFDC2F3C, 2f),
    Cloud("Cloud", Icons.Outlined.Cloud, ToolSet.Comment, true, true, true, 0xFFDC2F3C, 2f),
    Stamp("Stamp", Icons.Filled.Approval, ToolSet.Comment, false, false, false),
    Icon("Icon", Icons.Filled.EmojiSymbols, ToolSet.Comment, false, true, false, 0xFF16A34A),

    EditText("Edit text", Icons.Filled.EditNote, ToolSet.Edit, false, false, false),
    AddText("Add text", Icons.Filled.TextFields, ToolSet.Edit, false, true, false, 0xFF111111),
    AddImage("Add image", Icons.Filled.AddPhotoAlternate, ToolSet.Edit, false, false, false),
    Select("Select item", Icons.Filled.HighlightAlt, ToolSet.Edit, false, false, false),
    WhiteOut("White-out", Icons.Filled.FormatColorReset, ToolSet.Edit, true, false, false),

    FillText("Text", Icons.Filled.TextFields, ToolSet.FillSign, false, true, false, 0xFF111111),
    Check("Check", Icons.Filled.Check, ToolSet.FillSign, false, true, false, 0xFF111111),
    Cross("Cross", Icons.Filled.Close, ToolSet.FillSign, false, true, false, 0xFF111111),
    Dot("Dot", Icons.Filled.Circle, ToolSet.FillSign, false, true, false, 0xFF111111),
    Date("Date", Icons.Filled.Event, ToolSet.FillSign, false, true, false, 0xFF111111),
    Sign("Sign", Icons.Filled.Draw, ToolSet.FillSign, false, false, false),
    Initials("Initials", Icons.Filled.Abc, ToolSet.FillSign, false, false, false),

    RedactText("Mark text", Icons.Filled.FormatStrikethrough, ToolSet.Redact, true, false, false),
    RedactArea("Mark area", Icons.Outlined.Crop, ToolSet.Redact, true, false, false),
    ;

    companion object { fun of(set: ToolSet) = entries.filter { it.set == set } }
}

/** Standard stamps: text and colour. */
val StandardStamps = listOf(
    "APPROVED" to 0xFF16A34A, "REVIEWED" to 0xFF2563EB, "RECEIVED" to 0xFF2563EB, "FINAL" to 0xFF16A34A,
    "DRAFT" to 0xFF6B7280, "CONFIDENTIAL" to 0xFFDC2F3C, "NOT APPROVED" to 0xFFDC2F3C, "VOID" to 0xFFDC2F3C,
    "PAID" to 0xFF16A34A, "FOR COMMENT" to 0xFF2563EB, "SIGN HERE" to 0xFFF97316, "COMPLETED" to 0xFF16A34A,
).map { it.first to it.second.toInt() }
