# OpenCV : JNI + réflexion sur les classes Java du SDK officiel.
-keep class org.opencv.** { *; }
-keepclassmembers class org.opencv.** { *; }
-dontwarn org.opencv.**

# Media3 / ExoPlayer / Transformer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# WorkManager et coroutines : les règles par défaut d'AndroidX suffisent en général.
-keepclassmembers class * extends androidx.work.Worker { public <init>(android.content.Context,androidx.work.WorkerParameters); }
-keepclassmembers class * extends androidx.work.CoroutineWorker { public <init>(android.content.Context,androidx.work.WorkerParameters); }

# Modèle de slots / parseur (sérialisation simple, pas de GSON requis).
-keep class com.vals34.magic.overlay.Slot { *; }
-keep class com.vals34.magic.overlay.SlotType { *; }

# CameraX
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**
