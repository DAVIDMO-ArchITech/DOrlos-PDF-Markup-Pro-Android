# JNI: keep the native bridge classes and their method names
-keep class com.dorlo.pdfmarkuppro.pdf.Native { *; }
-keep class com.dorlo.pdfmarkuppro.pdf.NativeX { *; }
-keepclasseswithmembernames class * { native <methods>; }
