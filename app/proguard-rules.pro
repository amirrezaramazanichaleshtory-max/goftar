# JNI: the native bridge looks these up by name.
-keep class app.goftar.asr.TinyAsrNative { *; }
-keepclasseswithmembernames class * { native <methods>; }
