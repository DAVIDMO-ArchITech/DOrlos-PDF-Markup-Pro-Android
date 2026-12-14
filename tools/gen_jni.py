"""Generates the PDFium JNI bridge (app/src/main/cpp/pdfium_jni_gen.cpp) and its Kotlin side
(app/src/main/java/com/dorlo/pdfmarkuppro/pdf/Native.kt) from a list of C# style signatures
(the same list the Windows app uses).

Rules for parameters:
  IntPtr            -> Long   (handle)
  int / uint        -> Int
  float / double    -> Float / Double
  nuint             -> Long
  out T name        -> written into one DoubleArray `out` (struct fields in C order)
  in FsX name       -> FloatArray (struct fields in C order)
  byte* name        -> String (UTF-8, null terminated)
  char* name        -> String (UTF-16, null terminated, FPDF_WIDESTRING)
  int* a, uint n    -> IntArray
  IntPtr* a, int n  -> LongArray
Functions that need buffers or callbacks are written by hand in pdfium_jni.cpp.

Run:  py -3 tools/gen_jni.py
"""
import os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PKG = "com.dorlo.pdfmarkuppro.pdf"

SIGS = r"""
void FPDF_InitLibrary();
IntPtr FPDF_CreateNewDocument();
uint FPDF_GetLastError();
void FPDF_CloseDocument(IntPtr doc);
int FPDF_GetPageCount(IntPtr doc);
int FPDF_GetPageSizeByIndexF(IntPtr doc, int index, out FsSizeF size);
int FPDF_ImportPagesByIndex(IntPtr dest, IntPtr src, int* indices, uint length, int index);
int FPDF_MovePages(IntPtr doc, int* indices, uint length, int destIndex);
IntPtr FPDFPage_New(IntPtr doc, int index, double width, double height);
void FPDFPage_Delete(IntPtr doc, int index);
int FPDF_GetSecurityHandlerRevision(IntPtr doc);
IntPtr FPDFBookmark_GetFirstChild(IntPtr doc, IntPtr bookmark);
IntPtr FPDFBookmark_GetNextSibling(IntPtr doc, IntPtr bookmark);
IntPtr FPDFBookmark_GetDest(IntPtr doc, IntPtr bookmark);
IntPtr FPDFBookmark_GetAction(IntPtr bookmark);
IntPtr FPDFAction_GetDest(IntPtr doc, IntPtr action);
int FPDFDest_GetDestPageIndex(IntPtr doc, IntPtr dest);
IntPtr FPDF_LoadPage(IntPtr doc, int index);
void FPDF_ClosePage(IntPtr page);
float FPDF_GetPageWidthF(IntPtr page);
float FPDF_GetPageHeightF(IntPtr page);
int FPDFPage_GetRotation(IntPtr page);
void FPDFPage_SetRotation(IntPtr page, int rotate);
int FPDF_DeviceToPage(IntPtr page, int startX, int startY, int sizeX, int sizeY, int rotate, int deviceX, int deviceY, out double pageX, out double pageY);
IntPtr FPDFBitmap_Create(int width, int height, int alpha);
int FPDFBitmap_FillRect(IntPtr bitmap, int left, int top, int width, int height, uint color);
void FPDFBitmap_Destroy(IntPtr bitmap);
int FPDFBitmap_GetWidth(IntPtr bitmap);
int FPDFBitmap_GetHeight(IntPtr bitmap);
int FPDFBitmap_GetStride(IntPtr bitmap);
int FPDFBitmap_GetFormat(IntPtr bitmap);
void FPDF_RenderPageBitmap(IntPtr bitmap, IntPtr page, int startX, int startY, int sizeX, int sizeY, int rotate, int flags);
int FPDFPage_Flatten(IntPtr page, int flag);
IntPtr FPDFText_LoadPage(IntPtr page);
void FPDFText_ClosePage(IntPtr textPage);
int FPDFText_CountChars(IntPtr textPage);
uint FPDFText_GetUnicode(IntPtr textPage, int index);
int FPDFText_GetCharBox(IntPtr textPage, int index, out double left, out double right, out double bottom, out double top);
int FPDFText_GetLooseCharBox(IntPtr textPage, int index, out FsRectF rect);
int FPDFText_GetCharOrigin(IntPtr textPage, int index, out double x, out double y);
double FPDFText_GetFontSize(IntPtr textPage, int index);
int FPDFText_GetFontWeight(IntPtr textPage, int index);
int FPDFText_GetFillColor(IntPtr textPage, int index, out uint r, out uint g, out uint b, out uint a);
IntPtr FPDFText_GetTextObject(IntPtr textPage, int index);
int FPDFText_GetCharIndexAtPos(IntPtr textPage, double x, double y, double xTolerance, double yTolerance);
int FPDFText_IsGenerated(IntPtr textPage, int index);
float FPDFText_GetCharAngle(IntPtr textPage, int index);
int FPDFPage_CountObjects(IntPtr page);
IntPtr FPDFPage_GetObject(IntPtr page, int index);
int FPDFPageObj_GetType(IntPtr obj);
int FPDFPageObj_GetBounds(IntPtr obj, out float left, out float bottom, out float right, out float top);
int FPDFPageObj_GetMatrix(IntPtr obj, out FsMatrix matrix);
int FPDFPageObj_SetMatrix(IntPtr obj, in FsMatrix matrix);
void FPDFPageObj_Transform(IntPtr obj, double a, double b, double c, double d, double e, double f);
int FPDFPage_RemoveObject(IntPtr page, IntPtr obj);
void FPDFPageObj_Destroy(IntPtr obj);
void FPDFPage_InsertObject(IntPtr page, IntPtr obj);
int FPDFPage_GenerateContent(IntPtr page);
int FPDFPageObj_SetFillColor(IntPtr obj, uint r, uint g, uint b, uint a);
int FPDFPageObj_GetFillColor(IntPtr obj, out uint r, out uint g, out uint b, out uint a);
int FPDFPageObj_SetStrokeColor(IntPtr obj, uint r, uint g, uint b, uint a);
int FPDFPageObj_SetStrokeWidth(IntPtr obj, float width);
int FPDFPageObj_SetLineCap(IntPtr obj, int cap);
int FPDFPageObj_SetLineJoin(IntPtr obj, int join);
IntPtr FPDFPageObj_CreateNewRect(float x, float y, float w, float h);
IntPtr FPDFPageObj_CreateNewPath(float x, float y);
int FPDFPath_MoveTo(IntPtr path, float x, float y);
int FPDFPath_LineTo(IntPtr path, float x, float y);
int FPDFPath_BezierTo(IntPtr path, float x1, float y1, float x2, float y2, float x3, float y3);
int FPDFPath_Close(IntPtr path);
int FPDFPath_SetDrawMode(IntPtr path, int fillMode, int stroke);
IntPtr FPDFPageObj_NewTextObj(IntPtr doc, byte* font, float size);
IntPtr FPDFPageObj_CreateTextObj(IntPtr doc, IntPtr font, float size);
IntPtr FPDFText_LoadStandardFont(IntPtr doc, byte* font);
void FPDFFont_Close(IntPtr font);
int FPDFText_SetText(IntPtr textObj, char* text);
int FPDFTextObj_GetFontSize(IntPtr textObj, out float size);
IntPtr FPDFTextObj_GetFont(IntPtr textObj);
int FPDFTextObj_GetTextRenderMode(IntPtr textObj);
int FPDFTextObj_SetTextRenderMode(IntPtr textObj, int mode);
int FPDFFont_GetIsEmbedded(IntPtr font);
int FPDFFont_GetFlags(IntPtr font);
int FPDFFont_GetWeight(IntPtr font);
int FPDFFont_GetItalicAngle(IntPtr font, out int angle);
IntPtr FPDFPageObj_NewImageObj(IntPtr doc);
int FPDFImageObj_SetBitmap(IntPtr* pages, int count, IntPtr imageObj, IntPtr bitmap);
int FPDFImageObj_SetMatrix(IntPtr imageObj, double a, double b, double c, double d, double e, double f);
IntPtr FPDFImageObj_GetBitmap(IntPtr imageObj);
int FPDFImageObj_GetImagePixelSize(IntPtr imageObj, out uint width, out uint height);
IntPtr FPDFPage_CreateAnnot(IntPtr page, int subtype);
int FPDFPage_GetAnnotCount(IntPtr page);
IntPtr FPDFPage_GetAnnot(IntPtr page, int index);
int FPDFPage_GetAnnotIndex(IntPtr page, IntPtr annot);
void FPDFPage_CloseAnnot(IntPtr annot);
int FPDFPage_RemoveAnnot(IntPtr page, int index);
int FPDFAnnot_GetSubtype(IntPtr annot);
int FPDFAnnot_SetRect(IntPtr annot, in FsRectF rect);
int FPDFAnnot_GetRect(IntPtr annot, out FsRectF rect);
int FPDFAnnot_SetColor(IntPtr annot, int type, uint r, uint g, uint b, uint a);
int FPDFAnnot_GetColor(IntPtr annot, int type, out uint r, out uint g, out uint b, out uint a);
int FPDFAnnot_SetAP(IntPtr annot, int mode, char* value);
int FPDFAnnot_SetStringValue(IntPtr annot, byte* key, char* value);
int FPDFAnnot_HasKey(IntPtr annot, byte* key);
int FPDFAnnot_SetFlags(IntPtr annot, int flags);
int FPDFAnnot_GetFlags(IntPtr annot);
int FPDFAnnot_AppendAttachmentPoints(IntPtr annot, in FsQuadPointsF quad);
nuint FPDFAnnot_CountAttachmentPoints(IntPtr annot);
int FPDFAnnot_GetAttachmentPoints(IntPtr annot, nuint index, out FsQuadPointsF quad);
int FPDFAnnot_SetAttachmentPoints(IntPtr annot, nuint index, in FsQuadPointsF quad);
uint FPDFAnnot_GetInkListCount(IntPtr annot);
int FPDFAnnot_RemoveInkList(IntPtr annot);
int FPDFAnnot_SetBorder(IntPtr annot, float hRadius, float vRadius, float width);
int FPDFAnnot_AppendObject(IntPtr annot, IntPtr obj);
int FPDFAnnot_GetObjectCount(IntPtr annot);
"""

STRUCTS = {  # C type, fields in C order
    "FsSizeF": ("FS_SIZEF", ["width", "height"]),
    "FsRectF": ("FS_RECTF", ["left", "top", "right", "bottom"]),
    "FsMatrix": ("FS_MATRIX", ["a", "b", "c", "d", "e", "f"]),
    "FsQuadPointsF": ("FS_QUADPOINTSF", ["x1", "y1", "x2", "y2", "x3", "y3", "x4", "y4"]),
    "FsPointF": ("FS_POINTF", ["x", "y"]),
}
SCALAR_OUT = {"double": "double", "float": "float", "int": "int", "uint": "unsigned int", "nuint": "size_t"}
RET = {"void": ("Unit", "void"), "int": ("Int", "jint"), "uint": ("Int", "jint"), "float": ("Float", "jfloat"),
       "double": ("Double", "jdouble"), "IntPtr": ("Long", "jlong"), "nuint": ("Long", "jlong")}


def mangle(name):
    return name.replace("_", "_1")


def gen():
    kt, cpp = [], []
    for line in SIGS.strip().splitlines():
        m = re.match(r"(\w+)\s+(\w+)\((.*)\);", line.strip())
        ret, name, args = m.group(1), m.group(2), m.group(3).strip()
        params = [a.strip() for a in args.split(",")] if args else []
        kparams, jparams, call, pre, post = [], [], [], [], []
        outs = []  # (ctype, var, fields)
        i = 0
        while i < len(params):
            p = params[i]
            toks = p.split()
            if toks[0] == "out":
                t, n = toks[1], toks[2]
                if t in STRUCTS:
                    ct, fields = STRUCTS[t]
                    pre.append(f"    {ct} {n}{{}};"); call.append(f"&{n}"); outs.extend(f"{n}.{f}" for f in fields)
                else:
                    pre.append(f"    {SCALAR_OUT[t]} {n}{{}};"); call.append(f"&{n}"); outs.append(n)
            elif toks[0] == "in":
                t, n = toks[1], toks[2]
                ct, fields = STRUCTS[t]
                kparams.append(f"{n}: FloatArray"); jparams.append(f"jfloatArray {n}_")
                pre.append(f"    {ct} {n}{{}}; {{ jfloat* f = env->GetFloatArrayElements({n}_, nullptr); " +
                           " ".join(f"{n}.{fl} = f[{k}];" for k, fl in enumerate(fields)) +
                           f" env->ReleaseFloatArrayElements({n}_, f, JNI_ABORT); }}")
                call.append(f"&{n}")
            elif toks[0] == "int*":
                n = toks[1]; ln = params[i + 1].split()[1]; i += 1
                kparams.append(f"{n}: IntArray"); jparams.append(f"jintArray {n}_")
                pre.append(f"    jsize {ln} = env->GetArrayLength({n}_); std::vector<int> {n}({ln}); env->GetIntArrayRegion({n}_, 0, {ln}, {n}.data());")
                call += [f"{n}.data()", f"(unsigned long){ln}"]
            elif toks[0] == "IntPtr*":
                n = toks[1]; ln = params[i + 1].split()[1]; i += 1
                kparams.append(f"{n}: LongArray"); jparams.append(f"jlongArray {n}_")
                pre.append(f"    jsize {ln} = env->GetArrayLength({n}_); std::vector<jlong> {n}l({ln}); env->GetLongArrayRegion({n}_, 0, {ln}, {n}l.data());"
                           f" std::vector<FPDF_PAGE> {n}({ln}); for (int k = 0; k < {ln}; k++) {n}[k] = reinterpret_cast<FPDF_PAGE>({n}l[k]);")
                call += [f"{n}.data()", ln]
            elif toks[0] == "byte*":
                n = toks[1]
                kparams.append(f"{n}: String?"); jparams.append(f"jstring {n}_")
                pre.append(f"    Utf8 {n}(env, {n}_);"); call.append(f"{n}.c_str()")
            elif toks[0] == "char*":
                n = toks[1]
                kparams.append(f"{n}: String?"); jparams.append(f"jstring {n}_")
                pre.append(f"    Wide {n}(env, {n}_);"); call.append(f"{n}.ptr()")
            else:
                t, n = toks[0], toks[1]
                if t == "IntPtr":
                    kparams.append(f"{n}: Long"); jparams.append(f"jlong {n}"); call.append(f"H({n})")
                elif t in ("int", "uint"):
                    kparams.append(f"{n}: Int"); jparams.append(f"jint {n}"); call.append(f"I{{{n}}}" if t == "int" else f"(unsigned){n}")
                elif t == "float":
                    kparams.append(f"{n}: Float"); jparams.append(f"jfloat {n}"); call.append(n)
                elif t == "double":
                    kparams.append(f"{n}: Double"); jparams.append(f"jdouble {n}"); call.append(n)
                elif t == "nuint":
                    kparams.append(f"{n}: Long"); jparams.append(f"jlong {n}"); call.append(f"(size_t){n}")
                else:
                    raise SystemExit(f"unknown type {t} in {line}")
            i += 1
        if outs:
            kparams.append("out: DoubleArray"); jparams.append("jdoubleArray out_")
        kret, jret = RET[ret]
        kt.append(f"    @JvmStatic external fun {name}({', '.join(kparams)}){'' if kret == 'Unit' else ': ' + kret}")
        body = list(pre)
        expr = f"{name}({', '.join(call)})"
        if ret == "void":
            body.append(f"    {expr};")
        elif ret == "IntPtr":
            body.append(f"    jlong ret_ = (jlong)(intptr_t){expr};")
        else:
            body.append(f"    {jret} ret_ = ({jret}){expr};")
        if outs:
            body.append(f"    {{ jdouble o[{len(outs)}] = {{ {', '.join('(jdouble)' + o for o in outs)} }}; env->SetDoubleArrayRegion(out_, 0, {len(outs)}, o); }}")
        if ret != "void":
            body.append("    return ret_;")
        cpp.append(f"extern \"C\" JNIEXPORT {jret} JNICALL Java_{PKG.replace('.', '_')}_Native_{mangle(name)}(JNIEnv* env, jclass{''.join(', ' + p for p in jparams)}) {{\n" + "\n".join(body) + "\n}\n")

    head = ("// GENERATED by tools/gen_jni.py - do not edit.\n#include \"jni_common.h\"\n\n")
    open(os.path.join(ROOT, "app/src/main/cpp/pdfium_jni_gen.cpp"), "w", newline="\n").write(head + "\n".join(cpp))
    ktp = os.path.join(ROOT, "app/src/main/java", *PKG.split("."), "NativeGen.kt")
    # hand-written functions (buffers, callbacks, bitmaps) live in NativeX (NativeX.kt)
    open(ktp, "w", newline="\n").write(
        f"// GENERATED by tools/gen_jni.py - do not edit.\n@file:Suppress(\"FunctionName\", \"unused\", \"LocalVariableName\")\n\npackage {PKG}\n\n"
        "/** Direct PDFium calls. Handles are Longs. `out` arrays receive output values (struct fields in C order). */\n"
        "object Native {\n" + "\n".join(kt) + "\n}\n")
    print(len(cpp), "functions")


gen()
