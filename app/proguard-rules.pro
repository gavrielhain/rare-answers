# Tesseract is called through JNI.
-keep class com.googlecode.tesseract.** { *; }
-keep class com.googlecode.leptonica.** { *; }
# ONNX Runtime too.
-keep class ai.onnxruntime.** { *; }
