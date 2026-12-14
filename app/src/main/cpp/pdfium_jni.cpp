// Hand-written part of the PDFium bridge: calls that use buffers, callbacks or Android bitmaps.
// Kotlin side: NativeX.kt. The simple one-to-one calls are generated (pdfium_jni_gen.cpp).
#include "jni_common.h"
#include <android/bitmap.h>
#include <cstdlib>

#define FN(ret, name) extern "C" JNIEXPORT ret JNICALL Java_com_dorlo_pdfmarkuppro_pdf_NativeX_##name

// ── documents ───────────────────────────────────────────────────────────────

/// Opens a PDF from bytes. PDFium reads from the buffer for as long as the document is open, so the bytes are
/// copied into memory owned here. Returns [document, buffer]; document is 0 on failure (see FPDF_GetLastError).
FN(jlongArray, loadDocument)(JNIEnv* env, jclass, jbyteArray data, jstring password) {
    jsize n = env->GetArrayLength(data);
    void* buf = malloc(n > 0 ? n : 1);
    env->GetByteArrayRegion(data, 0, n, static_cast<jbyte*>(buf));
    Utf8 pw(env, password);
    FPDF_DOCUMENT doc = FPDF_LoadMemDocument64(buf, (size_t)n, pw.c_str());
    if (!doc) { free(buf); buf = nullptr; }
    jlong out[2] = { (jlong)(intptr_t)doc, (jlong)(intptr_t)buf };
    jlongArray arr = env->NewLongArray(2);
    env->SetLongArrayRegion(arr, 0, 2, out);
    return arr;
}

FN(void, freeBuffer)(JNIEnv*, jclass, jlong ptr) { free(reinterpret_cast<void*>(static_cast<intptr_t>(ptr))); }

struct Writer : FPDF_FILEWRITE { std::vector<unsigned char> bytes; };

static int WriteBlock(FPDF_FILEWRITE* self, const void* data, unsigned long size) {
    auto* w = static_cast<Writer*>(self);
    auto* p = static_cast<const unsigned char*>(data);
    w->bytes.insert(w->bytes.end(), p, p + size);
    return 1;
}

/// The whole document as PDF bytes, or null when it could not be written.
FN(jbyteArray, saveDocument)(JNIEnv* env, jclass, jlong doc, jint flags) {
    Writer w;
    w.version = 1;
    w.WriteBlock = WriteBlock;
    if (!FPDF_SaveAsCopy(H(doc), &w, (FPDF_DWORD)flags)) return nullptr;
    jbyteArray arr = env->NewByteArray((jsize)w.bytes.size());
    env->SetByteArrayRegion(arr, 0, (jsize)w.bytes.size(), reinterpret_cast<const jbyte*>(w.bytes.data()));
    return arr;
}

FN(jstring, getMetaText)(JNIEnv* env, jclass, jlong doc, jstring tag) {
    Utf8 t(env, tag);
    unsigned long n = FPDF_GetMetaText(H(doc), t.c_str(), nullptr, 0);
    if (n <= 2) return env->NewStringUTF("");
    std::vector<unsigned short> buf(n / 2 + 1);
    FPDF_GetMetaText(H(doc), t.c_str(), buf.data(), n);
    return WideToJ(env, buf.data(), n / 2);
}

FN(jstring, bookmarkTitle)(JNIEnv* env, jclass, jlong bm) {
    unsigned long n = FPDFBookmark_GetTitle(H(bm), nullptr, 0);
    if (n <= 2) return env->NewStringUTF("");
    std::vector<unsigned short> buf(n / 2 + 1);
    FPDFBookmark_GetTitle(H(bm), buf.data(), n);
    return WideToJ(env, buf.data(), n / 2);
}

// ── text ────────────────────────────────────────────────────────────────────

FN(jstring, textGetText)(JNIEnv* env, jclass, jlong tp, jint start, jint count) {
    if (count <= 0) return env->NewStringUTF("");
    std::vector<unsigned short> buf(count + 1);
    int n = FPDFText_GetText(H(tp), start, count, buf.data());
    return WideToJ(env, buf.data(), n > 0 ? n : 0);
}

/// Font name of a character; flags[0] receives the font flags.
FN(jstring, textGetFontInfo)(JNIEnv* env, jclass, jlong tp, jint index, jintArray flagsOut) {
    char buf[256];
    int flags = 0;
    unsigned long n = FPDFText_GetFontInfo(H(tp), index, buf, sizeof buf, &flags);
    if (flagsOut) env->SetIntArrayRegion(flagsOut, 0, 1, &flags);
    if (n <= 1 || n > sizeof buf) return env->NewStringUTF("");
    buf[sizeof buf - 1] = 0;
    return env->NewStringUTF(buf);
}

FN(jstring, textObjGetText)(JNIEnv* env, jclass, jlong obj, jlong tp) {
    unsigned long n = FPDFTextObj_GetText(H(obj), H(tp), nullptr, 0);
    if (n <= 2) return env->NewStringUTF("");
    std::vector<unsigned short> buf(n / 2 + 1);
    FPDFTextObj_GetText(H(obj), H(tp), buf.data(), n);
    return WideToJ(env, buf.data(), n / 2);
}

static jstring Latin(JNIEnv* env, const char* s, size_t n) {
    // font names are byte strings; keep printable ASCII so NewStringUTF never sees invalid UTF-8
    std::string out;
    for (size_t i = 0; i < n && s[i]; i++) { unsigned char c = (unsigned char)s[i]; out += (c >= 32 && c < 127) ? (char)c : '?'; }
    return env->NewStringUTF(out.c_str());
}

FN(jstring, fontBaseName)(JNIEnv* env, jclass, jlong font) {
    char buf[256];
    size_t n = FPDFFont_GetBaseFontName(H(font), buf, sizeof buf);
    return n > 1 && n <= sizeof buf ? Latin(env, buf, n - 1) : env->NewStringUTF("");
}

FN(jstring, fontFamilyName)(JNIEnv* env, jclass, jlong font) {
    char buf[256];
    size_t n = FPDFFont_GetFamilyName(H(font), buf, sizeof buf);
    return n > 1 && n <= sizeof buf ? Latin(env, buf, n - 1) : env->NewStringUTF("");
}

FN(jlong, loadFont)(JNIEnv* env, jclass, jlong doc, jbyteArray data, jint fontType, jint cid) {
    jsize n = env->GetArrayLength(data);
    std::vector<uint8_t> b(n);
    env->GetByteArrayRegion(data, 0, n, reinterpret_cast<jbyte*>(b.data()));
    return (jlong)(intptr_t)FPDFText_LoadFont(H(doc), b.data(), (uint32_t)n, fontType, cid);
}

// ── annotations ─────────────────────────────────────────────────────────────

FN(jstring, annotGetString)(JNIEnv* env, jclass, jlong annot, jstring key) {
    Utf8 k(env, key);
    unsigned long n = FPDFAnnot_GetStringValue(H(annot), k.c_str(), nullptr, 0);
    if (n <= 2) return env->NewStringUTF("");
    std::vector<unsigned short> buf(n / 2 + 1);
    FPDFAnnot_GetStringValue(H(annot), k.c_str(), buf.data(), n);
    return WideToJ(env, buf.data(), n / 2);
}

/// points = x0, y0, x1, y1, … in PDF space.
FN(jint, annotAddInkStroke)(JNIEnv* env, jclass, jlong annot, jfloatArray points) {
    jsize n = env->GetArrayLength(points) / 2;
    std::vector<FS_POINTF> pts(n);
    std::vector<jfloat> f(n * 2);
    env->GetFloatArrayRegion(points, 0, n * 2, f.data());
    for (int i = 0; i < n; i++) { pts[i].x = f[2 * i]; pts[i].y = f[2 * i + 1]; }
    return FPDFAnnot_AddInkStroke(H(annot), pts.data(), (size_t)n);
}

FN(jfloatArray, annotGetInkPath)(JNIEnv* env, jclass, jlong annot, jint index) {
    unsigned long n = FPDFAnnot_GetInkListPath(H(annot), (unsigned long)index, nullptr, 0);
    std::vector<FS_POINTF> pts(n);
    if (n > 0) FPDFAnnot_GetInkListPath(H(annot), (unsigned long)index, pts.data(), n);
    jfloatArray arr = env->NewFloatArray((jsize)(n * 2));
    std::vector<jfloat> f(n * 2);
    for (unsigned long i = 0; i < n; i++) { f[2 * i] = pts[i].x; f[2 * i + 1] = pts[i].y; }
    env->SetFloatArrayRegion(arr, 0, (jsize)(n * 2), f.data());
    return arr;
}

// ── pictures ────────────────────────────────────────────────────────────────

struct JpegSource { std::vector<uint8_t> data; };

static int JpegBlock(void* param, unsigned long pos, unsigned char* buf, unsigned long size) {
    auto* s = static_cast<JpegSource*>(param);
    if (pos + size > s->data.size()) return 0;
    memcpy(buf, s->data.data() + pos, size);
    return 1;
}

/// Embeds JPEG bytes as they are (no re-encoding).
FN(jint, loadJpegInline)(JNIEnv* env, jclass, jlongArray pages, jlong imageObj, jbyteArray jpeg) {
    JpegSource src;
    jsize n = env->GetArrayLength(jpeg);
    src.data.resize(n);
    env->GetByteArrayRegion(jpeg, 0, n, reinterpret_cast<jbyte*>(src.data.data()));
    jsize pc = env->GetArrayLength(pages);
    std::vector<jlong> pl(pc);
    env->GetLongArrayRegion(pages, 0, pc, pl.data());
    std::vector<FPDF_PAGE> pp(pc);
    for (int i = 0; i < pc; i++) pp[i] = reinterpret_cast<FPDF_PAGE>(pl[i]);
    FPDF_FILEACCESS fa{};
    fa.m_FileLen = (unsigned long)n;
    fa.m_GetBlock = JpegBlock;
    fa.m_Param = &src;
    return FPDFImageObj_LoadJpegFileInline(pp.empty() ? nullptr : pp.data(), pc, H(imageObj), &fa);
}

// ── bitmaps ─────────────────────────────────────────────────────────────────

/// Renders part of a page into an ARGB_8888 Android bitmap. startX/startY/sizeX/sizeY place the whole page in the
/// bitmap's pixel space (like FPDF_RenderPageBitmap). The bitmap is first filled with fillArgb.
FN(jint, renderPage)(JNIEnv* env, jclass, jlong page, jobject bitmap, jint startX, jint startY, jint sizeX, jint sizeY,
                     jint rotate, jint flags, jint fillArgb) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return 0;
    void* px = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &px) != ANDROID_BITMAP_RESULT_SUCCESS) return 0;
    FPDF_BITMAP bmp = FPDFBitmap_CreateEx((int)info.width, (int)info.height, FPDFBitmap_BGRA, px, (int)info.stride);
    if (bmp) {
        // the fill colour is given as ARGB; with REVERSE_BYTE_ORDER the page is drawn as RGBA (Android's order),
        // so the fill must be swapped to match
        uint32_t a = ((uint32_t)fillArgb >> 24) & 255, r = ((uint32_t)fillArgb >> 16) & 255, g = ((uint32_t)fillArgb >> 8) & 255, b = (uint32_t)fillArgb & 255;
        FPDFBitmap_FillRect(bmp, 0, 0, (int)info.width, (int)info.height, (a << 24) | (b << 16) | (g << 8) | r);
        FPDF_RenderPageBitmap(bmp, H(page), startX, startY, sizeX, sizeY, rotate, flags | FPDF_REVERSE_BYTE_ORDER);
        FPDFBitmap_Destroy(bmp);
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return bmp ? 1 : 0;
}

/// A PDFium bitmap (BGRA) copied from an ARGB_8888 Android bitmap (for adding pictures). Destroy it after use.
FN(jlong, bitmapFromAndroid)(JNIEnv* env, jclass, jobject bitmap) {
    AndroidBitmapInfo info;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) return 0;
    void* px = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &px) != ANDROID_BITMAP_RESULT_SUCCESS) return 0;
    FPDF_BITMAP bmp = FPDFBitmap_Create((int)info.width, (int)info.height, 1);
    if (bmp) {
        auto* dst = static_cast<uint8_t*>(FPDFBitmap_GetBuffer(bmp));
        int ds = FPDFBitmap_GetStride(bmp);
        for (uint32_t y = 0; y < info.height; y++) {
            auto* s = static_cast<const uint8_t*>(px) + y * info.stride;
            auto* d = dst + y * ds;
            for (uint32_t x = 0; x < info.width; x++) {
                // Android: premultiplied RGBA → PDFium: straight BGRA
                uint8_t r = s[4 * x], g = s[4 * x + 1], b = s[4 * x + 2], a = s[4 * x + 3];
                if (a > 0 && a < 255) { r = (uint8_t)(r * 255 / a); g = (uint8_t)(g * 255 / a); b = (uint8_t)(b * 255 / a); }
                d[4 * x] = b; d[4 * x + 1] = g; d[4 * x + 2] = r; d[4 * x + 3] = a;
            }
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return (jlong)(intptr_t)bmp;
}

/// Raw pixel buffer of a PDFium bitmap (stride × height bytes).
FN(jbyteArray, bitmapGetPixels)(JNIEnv* env, jclass, jlong bmp) {
    int n = FPDFBitmap_GetStride(H(bmp)) * FPDFBitmap_GetHeight(H(bmp));
    jbyteArray arr = env->NewByteArray(n);
    env->SetByteArrayRegion(arr, 0, n, static_cast<const jbyte*>(FPDFBitmap_GetBuffer(H(bmp))));
    return arr;
}

FN(void, bitmapSetPixels)(JNIEnv* env, jclass, jlong bmp, jbyteArray data) {
    int n = FPDFBitmap_GetStride(H(bmp)) * FPDFBitmap_GetHeight(H(bmp));
    if (env->GetArrayLength(data) < n) return;
    env->GetByteArrayRegion(data, 0, n, static_cast<jbyte*>(FPDFBitmap_GetBuffer(H(bmp))));
}
