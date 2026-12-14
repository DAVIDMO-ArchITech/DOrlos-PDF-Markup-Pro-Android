cmake_minimum_required(VERSION 3.22.1)
project(pdfbridge CXX)

# Prebuilt PDFium (chromium/8206) from https://github.com/bblanchon/pdfium-binaries
add_library(pdfium SHARED IMPORTED)
set_target_properties(pdfium PROPERTIES IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/pdfium/lib/${ANDROID_ABI}/libpdfium.so)

add_library(pdfbridge SHARED pdfium_jni.cpp pdfium_jni_gen.cpp)
target_include_directories(pdfbridge PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/pdfium/include)
target_compile_features(pdfbridge PRIVATE cxx_std_17)
target_link_libraries(pdfbridge pdfium jnigraphics log)
# 16 KB page alignment (required for Android 15+ devices with 16 KB pages)
target_link_options(pdfbridge PRIVATE "-Wl,-z,max-page-size=16384")
