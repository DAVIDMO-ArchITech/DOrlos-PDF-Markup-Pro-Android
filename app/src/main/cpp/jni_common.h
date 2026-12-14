// Shared helpers for the PDFium JNI bridge.
#pragma once
#include <jni.h>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>
#include "fpdfview.h"
#include "fpdf_edit.h"
#include "fpdf_text.h"
#include "fpdf_annot.h"
#include "fpdf_doc.h"
#include "fpdf_save.h"
#include "fpdf_ppo.h"
#include "fpdf_flatten.h"

/// A handle passed from Kotlin as a Long; converts to whatever pointer type the PDFium call wants.
struct H {
    jlong v;
    explicit H(jlong x) : v(x) {}
    template <class T> operator T*() const { return reinterpret_cast<T*>(static_cast<intptr_t>(v)); }
};

// An int argument that also converts to PDFium's enum parameter types.
struct I {
    jint v;
    template <class T> operator T() const { return static_cast<T>(v); }
};

/// UTF-8, null-terminated copy of a Java string (null stays null).
struct Utf8 {
    std::string s; bool isNull;
    Utf8(JNIEnv* env, jstring js) : isNull(js == nullptr) {
        if (js) { const char* c = env->GetStringUTFChars(js, nullptr); s = c; env->ReleaseStringUTFChars(js, c); }
    }
    const char* c_str() const { return isNull ? nullptr : s.c_str(); }
};

/// UTF-16, null-terminated copy of a Java string, for FPDF_WIDESTRING arguments.
struct Wide {
    std::vector<unsigned short> w; bool isNull;
    Wide(JNIEnv* env, jstring js) : isNull(js == nullptr) {
        if (js) {
            jsize n = env->GetStringLength(js);
            w.resize(n + 1);
            env->GetStringRegion(js, 0, n, reinterpret_cast<jchar*>(w.data()));
            w[n] = 0;
        }
    }
    const unsigned short* ptr() const { return isNull ? nullptr : w.data(); }
};

/// UTF-16LE buffer (with or without trailing null) to a Java string.
inline jstring WideToJ(JNIEnv* env, const unsigned short* buf, size_t chars) {
    while (chars > 0 && buf[chars - 1] == 0) chars--;
    return env->NewString(reinterpret_cast<const jchar*>(buf), (jsize)chars);
}
