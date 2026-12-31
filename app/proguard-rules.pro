# RNNoise JNI: native method names must match the C bridge.
-keep class org.navgurukul.awaaz.audio.RnNoise { native <methods>; }
-keep class org.navgurukul.awaaz.audio.RnNoise$Companion { *; }

# TinyASR JNI: the same.
-keep class org.navgurukul.awaaz.transcribe.TinyAsr { native <methods>; }

# sherpa-onnx: native code reads these classes and fields by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Google Analytics for Firebase looks for the advertising ID library, which is left out on purpose.
-dontwarn com.google.android.gms.ads.identifier.**
