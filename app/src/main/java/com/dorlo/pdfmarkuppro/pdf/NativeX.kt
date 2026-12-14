package com.dorlo.pdfmarkuppro.pdf

import android.graphics.Bitmap

/** Hand-written PDFium calls (buffers, callbacks, Android bitmaps). See pdfium_jni.cpp. */
object NativeX {
    init {
        System.loadLibrary("pdfium")
        System.loadLibrary("pdfbridge")
    }

    /** [document, buffer]; document is 0 when it could not be opened. Free the buffer after closing the document. */
    @JvmStatic external fun loadDocument(data: ByteArray, password: String?): LongArray
    @JvmStatic external fun freeBuffer(ptr: Long)
    @JvmStatic external fun saveDocument(doc: Long, flags: Int): ByteArray?
    @JvmStatic external fun getMetaText(doc: Long, tag: String): String
    @JvmStatic external fun bookmarkTitle(bookmark: Long): String

    @JvmStatic external fun textGetText(textPage: Long, start: Int, count: Int): String
    @JvmStatic external fun textGetFontInfo(textPage: Long, index: Int, flagsOut: IntArray?): String
    @JvmStatic external fun textObjGetText(obj: Long, textPage: Long): String
    @JvmStatic external fun fontBaseName(font: Long): String
    @JvmStatic external fun fontFamilyName(font: Long): String
    @JvmStatic external fun loadFont(doc: Long, data: ByteArray, fontType: Int, cid: Int): Long

    @JvmStatic external fun annotGetString(annot: Long, key: String): String
    @JvmStatic external fun annotAddInkStroke(annot: Long, points: FloatArray): Int
    @JvmStatic external fun annotGetInkPath(annot: Long, index: Int): FloatArray

    @JvmStatic external fun loadJpegInline(pages: LongArray, imageObj: Long, jpeg: ByteArray): Int

    @JvmStatic external fun renderPage(page: Long, bitmap: Bitmap, startX: Int, startY: Int, sizeX: Int, sizeY: Int, rotate: Int, flags: Int, fillArgb: Int): Int
    @JvmStatic external fun bitmapFromAndroid(bitmap: Bitmap): Long
    @JvmStatic external fun bitmapGetPixels(bmp: Long): ByteArray
    @JvmStatic external fun bitmapSetPixels(bmp: Long, data: ByteArray)
}
