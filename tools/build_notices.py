"""Builds THIRD-PARTY-NOTICES.md (summary) and app/src/main/assets/licenses.txt (every licence in full,
shown in the app under Settings > Third-party licenses).

Run:  python tools/build_notices.py
"""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PDFIUM = os.path.join(ROOT, "app", "src", "main", "cpp", "pdfium")
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "licenses.txt")

LIBS = [  # (name, what it is used for, licence, link)
    ("PDFium", "Reads, draws and changes PDF files", "BSD-3-Clause / Apache-2.0", "https://pdfium.googlesource.com/pdfium/"),
    ("pdfium-binaries", "Prebuilt PDFium for Android", "MIT", "https://github.com/bblanchon/pdfium-binaries"),
    ("Jetpack Compose, AndroidX (Activity, Core, Lifecycle)", "The app's screens", "Apache-2.0", "https://developer.android.com/jetpack/androidx"),
    ("Material Icons (Compose material-icons-extended)", "Toolbar icons and the icons you can place on pages", "Apache-2.0", "https://fonts.google.com/icons"),
    ("Kotlin standard library, kotlinx.coroutines, kotlinx.serialization", "Language runtime", "Apache-2.0", "https://kotlinlang.org/"),
    ("Tesseract OCR 5.5.1", "Recognizes text on scanned pages, on the phone", "Apache-2.0", "https://github.com/tesseract-ocr/tesseract"),
    ("Tesseract4Android 4.9.0", "Tesseract built for Android", "Apache-2.0", "https://github.com/adaptech-cz/Tesseract4Android"),
    ("Leptonica", "Image handling for Tesseract", "BSD-2-Clause", "http://www.leptonica.org/"),
    ("libjpeg (Independent JPEG Group), libpng 1.6.48", "Image formats for Leptonica", "IJG / libpng", "https://ijg.org/"),
    ("tessdata_fast, English model (eng.traineddata)", "The language data OCR reads with", "Apache-2.0", "https://github.com/tesseract-ocr/tessdata_fast"),
]

LEPTONICA = """Copyright (C) Leptonica.  All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions
are met:
1. Redistributions of source code must retain the above copyright
   notice, this list of conditions and the following disclaimer.
2. Redistributions in binary form must reproduce the above
   copyright notice, this list of conditions and the following
   disclaimer in the documentation and/or other materials
   provided with the distribution.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
``AS IS'' AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR
A PARTICULAR PURPOSE ARE DISCLAIMED.  IN NO EVENT SHALL ANY
CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR
PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY
OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
(INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE."""

# libraries built into PDFium, with their licence files in cpp/pdfium/licenses
PDFIUM_PARTS = [
    ("FreeType", "freetype.txt"), ("HarfBuzz", "harfbuzz.txt"), ("ICU", "icu.txt"), ("libjpeg-turbo", "libjpeg_turbo.md"),
    ("libjpeg-turbo (IJG)", "libjpeg_turbo.ijg"), ("libpng", "libpng.txt"), ("zlib", "zlib.txt"), ("Little CMS", "lcms.txt"),
    ("OpenJPEG", "libopenjpeg.txt"), ("Abseil", "abseil.txt"), ("Anti-Grain Geometry 2.3", "agg23.txt"), ("Highway", "highway.txt"),
    ("simdutf", "simdutf.txt"), ("fast_float", "fast_float.txt"), ("Dragonbox (Apache-2.0 with LLVM exception)", "dragonbox-Apache2-LLVM.txt"),
    ("Dragonbox (Boost)", "dragonbox-Boost.txt"), ("cpu_features", "cpu_features.txt"), ("Catapult", "catapult.txt"),
    ("LLVM libc", "llvm-libc.txt"), ("libunwind", "libunwind.txt"),
]


def read(p):
    return open(p, encoding="utf-8", errors="replace").read().strip()


full = ["PDF Markup Pro for Android (by D.Orlo's Apps) - third-party licences", "=" * 58, "",
        "The app is MIT licensed. It includes the software below; each licence is given in full.", ""]


def section(title, text):
    full.extend(["", "#" * 72, "# " + title, "#" * 72, "", text, ""])


section("PDFium (BSD-3-Clause / Apache-2.0)", read(os.path.join(PDFIUM, "licenses", "pdfium.txt")))
section("pdfium-binaries (MIT)", read(os.path.join(PDFIUM, "LICENSE")))
for name, f in PDFIUM_PARTS:
    p = os.path.join(PDFIUM, "licenses", f)
    if os.path.exists(p):
        section(f"{name} (part of PDFium)", read(p))
section("Tesseract OCR, Tesseract4Android and the tessdata_fast English model (Apache-2.0)",
        "Tesseract: Copyright the Tesseract OCR authors and Google LLC. Tesseract4Android: Copyright Robert Pösel and contributors.\n"
        "tessdata_fast: Copyright Google LLC and the Tesseract OCR authors.\n"
        "Licensed under the Apache License, Version 2.0; the full text is given above in the Abseil section\n"
        "and at https://www.apache.org/licenses/LICENSE-2.0")
section("Leptonica (BSD-2-Clause, part of Tesseract4Android)", LEPTONICA)
section("libjpeg and libpng (part of Tesseract4Android)",
        "This software is based in part on the work of the Independent JPEG Group.\n"
        "The IJG licence for libjpeg and the libpng licence are given in full above, in the\n"
        "libjpeg-turbo (IJG) and libpng sections; the same terms apply to these copies.")
section("AndroidX, Jetpack Compose, Material Icons, Kotlin, kotlinx (Apache-2.0)",
        "Copyright The Android Open Source Project, Google LLC, and JetBrains s.r.o. and Kotlin Programming Language contributors.\n"
        "Licensed under the Apache License, Version 2.0; the full text is given above in the Abseil section\n"
        "and at https://www.apache.org/licenses/LICENSE-2.0")

os.makedirs(os.path.dirname(OUT), exist_ok=True)
open(OUT, "w", encoding="utf-8", newline="\n").write("\n".join(full) + "\n")

md = ["# Third-party notices", "",
      "PDF Markup Pro for Android (by D.Orlo's Apps) is MIT licensed (see [LICENSE](LICENSE)). It includes the software below.",
      "Every licence text is included in full in [app/src/main/assets/licenses.txt](app/src/main/assets/licenses.txt),",
      "which is built into the app (**Settings → Third-party licenses**).", "",
      "| Component | Used for | License | Source |", "|---|---|---|---|"]
for n, use, lic, link in LIBS:
    md.append(f"| {n} | {use} | {lic} | <{link}> |")
md += ["", "## Inside PDFium", "",
       "PDFium itself includes: " + ", ".join(n for n, _ in PDFIUM_PARTS) + ". Their licences (BSD, MIT, zlib, IJG, FreeType, ICU, Apache-2.0 and similar permissive licences) are in the full file.", "",
       "## Inside Tesseract4Android", "",
       "Tesseract4Android includes Tesseract, Leptonica, libjpeg and libpng (listed above). This software is based in part on the work of the Independent JPEG Group.", "",
       "## Fonts", "",
       "No fonts are bundled. New text uses the 14 standard PDF fonts (which need nothing embedded) or fonts that come with your phone",
       "(Roboto, Noto Serif, Dancing Script and others). A phone font is embedded in the PDF whole when you use it, as its licence",
       "(Apache-2.0 or SIL Open Font License) allows. Typed signatures are saved as drawn outlines, so no font is embedded for them.", ""]
open(os.path.join(ROOT, "THIRD-PARTY-NOTICES.md"), "w", encoding="utf-8", newline="\n").write("\n".join(md))
print("wrote", OUT, "and THIRD-PARTY-NOTICES.md")
