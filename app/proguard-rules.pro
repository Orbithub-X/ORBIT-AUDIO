# Orbit Audio Release shrink rules.
#
# Room, Media3, OkHttp, Kotlin coroutines and Compose ship consumer rules
# with their libraries. Keep this file narrow and only cover app specific
# entry points that are reached outside ordinary static call graphs.

# Room creates generated database and DAO implementations by name at runtime.
-keep class com.orbit.voice.*_Impl { *; }

# Android components named in the manifest are normally kept by the Android
# Gradle Plugin. These narrow rules make the playback service and launcher
# activity explicit because both are system entry points.
-keep class com.orbit.voice.MainActivity { *; }
-keep class com.orbit.voice.PlaybackService { *; }
-keep class com.orbit.voice.OrbitVoiceApplication { *; }

# Preserve useful stack trace locations without keeping application code.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Verified by the Release signing isolation workflow, which builds the
# minified Release APK and runs apksigner verification in CI.

-keep class com.orbit.voice.KokoroValidationActivity { *; }
-keep class com.orbit.voice.KokoroValidationService { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
