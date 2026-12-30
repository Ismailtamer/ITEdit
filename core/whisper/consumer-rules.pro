# Called from whisper_jni.cpp by name.
-keep interface dev.itedit.core.whisper.WhisperEngine$ProgressListener { void onProgress(int); }
-keepclasseswithmembernames class dev.itedit.core.whisper.WhisperEngine { native <methods>; }
# sherpa-onnx JNI reads these classes' fields and constructors by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# TinyASR JNI (tinyasr_jni.cpp) calls and is bound by these names.
-keep interface dev.itedit.core.whisper.TinyAsrEngine$ProgressListener { void onProgress(int); }
-keepclasseswithmembernames class dev.itedit.core.whisper.TinyAsrEngine { native <methods>; }
