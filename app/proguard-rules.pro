# JNI: keep the native bridge classes and their method names
-keep class com.dorlo.pdfmarkuppro.pdf.Native { *; }
-keep class com.dorlo.pdfmarkuppro.pdf.NativeX { *; }
-keepclasseswithmembernames class * { native <methods>; }

# Tesseract / Leptonica (on-device OCR): native code reads fields and calls methods by name
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
