# Third-party notices

PDF Markup Pro for Android (by D.Orlo's Apps) is MIT licensed (see [LICENSE](LICENSE)). It includes the software below.
Every licence text is included in full in [app/src/main/assets/licenses.txt](app/src/main/assets/licenses.txt),
which is built into the app (**Settings → Third-party licenses**).

| Component | Used for | License | Source |
|---|---|---|---|
| PDFium | Reads, draws and changes PDF files | BSD-3-Clause / Apache-2.0 | <https://pdfium.googlesource.com/pdfium/> |
| pdfium-binaries | Prebuilt PDFium for Android | MIT | <https://github.com/bblanchon/pdfium-binaries> |
| Jetpack Compose, AndroidX (Activity, Core, Lifecycle) | The app's screens | Apache-2.0 | <https://developer.android.com/jetpack/androidx> |
| Material Icons (Compose material-icons-extended) | Toolbar icons and the icons you can place on pages | Apache-2.0 | <https://fonts.google.com/icons> |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | Language runtime | Apache-2.0 | <https://kotlinlang.org/> |

## Inside PDFium

PDFium itself includes: FreeType, HarfBuzz, ICU, libjpeg-turbo, libjpeg-turbo (IJG), libpng, zlib, Little CMS, OpenJPEG, Abseil, Anti-Grain Geometry 2.3, Highway, simdutf, fast_float, Dragonbox (Apache-2.0 with LLVM exception), Dragonbox (Boost), cpu_features, Catapult, LLVM libc, libunwind. Their licences (BSD, MIT, zlib, IJG, FreeType, ICU, Apache-2.0 and similar permissive licences) are in the full file.

## Fonts

No fonts are bundled. New text uses the 14 standard PDF fonts (which need nothing embedded) or fonts that come with your phone
(Roboto, Noto Serif, Dancing Script and others). A phone font is embedded in the PDF whole when you use it, as its licence
(Apache-2.0 or SIL Open Font License) allows. Typed signatures are saved as drawn outlines, so no font is embedded for them.
