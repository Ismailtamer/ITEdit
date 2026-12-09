# Called from whisper_jni.cpp by name.
-keep interface dev.itedit.core.whisper.WhisperEngine$ProgressListener { void onProgress(int); }
-keepclasseswithmembernames class dev.itedit.core.whisper.WhisperEngine { native <methods>; }
